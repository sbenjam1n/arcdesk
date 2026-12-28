// ArcDesk macOS helper: virtual displays, zero-copy screen capture, hotkeys,
// display arrangement. Exposed as a plain C API loaded from Python via ctypes.
//
// Build: native/macos/build.sh  (produces arcdesk/_native/libarcdesk_mac.dylib)

#import <AppKit/AppKit.h>
#import <Carbon/Carbon.h>
#import <CoreGraphics/CoreGraphics.h>
#import <CoreMedia/CoreMedia.h>
#import <CoreVideo/CoreVideo.h>
#import <Foundation/Foundation.h>
#import <IOSurface/IOSurface.h>
#import <OpenGL/CGLIOSurface.h>
#import <OpenGL/OpenGL.h>
#import <OpenGL/gl3.h>
#import <ScreenCaptureKit/ScreenCaptureKit.h>
#include <stdatomic.h>

// ----------------------------------------------------------------------------
// Private CoreGraphics virtual display API (as used by DeskPad, BetterDisplay,
// AirAnchor, RayNeoPin...). Declared here; implemented by CoreGraphics.
@class CGVirtualDisplayDescriptor;

@interface CGVirtualDisplayMode : NSObject
@property(readonly, nonatomic) CGFloat refreshRate;
@property(readonly, nonatomic) NSUInteger width;
@property(readonly, nonatomic) NSUInteger height;
- (instancetype)initWithWidth:(NSUInteger)width height:(NSUInteger)height refreshRate:(CGFloat)refreshRate;
@end

@interface CGVirtualDisplaySettings : NSObject
@property(retain, nonatomic) NSArray<CGVirtualDisplayMode *> *modes;
@property(nonatomic) unsigned int hiDPI;
- (instancetype)init;
@end

@interface CGVirtualDisplay : NSObject
@property(readonly, nonatomic) CGDirectDisplayID displayID;
- (instancetype)initWithDescriptor:(CGVirtualDisplayDescriptor *)descriptor;
- (BOOL)applySettings:(CGVirtualDisplaySettings *)settings;
@end

@interface CGVirtualDisplayDescriptor : NSObject
@property(retain, nonatomic) NSString *name;
@property(nonatomic) unsigned int maxPixelsHigh;
@property(nonatomic) unsigned int maxPixelsWide;
@property(nonatomic) CGSize sizeInMillimeters;
@property(nonatomic) unsigned int serialNum;
@property(nonatomic) unsigned int productID;
@property(nonatomic) unsigned int vendorID;
@property(copy, nonatomic) void (^terminationHandler)(id, CGVirtualDisplay *);
- (instancetype)init;
- (void)setDispatchQueue:(dispatch_queue_t)queue;
@end

#define AD_EXPORT __attribute__((visibility("default")))

static void adlog(NSString *fmt, ...) {
    if (!getenv("ARCDESK_NATIVE_DEBUG")) return;
    va_list ap;
    va_start(ap, fmt);
    NSString *s = [[NSString alloc] initWithFormat:fmt arguments:ap];
    va_end(ap);
    fprintf(stderr, "[arcdesk-native] %s\n", s.UTF8String);
}

// ----------------------------------------------------------------------------
// App / run loop helpers

static id gActivity = nil;

AD_EXPORT void ad_app_init(int accessory) {
    @autoreleasepool {
        [NSApplication sharedApplication];
        // ArcDesk mostly runs in the background (another app has focus). Opt out of App Nap,
        // timer coalescing and background throttling, which otherwise cap rendering at ~60 fps
        // with stutter on the 120 Hz glasses.
        if (!gActivity && !getenv("ARCDESK_ALLOW_APPNAP"))
            gActivity = [[NSProcessInfo processInfo]
                beginActivityWithOptions:(NSActivityUserInitiatedAllowingIdleSystemSleep | NSActivityLatencyCritical)
                                  reason:@"ArcDesk renders head-tracked displays in real time"];
        if (accessory) {
            [NSApp setActivationPolicy:NSApplicationActivationPolicyAccessory];
        }
    }
}

AD_EXPORT void ad_pump(double seconds) {
    @autoreleasepool {
        NSDate *until = [NSDate dateWithTimeIntervalSinceNow:seconds];
        for (;;) {
            NSEvent *ev = [NSApp nextEventMatchingMask:NSEventMaskAny untilDate:until
                                                inMode:NSDefaultRunLoopMode dequeue:YES];
            if (!ev) break;
            [NSApp sendEvent:ev];
        }
    }
}

AD_EXPORT int ad_screen_capture_access(int request) {
    if (CGPreflightScreenCaptureAccess()) return 1;
    if (request) return CGRequestScreenCaptureAccess() ? 1 : 0;
    return 0;
}

// ----------------------------------------------------------------------------
// Virtual displays

static NSMutableDictionary<NSNumber *, CGVirtualDisplay *> *gVirtual;
static dispatch_queue_t gVDQueue;

AD_EXPORT uint32_t ad_vd_create(const char *name, int width, int height, double hz, int hidpi,
                                uint32_t serial, double ppi) {
    @autoreleasepool {
        Class descCls = NSClassFromString(@"CGVirtualDisplayDescriptor");
        if (!descCls) {
            adlog(@"CGVirtualDisplay API not available");
            return 0;
        }
        if (!gVirtual) gVirtual = [NSMutableDictionary new];
        if (!gVDQueue) gVDQueue = dispatch_queue_create("arcdesk.vdisplay", DISPATCH_QUEUE_SERIAL);
        if (ppi <= 0) ppi = 110.0;
        int scale = hidpi ? 2 : 1;

        CGVirtualDisplayDescriptor *desc = [[descCls alloc] init];
        [desc setDispatchQueue:gVDQueue];
        desc.name = [NSString stringWithUTF8String:name ? name : "ArcDesk"];
        desc.maxPixelsWide = (unsigned)(width * scale);
        desc.maxPixelsHigh = (unsigned)(height * scale);
        desc.sizeInMillimeters = CGSizeMake(25.4 * width / ppi, 25.4 * height / ppi);
        desc.productID = 0xA4D0 + (serial & 0xF);
        desc.vendorID = 0x3A4D;  // arbitrary, stable
        desc.serialNum = serial;
        desc.terminationHandler = ^(id a, CGVirtualDisplay *d) {
          adlog(@"virtual display terminated");
        };
        CGVirtualDisplay *display = [[NSClassFromString(@"CGVirtualDisplay") alloc] initWithDescriptor:desc];
        if (!display || display.displayID == 0) {
            adlog(@"failed to create virtual display");
            return 0;
        }
        CGVirtualDisplaySettings *settings = [[NSClassFromString(@"CGVirtualDisplaySettings") alloc] init];
        settings.hiDPI = hidpi ? 1 : 0;
        NSMutableArray *modes = [NSMutableArray array];
        // For HiDPI the mode list is in pixels; macOS offers the half-size "looks like" mode.
        [modes addObject:[[NSClassFromString(@"CGVirtualDisplayMode") alloc]
                             initWithWidth:width * scale height:height * scale refreshRate:hz]];
        if (hidpi) {
            [modes addObject:[[NSClassFromString(@"CGVirtualDisplayMode") alloc]
                                 initWithWidth:width height:height refreshRate:hz]];
        }
        settings.modes = modes;
        if (![display applySettings:settings]) {
            adlog(@"applySettings failed");
            return 0;
        }
        uint32_t did = display.displayID;
        gVirtual[@(did)] = display;
        adlog(@"virtual display %u created (%dx%d@%.0f hidpi=%d)", did, width, height, hz, hidpi);
        return did;
    }
}

AD_EXPORT int ad_vd_destroy(uint32_t did) {
    @autoreleasepool {
        if (!gVirtual[@(did)]) return 0;
        [gVirtual removeObjectForKey:@(did)];
        return 1;
    }
}

AD_EXPORT void ad_vd_destroy_all(void) {
    @autoreleasepool {
        [gVirtual removeAllObjects];
    }
}

// ----------------------------------------------------------------------------
// Display enumeration / arrangement

typedef struct {
    uint32_t id;
    int32_t x, y, w, h;          // global points
    int32_t pixel_w, pixel_h;    // current mode pixels
    double refresh;
    int32_t is_main, is_builtin, is_virtual_ours, mirror_of, in_mirror_set;
    uint32_t vendor, model;
    char name[128];
} ad_display_t;

static NSString *displayName(CGDirectDisplayID did) {
    for (NSScreen *s in [NSScreen screens]) {
        NSNumber *n = s.deviceDescription[@"NSScreenNumber"];
        if (n && n.unsignedIntValue == did) {
            if (@available(macOS 10.15, *)) return s.localizedName;
        }
    }
    return nil;
}

AD_EXPORT int ad_display_list(ad_display_t *out, int max) {
    @autoreleasepool {
        CGDirectDisplayID ids[32];
        uint32_t n = 0;
        if (CGGetOnlineDisplayList(32, ids, &n) != kCGErrorSuccess) return -1;
        int k = 0;
        for (uint32_t i = 0; i < n && k < max; i++) {
            CGDirectDisplayID d = ids[i];
            ad_display_t *o = &out[k++];
            memset(o, 0, sizeof(*o));
            o->id = d;
            CGRect b = CGDisplayBounds(d);
            o->x = (int)b.origin.x; o->y = (int)b.origin.y;
            o->w = (int)b.size.width; o->h = (int)b.size.height;
            CGDisplayModeRef m = CGDisplayCopyDisplayMode(d);
            if (m) {
                o->pixel_w = (int)CGDisplayModeGetPixelWidth(m);
                o->pixel_h = (int)CGDisplayModeGetPixelHeight(m);
                o->refresh = CGDisplayModeGetRefreshRate(m);
                CGDisplayModeRelease(m);
            }
            o->is_main = CGDisplayIsMain(d);
            o->is_builtin = CGDisplayIsBuiltin(d);
            o->mirror_of = CGDisplayMirrorsDisplay(d);
            o->in_mirror_set = CGDisplayIsInMirrorSet(d);
            o->vendor = CGDisplayVendorNumber(d);
            o->model = CGDisplayModelNumber(d);
            o->is_virtual_ours = gVirtual[@(d)] != nil;
            NSString *nm = displayName(d);
            if (!nm) nm = [NSString stringWithFormat:@"Display %u", d];
            strlcpy(o->name, nm.UTF8String, sizeof(o->name));
        }
        return k;
    }
}

// Session scope by default: with a virtual display present macOS keeps
// kCGConfigureForAppOnly changes private to this process. ArcDesk restores the
// user's saved configuration itself on exit (ad_display_restore).
static CGConfigureOption gConfigScope = kCGConfigureForSession;
AD_EXPORT void ad_display_scope(int app_only) { gConfigScope = app_only ? kCGConfigureForAppOnly : kCGConfigureForSession; }

AD_EXPORT int ad_display_configure(const uint32_t *ids, const int32_t *xs, const int32_t *ys, int n) {
    CGDisplayConfigRef cfg;
    if (CGBeginDisplayConfiguration(&cfg) != kCGErrorSuccess) return 0;
    for (int i = 0; i < n; i++) CGConfigureDisplayOrigin(cfg, ids[i], xs[i], ys[i]);
    return CGCompleteDisplayConfiguration(cfg, gConfigScope) == kCGErrorSuccess;
}

AD_EXPORT int ad_display_mirror(uint32_t did, uint32_t master) {
    CGDisplayConfigRef cfg;
    if (CGBeginDisplayConfiguration(&cfg) != kCGErrorSuccess) return 0;
    CGConfigureDisplayMirrorOfDisplay(cfg, did, master);  // master = 0 (kCGNullDirectDisplay) un-mirrors
    return CGCompleteDisplayConfiguration(cfg, gConfigScope) == kCGErrorSuccess;
}

AD_EXPORT int ad_display_unmirror_many(const uint32_t *ids, int n) {
    CGDisplayConfigRef cfg;
    if (CGBeginDisplayConfiguration(&cfg) != kCGErrorSuccess) return 0;
    for (int i = 0; i < n; i++) CGConfigureDisplayMirrorOfDisplay(cfg, ids[i], kCGNullDirectDisplay);
    return CGCompleteDisplayConfiguration(cfg, gConfigScope) == kCGErrorSuccess;
}

// Restore the user's saved display configuration (undoes kCGConfigureForAppOnly changes).
AD_EXPORT void ad_display_restore(void) { CGRestorePermanentDisplayConfiguration(); }

AD_EXPORT void ad_cursor_pos(double *x, double *y) {
    CGEventRef e = CGEventCreate(NULL);
    CGPoint p = CGEventGetLocation(e);
    CFRelease(e);
    *x = p.x;
    *y = p.y;
}

AD_EXPORT void ad_cursor_warp(double x, double y) { CGWarpMouseCursorPosition(CGPointMake(x, y)); CGAssociateMouseAndMouseCursorPosition(true); }

// ----------------------------------------------------------------------------
// Screen capture (ScreenCaptureKit -> IOSurface -> GL_TEXTURE_RECTANGLE)

API_AVAILABLE(macos(12.3))
@interface ADCapture : NSObject <SCStreamOutput, SCStreamDelegate>
@property(strong) SCStream *stream;
@property(strong) dispatch_queue_t queue;
@property uint32_t displayID;
@property int width, height, fps, showCursor;
@property(atomic) int failed;
@property(atomic) int state;   // 0 starting, 1 running, 2 failed, 3 stopped
@end

@implementation ADCapture {
    os_unfair_lock _lock;
    IOSurfaceRef _latest;      // newest complete frame (retained + use count)
    IOSurfaceRef _bound;       // surface currently bound to the GL texture
    uint64_t _seq;
    uint64_t _boundSeq;
}

- (instancetype)init {
    if ((self = [super init])) {
        _lock = OS_UNFAIR_LOCK_INIT;
    }
    return self;
}

- (void)stream:(SCStream *)stream didOutputSampleBuffer:(CMSampleBufferRef)sb ofType:(SCStreamOutputType)type {
    if (type != SCStreamOutputTypeScreen) return;
    CFArrayRef atts = CMSampleBufferGetSampleAttachmentsArray(sb, false);
    if (atts && CFArrayGetCount(atts) > 0) {
        NSDictionary *a = (__bridge NSDictionary *)CFArrayGetValueAtIndex(atts, 0);
        NSNumber *status = a[SCStreamFrameInfoStatus];
        if (status && status.integerValue != SCFrameStatusComplete) return;
    }
    CVImageBufferRef pb = CMSampleBufferGetImageBuffer(sb);
    if (!pb) return;
    IOSurfaceRef surf = CVPixelBufferGetIOSurface(pb);
    if (!surf) return;
    CFRetain(surf);
    IOSurfaceIncrementUseCount(surf);
    os_unfair_lock_lock(&_lock);
    IOSurfaceRef old = _latest;
    _latest = surf;
    _seq++;
    os_unfair_lock_unlock(&_lock);
    if (old) {
        IOSurfaceDecrementUseCount(old);
        CFRelease(old);
    }
}

- (void)stream:(SCStream *)stream didStopWithError:(NSError *)error {
    adlog(@"capture stopped: %@", error);
    self.failed = 1;
}

// Called on the GL thread with a current context.
- (int)bindTexture:(GLuint)tex width:(int *)w height:(int *)h seq:(uint64_t *)seq {
    os_unfair_lock_lock(&_lock);
    IOSurfaceRef surf = _latest;
    uint64_t s = _seq;
    if (surf) CFRetain(surf);
    os_unfair_lock_unlock(&_lock);
    if (!surf) return 0;
    if (s == _boundSeq && _bound) {
        CFRelease(surf);
        *w = (int)IOSurfaceGetWidth(_bound);
        *h = (int)IOSurfaceGetHeight(_bound);
        *seq = s;
        return 1;
    }
    IOSurfaceIncrementUseCount(surf);
    GLsizei sw = (GLsizei)IOSurfaceGetWidth(surf), sh = (GLsizei)IOSurfaceGetHeight(surf);
    glBindTexture(GL_TEXTURE_RECTANGLE, tex);
    CGLError err = CGLTexImageIOSurface2D(CGLGetCurrentContext(), GL_TEXTURE_RECTANGLE, GL_RGBA, sw, sh,
                                          GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, surf, 0);
    if (_bound) {
        IOSurfaceDecrementUseCount(_bound);
        CFRelease(_bound);
    }
    _bound = surf;  // keep retained + in use while bound
    _boundSeq = s;
    if (err != kCGLNoError) {
        adlog(@"CGLTexImageIOSurface2D failed: %d", err);
        return -1;
    }
    *w = sw;
    *h = sh;
    *seq = s;
    return 1;
}

// Any thread: copy the newest frame's BGRA rows into dst if it is newer than *seq (for a VNC server,
// Android execution plan 11.3). The use count keeps ScreenCaptureKit from reusing the surface mid-copy.
// 1 = copied (w, h, seq set), 0 = nothing newer, -3 = dst too small (w, h set to the frame's size).
- (int)copyTo:(uint8_t *)dst capacity:(size_t)capacity stride:(int)stride
        width:(int *)w height:(int *)h seq:(uint64_t *)seq {
    os_unfair_lock_lock(&_lock);
    IOSurfaceRef surf = _latest;
    uint64_t s = _seq;
    if (surf && s != *seq) {
        CFRetain(surf);
        IOSurfaceIncrementUseCount(surf);
    } else {
        surf = NULL;
    }
    os_unfair_lock_unlock(&_lock);
    if (!surf) return 0;
    size_t sw = IOSurfaceGetWidth(surf), sh = IOSurfaceGetHeight(surf), row = sw * 4;
    int r = 1;
    if (stride < 0 || (size_t)stride < row || (size_t)stride * sh > capacity) {
        r = -3;
    } else {
        IOSurfaceLock(surf, kIOSurfaceLockReadOnly, NULL);
        const uint8_t *src = (const uint8_t *)IOSurfaceGetBaseAddress(surf);
        size_t srcStride = IOSurfaceGetBytesPerRow(surf);
        for (size_t y = 0; y < sh; y++) memcpy(dst + y * (size_t)stride, src + y * srcStride, row);
        IOSurfaceUnlock(surf, kIOSurfaceLockReadOnly, NULL);
        *seq = s;
    }
    IOSurfaceDecrementUseCount(surf);
    CFRelease(surf);
    *w = (int)sw;
    *h = (int)sh;
    return r;
}

- (void)releaseAll {
    os_unfair_lock_lock(&_lock);
    IOSurfaceRef l = _latest;
    _latest = NULL;
    os_unfair_lock_unlock(&_lock);
    if (l) { IOSurfaceDecrementUseCount(l); CFRelease(l); }
    if (_bound) { IOSurfaceDecrementUseCount(_bound); CFRelease(_bound); _bound = NULL; }
}
@end

// Asynchronous start: never blocks the caller (the render thread / main thread),
// because ScreenCaptureKit may deliver completion handlers on the main queue.
API_AVAILABLE(macos(12.3))
static void adStartCapture(ADCapture *cap, int attempt) {
    [SCShareableContent getShareableContentExcludingDesktopWindows:NO
                                               onScreenWindowsOnly:YES
                                                 completionHandler:^(SCShareableContent *content, NSError *err) {
      if (cap.state == 3) return;  // stopped meanwhile
      SCDisplay *disp = nil;
      for (SCDisplay *d in content.displays) {
          if (d.displayID == cap.displayID) disp = d;
      }
      if (!disp) {
          if (err) adlog(@"shareable content error: %@", err);
          if (attempt < 40) {  // a fresh virtual display can take a moment to appear
              dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(0.25 * NSEC_PER_SEC)),
                             dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
                               adStartCapture(cap, attempt + 1);
                             });
          } else {
              adlog(@"display %u not found by ScreenCaptureKit (%@)", cap.displayID, err);
              cap.failed = 1;
              cap.state = 2;
          }
          return;
      }
      SCContentFilter *filter = [[SCContentFilter alloc] initWithDisplay:disp excludingWindows:@[]];
      SCStreamConfiguration *conf = [SCStreamConfiguration new];
      int width = cap.width, height = cap.height;
      if (width <= 0 || height <= 0) {
          CGDisplayModeRef m = CGDisplayCopyDisplayMode(cap.displayID);
          width = (int)CGDisplayModeGetPixelWidth(m);
          height = (int)CGDisplayModeGetPixelHeight(m);
          CGDisplayModeRelease(m);
          cap.width = width;
          cap.height = height;
      }
      conf.width = width;
      conf.height = height;
      conf.minimumFrameInterval = CMTimeMake(1, cap.fps > 0 ? cap.fps : 60);
      conf.pixelFormat = kCVPixelFormatType_32BGRA;
      conf.showsCursor = cap.showCursor ? YES : NO;
      conf.queueDepth = 6;
      conf.scalesToFit = YES;
      SCStream *stream = [[SCStream alloc] initWithFilter:filter configuration:conf delegate:cap];
      NSError *e2 = nil;
      if (![stream addStreamOutput:cap type:SCStreamOutputTypeScreen sampleHandlerQueue:cap.queue error:&e2]) {
          adlog(@"addStreamOutput failed: %@", e2);
          cap.failed = 1;
          cap.state = 2;
          return;
      }
      cap.stream = stream;
      [stream startCaptureWithCompletionHandler:^(NSError *e) {
        if (e) {
            adlog(@"startCapture failed: %@", e);
            cap.failed = 1;
            cap.state = 2;
        } else {
            adlog(@"capturing display %u at %dx%d@%d", cap.displayID, width, height, cap.fps);
            cap.state = 1;
        }
      }];
    }];
}

AD_EXPORT void *ad_cap_start(uint32_t did, int width, int height, int fps, int show_cursor) {
    if (@available(macOS 12.3, *)) {
        @autoreleasepool {
            ADCapture *cap = [ADCapture new];
            cap.displayID = did;
            cap.width = width;
            cap.height = height;
            cap.fps = fps;
            cap.showCursor = show_cursor;
            cap.queue = dispatch_queue_create("arcdesk.capture", DISPATCH_QUEUE_SERIAL);
            adStartCapture(cap, 0);
            return (__bridge_retained void *)cap;
        }
    }
    return NULL;
}

// 1 = frame bound, 0 = nothing yet, -1 = GL error, -2 = capture failed / stopped
AD_EXPORT int ad_cap_bind(void *h, uint32_t tex, int *w, int *hgt, uint64_t *seq) {
    if (!h) return 0;
    if (@available(macOS 12.3, *)) {
        ADCapture *cap = (__bridge ADCapture *)h;
        if (cap.failed) return -2;
        return [cap bindTexture:tex width:w height:hgt seq:seq];
    }
    return 0;
}

// 1 = copied, 0 = nothing newer than *seq, -2 = capture failed / stopped, -3 = dst too small
AD_EXPORT int ad_cap_copy(void *h, uint8_t *dst, size_t capacity, int stride, int *w, int *hgt, uint64_t *seq) {
    if (!h) return 0;
    if (@available(macOS 12.3, *)) {
        ADCapture *cap = (__bridge ADCapture *)h;
        if (cap.failed) return -2;
        return [cap copyTo:dst capacity:capacity stride:stride width:w height:hgt seq:seq];
    }
    return 0;
}

AD_EXPORT int ad_cap_state(void *h) {
    if (!h) return -1;
    if (@available(macOS 12.3, *)) return ((__bridge ADCapture *)h).state;
    return -1;
}

AD_EXPORT void ad_cap_stop(void *h) {
    if (!h) return;
    if (@available(macOS 12.3, *)) {
        ADCapture *cap = (__bridge_transfer ADCapture *)h;
        cap.state = 3;
        SCStream *stream = cap.stream;
        if (stream) {
            // fire and forget: completion may need the main queue
            [stream stopCaptureWithCompletionHandler:^(NSError *e) {
              [cap releaseAll];
            }];
        } else {
            [cap releaseAll];
        }
    }
}

// ----------------------------------------------------------------------------
// Global hotkeys (Carbon RegisterEventHotKey: needs no Accessibility permission)

static _Atomic int gHotkeyQueue[64];
static _Atomic int gHotkeyHead, gHotkeyTail;
static EventHandlerRef gHotkeyHandler;
static NSMutableArray *gHotkeyRefs;

static OSStatus hotkeyHandler(EventHandlerCallRef next, EventRef ev, void *ud) {
    EventHotKeyID hk;
    GetEventParameter(ev, kEventParamDirectObject, typeEventHotKeyID, NULL, sizeof(hk), NULL, &hk);
    int t = atomic_load(&gHotkeyTail);
    atomic_store(&gHotkeyQueue[t % 64], (int)hk.id);
    atomic_store(&gHotkeyTail, t + 1);
    return noErr;
}

// mods: 1 = cmd, 2 = shift, 4 = option/alt, 8 = control
AD_EXPORT int ad_hotkey_register(uint32_t keycode, uint32_t mods, int ident) {
    if (!gHotkeyHandler) {
        EventTypeSpec spec = {kEventClassKeyboard, kEventHotKeyPressed};
        InstallApplicationEventHandler(&hotkeyHandler, 1, &spec, NULL, &gHotkeyHandler);
        gHotkeyRefs = [NSMutableArray array];
    }
    UInt32 m = 0;
    if (mods & 1) m |= cmdKey;
    if (mods & 2) m |= shiftKey;
    if (mods & 4) m |= optionKey;
    if (mods & 8) m |= controlKey;
    EventHotKeyID hid = {'ArcD', (UInt32)ident};
    EventHotKeyRef ref = NULL;
    OSStatus st = RegisterEventHotKey(keycode, m, hid, GetApplicationEventTarget(), 0, &ref);
    if (st != noErr) return 0;
    [gHotkeyRefs addObject:[NSValue valueWithPointer:ref]];
    return 1;
}

AD_EXPORT int ad_hotkey_poll(void) {
    int h = atomic_load(&gHotkeyHead);
    if (h == atomic_load(&gHotkeyTail)) return -1;
    int v = atomic_load(&gHotkeyQueue[h % 64]);
    atomic_store(&gHotkeyHead, h + 1);
    return v;
}

AD_EXPORT void ad_hotkeys_clear(void) {
    for (NSValue *v in gHotkeyRefs) UnregisterEventHotKey((EventHotKeyRef)v.pointerValue);
    [gHotkeyRefs removeAllObjects];
}

// Make a GLFW (NSWindow) window non-activating, visible on all spaces and
// ignored by mouse clicks so it never steals focus from your apps.
AD_EXPORT void ad_window_overlay(void *nswindow, int ignore_mouse) {
    @autoreleasepool {
        NSWindow *w = (__bridge NSWindow *)nswindow;
        if (!w) return;
        w.collectionBehavior = NSWindowCollectionBehaviorCanJoinAllSpaces |
                               NSWindowCollectionBehaviorStationary |
                               NSWindowCollectionBehaviorIgnoresCycle |
                               NSWindowCollectionBehaviorFullScreenAuxiliary;
        w.level = NSScreenSaverWindowLevel;
        w.ignoresMouseEvents = ignore_mouse ? YES : NO;
        w.hidesOnDeactivate = NO;
        // keep our own rendering out of screen captures (incl. our capture of the virtual
        // displays); ARCDESK_SHAREABLE=1 allows recording the glasses view for demos/debugging
        if ([w respondsToSelector:@selector(setSharingType:)] && !getenv("ARCDESK_SHAREABLE"))
            w.sharingType = NSWindowSharingNone;
    }
}

AD_EXPORT void ad_window_frame(void *nswindow, double x, double y, double w, double h) {
    // x, y in CoreGraphics global coords (top-left origin)
    @autoreleasepool {
        NSWindow *win = (__bridge NSWindow *)nswindow;
        CGFloat primaryH = NSScreen.screens.firstObject.frame.size.height;
        [win setFrame:NSMakeRect(x, primaryH - y - h, w, h) display:YES];
    }
}

// Pick a display mode by its "looks like" size (points). hidpi selects the 2x backing variant.
AD_EXPORT int ad_display_set_mode(uint32_t did, int width, int height, int hidpi, double hz) {
    @autoreleasepool {
        NSDictionary *opts = @{(__bridge NSString *)kCGDisplayShowDuplicateLowResolutionModes : @YES};
        CFArrayRef modes = CGDisplayCopyAllDisplayModes(did, (__bridge CFDictionaryRef)opts);
        if (!modes) return 0;
        CGDisplayModeRef best = NULL;
        double bestScore = 1e9;
        for (CFIndex i = 0; i < CFArrayGetCount(modes); i++) {
            CGDisplayModeRef m = (CGDisplayModeRef)CFArrayGetValueAtIndex(modes, i);
            size_t w = CGDisplayModeGetWidth(m), h = CGDisplayModeGetHeight(m);
            size_t pw = CGDisplayModeGetPixelWidth(m);
            if ((int)w != width || (int)h != height) continue;
            int isHi = pw > w;
            if (isHi != (hidpi ? 1 : 0)) continue;
            double score = hz > 0 ? fabs(CGDisplayModeGetRefreshRate(m) - hz) : 0;
            if (score < bestScore) { bestScore = score; best = m; }
        }
        int ok = 0;
        if (best) {
            CGDisplayConfigRef cfg;
            if (CGBeginDisplayConfiguration(&cfg) == kCGErrorSuccess) {
                CGConfigureDisplayWithDisplayMode(cfg, did, best, NULL);
                ok = CGCompleteDisplayConfiguration(cfg, gConfigScope) == kCGErrorSuccess;
            }
        }
        CFRelease(modes);
        return ok;
    }
}

// ----------------------------------------------------------------------------
// Frame pacing: CVDisplayLink on the glasses display. The render loop waits
// until `lead` seconds before the next vsync, samples the head pose, renders,
// and presents (swap interval 0; the compositor picks the frame up at vsync).
#include <mach/mach_time.h>

static CVDisplayLinkRef gLink;
static _Atomic uint64_t gLastOut;
static _Atomic uint64_t gPeriodTicks;
static mach_timebase_info_data_t gTB;

static double ticksToSec(uint64_t t) { return (double)t * gTB.numer / gTB.denom / 1e9; }
static uint64_t secToTicks(double s) { return (uint64_t)(s * 1e9 * gTB.denom / gTB.numer); }

static CVReturn linkCb(CVDisplayLinkRef l, const CVTimeStamp *now, const CVTimeStamp *out, CVOptionFlags fi,
                       CVOptionFlags *fo, void *ctx) {
    atomic_store(&gLastOut, out->hostTime);
    if (out->videoRefreshPeriod > 0 && out->videoTimeScale > 0) {
        double p = (double)out->videoRefreshPeriod / out->videoTimeScale;
        atomic_store(&gPeriodTicks, secToTicks(p));
    }
    return kCVReturnSuccess;
}

AD_EXPORT double ad_now(void) {
    if (!gTB.denom) mach_timebase_info(&gTB);
    return ticksToSec(mach_absolute_time());
}

AD_EXPORT int ad_vsync_start(uint32_t did) {
    if (!gTB.denom) mach_timebase_info(&gTB);
    if (gLink) {
        CVDisplayLinkStop(gLink);
        CVDisplayLinkRelease(gLink);
        gLink = NULL;
    }
    atomic_store(&gLastOut, 0);
    if (CVDisplayLinkCreateWithCGDisplay(did, &gLink) != kCVReturnSuccess) return 0;
    CVDisplayLinkSetOutputCallback(gLink, linkCb, NULL);
    double hz = 0;
    CGDisplayModeRef m = CGDisplayCopyDisplayMode(did);
    if (m) { hz = CGDisplayModeGetRefreshRate(m); CGDisplayModeRelease(m); }
    atomic_store(&gPeriodTicks, secToTicks(1.0 / (hz > 1 ? hz : 60.0)));
    return CVDisplayLinkStart(gLink) == kCVReturnSuccess;
}

AD_EXPORT void ad_vsync_stop(void) {
    if (gLink) {
        CVDisplayLinkStop(gLink);
        CVDisplayLinkRelease(gLink);
        gLink = NULL;
    }
}

AD_EXPORT double ad_vsync_period(void) { return ticksToSec(atomic_load(&gPeriodTicks)); }

// Sleep until `lead` seconds before the next vsync. Returns that vsync's time
// (seconds, same clock as ad_now / Python's time.perf_counter on macOS), or 0
// if the display link isn't running.
AD_EXPORT double ad_vsync_wait(double lead) {
    uint64_t last = atomic_load(&gLastOut), period = atomic_load(&gPeriodTicks);
    if (!last || !period) return 0;
    uint64_t now = mach_absolute_time();
    uint64_t leadT = secToTicks(lead);
    uint64_t next = last;
    if (next < now + leadT) next += ((now + leadT - next) / period + 1) * period;
    uint64_t target = next - leadT;
    if (target > now) mach_wait_until(target);
    return ticksToSec(next);
}

// ---------------------------------------------------------------------------------------------
// Layer presentation: render into IOSurfaces (via GL framebuffers) and hand them to a CALayer.
// NSOpenGLContext swaps are throttled to the *main* display's refresh when the glasses are a
// secondary display (60 Hz laptop panel => ~60 fps with judder on the 120 Hz glasses). Core
// Animation composites each display at its own rate, so presenting through a layer avoids that.
#import <QuartzCore/QuartzCore.h>

#define AD_PRESENT_BUFS 3
typedef struct { IOSurfaceRef surf; GLuint tex, fbo; } ADPresentBuf;
static ADPresentBuf gPB[AD_PRESENT_BUFS];
static int gPBCount = 0, gPBW = 0, gPBH = 0, gPBCur = -1, gPBLast = -1;
static CALayer *gPresentLayer = nil;
static atomic_uint_fast64_t gPresentBusy = 0;   // times no free buffer was available

static void adPresentFreeBuffers(void) {
    for (int i = 0; i < gPBCount; i++) {
        if (gPB[i].fbo) glDeleteFramebuffers(1, &gPB[i].fbo);
        if (gPB[i].tex) glDeleteTextures(1, &gPB[i].tex);
        if (gPB[i].surf) CFRelease(gPB[i].surf);
        memset(&gPB[i], 0, sizeof(gPB[i]));
    }
    gPBCount = 0; gPBCur = gPBLast = -1;
}

static int adPresentAlloc(int w, int h) {
    CGLContextObj cgl = CGLGetCurrentContext();
    if (!cgl) return 0;
    adPresentFreeBuffers();
    NSDictionary *props = @{
        (id)kIOSurfaceWidth: @(w), (id)kIOSurfaceHeight: @(h),
        (id)kIOSurfaceBytesPerElement: @4,
        (id)kIOSurfacePixelFormat: @((uint32_t)'BGRA'),
    };
    for (int i = 0; i < AD_PRESENT_BUFS; i++) {
        ADPresentBuf *b = &gPB[i];
        b->surf = IOSurfaceCreate((__bridge CFDictionaryRef)props);
        if (!b->surf) { adPresentFreeBuffers(); return 0; }
        glGenTextures(1, &b->tex);
        glBindTexture(GL_TEXTURE_RECTANGLE, b->tex);
        CGLError e = CGLTexImageIOSurface2D(cgl, GL_TEXTURE_RECTANGLE, GL_RGBA, w, h, GL_BGRA,
                                            GL_UNSIGNED_INT_8_8_8_8_REV, b->surf, 0);
        glBindTexture(GL_TEXTURE_RECTANGLE, 0);
        if (e != kCGLNoError) { gPBCount = i + 1; adPresentFreeBuffers(); return 0; }
        glGenFramebuffers(1, &b->fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, b->fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_RECTANGLE, b->tex, 0);
        GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        gPBCount = i + 1;
        if (st != GL_FRAMEBUFFER_COMPLETE) { adPresentFreeBuffers(); return 0; }
    }
    gPBW = w; gPBH = h;
    return 1;
}

// Attach a presentation layer on top of the window's content (call with the GL context current).
AD_EXPORT int ad_present_init(void *nswindow, int pixel_w, int pixel_h) {
    @autoreleasepool {
        NSWindow *win = (__bridge NSWindow *)nswindow;
        if (!win) return 0;
        NSView *v = win.contentView;
        v.wantsLayer = YES;
        if (!gPresentLayer) {
            gPresentLayer = [CALayer layer];
            gPresentLayer.opaque = YES;
            gPresentLayer.backgroundColor = CGColorGetConstantColor(kCGColorBlack);
            gPresentLayer.contentsGravity = kCAGravityResize;
            gPresentLayer.autoresizingMask = kCALayerWidthSizable | kCALayerHeightSizable;
            gPresentLayer.affineTransform = CGAffineTransformMakeScale(1, -1);  // GL rows are bottom-up
            [CATransaction begin];
            [CATransaction setDisableActions:YES];
            gPresentLayer.frame = v.layer.bounds;
            [v.layer addSublayer:gPresentLayer];
            [CATransaction commit];
        }
        gPresentLayer.contentsScale = win.backingScaleFactor;
        return adPresentAlloc(pixel_w, pixel_h);
    }
}

// Pick a buffer the window server is not using, bind its framebuffer; returns the FBO (0 = error).
AD_EXPORT unsigned ad_present_begin(int pixel_w, int pixel_h) {
    if (!gPresentLayer) return 0;
    if ((pixel_w != gPBW || pixel_h != gPBH || gPBCount == 0) && !adPresentAlloc(pixel_w, pixel_h)) return 0;
    int pick = -1;
    for (int k = 1; k <= gPBCount; k++) {
        int i = (gPBLast + k) % gPBCount;
        if (i != gPBLast && !IOSurfaceIsInUse(gPB[i].surf)) { pick = i; break; }
    }
    if (pick < 0) { pick = (gPBLast + 1) % gPBCount; atomic_fetch_add(&gPresentBusy, 1); }
    gPBCur = pick;
    glBindFramebuffer(GL_FRAMEBUFFER, gPB[pick].fbo);
    return gPB[pick].fbo;
}

// Submit the GL work and show the buffer.
AD_EXPORT void ad_present_end(void) {
    if (gPBCur < 0 || !gPresentLayer) return;
    glFlush();
    @autoreleasepool {
        [CATransaction begin];
        [CATransaction setDisableActions:YES];
        gPresentLayer.contents = (__bridge id)gPB[gPBCur].surf;
        [CATransaction commit];
    }
    [CATransaction flush];
    gPBLast = gPBCur;
    gPBCur = -1;
}

AD_EXPORT uint64_t ad_present_busy_count(void) { return atomic_load(&gPresentBusy); }

AD_EXPORT void ad_present_close(void) {
    adPresentFreeBuffers();
    if (gPresentLayer) {
        [CATransaction begin];
        [CATransaction setDisableActions:YES];
        [gPresentLayer removeFromSuperlayer];
        [CATransaction commit];
        gPresentLayer = nil;
    }
}

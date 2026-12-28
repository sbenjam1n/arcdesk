"""Paint macOS displays solid colours for a while (a manual check's helper, Android execution plan 11.3).

Usage: python tests/mac/paint_displays.py SECONDS DISPLAY_ID=RRGGBB [DISPLAY_ID=RRGGBB ...]
Each display gets a borderless window above everything, filled with its colour in sRGB.
"""
import sys

import AppKit
from Foundation import NSDate, NSRunLoop


def main() -> None:
    secs = float(sys.argv[1])
    want = {int(k): tuple(int(v[i:i + 2], 16) for i in (0, 2, 4)) for k, v in (a.split("=") for a in " ".join(sys.argv[2:]).split())}
    app = AppKit.NSApplication.sharedApplication()
    app.setActivationPolicy_(AppKit.NSApplicationActivationPolicyAccessory)
    windows = []
    for screen in AppKit.NSScreen.screens():
        did = int(screen.deviceDescription()["NSScreenNumber"])
        if did not in want:
            continue
        r, g, b = want[did]
        w = AppKit.NSWindow.alloc().initWithContentRect_styleMask_backing_defer_(
            screen.frame(), AppKit.NSWindowStyleMaskBorderless, AppKit.NSBackingStoreBuffered, False)
        w.setBackgroundColor_(AppKit.NSColor.colorWithSRGBRed_green_blue_alpha_(r / 255, g / 255, b / 255, 1.0))
        w.setLevel_(AppKit.NSScreenSaverWindowLevel)
        w.setCollectionBehavior_(AppKit.NSWindowCollectionBehaviorCanJoinAllSpaces
                                 | AppKit.NSWindowCollectionBehaviorStationary)
        w.setIgnoresMouseEvents_(True)
        w.orderFrontRegardless()
        windows.append(w)
    print(f"painted {len(windows)} of {len(want)} displays", flush=True)
    NSRunLoop.currentRunLoop().runUntilDate_(NSDate.dateWithTimeIntervalSinceNow_(secs))


if __name__ == "__main__":
    main()

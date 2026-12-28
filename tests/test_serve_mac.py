"""macOS input for `arcdesk host`'s VNC servers (Android execution plan 11.3): the Quartz events made
from the client's pointer and keys, checked without posting them. Needs macOS (pyobjc's Quartz)."""
import pytest

Q = pytest.importorskip("Quartz")

from arcdesk import rfb_server, serve_mac  # noqa: E402


def make(scale=1):
    did = Q.CGMainDisplayID()
    b = Q.CGDisplayBounds(did)
    feed = rfb_server.FrameFeed(int(b.size.width * scale), int(b.size.height * scale))
    events = []
    return serve_mac.MacInput(did, feed, post=events.append), events, b


def kinds(events):
    return [Q.CGEventGetType(e) for e in events]


def test_pixels_map_to_the_displays_points():
    inp, events, b = make(scale=2)          # a Retina display: two pixels a point
    inp.pointer(0, 0, 0)
    inp.pointer(0, int(b.size.width * 2) - 1, int(b.size.height * 2) - 1)
    first, last = (Q.CGEventGetLocation(e) for e in events)
    assert (first.x, first.y) == (b.origin.x + 0.25, b.origin.y + 0.25)
    assert (last.x, last.y) == (b.origin.x + b.size.width - 0.25, b.origin.y + b.size.height - 0.25)


def test_a_click_a_drag_and_a_double_click():
    inp, events, _ = make()
    inp.pointer(0, 10, 10)
    inp.pointer(1, 10, 10)
    inp.pointer(1, 30, 10)
    inp.pointer(0, 30, 10)
    assert kinds(events) == [Q.kCGEventMouseMoved, Q.kCGEventLeftMouseDown, Q.kCGEventLeftMouseDragged,
                             Q.kCGEventLeftMouseUp]
    events.clear()
    for _ in range(2):
        inp.pointer(1, 30, 10)
        inp.pointer(0, 30, 10)
    assert [Q.CGEventGetIntegerValueField(e, Q.kCGMouseEventClickState) for e in events] == [1, 1, 2, 2]
    events.clear()
    inp.pointer(4, 30, 10)
    inp.pointer(0, 30, 10)
    assert kinds(events) == [Q.kCGEventRightMouseDown, Q.kCGEventRightMouseUp]


def test_the_wheel_scrolls_once_a_press():
    inp, events, _ = make()
    inp.pointer(8, 5, 5)                    # wheel up pressed...
    inp.pointer(0, 5, 5)                    # ... and released: a move, no second scroll
    inp.pointer(16, 5, 5)
    scrolls = [e for e in events if Q.CGEventGetType(e) == Q.kCGEventScrollWheel]
    assert [Q.CGEventGetIntegerValueField(e, Q.kCGScrollWheelEventDeltaAxis1) for e in scrolls] == [1, -1]


def keycode(e):
    return Q.CGEventGetIntegerValueField(e, Q.kCGKeyboardEventKeycode)


def test_keys_become_mac_key_codes_with_shift_where_the_symbol_needs_it():
    inp, events, _ = make()
    for sym in (ord("a"), ord("A"), ord("!"), 0xFF0D, 0xFF51):
        inp.key(True, sym)
    assert [keycode(e) for e in events] == [0x00, 0x00, 0x12, 0x24, 0x7B]
    shift = [bool(Q.CGEventGetFlags(e) & Q.kCGEventFlagMaskShift) for e in events]
    assert shift == [False, True, True, False, False]


def test_modifiers_are_held_until_released():
    inp, events, _ = make()
    inp.key(True, 0xFFE7)                   # Meta_L: Command
    inp.key(True, ord("c"))
    inp.key(False, ord("c"))
    inp.key(False, 0xFFE7)
    inp.key(True, ord("c"))
    flags = [bool(Q.CGEventGetFlags(e) & Q.kCGEventFlagMaskCommand) for e in events]
    assert [keycode(e) for e in events] == [0x37, 0x08, 0x08, 0x37, 0x08]
    assert flags == [True, True, True, False, False]


def test_other_characters_are_typed_as_text():
    inp, events, _ = make()
    inp.key(True, 0xE9)                     # é (Latin-1)
    inp.key(False, 0xE9)                    # nothing more on release
    inp.key(True, 0x010020AC)               # € (a Unicode keysym)
    assert len(events) == 4
    texts = [Q.CGEventKeyboardGetUnicodeString(e, 4, None, None)[1] for e in events[::2]]
    assert texts == ["é", "€"]
    assert serve_mac.keysym_text(0xFF0D) is None

"""macOS: pen as a pressure-sensitive mouse, mouse, scroll and keys (no touch or screen view)."""
import ctypes, ctypes.util

cg = ctypes.CDLL(ctypes.util.find_library("ApplicationServices"))
cf = ctypes.CDLL(ctypes.util.find_library("CoreFoundation"))
V = ctypes.c_void_p


class Pt(ctypes.Structure): _fields_ = [("x", ctypes.c_double), ("y", ctypes.c_double)]


def _sig(name, res, *args):
    f = getattr(cg, name)
    f.restype, f.argtypes = res, args
    return f


mouse_ev = _sig("CGEventCreateMouseEvent", V, V, ctypes.c_uint32, Pt, ctypes.c_uint32)
key_ev = _sig("CGEventCreateKeyboardEvent", V, V, ctypes.c_uint16, ctypes.c_bool)
wheel_ev = _sig("CGEventCreateScrollWheelEvent2", V, V, ctypes.c_uint32, ctypes.c_uint32, ctypes.c_int32, ctypes.c_int32, ctypes.c_int32)
blank = _sig("CGEventCreate", V, V)
location = _sig("CGEventGetLocation", Pt, V)
post = _sig("CGEventPost", None, ctypes.c_uint32, V)
set_f = _sig("CGEventSetDoubleValueField", None, V, ctypes.c_uint32, ctypes.c_double)
set_i = _sig("CGEventSetIntegerValueField", None, V, ctypes.c_uint32, ctypes.c_int64)
set_flags = _sig("CGEventSetFlags", None, V, ctypes.c_uint64)
set_text = _sig("CGEventKeyboardSetUnicodeString", None, V, ctypes.c_ulong, ctypes.c_char_p)
main_disp = _sig("CGMainDisplayID", ctypes.c_uint32)
wide, high = _sig("CGDisplayPixelsWide", ctypes.c_size_t, ctypes.c_uint32), _sig("CGDisplayPixelsHigh", ctypes.c_size_t, ctypes.c_uint32)
cf.CFRelease.argtypes = [V]
CMD = 0x100000
KEYS = {"undo": (6, CMD), "redo": (6, CMD | 0x20000), "esc": (53, 0), "enter": (36, 0), "backspace": (51, 0), "tab": (48, 0),
        "left": (123, 0), "right": (124, 0), "down": (125, 0), "up": (126, 0), "pageup": (116, 0), "pagedown": (121, 0),
        "copy": (8, CMD), "paste": (9, CMD)}


class Backend:
    has_pen, has_touch, has_screen = True, False, False

    def __init__(self): self.buttons, self.rest = set(), [0.0, 0.0]
    def size(self): return wide(main_disp()), high(main_disp())

    def _post(self, e):
        post(0, e)
        cf.CFRelease(e)

    def _where(self):
        e = blank(None)
        p = location(e)
        cf.CFRelease(e)
        return p

    def _mouse(self, kind, p, btn=0, pressure=None):
        e = mouse_ev(None, kind, p, btn)
        if pressure is not None:
            set_i(e, 7, 1)
            set_f(e, 2, pressure)
            set_f(e, 19, pressure)
        self._post(e)

    def pen(self, x, y, pressure, tx, ty, contact, inrange, barrel, eraser):
        sw, sh = self.size()
        p, n = Pt(x * sw, y * sh), 1 if barrel else 0
        if contact and not self.buttons:
            self.buttons.add(n)
            self._mouse((1, 3)[n], p, n, pressure)
        elif contact:
            n = min(self.buttons)
            self._mouse((6, 7)[n] if n < 2 else 27, p, n, pressure)
        elif self.buttons: self.release_buttons(p)
        elif inrange: self._mouse(5, p)
        return True

    def touch(self, *a): return False
    def keepalive(self): pass

    def move(self, dx, dy):
        p, (sw, sh) = self._where(), self.size()
        p = Pt(min(max(p.x + dx, 0), sw - 1), min(max(p.y + dy, 0), sh - 1))
        n = min(self.buttons) if self.buttons else None
        self._mouse(5 if n is None else (6, 7, 27)[n], p, n or 0)

    def button(self, n, down):
        if down == (n in self.buttons): return
        (self.buttons.add if down else self.buttons.discard)(n)
        self._mouse(((2, 1), (4, 3), (26, 25))[n][down], self._where(), n)

    def wheel(self, dx, dy):
        self.rest = [self.rest[0] + dx / 3, self.rest[1] + dy / 3]
        a, b = int(self.rest[0]), int(self.rest[1])
        self.rest = [self.rest[0] - a, self.rest[1] - b]
        if a or b: self._post(wheel_ev(None, 0, 2, b, -a, 0))

    def key(self, name):
        code, flags = KEYS[name]
        for down in (True, False):
            e = key_ev(None, code, down)
            set_flags(e, flags)
            self._post(e)

    def text(self, s):
        for ch in s:
            raw = ch.encode("utf-16-le")
            for down in (True, False):
                e = key_ev(None, 0, down)
                set_text(e, len(raw) // 2, raw)
                self._post(e)

    def release_buttons(self, p=None):
        for n in list(self.buttons):
            self.buttons.discard(n)
            self._mouse((2, 4, 26)[n], p or self._where(), n)

    def release(self): self.release_buttons()

"""Windows: real pen (pressure, tilt, eraser), real multi-touch, mouse and keys."""
import ctypes, time
from ctypes import wintypes as w

u = ctypes.WinDLL("user32", use_last_error=True)
try: u.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
except Exception: pass
ULP = ctypes.c_size_t


class PtrInfo(ctypes.Structure):
    _fields_ = [("type", w.DWORD), ("id", w.UINT), ("frame", w.UINT), ("flags", w.UINT), ("dev", w.HANDLE),
                ("hwnd", w.HWND), ("pt", w.POINT), ("him", w.POINT), ("raw", w.POINT), ("himraw", w.POINT),
                ("time", w.DWORD), ("hist", w.UINT), ("data", ctypes.c_int), ("keys", w.DWORD),
                ("perf", ctypes.c_uint64), ("change", ctypes.c_int)]
class PenInfo(ctypes.Structure):
    _fields_ = [("p", PtrInfo), ("flags", w.UINT), ("mask", w.UINT), ("pressure", w.UINT),
                ("rotation", w.UINT), ("tx", ctypes.c_int), ("ty", ctypes.c_int)]
class TouchInfo(ctypes.Structure):
    _fields_ = [("p", PtrInfo), ("flags", w.UINT), ("mask", w.UINT), ("rc", w.RECT), ("rcraw", w.RECT),
                ("orient", w.UINT), ("pressure", w.UINT)]
class _U(ctypes.Union): _fields_ = [("pen", PenInfo), ("touch", TouchInfo)]
class TypeInfo(ctypes.Structure): _fields_ = [("type", w.DWORD), ("u", _U)]
class MouseIn(ctypes.Structure):
    _fields_ = [("dx", w.LONG), ("dy", w.LONG), ("data", ctypes.c_int), ("flags", w.DWORD), ("time", w.DWORD), ("extra", ULP)]
class KeyIn(ctypes.Structure):
    _fields_ = [("vk", w.WORD), ("scan", w.WORD), ("flags", w.DWORD), ("time", w.DWORD), ("extra", ULP)]
class _I(ctypes.Union): _fields_ = [("mi", MouseIn), ("ki", KeyIn)]
class Input(ctypes.Structure): _fields_ = [("type", w.DWORD), ("u", _I)]

u.CreateSyntheticPointerDevice.restype = ctypes.c_void_p
u.CreateSyntheticPointerDevice.argtypes = [w.DWORD, w.ULONG, w.DWORD]
u.InjectSyntheticPointerInput.argtypes = [ctypes.c_void_p, ctypes.POINTER(TypeInfo), w.UINT]
u.SendInput.argtypes = [w.UINT, ctypes.POINTER(Input), ctypes.c_int]

INRANGE, CONTACT, FIRST, SECOND, PRIMARY = 2, 4, 0x10, 0x20, 0x2000
DOWN, UPDATE, UP, CANCEL = 0x10000, 0x20000, 0x40000, 0x8000
KEYS = {"undo": (0x11, 0x5A), "redo": (0x11, 0x59), "esc": (0x1B,), "enter": (0x0D,), "backspace": (8,), "tab": (9,),
        "left": (0x25,), "up": (0x26,), "right": (0x27,), "down": (0x28,), "pageup": (0x21,), "pagedown": (0x22,),
        "copy": (0x11, 0x43), "paste": (0x11, 0x56)}
EXTENDED = {0x21, 0x22, 0x25, 0x26, 0x27, 0x28}
MOUSE = [(2, 4), (8, 0x10), (0x20, 0x40)]


class Backend:
    has_pen = has_touch = has_screen = True

    def __init__(self):
        self.pen_dev = u.CreateSyntheticPointerDevice(3, 1, 1)
        self.touch_dev = u.CreateSyntheticPointerDevice(2, 10, 1)
        self.has_pen, self.has_touch = bool(self.pen_dev), bool(self.touch_dev)
        self.pen_last = None      # last pen sample while in range
        self.touches = {}         # phone finger id -> [slot, x, y]
        self.buttons = set()
        self.pos, self.pos_time, self.wheel_rest = None, 0, [0.0, 0.0]
        self.sent = 0

    def size(self): return u.GetSystemMetrics(0), u.GetSystemMetrics(1)

    def _px(self, x, y):
        sw, sh = self.size()
        return min(int(x * sw), sw - 1), min(int(y * sh), sh - 1)

    # --- pen ---------------------------------------------------------------
    def _pen(self, x, y, pressure, tx, ty, barrel, eraser, flags):
        t = TypeInfo(type=3)
        p = t.u.pen
        p.p.type, p.p.flags = 3, flags | PRIMARY
        p.p.pt.x, p.p.pt.y = self._px(x, y)
        p.flags = barrel | (6 if eraser and flags & CONTACT else 2 if eraser else 0)
        p.mask, p.pressure, p.tx, p.ty = 13, int(pressure * 1024), int(tx), int(ty)
        self.sent = time.monotonic()
        return bool(u.InjectSyntheticPointerInput(self.pen_dev, ctypes.byref(t), 1))

    def pen(self, x, y, pressure, tx, ty, contact, inrange, barrel, eraser):
        if not self.has_pen: return self._pen_as_mouse(x, y, contact, barrel)
        if (inrange or contact) and eraser != (self.pen_last[7] if self.pen_last else 0):
            # Windows reads "eraser" only as the pen approaches: leave, then come back turned over
            if self.pen_last: self.pen(*self.pen_last[:2], 0, 0, 0, False, False, 0, self.pen_last[7])
            self._pen(x, y, 0, tx, ty, 0, eraser, UPDATE | INRANGE)
            self.pen_last = (x, y, 0, tx, ty, False, 0, eraser)
        was = self.pen_last
        btn = SECOND if barrel else 0
        if contact:
            f = INRANGE | CONTACT | FIRST | btn | (UPDATE if was and was[5] else DOWN)
            pressure = max(pressure, 1 / 1024)
        elif was and was[5]:
            f, pressure = UP | INRANGE | btn, 0
            self._pen(x, y, 0, tx, ty, barrel, eraser, f)
            f = UPDATE | (INRANGE if inrange else 0)
        elif inrange or was: f, pressure = UPDATE | (INRANGE if inrange else 0), 0
        else: return True
        ok = self._pen(x, y, pressure, tx, ty, barrel, eraser, f)
        self.pen_last = (x, y, pressure, tx, ty, contact, barrel, eraser) if inrange or contact else None
        return ok

    def _pen_as_mouse(self, x, y, contact, barrel):
        self._mouse_abs(*self._px(x, y))
        self.button(1 if barrel else 0, contact) if contact else self.release_buttons()
        return True

    # --- touch -------------------------------------------------------------
    def _touch_frame(self, changed, kind):
        arr = (TypeInfo * len(self.touches))()
        for t, (fid, (slot, x, y)) in zip(arr, self.touches.items()):
            t.type = 2
            i = t.u.touch
            i.p.type, i.p.id = 2, slot
            i.p.flags = {DOWN: DOWN | INRANGE | CONTACT, UP: UP, CANCEL: UP | CANCEL}[kind] \
                if fid in changed and kind != UPDATE else UPDATE | INRANGE | CONTACT
            i.p.pt.x, i.p.pt.y = px, py = self._px(x, y)
            i.mask, i.orient, i.pressure = 7, 90, 512
            i.rc = w.RECT(px - 4, py - 4, px + 4, py + 4)
        self.sent = time.monotonic()
        return bool(u.InjectSyntheticPointerInput(self.touch_dev, arr, len(arr))) if len(arr) else True

    def touch(self, fid, x, y, state):
        """state: 1 down, 2 move, 0 up, 3 cancel"""
        if not self.has_touch: return False
        if state == 1:
            free = set(range(10)) - {t[0] for t in self.touches.values()}
            if fid in self.touches or not free: return False
            self.touches[fid] = [min(free), x, y]
            return self._touch_frame({fid}, DOWN)
        if fid not in self.touches: return False
        t = self.touches[fid]
        if state == 2:
            t[1:] = x, y
            return self._touch_frame({fid}, UPDATE)
        ok = self._touch_frame({fid}, UP if state == 0 else CANCEL)
        del self.touches[fid]
        return ok

    def keepalive(self):
        """Windows drops a contact that is held still unless it is refreshed."""
        if time.monotonic() - self.sent < 0.08: return
        if self.pen_last:
            x, y, p, tx, ty, c, b, e = self.pen_last
            self._pen(x, y, p, tx, ty, b, e, UPDATE | INRANGE | (CONTACT | FIRST if c else 0) | (SECOND if b else 0))
        if self.touches: self._touch_frame(set(), UPDATE)

    # --- mouse -------------------------------------------------------------
    def _mouse(self, flags, dx=0, dy=0, data=0):
        i = Input(type=0)
        i.u.mi = MouseIn(dx, dy, data, flags, 0, 0)
        return u.SendInput(1, ctypes.byref(i), ctypes.sizeof(Input))

    def _mouse_abs(self, x, y):
        vx, vy, vw, vh = (u.GetSystemMetrics(i) for i in (76, 77, 78, 79))
        return self._mouse(0xC001, int(((x - vx) * 65536 + 32768) / vw), int(((y - vy) * 65536 + 32768) / vh))

    def move(self, dx, dy):
        now = time.monotonic()
        if self.pos is None or now - self.pos_time > 0.2:
            p = w.POINT()
            u.GetCursorPos(ctypes.byref(p))
            self.pos = [p.x + 0.5, p.y + 0.5]
        vx, vy, vw, vh = (u.GetSystemMetrics(i) for i in (76, 77, 78, 79))
        self.pos = [min(max(self.pos[0] + dx, vx), vx + vw - 1), min(max(self.pos[1] + dy, vy), vy + vh - 1)]
        self.pos_time = now
        self._mouse_abs(int(self.pos[0]), int(self.pos[1]))

    def button(self, n, down):
        if down == (n in self.buttons): return
        (self.buttons.add if down else self.buttons.discard)(n)
        self._mouse(MOUSE[n][0 if down else 1])

    def wheel(self, dx, dy):
        for i, (d, flag) in enumerate(((dx, 0x1000), (dy, 0x800))):
            self.wheel_rest[i] += d
            n = int(self.wheel_rest[i])
            if n:
                self.wheel_rest[i] -= n
                self._mouse(flag, data=n)

    # --- keys --------------------------------------------------------------
    def _keys(self, items):
        arr = (Input * len(items))()
        for a, (vk, scan, flags) in zip(arr, items):
            a.type = 1
            a.u.ki = KeyIn(vk, scan, flags, 0, 0)
        u.SendInput(len(arr), arr, ctypes.sizeof(Input))

    def key(self, name):
        seq = [(k, 0, 1 if k in EXTENDED else 0) for k in KEYS[name]]
        self._keys(seq + [(k, s, f | 2) for k, s, f in reversed(seq)])

    def text(self, s):
        raw = s.encode("utf-16-le")
        for i in range(0, len(raw), 2):
            c = raw[i] | raw[i + 1] << 8
            self._keys([(0, c, 4), (0, c, 6)])

    def release_buttons(self):
        for b in list(self.buttons): self.button(b, False)

    def release(self):
        """Let go of everything; called on every disconnect."""
        if self.pen_last: self.pen(*self.pen_last[:2], 0, 0, 0, False, False, 0, 0)
        for f in list(self.touches): self.touch(f, 0, 0, 3)
        self.release_buttons()

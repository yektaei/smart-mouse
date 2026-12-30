"""Linux (X11 and Wayland): virtual pen tablet, mouse and shortcut keys through /dev/uinput."""
import fcntl, os, struct

SYN, KEY, REL, ABS = 0, 1, 2, 3
TOUCH, PEN, RUBBER, STYLUS = 0x14A, 0x140, 0x141, 0x14B
CTRL, SHIFT = 29, 42
KEYS = {"undo": (CTRL, 44), "redo": (CTRL, SHIFT, 44), "esc": (1,), "enter": (28,), "backspace": (14,), "tab": (15,),
        "left": (105,), "right": (106,), "up": (103,), "down": (108,), "pageup": (104,), "pagedown": (109,),
        "copy": (CTRL, 46), "paste": (CTRL, 47)}
CHARS = {c: (k, 0) for c, k in zip("1234567890qwertyuiopasdfghjklzxcvbnm-=[];',./\\ \n\t",
    [*range(2, 12), *range(16, 26), *range(30, 39), *range(44, 51), 12, 13, 26, 27, 39, 40, 51, 52, 53, 43, 57, 28, 15])}
CHARS |= {c.upper(): (k, 1) for c, (k, _) in list(CHARS.items()) if c.isalpha()}
CHARS |= {a: (CHARS[b][0], 1) for a, b in zip('!@#$%^&*()_+{}:"<>?|', "1234567890-=[];',./\\")}


class Dev:
    def __init__(self, name, keys, rel=(), absolute=None, pid=1):
        self.fd = os.open("/dev/uinput", os.O_WRONLY | os.O_NONBLOCK)
        io = lambda n, v: fcntl.ioctl(self.fd, 0x40045500 | n, v)
        io(100, KEY)
        for k in keys: io(101, k)
        if rel:
            io(100, REL)
            for r in rel: io(102, r)
        if absolute:
            io(100, ABS)
            io(110, 1)      # INPUT_PROP_DIRECT
            for code, (lo, hi, res) in absolute.items():
                io(103, code)
                fcntl.ioctl(self.fd, 0x401C5504, struct.pack("Hxx6i", code, 0, lo, hi, 0, 0, res))
        fcntl.ioctl(self.fd, 0x405C5503, struct.pack("4H80sI", 6, 0x1209, pid, 1, name.encode(), 0))
        fcntl.ioctl(self.fd, 0x5501)

    def emit(self, *ev):
        os.write(self.fd, b"".join(struct.pack("llHHi", 0, 0, *e) for e in (*ev, (SYN, 0, 0))))


class Backend:
    has_pen, has_touch, has_screen = True, False, False

    def __init__(self):
        keys = {k for v in KEYS.values() for k in v} | {k for k, _ in CHARS.values()}
        self.mouse = Dev("Smart-Mouse mouse", [0x110, 0x111, 0x112], (0, 1, 6, 8, 11, 12), pid=1)
        self.kbd = Dev("Smart-Mouse keys", keys, pid=2)
        self.tab = Dev("Smart-Mouse pen", [PEN, RUBBER, TOUCH, STYLUS], pid=3, absolute={
            0: (0, 65535, 200), 1: (0, 65535, 200), 24: (0, 1024, 0), 26: (-90, 90, 57), 27: (-90, 90, 57)})
        self.buttons, self.rest, self.tool = set(), [0.0] * 4, None

    def size(self): return 16, 9       # the desktop maps the tablet to the screen by itself

    def pen(self, x, y, pressure, tx, ty, contact, inrange, barrel, eraser):
        tool = (RUBBER if eraser else PEN) if inrange or contact else None
        ev = [(KEY, self.tool, 0)] if self.tool and self.tool != tool else []
        if tool: ev += [(KEY, tool, 1), (ABS, 0, int(x * 65535)), (ABS, 1, int(y * 65535)), (ABS, 26, int(tx)), (ABS, 27, int(ty))]
        ev += [(ABS, 24, int(pressure * 1024) if contact else 0), (KEY, TOUCH, int(contact)), (KEY, STYLUS, int(barrel))]
        self.tool = tool
        self.tab.emit(*ev)
        return True

    def touch(self, *a): return False
    def keepalive(self): pass

    def _carry(self, i, v):
        self.rest[i] += v
        n = int(self.rest[i])
        self.rest[i] -= n
        return n

    def move(self, dx, dy): self.mouse.emit((REL, 0, self._carry(0, dx)), (REL, 1, self._carry(1, dy)))

    def button(self, n, down):
        (self.buttons.add if down else self.buttons.discard)(n)
        self.mouse.emit((KEY, 0x110 + n, int(down)))

    def wheel(self, dx, dy): self.mouse.emit((REL, 12, self._carry(2, dx)), (REL, 11, self._carry(3, dy)))

    def _press(self, keys):
        for k in keys: self.kbd.emit((KEY, k, 1))
        for k in reversed(keys): self.kbd.emit((KEY, k, 0))

    def key(self, name): self._press(KEYS[name])

    def text(self, s):
        for c in s:
            if c in CHARS: self._press(((SHIFT,) if CHARS[c][1] else ()) + (CHARS[c][0],))

    def release(self):
        if self.tool: self.pen(0, 0, 0, 0, 0, False, False, 0, 0)
        for b in list(self.buttons): self.button(b, False)

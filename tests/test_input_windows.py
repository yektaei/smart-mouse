"""Injects real pen, touch and mouse input into its own small window and checks what Windows delivers."""
import ctypes, os, sys, time
from ctypes import wintypes as w
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import input_win as iw
u, k = ctypes.windll.user32, ctypes.windll.kernel32
got = []
PROC = ctypes.WINFUNCTYPE(ctypes.c_ssize_t, w.HWND, w.UINT, w.WPARAM, w.LPARAM)
u.DefWindowProcW.argtypes, u.DefWindowProcW.restype = [w.HWND, w.UINT, w.WPARAM, w.LPARAM], ctypes.c_ssize_t
NAMES = {0x245: "move", 0x246: "down", 0x247: "up", 0x24A: "leave"}


def proc(h, m, wp, lp):
    if m in NAMES:
        i, t = wp & 0xFFFF, w.DWORD()
        u.GetPointerType(i, ctypes.byref(t))
        if t.value == 3:
            p = iw.PenInfo(); u.GetPointerPenInfo(i, ctypes.byref(p))
            got.append(("pen", NAMES[m], p.p.pt.x, p.p.pt.y, p.pressure, p.tx, p.ty, p.flags))
        elif t.value == 2:
            p = iw.TouchInfo(); u.GetPointerTouchInfo(i, ctypes.byref(p))
            got.append(("touch", NAMES[m], p.p.pt.x, p.p.pt.y, i))
        return 0
    if m in (0x201, 0x202, 0x204, 0x205, 0x20A, 0x102): got.append(({0x201: "Ldown", 0x202: "Lup", 0x204: "Rdown", 0x205: "Rup", 0x20A: "wheel", 0x102: "char"}[m], wp))
    return u.DefWindowProcW(h, m, wp, lp)


class WC(ctypes.Structure):
    _fields_ = [("style", w.UINT), ("proc", PROC), ("a", ctypes.c_int), ("b", ctypes.c_int), ("inst", w.HINSTANCE), ("icon", w.HANDLE),
                ("cur", w.HANDLE), ("bg", w.HANDLE), ("menu", w.LPCWSTR), ("name", w.LPCWSTR)]
cb = PROC(proc)
wc = WC(proc=cb, bg=6, name="SmartMouseTest"); u.RegisterClassW(ctypes.byref(wc))
u.CreateWindowExW.restype = w.HWND
h = u.CreateWindowExW(8, "SmartMouseTest", "Smart-Mouse test (closes by itself)", 0x10CF0000, 600, 300, 700, 500, None, None, None, None)
def pump(t=0.12):
    end, m = time.time() + t, w.MSG()
    while time.time() < end:
        while u.PeekMessageW(ctypes.byref(m), None, 0, 0, 1): u.TranslateMessage(ctypes.byref(m)); u.DispatchMessageW(ctypes.byref(m))
        time.sleep(0.002)
old = w.POINT(); u.GetCursorPos(ctypes.byref(old))
b = iw.Backend(); X, Y = lambda x: x / 1920 * 1920 / u.GetSystemMetrics(0), lambda y: y / u.GetSystemMetrics(1)
fails = 0
def ok(c, t):
    global fails
    fails += not c; print("PASS" if c else "FAIL", t); 
    if not c: print("   received:", got[-12:])
pump(0.4)
try:
    assert b.pen(X(900.5), Y(560.5), 0, 0, 0, False, True, 0, 0), ctypes.get_last_error(); pump()
    b.pen(X(900.5), Y(560.5), .25, 20, -10, True, True, 0, 0); pump()
    for i in range(1, 11): b.pen(X(900.5 + 10 * i), Y(560.5), i / 10, 20, -10, True, True, 0, 0); pump(0.01)
    b.pen(X(1000.5), Y(560.5), 0, 0, 0, False, True, 0, 0); pump()
    pen = [g for g in got if g[0] == "pen"]
    ok([g[1] for g in pen if g[1] in ("down", "up")] == ["down", "up"], "pen: one clean down and up")
    ok(any(g[1:7] == ("down", 900, 560, 256, 20, -10) for g in pen), "pen: position, pressure and tilt exact")
    ok(any(g[2] == 1000 and g[4] == 1024 for g in pen), "pen: full pressure 1024")
    got.clear(); b.pen(X(950.5), Y(600.5), .5, 0, 0, True, True, 0, 0); pump()
    for _ in range(20): b.keepalive(); pump(0.05)
    held = not any(g[1] == "up" for g in got if g[0] == "pen"); b.pen(X(950.5), Y(600.5), 0, 0, 0, False, True, 0, 0); pump()
    ok(held and any(g[1] == "up" for g in got if g[0] == "pen"), "pen: stays down while held still for 1 s")
    got.clear(); b.pen(X(950.5), Y(600.5), .5, 0, 0, True, True, 0, 1); pump(); b.pen(X(950.5), Y(600.5), 0, 0, 0, False, True, 0, 1); pump()
    ok(any(g[0] == "pen" and g[7] & 4 for g in got), "pen: eraser recognised")
    got.clear(); b.pen(X(950.5), Y(600.5), .5, 0, 0, True, True, 1, 0); pump(); b.pen(X(950.5), Y(600.5), 0, 0, 0, False, True, 0, 0); pump()
    ok(any(g[0] == "pen" and g[7] & 1 for g in got), "pen: right-click button recognised")
    b.release(); pump(1.2); got.clear()      # Windows ignores fingers just after pen use
    b.touch(71, X(800.5), Y(600.5), 1); b.touch(72, X(1000.5), Y(600.5), 1); pump()
    for i in range(10): b.touch(71, X(800.5 - i), Y(600.5), 2); b.touch(72, X(1000.5 + i), Y(600.5), 2); pump(0.01)
    b.touch(71, X(791.5), Y(600.5), 0); b.touch(72, X(1009.5), Y(600.5), 0); pump()
    t = [g for g in got if g[0] == "touch"]
    ok(len({g[4] for g in t}) == 2 and sum(g[1] == "down" for g in t) == 2 and sum(g[1] == "up" for g in t) == 2, "touch: two fingers at once")
    got.clear(); u.SetCursorPos(900, 600); time.sleep(.25)
    for _ in range(100): b.move(0.5, -0.25)
    p = w.POINT(); pump(.05); u.GetCursorPos(ctypes.byref(p))
    ok((p.x, p.y) == (950, 575), f"mouse: 100 half-pixel steps add up exactly ({p.x}, {p.y})")
    b.button(0, True); b.button(0, False); b.button(1, True); b.release(); b.wheel(0, 120); pump()
    n = [g[0] for g in got]
    ok(all(x in n for x in ("Ldown", "Lup", "Rdown", "Rup", "wheel")), "mouse: left, right and wheel; release() lets go")
    if u.GetForegroundWindow() == h:
        got.clear(); b.text("é9"); pump(); ok([g[1] for g in got if g[0] == "char"] == [0xE9, 0x39], "typing: any character")
    else: print("SKIP typing (window not in front)")
finally:
    b.release(); u.DestroyWindow(h); u.SetCursorPos(old.x, old.y)
print("All passed." if not fails else f"{fails} FAILED"); sys.exit(fails)

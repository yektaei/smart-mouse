"""Checks the screen stream over a local socket pair, with a slow link like Bluetooth. Run: py -3 tests/test_screen_view.py"""
import json, os, socket, struct, sys, threading, time
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import screen_view as v
try: v.u.SetProcessDpiAwarenessContext(v.ctypes.c_void_p(-4))
except Exception: pass
a, b = socket.socketpair()
allow = [True]
s = v.Stream(a, lambda: allow[0])
threading.Thread(target=s.run, daemon=True).start()
b.settimeout(3)
def rd(n):
    d = b""
    while len(d) < n:
        x = b.recv(n - len(d))
        if not x: raise EOFError
        d += x
    return d
def msg():
    k, n = struct.unpack(">BI", rd(5)); return k, rd(n)
def until(kind, t=3):
    end = time.time() + t
    while time.time() < end:
        k, d = msg()
        if k == kind: return d
    raise SystemExit(f"FAIL no message {kind}")
def ok(c, t): print("PASS" if c else "FAIL", t); c or sys.exit(1)
i = json.loads(until(2)); print("   ", i)
ok(i["w"] >= 800 and len(i["win"]) == 4 and all(0 <= x <= 1 for x in i["win"]), "screen size and window place arrive")
b.settimeout(0.6)
try: k = msg()[0]
except socket.timeout: k = 0
ok(k != 1, "no picture before the phone asks for it")
b.settimeout(3); b.sendall(b"V 1 480\n")
d = until(1); w_, h, y, bh = struct.unpack(">4H", d[:8])
ok(w_ == 480 and y == 0 and bh == h and d[8:10] == b"\xff\xd8", f"first picture is complete: {w_}x{h}, {len(d) / 1024:.0f} KB")
print(f"    at 100 KB/s over Bluetooth: about {len(d) / 1e5:.2f} s for a full picture")
b.settimeout(0.5); n = 0
try:
    while True: n += msg()[0] == 1
except socket.timeout: pass
ok(n == 0, "next picture waits for the phone, so it never blocks the pen")
b.settimeout(3); allow[0] = False
ok(json.loads(until(2))["on"] is False, "the phone is told when sharing is switched off on the laptop")
b.sendall(b"A\n"); b.settimeout(0.6); n = 0
try:
    while True: n += msg()[0] in (1, 3)
except socket.timeout: pass
ok(n == 0, "nothing of the screen is sent while sharing is off")
b.sendall(b"DELETE everything\n"); time.sleep(0.4)
ok(s.closed, "an unknown command closes the link")
print("All passed.")

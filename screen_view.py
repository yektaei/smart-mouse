"""Smart-Mouse Screen: shows this laptop's screen on the phone over Bluetooth. No network is used.

It only sends (picture, pointer position, place of the active window). The phone cannot control anything through it.
To the phone:   type (1 byte), length (4 bytes), data.   1 = picture band, 2 = window place (JSON), 3 = pointer (x, y as 0..65535)
From the phone: short text lines.   V <on> <width> = picture wanted,   A = picture shown, send the next one
"""
import ctypes, json, os, queue, struct, sys, threading, time
from ctypes import wintypes as w
import screen_win

u = ctypes.WinDLL("user32")
dwm = ctypes.WinDLL("dwmapi")
u.GetForegroundWindow.restype = w.HWND
for f in (u.GetWindowRect, u.IsIconic, u.GetClassNameW, u.GetWindowThreadProcessId): f.argtypes = None
dwm.DwmGetWindowAttribute.argtypes = [w.HWND, w.DWORD, ctypes.c_void_p, w.DWORD]


class Plain(screen_win.Grabber):
    def _cursor(self, dc, s): pass          # the phone draws the pointer itself


def screen(): return u.GetSystemMetrics(0), u.GetSystemMetrics(1)


def window():
    """The active window as [x, y, width, height], each 0..1 of the screen. The desktop counts as the whole screen."""
    sw, sh = screen()
    h, name, pid, r = u.GetForegroundWindow(), ctypes.create_unicode_buffer(64), w.DWORD(), w.RECT()
    if not h: return None
    h = w.HWND(h)
    u.GetClassNameW(h, name, 64)
    u.GetWindowThreadProcessId(h, ctypes.byref(pid))
    if pid.value == os.getpid() or name.value in ("Shell_TrayWnd", "XamlExplorerHostIslandWindow"): return None      # keep the last one
    if name.value in ("Progman", "WorkerW"): return [0, 0, 1, 1]
    if u.IsIconic(h) or dwm.DwmGetWindowAttribute(h, 9, ctypes.byref(r), ctypes.sizeof(r)): return None
    x0, y0, x1, y1 = max(0, r.left), max(0, r.top), min(sw, r.right), min(sh, r.bottom)
    if x1 - x0 < 120 or y1 - y0 < 90: return None
    return [round(v, 5) for v in (x0 / sw, y0 / sh, (x1 - x0) / sw, (y1 - y0) / sh)]


class Stream:
    """One connection to the phone. sock is any stream socket, so this can be tested without Bluetooth."""

    def __init__(self, sock, allowed=lambda: True):
        self.sock, self.allowed = sock, allowed
        self.on, self.width, self.ready, self.full, self.closed = False, 480, True, True, False
        self.wake = threading.Event()

    def reader(self):
        buf = b""
        try:
            while not self.closed:
                d = self.sock.recv(256)
                if not d: break
                buf += d
                while b"\n" in buf:
                    line, buf = buf.split(b"\n", 1)
                    p = line.split()
                    if p == [b"A"]: self.ready = True
                    elif len(p) == 3 and p[0] == b"V":
                        self.on, self.width, self.full, self.ready = p[1] == b"1", min(max(int(p[2]), 200), 1280), True, True
                    else: raise ValueError("line")
                    self.wake.set()
                if len(buf) > 64: raise ValueError("line")
        except (OSError, ValueError): pass
        self.closed = True
        self.wake.set()

    def put(self, kind, data): self.sock.sendall(struct.pack(">BI", kind, len(data)) + data)

    def run(self):
        threading.Thread(target=self.reader, daemon=True).start()
        grab, last, spot, tick = Plain(), None, None, 0
        try:
            while not self.closed:
                now = time.monotonic()
                if now - tick > 0.25:
                    tick = now
                    r, (sw, sh) = window(), screen()
                    info = {"w": sw, "h": sh, "on": bool(self.allowed()), "win": r or (last or {}).get("win") or [0, 0, 1, 1]}
                    if info != last:
                        self.put(2, json.dumps(info).encode())
                        last = info
                if self.on and self.allowed():
                    p, (sw, sh) = w.POINT(), screen()
                    u.GetCursorPos(ctypes.byref(p))
                    at = min(max(p.x, 0), sw - 1) * 65535 // sw, min(max(p.y, 0), sh - 1) * 65535 // sh
                    if at != spot:
                        self.put(3, struct.pack(">HH", *at))
                        spot = at
                    if self.ready:
                        full, self.full = self.full, False
                        try: d = grab.grab(self.width, 45, full)
                        except OSError: d = None
                        if d:
                            self.ready = False
                            self.put(1, d)
                        elif full: self.full = True
                self.wake.wait(0.04 if self.on else 0.25)
                self.wake.clear()
        except OSError: pass
        finally:
            self.closed = True
            grab.close()
            self.sock.close()


class App:
    def __init__(self):
        import tkinter as tk
        import bluetooth_win
        self.bt, self.q, self.stream, self.alive = bluetooth_win, queue.Queue(), None, True
        r = self.root = tk.Tk()
        r.title("Smart-Mouse Screen")
        r.configure(bg="#f6f7f9", padx=22, pady=16)
        r.resizable(False, False)
        r.protocol("WM_DELETE_WINDOW", self.quit)
        self.status = tk.Label(r, bg="#f6f7f9", fg="#17202b", font=("Segoe UI", 13, "bold"), text="Waiting for the phone…")
        self.status.pack(anchor="w")
        tk.Label(r, bg="#f6f7f9", fg="#5b6675", font=("Segoe UI", 10), justify="left", wraplength=360,
                 text="Open Smart-Mouse on the phone and connect it to this laptop. The picture goes only over Bluetooth, to a paired phone.").pack(anchor="w", pady=(6, 10))
        self.share, self.sharing = tk.BooleanVar(value=True), True
        tk.Checkbutton(r, text="Show my screen on the phone", variable=self.share, bg="#f6f7f9", activebackground="#f6f7f9",
                       font=("Segoe UI", 10), command=self.flip).pack(anchor="w")
        threading.Thread(target=self.work, daemon=True).start()
        self.pump()

    def flip(self): self.sharing = self.share.get()

    def work(self):
        while self.alive:
            for name, addr in self.bt.phones():
                try: s = self.bt.connect(addr)
                except OSError: continue
                self.q.put("Connected: " + name)
                self.stream = Stream(s, lambda: self.sharing)
                self.stream.run()
                self.q.put("Waiting for the phone…")
            time.sleep(2)

    def pump(self):
        while not self.q.empty(): self.status.configure(text=self.q.get())
        self.root.after(150, self.pump)

    def quit(self):
        self.alive = False
        s = self.stream
        if s:
            s.closed = True
            try: s.sock.close()
            except OSError: pass
        self.root.destroy()


if __name__ == "__main__":
    k = ctypes.WinDLL("kernel32", use_last_error=True)
    lock = k.CreateMutexW(None, False, "Local\\SmartMouseScreen")
    if ctypes.get_last_error() == 183: sys.exit()       # already open
    try: u.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    except Exception: pass
    App().root.mainloop()

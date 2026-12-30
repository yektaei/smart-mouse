"""Smart-Mouse - use a phone and its pen as a drawing tablet, touchpad and touch screen for this laptop."""
import asyncio, os, queue, sys, threading, traceback
import tkinter as tk
from tkinter import messagebox, ttk

PORT = 8765
BG, INK, SOFT, ACC, OK, BAD = "#f6f7f9", "#17202b", "#5b6675", "#1d5fbf", "#1b7a43", "#b3261e"


def folder():
    base = os.environ.get("PHONEPEN_DATA")
    if not base:
        home = os.path.expanduser("~")
        base = {"win32": os.path.join(os.environ.get("LOCALAPPDATA", home), "PhonePen"),
                "darwin": os.path.join(home, "Library", "Application Support", "PhonePen")}.get(
                    sys.platform, os.path.join(home, ".local", "share", "phonepen"))
    os.makedirs(base, mode=0o700, exist_ok=True)
    return base


def backend():
    if sys.platform == "win32":
        import input_win, screen_win
        return input_win.Backend(), screen_win.Grabber()
    if sys.platform == "darwin":
        import input_mac
        return input_mac.Backend(), None
    import input_linux
    return input_linux.Backend(), None


class App:
    def __init__(self):
        import certs, net, qr, server
        self.certs, self.net, self.qr = certs, net, qr
        self.dir, self.q = folder(), queue.Queue()
        be, grab = backend()
        self.loop = asyncio.new_event_loop()
        self.srv = server.Server(be, self.dir, grab, lambda *a: self.q.put(a), lambda *a: self.q.put(("ask", a)))
        threading.Thread(target=self.loop.run_forever, daemon=True).start()
        self.addrs, self.current, self.ready = [], None, False
        self.window(bool(grab))
        if sys.platform == "win32": threading.Thread(target=self.hotkey, daemon=True).start()
        self.scan()
        self.pump()

    def call(self, f, *a): self.loop.call_soon_threadsafe(f, *a)

    # --- window --------------------------------------------------------------
    def window(self, can_view):
        r = self.root = tk.Tk()
        r.title("Smart-Mouse")
        r.configure(bg=BG, padx=22, pady=16)
        r.resizable(False, False)
        r.protocol("WM_DELETE_WINDOW", self.quit)
        fam = "Segoe UI" if sys.platform == "win32" else "TkDefaultFont"
        lab = lambda parent=r, size=10, color=INK, bold=False, **k: tk.Label(
            parent, bg=BG, fg=color, font=(fam, size, "bold" if bold else "normal"), justify="left", **k)
        self.status = lab(size=14, bold=True, text="Starting…")
        self.status.pack(anchor="w")
        row = tk.Frame(r, bg=BG)
        row.pack(fill="x", pady=(10, 8))
        lab(row, text="Connect through").pack(side="left")
        self.pick = ttk.Combobox(row, state="readonly", width=30)
        self.pick.pack(side="right")
        self.pick.bind("<<ComboboxSelected>>", lambda e: self.listen(self.addrs[self.pick.current()]))
        self.canvas = tk.Canvas(r, width=328, height=328, bg="white", highlightthickness=0)
        self.canvas.pack()
        self.help = lab(color=SOFT, wraplength=340, text="Scan with the phone's camera, or type this address in its browser:")
        self.help.pack(anchor="w", pady=(8, 2))
        self.addr = tk.Entry(r, font=("Consolas", 12), relief="flat", readonlybackground=BG, fg=INK, state="readonly", width=34)
        self.addr.pack(anchor="w")
        self.code = lab(size=12, bold=True)
        self.code.pack(anchor="w", pady=(2, 8))
        self.keys, self.view = tk.BooleanVar(value=False), tk.BooleanVar(value=can_view)
        for var, text in ((self.view, "Phone can see this screen"), (self.keys, "Phone can type and use the clipboard keys")):
            b = tk.Checkbutton(r, text=text, variable=var, bg=BG, fg=INK, activebackground=BG, font=(fam, 10), command=self.allow)
            b.pack(anchor="w")
            if var is self.view and not can_view: b.configure(state="disabled")
        bar = tk.Frame(r, bg=BG)
        bar.pack(fill="x", pady=(10, 0))
        self.stop_btn = ttk.Button(bar, text="Stop phone access", command=self.toggle)
        self.stop_btn.pack(side="left")
        ttk.Button(bar, text="New code", command=lambda: self.call(self.srv.new_code)).pack(side="left", padx=6)
        ttk.Button(bar, text="Forget phones", command=self.forget).pack(side="right")
        if sys.platform == "win32": lab(size=9, color=SOFT, text="Emergency stop: Ctrl + Alt + F12").pack(anchor="w", pady=(8, 0))
        self.finger = lab(size=8, color=SOFT)
        self.finger.pack(anchor="w", pady=(4, 0))
        self.asker = None

    def set_status(self, text, color): self.status.configure(text=text, fg=color)

    def idle(self):
        if self.srv.paused: self.set_status("Phone access is stopped", BAD)
        elif not self.addrs: self.set_status("No network found", BAD)
        elif self.ready: self.set_status("Ready for your phone", INK)

    def draw_code(self):
        if not self.current: return
        code, c = self.srv.code, self.canvas
        base = f"https://{self.current[1]}:{PORT}/"
        c.delete("all")
        if self.srv.paused or not self.ready: c.create_text(164, 164, text="Stopped" if self.srv.paused else "Not connected", fill=SOFT)
        else:
            for y, line in enumerate(self.qr.matrix(base + "#" + code)):
                for x, on in enumerate(line):
                    if on: c.create_rectangle(32 + x * 8, 32 + y * 8, 40 + x * 8, 40 + y * 8, fill="black", width=0)
        self.addr.configure(state="normal")
        self.addr.delete(0, "end")
        self.addr.insert(0, base)
        self.addr.configure(state="readonly")
        self.code.configure(text=f"Code  {code[:5]}-{code[5:]}   (works once, for 5 minutes)")

    # --- network ---------------------------------------------------------------
    def scan(self):
        found = self.net.addresses()
        if found != self.addrs:
            self.addrs = found
            self.pick.configure(values=[f"{k}  ({ip})" for k, ip in found])
            if self.current in found: self.pick.current(found.index(self.current))
            elif found:
                self.pick.current(0)
                self.listen(found[0])
            else:
                self.pick.set("")
                self.current, self.ready = None, False
                self.canvas.delete("all")
                asyncio.run_coroutine_threadsafe(self.srv.stop(), self.loop)
                self.idle()
        self.root.after(4000, self.scan)

    def listen(self, addr):
        self.current, self.ready = addr, False

        async def go():
            try:
                ctx, fp = self.certs.context(addr[1], self.dir)
                await self.srv.start(addr[1], PORT, ctx)
                self.q.put(("ready", (addr, fp)))
            except OSError as e: self.q.put(("fail", str(e)))
        asyncio.run_coroutine_threadsafe(go(), self.loop)

    # --- actions ---------------------------------------------------------------
    def allow(self): self.call(self.srv.set_allow, self.keys.get(), self.view.get())

    def toggle(self):
        on = not self.srv.paused
        self.srv.paused = on              # takes effect at once, before the network thread runs
        self.call(self.srv.pause, on)
        self.stop_btn.configure(text="Allow phone access" if on else "Stop phone access")
        self.idle()
        self.draw_code()

    def forget(self):
        if messagebox.askyesno("Smart-Mouse", "Forget every remembered phone?\nEach one must scan a new code to connect again."):
            self.call(self.srv.forget)

    def ask(self, name, peer):
        self.close_ask()
        a = self.asker = tk.Toplevel(self.root, bg=BG, padx=24, pady=18)
        a.title("Smart-Mouse")
        a.resizable(False, False)
        a.attributes("-topmost", True)
        tk.Label(a, bg=BG, fg=INK, font=("Segoe UI", 13, "bold"), text="Let this phone control the laptop?").pack(anchor="w")
        tk.Label(a, bg=BG, fg=SOFT, font=("Segoe UI", 10), justify="left",
                 text=f"{name}   ({peer})\nChoose Allow only if you just scanned the code yourself.").pack(anchor="w", pady=10)
        bar = tk.Frame(a, bg=BG)
        bar.pack(anchor="e")

        def done(yes):
            self.call(self.srv.answer, yes)
            self.close_ask()
        no = ttk.Button(bar, text="Refuse", command=lambda: done(False))
        no.pack(side="left", padx=6)
        ttk.Button(bar, text="Allow", command=lambda: done(True)).pack(side="left")
        a.protocol("WM_DELETE_WINDOW", lambda: done(False))
        no.focus_set()
        a.bell()

    def close_ask(self):
        if self.asker: self.asker.destroy()
        self.asker = None

    def hotkey(self):
        import ctypes
        from ctypes import wintypes
        if not ctypes.windll.user32.RegisterHotKey(None, 1, 0x4003, 0x7B): return
        msg = wintypes.MSG()
        while ctypes.windll.user32.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
            if msg.message == 0x312:
                self.srv.paused = True
                self.call(self.srv.pause, True)
                self.q.put(("stopped", None))

    def pump(self):
        try:
            while True:
                kind, v = self.q.get_nowait()
                if kind == "ready" and v[0] == self.current:
                    self.ready = True
                    self.finger.configure(text="Certificate " + " ".join(v[1][i:i + 4] for i in range(0, 32, 4)) + " …")
                    self.idle()
                    self.draw_code()
                elif kind == "fail":
                    self.set_status("Could not start (is Smart-Mouse already open?)", BAD)
                elif kind == "code": self.draw_code()
                elif kind == "ask": self.ask(*v)
                elif kind == "ask-over": self.close_ask()
                elif kind == "connected":
                    self.set_status(f"In control: {v}", OK)
                    self.root.title("Smart-Mouse: phone connected")
                elif kind == "disconnected":
                    self.root.title("Smart-Mouse")
                    self.idle()
                elif kind == "stopped":
                    self.stop_btn.configure(text="Allow phone access")
                    self.idle()
                    self.draw_code()
        except queue.Empty: pass
        self.root.after(60, self.pump)

    def quit(self):
        try: asyncio.run_coroutine_threadsafe(self.srv.stop(), self.loop).result(2)
        except Exception: pass
        self.root.destroy()


if __name__ == "__main__":
    try: App().root.mainloop()
    except Exception:
        text = traceback.format_exc()
        if isinstance(sys.exc_info()[1], PermissionError) and sys.platform.startswith("linux"):
            text = "Smart-Mouse needs access to /dev/uinput. See README.md, section Linux."
        try: messagebox.showerror("Smart-Mouse", text)
        except Exception: print(text, file=sys.stderr)
        sys.exit(1)

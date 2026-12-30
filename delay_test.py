"""Times the mouse reports that arrive from the phone over Bluetooth. Only listens to mouse movement and buttons; no keyboard, nothing is changed.

Even arrival = smooth. A gap followed by a burst means the reports waited in the radio link.
"""
import ctypes as C, json, os, sys, threading, time
from ctypes import wintypes as W

u, k = C.WinDLL("user32"), C.WinDLL("kernel32")
PROC = C.WINFUNCTYPE(C.c_ssize_t, W.HWND, C.c_uint, W.WPARAM, W.LPARAM)
u.DefWindowProcW.argtypes = [W.HWND, C.c_uint, W.WPARAM, W.LPARAM]; u.DefWindowProcW.restype = C.c_ssize_t
u.CreateWindowExW.argtypes = [W.DWORD, W.LPCWSTR, W.LPCWSTR, W.DWORD] + [C.c_int] * 4 + [W.HWND, W.HMENU, W.HINSTANCE, W.LPVOID]; u.CreateWindowExW.restype = W.HWND
u.GetRawInputData.argtypes = [W.HANDLE, C.c_uint, C.c_void_p, C.POINTER(C.c_uint), C.c_uint]
u.GetRawInputDeviceInfoW.argtypes = [W.HANDLE, C.c_uint, C.c_void_p, C.POINTER(C.c_uint)]
class WC(C.Structure): _fields_ = [("style", C.c_uint), ("proc", PROC), ("a", C.c_int), ("b", C.c_int), ("inst", W.HINSTANCE), ("icon", W.HICON), ("cur", W.HANDLE), ("bg", W.HBRUSH), ("menu", W.LPCWSTR), ("name", W.LPCWSTR)]
class RID(C.Structure): _fields_ = [("page", C.c_ushort), ("usage", C.c_ushort), ("flags", W.DWORD), ("hwnd", W.HWND)]
class RAW(C.Structure): _fields_ = [("type", W.DWORD), ("size", W.DWORD), ("dev", W.HANDLE), ("wp", W.WPARAM), ("flags", C.c_ushort), ("buttons", C.c_ulong), ("raw", C.c_ulong), ("x", C.c_long), ("y", C.c_long), ("extra", C.c_ulong)]


class Meter(threading.Thread):
    """seen: (seconds, x, y, button flags) of each report from a Bluetooth mouse."""
    def __init__(self):
        super().__init__(daemon=True)
        self.seen, self.kinds, self.other = [], {}, 0

    def bluetooth(self, dev):
        if dev not in self.kinds:
            b, n = C.create_unicode_buffer(512), C.c_uint(512)
            u.GetRawInputDeviceInfoW(dev, 0x20000007, b, C.byref(n))
            self.kinds[dev] = "00001124-0000-1000-8000-00805f9b34fb" in b.value.lower()
        return self.kinds[dev]

    def run(self):
        k.SetThreadPriority(k.GetCurrentThread(), 2)
        def proc(h, m, wp, lp):
            if m == 0xFF:
                t, r, n = time.perf_counter(), RAW(), C.c_uint(C.sizeof(RAW))
                if u.GetRawInputData(lp, 0x10000003, C.byref(r), C.byref(n), 24) > 0 and r.type == 0:
                    if r.dev and self.bluetooth(r.dev): self.seen.append((t, r.x, r.y, r.buttons & 0xFFFF))
                    else: self.other += 1
            return u.DefWindowProcW(h, m, wp, lp)
        self.keep = PROC(proc)
        wc = WC(proc=self.keep, name="SmartMouseDelay")
        u.RegisterClassW(C.byref(wc))
        h = u.CreateWindowExW(0, "SmartMouseDelay", "", 0, 0, 0, 0, 0, W.HWND(-3), None, None, None)
        rid = RID(1, 2, 0x100, h)
        u.RegisterRawInputDevices(C.byref(rid), 1, C.sizeof(rid))
        m = W.MSG()
        while u.GetMessageW(C.byref(m), None, 0, 0) > 0: u.DispatchMessageW(C.byref(m))


def result(seen):
    """Pauses over 0.4 s are the user resting, not the link."""
    gaps = [(b[0] - a[0]) * 1000 for a, b in zip(seen, seen[1:]) if b[0] - a[0] < 0.4]
    if len(gaps) < 50: return {"reports": len(seen)}
    s, total = sorted(gaps), sum(gaps)
    at = lambda q: round(s[min(len(s) - 1, int(q * len(s)))], 1)
    after = [(b[0] - a[0]) * 1000 for a, b in zip(seen, seen[1:]) if a[3] and b[0] - a[0] < 0.4]
    return {"reports": len(seen), "moving_s": round(total / 1000, 1), "per_second": round(len(gaps) / total * 1000), "gap_ms": {"half": at(.5), "90%": at(.9), "99%": at(.99), "longest": round(s[-1], 1)},
            "bursts_%": round(100 * sum(g < 2 for g in gaps) / len(gaps)), "time_in_gaps_over_25ms_%": round(100 * sum(g for g in gaps if g > 25) / total),
            "gaps_over_40ms_per_s": round(sum(g > 40 for g in gaps) / total * 1000, 2), "after_button_ms": [round(g) for g in after[:30]]}


def waits(seen):
    """How long each report waited in the radio link, compared with the quickest one nearby (ms: half, 90 %, 99 %)."""
    runs, cur, out = [], list(seen[:1]), []
    for a, b in zip(seen, seen[1:]):
        if b[0] - a[0] > 0.15: runs.append(cur); cur = []
        cur.append(b)
    for c in runs + [cur]:
        if len(c) < 60: continue
        beat = (c[-1][0] - c[0][0]) / (len(c) - 1)
        e = [(a[0] - c[0][0] - i * beat) * 1000 for i, a in enumerate(c)]
        out += [v - min(e[max(0, i - 45):i + 46]) for i, v in enumerate(e)]
    out.sort()
    return [round(out[int(q * (len(out) - 1))]) for q in (.5, .9, .99)] if out else None


def silences(seen):
    """Radio silences over 34 ms, per 10 seconds. Spells of them are what the hand feels as lag."""
    g = [b[0] - a[0] for a, b in zip(seen, seen[1:]) if b[0] - a[0] < 0.4]
    return round(10 * sum(x > 0.034 for x in g) / sum(g), 1) if g else None


STEPS = [("normal", "Everything as usual."),
         ("no scanning", "On the PHONE, in Settings, search for \u201cscanning\u201d. Switch OFF \u201cNearby device scanning\u201d and \u201cBluetooth scanning\u201d. Then open Smart-Mouse again."),
         ("no other devices", "Also disconnect other Bluetooth devices from the PHONE: watch, earphones, speaker, car. Switch them off if you can."),
         ("laptop alone", "On the LAPTOP, in Bluetooth settings, remove or switch off devices you do not use now (for example YT18), then CLOSE the settings window. Or skip.")]


def main(save, need=12):
    import tkinter as tk
    m = Meter(); m.start()
    bg, done = "#f6f7f9", {}
    r = tk.Tk(); r.title("Smart-Mouse delay test"); r.attributes("-topmost", True); r.configure(bg=bg, padx=26, pady=20)
    a = tk.Label(r, bg=bg, fg="#17202b", font=("Segoe UI", 14, "bold"), justify="left", wraplength=520); a.pack(anchor="w")
    b = tk.Label(r, bg=bg, fg="#5b6675", font=("Segoe UI", 11), justify="left", wraplength=520); b.pack(anchor="w", pady=(8, 12))
    row = tk.Frame(r, bg=bg); row.pack(anchor="w")
    st = {"i": -1, "from": None}
    def finish():
        lines = ["Radio silences per 10 seconds (fewer is better), and how long movements waited: usual / 1 in 10 / 1 in 100"]
        for n, x in done.items(): lines.append("%-18s %5s silences    %s ms" % (n + ":", x["silences"], " / ".join(map(str, x["waits"] or "?"))))
        a.configure(text="Finished"); b.configure(text="\n".join(lines), font=("Consolas", 10), wraplength=0)
        go.configure(text="Close", command=r.destroy); skip.pack_forget()
        json.dump(done, open(save, "w"), indent=1)
        if AUTO: r.after(12000, r.destroy)
    def ready():
        st["i"] += 1; st["from"] = None
        if st["i"] >= len(STEPS): finish(); return
        a.configure(text="Step %d of %d\n%s" % (st["i"] + 1, len(STEPS), STEPS[st["i"]][1]))
        b.configure(text="Then press Start and move the pointer with the phone in even circles.")
        go.configure(state="normal"); skip.configure(state="normal")
    def start():
        go.configure(state="disabled"); skip.configure(state="disabled"); st["from"] = len(m.seen); st["t"] = time.monotonic(); step()
    def step():
        seg = m.seen[st["from"]:]; x = result(seg); s = x.get("moving_s", 0)
        b.configure(text="Move the phone in even circles: %d of %d seconds" % (s, need))
        if s >= need: x["waits"], x["silences"] = waits(seg), silences(seg); x.pop("after_button_ms"); done[STEPS[st["i"]][0]] = x; ready(); return
        if time.monotonic() - st["t"] > 60: b.configure(text="No movement arrived. Is the phone connected and in Mouse or Motion mode?"); st["i"] -= 1; r.after(3000, ready); return
        r.after(200, step)
    go = tk.Button(row, text="Start", font=("Segoe UI", 11), padx=18, command=start); go.pack(side="left")
    skip = tk.Button(row, text="Skip this step", font=("Segoe UI", 11), padx=12, command=ready); skip.pack(side="left", padx=8)
    ready(); r.mainloop()
    return done

AUTO = "--auto" in sys.argv
if __name__ == "__main__":
    here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "delay_result.json")
    for n, x in main(here).items(): print(n, "| silences", x["silences"], "| waits", x["waits"], "|", x["per_second"], "per s | gaps", x["gap_ms"])

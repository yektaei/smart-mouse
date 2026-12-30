"""Windows screen capture: only the rows that changed are compressed and sent."""
import ctypes, struct
from ctypes import wintypes as w

g, u, gp = ctypes.WinDLL("gdi32"), ctypes.WinDLL("user32"), ctypes.WinDLL("gdiplus")
ole, k, crt = ctypes.WinDLL("ole32"), ctypes.WinDLL("kernel32"), ctypes.CDLL("msvcrt")
V, I = ctypes.c_void_p, ctypes.c_int


def _s(f, res, *a): f.restype, f.argtypes = res, a


_s(u.GetDC, V, V); _s(u.ReleaseDC, I, V, V); _s(g.CreateCompatibleDC, V, V); _s(g.SelectObject, V, V, V)
_s(g.DeleteObject, I, V); _s(g.DeleteDC, I, V); _s(g.CreateDIBSection, V, V, V, w.UINT, ctypes.POINTER(V), V, w.DWORD)
_s(g.StretchBlt, I, V, I, I, I, I, V, I, I, I, I, w.DWORD); _s(g.SetStretchBltMode, I, V, I)
_s(g.SetBrushOrgEx, I, V, I, I, V); _s(g.GdiFlush, I)
_s(crt.memcmp, I, V, V, ctypes.c_size_t); _s(crt.memcpy, V, V, V, ctypes.c_size_t)
_s(gp.GdiplusStartup, I, V, V, V); _s(gp.GdipCreateBitmapFromScan0, I, I, I, I, I, V, V); _s(gp.GdipDisposeImage, I, V)
_s(gp.GdipSaveImageToStream, I, V, V, V, V)
_s(ole.CreateStreamOnHGlobal, I, V, I, V); _s(ole.GetHGlobalFromStream, I, V, V)
_s(k.GlobalLock, V, V); _s(k.GlobalUnlock, I, V)
_s(u.DrawIconEx, I, V, I, I, V, I, I, w.UINT, V, w.UINT)


class Cursor(ctypes.Structure): _fields_ = [("size", w.DWORD), ("flags", w.DWORD), ("h", V), ("pt", w.POINT)]
class IconInfo(ctypes.Structure): _fields_ = [("icon", w.BOOL), ("x", w.DWORD), ("y", w.DWORD), ("mask", V), ("color", V)]
class Startup(ctypes.Structure): _fields_ = [("v", w.UINT), ("cb", V), ("a", w.BOOL), ("b", w.BOOL)]
class EncParam(ctypes.Structure): _fields_ = [("n", w.UINT), ("guid", ctypes.c_byte * 16), ("count", w.ULONG), ("type", w.ULONG), ("val", V)]


_s(u.GetCursorInfo, I, V); _s(u.GetIconInfo, I, V, V)


def _guid(s):
    import uuid
    return (ctypes.c_byte * 16).from_buffer_copy(uuid.UUID(s).bytes_le)


_tok = ctypes.c_size_t()
gp.GdiplusStartup(ctypes.byref(_tok), ctypes.byref(Startup(1, None, 0, 0)), None)
JPEG, QUALITY = _guid("557cf401-1a04-11d3-9a73-0000f81ef32e"), _guid("1d5be4b5-fa4a-452d-9cdd-5db35105e7eb")
ROWS = 8


class Grabber:
    """Use from one thread only."""

    def __init__(self): self.dim, self.dcs = None, []

    def _alloc(self, tw, th):
        self.close()
        hdr = struct.pack("IiiHHIIiiII", 40, tw, -th, 1, 32, 0, 0, 0, 0, 0, 0)
        for _ in range(2):
            dc, bits = g.CreateCompatibleDC(None), V()
            bmp = g.CreateDIBSection(dc, hdr, 0, ctypes.byref(bits), None, 0)
            if not bmp: raise OSError("no memory for the screen image")
            old = g.SelectObject(dc, bmp)
            g.SetStretchBltMode(dc, 4)
            g.SetBrushOrgEx(dc, 0, 0, None)
            self.dcs.append((dc, bmp, bits.value, old))
        self.dim, self.fresh = (tw, th), True

    def close(self):
        for dc, bmp, _, old in self.dcs:
            g.SelectObject(dc, old); g.DeleteObject(bmp); g.DeleteDC(dc)
        self.dim, self.dcs = None, []

    def grab(self, max_w, quality, full=False):
        """Return header + JPEG for the changed band, or None when nothing changed."""
        sw, sh = u.GetSystemMetrics(0), u.GetSystemMetrics(1)
        tw = min(max_w, sw) & ~3
        th = round(sh * tw / sw)
        if self.dim != (tw, th): self._alloc(tw, th)
        dc, _, now, _ = self.dcs[0]
        prev = self.dcs[1][2]
        src = u.GetDC(None)
        try: ok = g.StretchBlt(dc, 0, 0, tw, th, src, 0, 0, sw, sh, 0x40CC0020 if tw == sw else 0xCC0020)
        finally: u.ReleaseDC(None, src)
        if not ok: return None               # locked screen or a Windows security prompt
        self._cursor(dc, tw / sw)
        g.GdiFlush()
        stride = tw * 4
        same = lambda y: crt.memcmp(now + y * stride, prev + y * stride, min(ROWS, th - y) * stride) == 0
        if full or self.fresh: top, bottom = 0, th
        else:
            top = next((y for y in range(0, th, ROWS) if not same(y)), None)
            if top is None: return None
            bottom = min(th, next(y for y in range((th - 1) // ROWS * ROWS, -1, -ROWS) if not same(y)) + ROWS)
        self.fresh = False
        crt.memcpy(prev + top * stride, now + top * stride, (bottom - top) * stride)
        return struct.pack(">4H", tw, th, top, bottom - top) + self._jpeg(now + top * stride, tw, bottom - top, stride, quality)

    def _cursor(self, dc, s):
        c = Cursor(size=ctypes.sizeof(Cursor))
        if not u.GetCursorInfo(ctypes.byref(c)) or c.flags != 1: return
        i = IconInfo()
        if not u.GetIconInfo(c.h, ctypes.byref(i)): return
        for b in (i.mask, i.color):
            if b: g.DeleteObject(b)
        size = max(12, int(u.GetSystemMetrics(13) * s))
        u.DrawIconEx(dc, int((c.pt.x - i.x) * s), int((c.pt.y - i.y) * s), c.h, size, size, 0, None, 3)

    def _jpeg(self, ptr, width, height, stride, quality):
        img, stm, mem, q = V(), V(), V(), w.ULONG(quality)
        par = EncParam(1, QUALITY, 1, 4, ctypes.cast(ctypes.byref(q), V))
        if gp.GdipCreateBitmapFromScan0(width, height, stride, 0x22009, ptr, ctypes.byref(img)): raise OSError("screen image failed")
        ole.CreateStreamOnHGlobal(None, 1, ctypes.byref(stm))
        try:
            if gp.GdipSaveImageToStream(img, stm, JPEG, ctypes.byref(par)): raise OSError("screen image failed")
            size = ctypes.c_uint64()
            vt = ctypes.cast(ctypes.cast(stm, ctypes.POINTER(V))[0], ctypes.POINTER(V))
            ctypes.WINFUNCTYPE(I, V, ctypes.c_int64, w.DWORD, V)(vt[5])(stm, 0, 1, ctypes.byref(size))   # Seek: current position = size
            ole.GetHGlobalFromStream(stm, ctypes.byref(mem))
            p = k.GlobalLock(mem)
            data = ctypes.string_at(p, size.value)
            k.GlobalUnlock(mem)
            return data
        finally:
            ctypes.WINFUNCTYPE(w.ULONG, V)(ctypes.cast(ctypes.cast(stm, ctypes.POINTER(V))[0], ctypes.POINTER(V))[2])(stm)
            gp.GdipDisposeImage(img)

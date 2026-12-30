"""Writes src/.../Layouts.java from the keyboard layout files of Windows. Only reads them; no setting is changed. Run again to add a layout."""
import ctypes as C, os
LIST = [("English (US)", "kbdus", "en"), ("English (US, international)", "kbdusx", ""), ("English (UK)", "kbduk", "en-GB"), ("Italian", "kbdit", "it"), ("Italian (142)", "kbdit142", ""),
        ("German", "kbdgr", "de"), ("French", "kbdfr", "fr"), ("Spanish", "kbdsp", "es"), ("Latin American", "kbdla", "es-MX"), ("Portuguese", "kbdpo", "pt"),
        ("Portuguese (Brazil)", "kbdbr", "pt-BR"), ("Swiss German", "kbdsg", "de-CH"), ("Swiss French", "kbdsf", "fr-CH"), ("Belgian", "kbdbe", "nl-BE"), ("Swedish, Finnish", "kbdsw", "sv"),
        ("Danish", "kbdda", "da"), ("Norwegian", "kbdno", "no"), ("Polish (programmer)", "kbdpl1", "pl"), ("Turkish Q", "kbdtuq", "tr"), ("Persian", "kbdfa", ""), ("Persian (standard)", "kbdfar", "fa")]
SCAN = {0x29: 0x35, 0x0B: 0x27, 0x0C: 0x2D, 0x0D: 0x2E, 0x1A: 0x2F, 0x1B: 0x30, 0x27: 0x33, 0x28: 0x34, 0x2B: 0x31, 0x33: 0x36, 0x34: 0x37, 0x35: 0x38, 0x56: 0x64, 0x39: 0x2C}
SCAN.update({0x02 + i: 0x1E + i for i in range(9)})
for first, row in ((0x10, "qwertyuiop"), (0x1E, "asdfghjkl"), (0x2C, "zxcvbnm")): SCAN.update({first + i: ord(c) - 93 for i, c in enumerate(row)})
P, W, B, D = C.c_void_p, C.c_ushort, C.c_ubyte, C.c_uint
class Table(C.Structure): _fields_ = [("rows", P), ("n", B), ("size", B)]
class Dead(C.Structure): _fields_ = [("both", D), ("made", W), ("flags", W)]
class Kbd(C.Structure): _fields_ = [("mods", P), ("chars", P), ("dead", P), ("n1", P), ("n2", P), ("n3", P), ("vsc", P), ("maxvsc", B)]
class Mods(C.Structure): _fields_ = [("bits", P), ("max", W), ("num", B * 16)]

def read(dll):
    lib = C.WinDLL(os.path.join(os.environ["SystemRoot"], "System32", dll + ".dll"))
    f = lib.KbdLayerDescriptor; f.restype = P; f.argtypes = []
    k = Kbd.from_address(f()); m = Mods.from_address(k.mods)
    vk = {}
    for sc in range(k.maxvsc):
        v = W.from_address(k.vsc + 2 * sc).value & 255
        if sc in SCAN and v != 255: vk.setdefault(v, SCAN[sc])
    col = {}                                    # table column -> modifier for the laptop (2 = shift, 0x40 = AltGr)
    for bits, send in ((7, 0x42), (6, 0x40), (1, 2), (0, 0)):
        if bits <= m.max and m.num[bits] != 15: col[m.num[bits]] = send
    direct, dead, t = {}, {}, k.chars
    while (T := Table.from_address(t)).rows:
        r = T.rows
        while v := B.from_address(r).value:
            for c in range(T.n):
                ch = W.from_address(r + 2 + 2 * c).value
                if c not in col or v not in vk or ch in (0xF000, 0xF002) or 0 < ch < 32: continue
                if ch == 0xF001: dead.setdefault(W.from_address(r + T.size + 2 + 2 * c).value, (vk[v], col[c]))
                elif ch not in direct or col[c] < direct[ch][1]: direct[ch] = (vk[v], col[c])
            r += T.size
        t += C.sizeof(Table)
    out = {c: (a, b, 0, 0) for c, (a, b) in direct.items()}
    d = k.dead
    while d and (x := Dead.from_address(d)).both:
        base, accent = x.both & 0xFFFF, x.both >> 16
        if accent in dead and base in direct and x.made not in out and not x.flags & 1: out[x.made] = dead[accent] + direct[base]
        d += C.sizeof(Dead)
    return out

if __name__ == "__main__":
    names, codes, maps = [], [], []
    for name, dll, lang in LIST:
        m = read(dll)
        names.append('"%s"' % name); codes.append('"%s"' % lang)
        s = "".join("".join("\\u%04x" % v if v > 127 or v < 32 or v in (34, 92) else chr(v) for v in (c, *q)) for c, q in sorted(m.items()))
        for v, e in ((10, "\\n"), (13, "\\r"), (34, '\\"'), (92, "\\\\")): s = s.replace("\\u%04x" % v, e)
        maps.append('        "%s"' % s)
        print(name, len(m), "characters")
    here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "src/local/phonepen/bluetooth/Layouts.java")
    open(here, "w", encoding="utf-8", newline="\n").write('''package local.phonepen.bluetooth;

/** Written by keymaps.py. For every character: the character, key, modifiers, second key, its modifiers (0 when one key is enough). */
final class Layouts {
    static final String[] NAMES = {%s};
    static final String[] LANG = {%s};
    static final String[] MAPS = {
%s
    };

    private Layouts() {}
}
''' % (", ".join(names), ", ".join(codes), ",\n".join(maps)))

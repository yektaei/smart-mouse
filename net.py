"""Lists the addresses a phone could reach: Wi-Fi, hotspot, Bluetooth, USB, cable."""
import ctypes, json, re, socket, subprocess, sys

_SKIP = re.compile(r"vmware|virtualbox|hyper-v|vethernet|warp|wireguard|wintun|vpn|tap-|tunnel|loopback|docker|wsl|npcap", re.I)


def _kind(text, wifi):
    t = text.lower()
    if "bluetooth" in t or t.startswith("bnep"): return "Bluetooth"
    if "wi-fi direct" in t: return "Laptop hotspot"
    if "ndis" in t or "apple mobile" in t or t.startswith("usb"): return "USB cable"
    return "Wi-Fi" if wifi else "Network cable"


def _windows():
    from ctypes import wintypes as w

    class Uni(ctypes.Structure): pass
    Uni._fields_ = [("a", w.DWORD), ("b", w.DWORD), ("next", ctypes.POINTER(Uni)),
                    ("sa", ctypes.POINTER(ctypes.c_ubyte * 8)), ("salen", ctypes.c_int)]

    class Ad(ctypes.Structure): pass
    Ad._fields_ = [("len", w.DWORD), ("idx", w.DWORD), ("next", ctypes.POINTER(Ad)), ("name", ctypes.c_char_p),
                   ("uni", ctypes.POINTER(Uni)), ("any", ctypes.c_void_p), ("multi", ctypes.c_void_p),
                   ("dns", ctypes.c_void_p), ("suffix", w.LPWSTR), ("desc", w.LPWSTR), ("friendly", w.LPWSTR),
                   ("phys", ctypes.c_ubyte * 8), ("physlen", w.DWORD), ("flags", w.DWORD), ("mtu", w.DWORD),
                   ("iftype", w.DWORD), ("oper", ctypes.c_int)]
    size = w.ULONG(32768)
    for _ in range(3):
        buf = ctypes.create_string_buffer(size.value)
        rc = ctypes.windll.iphlpapi.GetAdaptersAddresses(socket.AF_INET, 0xE, None, buf, ctypes.byref(size))
        if rc != 111: break
    if rc: return
    p = ctypes.cast(buf, ctypes.POINTER(Ad))
    while p:
        a = p.contents
        if a.oper == 1 and a.iftype in (6, 71) and not _SKIP.search(f"{a.desc} {a.friendly}"):
            u = a.uni
            while u:
                yield _kind(a.desc or "", a.iftype == 71), ".".join(map(str, u.contents.sa.contents[4:8]))
                u = u.contents.next
        p = a.next


def _posix():
    if sys.platform.startswith("linux"):
        for a in json.loads(subprocess.check_output(["ip", "-j", "-4", "addr"], text=True)):
            n = a["ifname"]
            if not re.match(r"lo$|docker|br-|veth|virbr|tun|wg|vmnet", n):
                for i in a["addr_info"]: yield _kind(n, n.startswith("w")), i["local"]
        return
    ports = subprocess.check_output(["networksetup", "-listallhardwareports"], text=True)
    label = dict((d, p) for p, d in re.findall(r"Hardware Port: (.+)\nDevice: (\S+)", ports))
    for block in re.split(r"\n(?=\S)", subprocess.check_output(["ifconfig"], text=True)):
        n, m = block.split(":")[0], re.search(r"inet (\d+\.\d+\.\d+\.\d+)", block)
        if m and not re.match(r"lo|utun|vmnet", n):
            name = label.get(n, "Laptop hotspot" if n.startswith("bridge") else n)
            yield _kind(name, name == "Wi-Fi"), m[1]


def addresses():
    order = ["Wi-Fi", "Laptop hotspot", "USB cable", "Bluetooth", "Network cable"]
    try: found = list(_windows() if sys.platform == "win32" else _posix())
    except Exception: found = []
    found = [f for f in found if not f[1].startswith(("169.254.", "127."))]
    return sorted(set(found), key=lambda f: (order.index(f[0]), f[1]))

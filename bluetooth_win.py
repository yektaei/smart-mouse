"""Finds paired phones and opens a Bluetooth stream to the Smart-Mouse app (Windows, standard library only)."""
import ctypes, socket, uuid
from ctypes import wintypes as w

SERVICE = uuid.UUID("6f1d2a54-8c0b-4f6e-9a53-70686f6e6550")
ws, bt = ctypes.WinDLL("ws2_32", use_last_error=True), ctypes.WinDLL("bthprops.cpl")


class Search(ctypes.Structure):
    _fields_ = [("size", w.DWORD), ("auth", w.BOOL), ("remembered", w.BOOL), ("unknown", w.BOOL), ("connected", w.BOOL),
                ("inquiry", w.BOOL), ("timeout", ctypes.c_ubyte), ("radio", w.HANDLE)]
class Info(ctypes.Structure):
    _fields_ = [("size", w.DWORD), ("addr", ctypes.c_uint64), ("cls", w.ULONG), ("connected", w.BOOL), ("remembered", w.BOOL),
                ("auth", w.BOOL), ("seen", ctypes.c_ubyte * 16), ("used", ctypes.c_ubyte * 16), ("name", ctypes.c_wchar * 248)]
class Addr(ctypes.Structure):
    _pack_ = 1
    _fields_ = [("family", ctypes.c_ushort), ("addr", ctypes.c_uint64), ("service", ctypes.c_ubyte * 16), ("port", ctypes.c_uint32)]


bt.BluetoothFindFirstDevice.restype = ctypes.c_void_p
bt.BluetoothFindFirstDevice.argtypes = [ctypes.POINTER(Search), ctypes.POINTER(Info)]
bt.BluetoothFindNextDevice.argtypes = [ctypes.c_void_p, ctypes.POINTER(Info)]
bt.BluetoothFindDeviceClose.argtypes = [ctypes.c_void_p]
ws.connect.argtypes = [ctypes.c_size_t, ctypes.c_void_p, ctypes.c_int]


def phones():
    """[(name, address)] of paired phones that are connected now."""
    s, i, found = Search(auth=1, remembered=1, connected=1), Info(), []
    s.size, i.size = ctypes.sizeof(s), ctypes.sizeof(i)
    h = bt.BluetoothFindFirstDevice(ctypes.byref(s), ctypes.byref(i))
    more = bool(h)
    while more:
        if i.cls >> 8 & 31 == 2 and i.auth and i.connected: found.append((i.name, i.addr))
        more = bt.BluetoothFindNextDevice(h, ctypes.byref(i))
    if h: bt.BluetoothFindDeviceClose(h)
    return found


def connect(addr):
    """Windows looks up the app's service on the phone by itself. Raises OSError when the app is not ready."""
    s = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
    a = Addr(32, addr, (ctypes.c_ubyte * 16).from_buffer_copy(SERVICE.bytes_le), 0)
    if ws.connect(s.fileno(), ctypes.byref(a), ctypes.sizeof(a)):
        e = ctypes.get_last_error()
        s.close()
        raise OSError(e, ctypes.FormatError(e))
    return s

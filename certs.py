"""Self-signed HTTPS certificate (ECDSA P-256), standard library only.

The key is made on this computer, is kept in the user's own profile and is
never sent anywhere. Each network address gets its own certificate.
"""
import base64, datetime, hashlib, ipaddress, os, secrets, ssl

P = 0xFFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF
N = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551
G = (0x6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296,
     0x4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5)


def _add(a, b):
    if a is None: return b
    if b is None: return a
    if a[0] == b[0]:
        if (a[1] + b[1]) % P == 0: return None
        m = (3 * a[0] * a[0] - 3) * pow(2 * a[1], -1, P) % P
    else:
        m = (b[1] - a[1]) * pow(b[0] - a[0], -1, P) % P
    x = (m * m - a[0] - b[0]) % P
    return x, (m * (a[0] - x) - a[1]) % P


def _mul(k, pt):
    r = None
    while k:
        if k & 1: r = _add(r, pt)
        pt = _add(pt, pt)
        k >>= 1
    return r


def _tlv(tag, *parts):
    b = b"".join(parts)
    n = len(b)
    if n < 128: return bytes([tag, n]) + b
    ln = n.to_bytes((n.bit_length() + 7) // 8, "big")
    return bytes([tag, 0x80 | len(ln)]) + ln + b


def _seq(*p): return _tlv(0x30, *p)
def _int(v): return _tlv(2, v.to_bytes(v.bit_length() // 8 + 1, "big"))
def _bits(b): return _tlv(3, b"\0" + b)


def _oid(s):
    v = [int(x) for x in s.split(".")]
    out = bytes([v[0] * 40 + v[1]])
    for x in v[2:]:
        c = [x & 127]
        while x > 127:
            x >>= 7
            c.append(128 | x & 127)
        out += bytes(reversed(c))
    return _tlv(6, out)


def _pem(label, der):
    b = base64.encodebytes(der).decode().replace("\n", "")
    body = "\n".join(b[i:i + 64] for i in range(0, len(b), 64))
    return f"-----BEGIN {label}-----\n{body}\n-----END {label}-----\n"


def make(ip, days=397):
    d = secrets.randbelow(N - 1) + 1
    q = _mul(d, G)
    point = b"\4" + q[0].to_bytes(32, "big") + q[1].to_bytes(32, "big")
    alg = _seq(_oid("1.2.840.10045.4.3.2"))
    name = _seq(_tlv(0x31, _seq(_oid("2.5.4.3"), _tlv(12, b"Smart-Mouse (this laptop)"))))
    now = datetime.datetime.now(datetime.timezone.utc)
    t = lambda x: _tlv(0x17, x.strftime("%y%m%d%H%M%SZ").encode())
    ext = lambda oid, val, crit=False: _seq(_oid(oid), _tlv(1, b"\xff") if crit else b"", _tlv(4, val))
    exts = _seq(
        ext("2.5.29.19", _seq(), True),                                  # not a CA
        ext("2.5.29.15", _tlv(3, b"\x07\x80"), True),                    # digitalSignature
        ext("2.5.29.37", _seq(_oid("1.3.6.1.5.5.7.3.1"))),               # serverAuth
        ext("2.5.29.17", _seq(_tlv(0x87, ipaddress.ip_address(ip).packed))))
    tbs = _seq(_tlv(0xA0, _int(2)), _int(secrets.randbits(120) | 1), alg, name,
               _seq(t(now - datetime.timedelta(days=1)), t(now + datetime.timedelta(days=days))),
               name, _seq(_seq(_oid("1.2.840.10045.2.1"), _oid("1.2.840.10045.3.1.7")), _bits(point)),
               _tlv(0xA3, exts))
    z = int.from_bytes(hashlib.sha256(tbs).digest(), "big")
    while True:
        k = secrets.randbelow(N - 1) + 1
        r = _mul(k, G)[0] % N
        s = pow(k, -1, N) * (z + r * d) % N
        if r and s: break
    cert = _seq(tbs, alg, _bits(_seq(_int(r), _int(s))))
    key = _seq(_int(1), _tlv(4, d.to_bytes(32, "big")),
               _tlv(0xA0, _oid("1.2.840.10045.3.1.7")), _tlv(0xA1, _bits(point)))
    return _pem("CERTIFICATE", cert) + _pem("EC PRIVATE KEY", key)


def context(ip, folder):
    """Return (ssl context, fingerprint) for this address; made once, then reused."""
    path = os.path.join(folder, f"cert-{ip}.pem")
    fresh = os.path.exists(path) and \
        datetime.datetime.now().timestamp() - os.path.getmtime(path) < 360 * 86400
    if not fresh:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as f: f.write(make(ip))
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(path)
    with open(path) as f: pem = f.read().split("-----BEGIN EC")[0]
    fp = hashlib.sha256(ssl.PEM_cert_to_DER_cert(pem)).hexdigest().upper()
    return ctx, fp

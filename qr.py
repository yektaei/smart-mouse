"""QR code, version 4 (33x33), error correction M, byte mode: up to 62 bytes."""
_EXP, _LOG = [0] * 512, [0] * 256
_x = 1
for _i in range(255):
    _EXP[_i] = _EXP[_i + 255] = _x
    _LOG[_x] = _i
    _x = _x << 1 ^ (0x11D if _x & 128 else 0)
N = 33


def _ecc(data, n):
    gen = [1]
    for i in range(n):
        nxt = gen + [0]
        for j, g in enumerate(gen):
            if g: nxt[j + 1] ^= _EXP[_LOG[g] + i]
        gen = nxt
    rem = list(data) + [0] * n
    for i in range(len(data)):
        c = rem[i]
        if c:
            for j, g in enumerate(gen): rem[i + j] ^= _EXP[_LOG[g] + _LOG[c]]
    return rem[-n:]


_MASKS = [lambda r, c: (r + c) % 2, lambda r, c: r % 2, lambda r, c: c % 3,
          lambda r, c: (r + c) % 3, lambda r, c: (r // 2 + c // 3) % 2,
          lambda r, c: r * c % 2 + r * c % 3, lambda r, c: (r * c % 2 + r * c % 3) % 2,
          lambda r, c: ((r + c) % 2 + r * c % 3) % 2]


def _penalty(m):
    s = 0
    for rows in (m, list(zip(*m))):
        for row in rows:
            line = "".join("1" if v else "0" for v in row)
            run = 1
            for a, b in zip(line, line[1:] + "x"):
                if a == b: run += 1
                else:
                    if run >= 5: s += run - 2
                    run = 1
            s += 40 * (line.count("10111010000") + line.count("00001011101"))
    for r in range(N - 1):
        for c in range(N - 1):
            if m[r][c] == m[r][c + 1] == m[r + 1][c] == m[r + 1][c + 1]: s += 3
    return s + abs(sum(map(sum, m)) * 20 // (N * N) - 10) * 10


def matrix(text):
    data = text.encode()
    if len(data) > 62: raise ValueError("text too long for this QR size")
    bits = "0100" + f"{len(data):08b}" + "".join(f"{b:08b}" for b in data) + "0000"
    words = [int(bits[i:i + 8].ljust(8, "0"), 2) for i in range(0, len(bits), 8)][:64]
    pad = 0xEC
    while len(words) < 64:
        words.append(pad)
        pad ^= 0xEC ^ 0x11
    a, b = words[:32], words[32:]
    ea, eb = _ecc(a, 18), _ecc(b, 18)
    stream = [v for p in zip(a, b) for v in p] + [v for p in zip(ea, eb) for v in p]
    bits = [w >> i & 1 for w in stream for i in range(7, -1, -1)] + [0] * 7

    m = [[None] * N for _ in range(N)]
    for r0, c0 in ((0, 0), (0, N - 7), (N - 7, 0)):
        for r in range(-1, 8):
            for c in range(-1, 8):
                if 0 <= r0 + r < N and 0 <= c0 + c < N:
                    d = max(abs(r - 3), abs(c - 3))
                    m[r0 + r][c0 + c] = int(d in (0, 1, 3))
    for r in range(-2, 3):
        for c in range(-2, 3): m[26 + r][26 + c] = int(max(abs(r), abs(c)) != 1)
    for i in range(8, N - 8): m[6][i] = m[i][6] = 1 - i % 2
    m[N - 8][8] = 1
    fmt = [(8, i) for i in (0, 1, 2, 3, 4, 5, 7, 8)] + [(i, 8) for i in (7, 5, 4, 3, 2, 1, 0)]
    fmt2 = [(N - 1 - i, 8) for i in range(7)] + [(8, N - 8 + i) for i in range(8)]
    for r, c in fmt + fmt2: m[r][c] = 0
    fixed = [[v is not None for v in row] for row in m]
    i, up, c = 0, True, N - 1
    while c > 0:
        if c == 6: c -= 1
        for r in (range(N - 1, -1, -1) if up else range(N)):
            for cc in (c, c - 1):
                if not fixed[r][cc]:
                    m[r][cc] = bits[i]
                    i += 1
        up, c = not up, c - 2
    best = None
    for k, f in enumerate(_MASKS):
        t = [[v ^ (not fixed[r][c] and f(r, c) == 0) for c, v in enumerate(row)] for r, row in enumerate(m)]
        rem = k << 10                      # level M is 00
        for s in range(4, -1, -1):
            if rem >> (s + 10) & 1: rem ^= 0x537 << s
        code = (k << 10 | rem) ^ 0x5412
        for j in range(15):
            v = code >> (14 - j) & 1
            for r, c in (fmt[j], fmt2[j]): t[r][c] = v
        p = _penalty(t)
        if best is None or p < best[0]: best = (p, t)
    return [[bool(v) for v in row] for row in best[1]]

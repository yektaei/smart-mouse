"""Security and protocol tests over real HTTPS, with a dummy input device. Run: py -3 tests/test_server.py"""
import asyncio, base64, json, os, ssl, struct, sys, tempfile, time
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import certs, server

PORT, IP = 18765, "127.0.0.1"


class Dummy:
    has_touch = True
    def __init__(self): self.log = []
    def size(self): return 1920, 1080
    def keepalive(self): pass
    def __getattr__(self, n): return lambda *a: self.log.append((n, *a))


class Grab:
    def grab(self, w, q, full):
        time.sleep(0.005)
        return struct.pack(">4H", w, 100, 0, 100) + b"x" * 5000


class WS:
    async def open(self, ctx, origin=f"https://{IP}:{PORT}", host=f"{IP}:{PORT}"):
        self.r, self.w = await asyncio.open_connection(IP, PORT, ssl=ctx)
        self.w.write(f"GET /ws HTTP/1.1\r\nHost: {host}\r\nOrigin: {origin}\r\nUpgrade: websocket\r\nSec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\n\r\n".encode())
        self.status = (await self.r.readuntil(b"\r\n\r\n")).split(b" ")[1]
        return self
    def send(self, *m, raw=None):
        d, k = raw if raw is not None else json.dumps(m).encode(), os.urandom(4)
        n = bytes([128 | len(d)]) if len(d) < 126 else struct.pack(">BH", 254, len(d))
        self.w.write(b"\x81" + n + k + bytes(c ^ k[i % 4] for i, c in enumerate(d)))
    async def get(self, t=3):
        async def one():
            a, n = await self.r.readexactly(2)
            if n == 126: n = struct.unpack(">H", await self.r.readexactly(2))[0]
            elif n == 127: n = struct.unpack(">Q", await self.r.readexactly(8))[0]
            d = await self.r.readexactly(n)
            return json.loads(d) if a & 15 == 1 else d
        try: return await asyncio.wait_for(one(), t)
        except (EOFError, ConnectionError): return None


async def main():
    tmp = tempfile.mkdtemp()
    ctx, fp = certs.context(IP, tmp)
    cli = ssl.create_default_context(cafile=os.path.join(tmp, f"cert-{IP}.pem"))   # full verification
    d, allow = Dummy(), [True]
    s = server.Server(d, tmp, Grab(), ask=lambda *a: asyncio.get_running_loop().call_later(0.05, lambda: s.answer(allow[0])))
    await s.start(IP, PORT, ctx)
    n = 0

    def ok(cond, what):
        nonlocal n
        n += 1
        print("PASS" if cond else "FAIL", what)
        if not cond: sys.exit(1)

    async def hello(token="", code=""):
        c = await WS().open(cli)
        c.send("hi", token, code, "Test <b>phone")
        return c, await c.get()

    c = await WS().open(cli, origin="https://evil.example")
    ok(c.status == b"403", "another web site cannot open the control link")
    c = await WS().open(cli, host="evil.example")
    ok(c.status == b"421", "wrong host name refused (DNS rebinding)")
    c = await WS().open(cli)
    c.send("m", 5, 5)
    ok(await c.get() is None and not d.log, "input before pairing closes the link and does nothing")
    c, m = await hello()
    ok(m == ["no", "pair"], "no code: refused")
    first = s.code
    for _ in range(5): c, m = await hello(code="AAAAAAAAAA")
    ok(m == ["no", "code"] and s.code != first, "five wrong codes: refused and the code is replaced")
    c, m = await hello(code=first)
    ok(m == ["no", "code"], "the replaced code no longer works")
    s.code_end = 0
    c, m = await hello(code=s.code)
    ok(m == ["no", "code"], "expired code refused")
    allow[0] = False
    c, m = await hello(code=s.code)
    ok(m == ["wait"] and await c.get() == ["no", "denied"] and not d.log, "Refuse on the laptop keeps the phone out")
    allow[0], used = True, s.code
    c, m = await hello(code=used)
    tok = await c.get()
    ok(tok[0] == "token" and (await c.get())[0] == "ok", "right code + Allow: connected")
    c2, m = await hello(code=used)
    ok(m == ["no", "code"], "a used code cannot be used again")
    with open(os.path.join(tmp, "phones.json")) as f: ok(tok[1] not in f.read(), "the phone's secret is not stored on the laptop, only its hash")
    c.send("x", "hello"); c.send("k", "enter"); c.send("k", "undo"); c.send("o", 1)
    await c.get()
    ok([x for x in d.log if x[0] in ("key", "text")] == [("key", "undo")], "typing is off until allowed; Undo works")
    s.set_allow(True, True)
    ok((await c.get())[3] is True, "phone is told when typing is allowed")
    c.send("x", "hé"); c.send("p", [[0.5, 0.5, 0.7, 10, -5, 3]]); c.send("o", 1); await c.get()
    ok(d.log[-2:] == [("text", "hé"), ("pen", .5, .5, .7, 10, -5, True, True, 0, 0)], "text and pen samples arrive unchanged")
    lat = []
    for _ in range(300):
        t = time.perf_counter(); c.send("p", [[.5, .5, .5, 0, 0, 3]] * 4); c.send("o", 1); await c.get(); lat.append((time.perf_counter() - t) * 1000)
    lat.sort()
    print(f"     program delay per message, encrypted, there and back: median {lat[150]:.2f} ms, 99 % under {lat[296]:.2f} ms")
    c.send("s", 1, 800)
    fr = [await c.get()]
    ok(struct.unpack(">4H", fr[0][:8]) == (800, 100, 0, 100), "screen picture arrives")
    try: extra = await c.get(0.3)
    except asyncio.TimeoutError: extra = "none"
    ok(extra == "none", "next picture waits until the phone has shown the last one")
    s.set_allow(False, False)
    c.send("a")
    got = [await c.get(), await c.get()]
    ok(["noscreen"] in got and got != [None, None], "screen sharing stops when switched off")
    d.log.clear()
    c2, m = await hello(token=tok[1])
    ok(m[0] == "ok" and await c.get() is None and ("release",) in d.log, "same phone reconnects without a code; old link closed and input released")
    d.log.clear(); c2.w.transport.abort(); await asyncio.sleep(0.2)
    ok(("release",) in d.log and s.active is None, "lost connection releases all buttons")
    c, _ = await hello(token=tok[1]); d.log.clear(); await asyncio.sleep(4.3)
    ok(("release",) in d.log and s.active is None, "silent phone is cut off after 4 s and input released")
    for bad in (b"{}", b"[", b'["p",[[0,0,0,0,0,NaN]]]', b'["m","a",1]', b'["p",5]', b"[" * 3000, b'["b",true,1]', b"\xff"):
        c, _ = await hello(token=tok[1]); d.log.clear(); c.send(raw=bad); r = await c.get()
        ok(r is None and all(x[0] == "release" for x in d.log), f"malformed message closes the link: {bad[:26]!r}")
    c, _ = await hello(token=tok[1]); d.log.clear(); s.pause(True)
    ok(await c.get() is None and (await hello(token=tok[1]))[1] == ["no", "paused"], "Stop cuts the phone off and keeps it out")
    s.pause(False); s.forget()
    ok((await hello(token=tok[1]))[1] == ["no", "pair"], "Forget phones cancels remembered phones")

    async def post(path, body=b"", sid="", origin=f"https://{IP}:{PORT}"):
        r, w = await asyncio.open_connection(IP, PORT, ssl=cli)
        w.write(f"POST {path} HTTP/1.1\r\nHost: {IP}:{PORT}\r\nOrigin: {origin}\r\nX-Session: {sid}\r\nContent-Length: {len(body)}\r\n\r\n".encode() + body)
        h = await r.readuntil(b"\r\n\r\n")
        ln = int(h.lower().split(b"content-length: ")[1].split(b"\r")[0])
        b = await r.readexactly(ln); w.close()
        return int(h.split(b" ")[1]), b
    ok((await post("/open", origin="https://evil.example"))[0] == 403, "fallback link refuses other web sites")
    sid = (await post("/open"))[1].decode()
    ok((await post("/in", b'["m",1,1]', "wrong"))[0] == 410, "fallback link needs its session secret")
    await post("/in", json.dumps(["hi", "", s.code, "iPhone"]).encode(), sid)
    got = [json.loads((await post("/out", b"", sid))[1])[0] for _ in range(3)]
    d.log.clear()
    st = (await post("/in", b'["m",3,4]\n["b",0,1]', sid))[0]
    ok(got == ["wait", "token", "ok"] and st == 204 and d.log == [("move", 3, 4), ("button", 0, True)], "fallback link pairs and controls")
    await s.stop()
    print(f"\nAll {n} checks passed.")

asyncio.run(main())

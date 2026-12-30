"""HTTPS + WebSocket server. A phone can do nothing until it has been paired and approved."""
import asyncio, base64, concurrent.futures, hashlib, hmac, json, math, os, secrets, socket, struct, time

HERE = os.path.dirname(os.path.abspath(__file__))
FILES = {"/": ("index.html", "text/html"), "/app.js": ("app.js", "text/javascript"), "/app.css": ("app.css", "text/css")}
ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"     # no I, O, 0, 1
CODE_LIFE, MAX_TRIES, REMEMBER = 300, 5, 30 * 86400
SAFE_KEYS = {"undo", "redo", "esc"}                # allowed without the typing permission
TYPE_KEYS = {"enter", "backspace", "tab", "left", "right", "up", "down", "pageup", "pagedown", "copy", "paste"}
LEVELS = [(1.0, 82), (0.8, 72), (0.6, 62), (0.45, 50), (0.3, 42)]


class Closed(Exception): pass


class Phones:
    """Remembered phones. Only a hash of each phone's secret is stored."""

    def __init__(self, path):
        self.path = path
        try:
            with open(path) as f: self.d = json.load(f)
        except (OSError, ValueError): self.d = {}

    def save(self):
        with open(self.path + ".new", "w") as f: json.dump(self.d, f)
        os.replace(self.path + ".new", self.path)

    @staticmethod
    def h(token): return hashlib.sha256(token.encode()).hexdigest()

    def add(self, name):
        token = secrets.token_urlsafe(32)
        self.d[self.h(token)] = {"name": name, "seen": time.time()}
        self.save()
        return token

    def check(self, token):
        e = self.d.get(self.h(token))
        if not e or time.time() - e["seen"] > REMEMBER: return None
        e["seen"] = time.time()
        self.save()
        return e["name"]

    def forget(self):
        self.d = {}
        self.save()


def num(v, lo, hi):
    if isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(v): raise ValueError("number")
    return min(max(v, lo), hi)


class Session:
    """One phone connection, over a WebSocket or (fallback) plain HTTPS requests."""

    def __init__(self, srv, peer, send):
        self.srv, self.peer, self._send = srv, peer, send
        self.name = self.dev = None
        self.heard, self.closed = time.monotonic(), False
        self.screen_task, self.ack, self.full = None, asyncio.Event(), True

    async def send(self, obj):
        if not self.closed: await self._send(obj if isinstance(obj, bytes) else json.dumps(obj))

    async def on_text(self, text):
        self.heard = time.monotonic()
        m = json.loads(text)
        if not isinstance(m, list) or not m or not isinstance(m[0], str): raise ValueError("message")
        if self.name is None: return await self.hello(m)
        if self.srv.active is not self: raise Closed
        self.act(m)
        if m[0] == "o": await self.send(["o", m[1] if len(m) > 1 and isinstance(m[1], (int, float)) else 0])

    async def hello(self, m):
        if m[0] != "hi" or len(m) != 4 or not all(isinstance(x, str) and len(x) <= 80 for x in m[1:]): raise ValueError("hello")
        srv, (_, token, code, label) = self.srv, m
        label = "".join(c for c in label if c.isalnum() or c in " .-_()")[:40].strip() or "Phone"
        if srv.paused: raise await self.refuse("paused")
        name, new = srv.phones.check(token) if token else None, False
        if name: dev = Phones.h(token)
        elif not code: raise await self.refuse("pair")
        else:
            if not srv.use_code(code): raise await self.refuse("code")
            await self.send(["wait"])
            if not await srv.ask(label, self.peer): raise await self.refuse("denied")
            if self.closed: raise Closed
            token, name = srv.phones.add(label), label
            dev, new = Phones.h(token), True
            await self.send(["token", token])
        old = srv.active
        if old and old is not self:
            if old.dev != dev and not new: raise await self.refuse("busy")
            old.close()
        self.name, self.dev, srv.active, self.heard = name, dev, self, time.monotonic()
        await self.send(["ok", *srv.features()])
        srv.notify("connected", name)

    async def refuse(self, why):
        await self.send(["no", why])
        return Closed()

    def act(self, m):
        b, k, a = self.srv.backend, m[0], m[1:]
        if k == "p":
            for x, y, pr, tx, ty, f in a[0][:256]:
                f = int(num(f, 0, 15))
                b.pen(num(x, 0, 1), num(y, 0, 1), num(pr, 0, 1), num(tx, -90, 90), num(ty, -90, 90),
                      bool(f & 1), bool(f & 2), f >> 2 & 1, f >> 3 & 1)
        elif k == "t":
            for i, x, y, s in a[0][:64]: b.touch(int(num(i, 0, 1e9)), num(x, 0, 1), num(y, 0, 1), int(num(s, 0, 3)))
        elif k == "m": b.move(num(a[0], -4000, 4000), num(a[1], -4000, 4000))
        elif k == "b": b.button(int(num(a[0], 0, 2)), bool(a[1]))
        elif k == "w": b.wheel(num(a[0], -2400, 2400), num(a[1], -2400, 2400))
        elif k == "k":
            if a[0] in SAFE_KEYS or (a[0] in TYPE_KEYS and self.srv.allow_keys): b.key(a[0])
        elif k == "x":
            if self.srv.allow_keys and isinstance(a[0], str): b.text(a[0][:500])
        elif k == "r": b.release()
        elif k == "a": self.ack.set()
        elif k == "s":
            self.full = True
            self.stop_screen()
            if a[0] and self.srv.can_see(): self.screen_task = asyncio.ensure_future(self.screen(int(num(a[1], 320, 3840))))

    def stop_screen(self):
        if self.screen_task: self.screen_task.cancel()
        self.screen_task = None

    async def screen(self, width):
        loop, level, good, still = asyncio.get_running_loop(), 0, 0, 0
        grab = self.srv.grabber
        try:
            while self.srv.can_see():
                scale, q = LEVELS[level]
                start = loop.time()
                full, self.full = self.full, False
                data = await loop.run_in_executor(self.srv.pool, grab.grab, max(320, int(width * scale)), q, full)
                if data is None:
                    if full: self.full = True
                    still += 1
                    await asyncio.sleep(0.012 if still < 60 else 0.04)
                    continue
                still = 0
                self.ack.clear()
                sent = loop.time()
                await self.send(data)
                await asyncio.wait_for(self.ack.wait(), 10)
                took = loop.time() - sent
                if len(data) > 25000:            # adapt the picture to the speed of the link
                    good = good + 1 if took < 0.045 else 0
                    if took > 0.13 and level < len(LEVELS) - 1: level += 1
                    elif good > 40 and level: level, good = level - 1, 0
                await asyncio.sleep(max(0, 0.016 - (loop.time() - start)))
            await self.send(["noscreen"])
        except (asyncio.CancelledError, Closed, ConnectionError): pass
        except asyncio.TimeoutError: self.close()
        except OSError: await self.send(["noscreen"])

    def close(self):
        if self.closed: return
        self.closed = True
        self.stop_screen()
        if self.srv.active is self:
            self.srv.active = None
            self.srv.backend.release()
            self.srv.notify("disconnected", self.name)
        self.on_close()

    def on_close(self): pass


class Server:
    def __init__(self, backend, folder, grabber=None, notify=lambda *a: None, ask=None):
        self.backend, self.grabber, self.notify = backend, grabber, notify
        self.phones = Phones(os.path.join(folder, "phones.json"))
        self._ask = ask
        self.asking = None
        self.active, self.paused = None, False
        self.allow_keys, self.allow_screen = False, True
        self.pool = concurrent.futures.ThreadPoolExecutor(1)
        self.sessions, self.conns, self.listener = {}, set(), None
        self.new_code()

    # --- pairing -----------------------------------------------------------
    def new_code(self):
        self.code, self.code_end, self.tries = "".join(secrets.choice(ALPHABET) for _ in range(10)), time.monotonic() + CODE_LIFE, 0
        self.notify("code", self.code)

    def use_code(self, given):
        if self.paused: return False
        if time.monotonic() > self.code_end:
            self.new_code()
            return False
        ok = hmac.compare_digest(given.upper().replace("-", "").replace(" ", "").encode(), self.code.encode())
        self.tries += 1
        if ok or self.tries >= MAX_TRIES: self.new_code()      # each code works once
        return ok

    async def ask(self, name, peer):
        if self.asking: return False
        self.asking = asyncio.get_running_loop().create_future()
        self._ask(name, peer)
        try: return await asyncio.wait_for(self.asking, 60)
        except asyncio.TimeoutError: return False
        finally:
            self.asking = None
            self.notify("ask-over", None)

    def answer(self, yes):
        if self.asking and not self.asking.done(): self.asking.set_result(yes)

    # --- switches used by the window ----------------------------------------
    def can_see(self): return bool(self.grabber and self.allow_screen)

    def features(self):
        w, h = self.backend.size()
        return w / h, self.can_see(), self.allow_keys, self.backend.has_touch

    def set_allow(self, keys, screen):
        self.allow_keys, self.allow_screen = keys, screen
        if self.active: asyncio.ensure_future(self._tell(self.active))

    async def _tell(self, s):
        try: await s.send(["f", *self.features()])
        except (ConnectionError, Closed): s.close()

    def disconnect(self):
        self.answer(False)
        for s in [self.active, *self.sessions.values()]:
            if s: s.close()

    def pause(self, on):
        self.paused = on
        if on: self.disconnect()

    def forget(self):
        self.phones.forget()
        self.disconnect()
        self.new_code()

    # --- network -------------------------------------------------------------
    async def start(self, ip, port, ssl):
        await self.stop()
        self.origin = f"{'https' if ssl else 'http'}://{ip}:{port}"
        self.listener = await asyncio.start_server(self.client, ip, port, ssl=ssl, limit=16384,
                                                   **({"ssl_handshake_timeout": 10} if ssl else {}))
        self.watch = asyncio.ensure_future(self.watchdog())

    async def stop(self):
        self.disconnect()
        if self.listener:
            self.watch.cancel()
            self.listener.close()
            self.listener = None
            for w in list(self.conns): w.close()

    async def watchdog(self):
        while True:
            await asyncio.sleep(0.05)
            now = time.monotonic()
            if now > self.code_end and not self.paused: self.new_code()
            for s in [self.active, *self.sessions.values()]:
                if s and now - s.heard > (4 if s.name else 75): s.close()     # phone went silent: let go of everything
            if self.active: self.backend.keepalive()

    async def client(self, r, w):
        if len(self.conns) >= 40: return w.close()
        self.conns.add(w)
        try:
            w.get_extra_info("socket").setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            while await self.request(r, w): pass
        except (OSError, EOFError, ValueError, TypeError, IndexError, KeyError, Closed, RecursionError,
                asyncio.TimeoutError, asyncio.LimitOverrunError): pass
        finally:
            self.conns.discard(w)
            w.close()

    def reply(self, w, status, body=b"", ctype="text/plain"):
        host = self.origin.split("//")[1]
        w.write((f"HTTP/1.1 {status}\r\nContent-Type: {ctype}; charset=utf-8\r\nContent-Length: {len(body)}\r\n"
                 "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n"
                 "Cross-Origin-Opener-Policy: same-origin\r\nCross-Origin-Resource-Policy: same-origin\r\n"
                 "Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; img-src blob: data:; "
                 f"connect-src 'self' wss://{host} ws://{host}; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n\r\n").encode() + body)

    async def request(self, r, w):
        head = await asyncio.wait_for(r.readuntil(b"\r\n\r\n"), 30)
        lines = head.decode("latin-1").split("\r\n")
        method, path, _ = lines[0].split(" ")
        h = {k.strip().lower(): v.strip() for k, _, v in (x.partition(":") for x in lines[1:] if x)}
        if "transfer-encoding" in h: raise ValueError("encoding")
        n = int(h.get("content-length", 0))
        if not 0 <= n <= 65536: raise ValueError("size")
        body = await asyncio.wait_for(r.readexactly(n), 10) if n else b""
        # Only our own page may talk to us, whatever other sites the phone has open.
        if self.origin.split("//")[1] != h.get("host"): return self.reply(w, "421 Misdirected Request")
        path = path.split("?")[0]
        if method == "GET" and path in FILES:
            name, ctype = FILES[path]
            with open(os.path.join(HERE, "web", name), "rb") as f: self.reply(w, "200 OK", f.read(), ctype)
        elif h.get("origin") != self.origin: self.reply(w, "403 Forbidden")
        elif method == "GET" and path == "/ws" and "sec-websocket-key" in h:
            await self.websocket(r, w, h["sec-websocket-key"])
            return False
        elif method == "POST" and path in ("/open", "/in", "/out"): await self.fallback(w, path, h, body)
        else: self.reply(w, "404 Not Found")
        await w.drain()
        return True

    async def websocket(self, r, w, key):
        acc = base64.b64encode(hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
        w.write(f"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {acc}\r\n\r\n".encode())

        def frame(op, d):
            n = len(d)
            w.write(bytes([128 | op]) + (bytes([n]) if n < 126 else struct.pack(">BH", 126, n) if n < 65536 else struct.pack(">BQ", 127, n)) + d)

        async def send(d):
            frame(*((2, d) if isinstance(d, bytes) else (1, d.encode())))
            await w.drain()

        s = Session(self, w.get_extra_info("peername")[0], send)
        s.on_close = w.close
        pending = None
        try:
            while True:
                a, n = await asyncio.wait_for(r.readexactly(2), 75)
                if not n & 128 or a & 0x70 or not a & 128: raise ValueError("frame")
                n &= 127
                if n == 126: n = struct.unpack(">H", await r.readexactly(2))[0]
                if n == 127 or n > 60000: raise ValueError("size")
                mask = await r.readexactly(4)
                d = await r.readexactly(n)
                d = (int.from_bytes(d, "big") ^ int.from_bytes((mask * (n // 4 + 1))[:n], "big")).to_bytes(n, "big") if n else b""
                op = a & 15
                if op == 8: break
                if op == 9: frame(10, d[:125])
                elif op == 1:
                    if s.name is None:           # keep reading while the laptop user decides
                        if pending and not pending.done(): raise ValueError("early")
                        if pending: pending.result()
                        if s.name is None:
                            pending = asyncio.ensure_future(self.first(s, d.decode()))
                            continue
                    await s.on_text(d.decode())
                elif op != 10: raise ValueError("opcode")
        finally:
            if pending and not pending.done(): pending.cancel()
            s.close()

    async def first(self, s, text):
        try: await s.on_text(text)
        except Closed: s.close()
        except (ValueError, ConnectionError): s.close()

    async def fallback(self, w, path, h, body):
        """For browsers that refuse WebSockets with a private certificate (some iPhones)."""
        if path == "/open":
            if len(self.sessions) >= 8: return self.reply(w, "503 Busy")
            q, sid = asyncio.Queue(64), secrets.token_urlsafe(24)
            s = Session(self, w.get_extra_info("peername")[0], q.put)
            s.queue, s.lock = q, asyncio.Lock()

            def gone():
                asyncio.get_running_loop().call_later(3, self.sessions.pop, sid, None)
            s.on_close = gone
            self.sessions[sid] = s
            return self.reply(w, "200 OK", sid.encode())
        s = self.sessions.get(h.get("x-session", ""))
        if not s: return self.reply(w, "410 Gone")
        if path == "/in":
            if s.closed: return self.reply(w, "410 Gone")
            try:
                async with s.lock:
                    for line in body.decode().split("\n"):
                        if s.name is None:
                            asyncio.ensure_future(self.first(s, line))
                            await asyncio.sleep(0)
                        else: await s.on_text(line)
            except (Closed, ValueError, TypeError, IndexError):
                s.close()
                return self.reply(w, "410 Gone")
            return self.reply(w, "204 No Content")
        try: d = s.queue.get_nowait() if s.closed else await asyncio.wait_for(s.queue.get(), 1.5)
        except asyncio.QueueEmpty: return self.reply(w, "410 Gone")
        except asyncio.TimeoutError: return self.reply(w, "204 No Content")
        if isinstance(d, bytes): self.reply(w, "200 OK", d, "application/octet-stream")
        else: self.reply(w, "200 OK", d.encode(), "application/json")

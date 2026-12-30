"use strict";
const $ = id => document.getElementById(id);
const store = { get(k, d) { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch { return d; } },
                set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch {} } };
const cfg = Object.assign({ speed: 1.4, scroll: 1, firm: 1, palm: true, mode: "draw" }, store.get("cfg", {}));
const stage = $("stage"), pic = $("picture"), ink = $("ink"), pctx = pic.getContext("2d", { alpha: false }), ictx = ink.getContext("2d");
let link = null, aspect = 16 / 9, canSee = false, canType = false, canTouch = false, mode = "pad", ready = false;
let W = 1, H = 1, dpr = 1, base = { x: 0, y: 0, w: 1, h: 1 }, view = { z: 1, x: 0.5, y: 0.5 }, looking = false, barrel = false, penSeen = false;

/* ---- link: WebSocket first, ordinary HTTPS requests if the browser refuses it ---- */
function wsLink(on) {
  const s = new WebSocket(location.origin.replace("http", "ws") + "/ws");
  s.binaryType = "arraybuffer";
  s.onopen = () => on.open();
  s.onmessage = e => on.data(e.data);
  s.onclose = () => on.close();
  return { kind: "direct", send: m => { if (s.readyState === 1) s.send(m); }, busy: () => s.bufferedAmount > 20000, close: () => s.close() };
}
function httpLink(on) {
  let sid = "", out = [], posting = false, dead = false;
  const end = () => { if (!dead) { dead = true; on.close(); } };
  const post = (path, body) => fetch(path, { method: "POST", body, headers: sid ? { "X-Session": sid } : {}, cache: "no-store" });
  async function flush() {
    if (posting || dead) return;
    posting = true;
    try { while (out.length && !dead) { const b = out.splice(0, 40).join("\n"); if (!(await post("/in", b)).ok) end(); } } catch { end(); }
    posting = false;
  }
  (async () => {
    try {
      const r = await post("/open"); if (!r.ok) return end();
      sid = await r.text(); on.open();
      while (!dead) {
        const a = await post("/out");
        if (a.status === 204) continue;
        if (!a.ok) return end();
        on.data(a.headers.get("content-type").includes("octet") ? await a.arrayBuffer() : await a.text());
      }
    } catch { end(); }
  })();
  return { kind: "compatible", send: m => { out.push(m); flush(); }, busy: () => out.length > 20, close: end };
}
const send = (...m) => { if (link) link.send(JSON.stringify(m)); };

let key = location.hash.slice(1), retry = 0, useHttp = store.get("http", false), refused = false, timer = 0;
if (key) history.replaceState(null, "", "/");
function phoneName() {
  const ua = navigator.userAgent, m = ua.match(/Android [\d.]+; ([^;)]+)/);
  return /iPhone/.test(ua) ? "iPhone" : /iPad/.test(ua) ? "iPad" : m && m[1].trim() !== "K" ? m[1].trim() : /Android/.test(ua) ? "Android phone" : "Browser";
}
function connect(code = "") {
  clearTimeout(timer);
  if (link) return;
  refused = false;
  let opened = false, mine;
  const on = {
    open() { opened = true; mine.send(JSON.stringify(["hi", store.get("token", ""), code, phoneName()])); },
    data(d) { if (mine === link) receive(d); },
    close() {
      if (mine !== link) return;
      link = null; ready = false; dropAll();
      if (!opened && !useHttp) { useHttp = true; return connect(code); }
      if (!opened) useHttp = false; else store.set("http", useHttp);
      if (refused) return;
      door("Connection lost. Reconnecting…"); $("again").hidden = false;
      if (!document.hidden) timer = setTimeout(connect, Math.min(4000, 300 * 2 ** retry++));
    } };
  mine = link = (useHttp ? httpLink : wsLink)(on);
}
function door(text, pair = false) { $("door").hidden = false; $("work").hidden = true; $("say").textContent = text; $("pair").hidden = !pair; $("again").hidden = true; }
const NO = { pair: ["Enter the code from the Smart-Mouse window, or scan it with the camera.", 1], code: ["That code is wrong or no longer valid. Use the code the laptop shows now.", 1],
  denied: ["The laptop did not allow this phone.", 1], busy: ["Another phone is connected to the laptop.", 0], paused: ["Phone access is stopped on the laptop.", 0] };
function receive(d) {
  if (typeof d !== "string") return picture(d);
  const [k, ...a] = JSON.parse(d);
  if (k === "ok") {
    ready = true; retry = 0; features(a);
    $("door").hidden = true; $("work").hidden = false;
    layout(); setMode(cfg.mode); awake();
  } else if (k === "f") { features(a); setMode(mode); }
  else if (k === "token") store.set("token", a[0]);
  else if (k === "wait") door("Now choose Allow on the laptop.");
  else if (k === "no") { refused = true; if (a[0] === "pair") store.set("token", ""); const [t, p] = NO[a[0]] || ["Refused.", 1]; door(t, !!p); $("again").hidden = !!p; }
  else if (k === "o") $("link").textContent = `Response time ${Math.round(performance.now() - a[0])} ms, ${link.kind} link`;
  else if (k === "noscreen") { canSee = false; if (mode === "screen") setMode("screen"); }
}
function features(a) { [aspect, canSee, canType, canTouch] = a; $("type").disabled = false; layout(); }
setInterval(() => { if (ready) send("o", performance.now()); }, 1000);

/* ---- layout ---- */
function layout() {
  const r = stage.getBoundingClientRect();
  if (!r.width) return;
  W = r.width; H = r.height; dpr = Math.min(devicePixelRatio || 1, 3);
  const m = 6, w = Math.min(W - 2 * m, (H - 2 * m) * aspect), h = w / aspect;
  base = { x: (W - w) / 2, y: (H - h) / 2, w, h };
  ink.width = W * dpr; ink.height = H * dpr; ink.style.width = W + "px"; ink.style.height = H + "px";
  place();
}
function box() {
  const z = mode === "pad" ? 1 : view.z, w = base.w * z, h = base.h * z;
  const fit = (size, total, c, o) => size <= total ? (total - size) / 2 : Math.min(o, Math.max(total - o - size, total / 2 - c * size));
  return { x: fit(w, W, view.x, 6), y: fit(h, H, view.y, 6), w, h };
}
function place() {
  const b = box();
  pic.style.width = b.w + "px"; pic.style.height = b.h + "px"; pic.style.transform = `translate(${b.x}px,${b.y}px)`;
}
addEventListener("resize", () => { layout(); if (ready && mode === "screen") askScreen(); });

const HINT = { pad: "Slide to move. Tap to click, two fingers to scroll, two-finger tap for right-click. Tap then hold to drag.",
  draw: "Draw here with the pen or a finger. The frame is the whole laptop screen; turn the phone sideways to make it larger.", screen: "" };
function setMode(m) {
  dropAll();
  mode = m; cfg.mode = m; store.set("cfg", cfg);
  for (const b of $("tabs").children) b.setAttribute("aria-selected", b.dataset.mode === m);
  $("buttons").hidden = m !== "pad"; $("barrel").hidden = m === "pad"; $("look").hidden = m === "pad";
  pic.hidden = m !== "screen" || !canSee;
  hint(m === "screen" && !canSee ? "The laptop is not sharing its screen. Turn on “Phone can see this screen” in the Smart-Mouse window (Windows only)." : HINT[m]);
  if (m === "pad") setLook(false);
  ictx.clearRect(0, 0, ink.width, ink.height); trail = []; redraw();
  place();
  if (m === "screen" && canSee) askScreen(); else send("s", 0, 0);
}
function hint(t) { $("hint").textContent = t; $("hint").classList.toggle("off", !t); }
function askScreen() { send("s", 1, Math.round(base.w * dpr * Math.min(view.z, 2))); }

/* ---- laptop picture ---- */
let queue = Promise.resolve();
function picture(buf) {
  queue = queue.then(async () => {
    const h = new DataView(buf), w = h.getUint16(0), hh = h.getUint16(2), y = h.getUint16(4), src = link;
    const blob = new Blob([new Uint8Array(buf, 8)], { type: "image/jpeg" });
    let img;
    if (self.createImageBitmap) img = await createImageBitmap(blob);
    else { img = new Image(); img.src = URL.createObjectURL(blob); await img.decode(); URL.revokeObjectURL(img.src); }
    if (pic.width !== w || pic.height !== hh) { pic.width = w; pic.height = hh; }
    pctx.drawImage(img, 0, y); if (img.close) img.close();
    if (src === link) send("a");
  }).catch(() => send("a"));
}

/* ---- local ink: shows the stroke on the phone at once, then fades ---- */
let trail = [], drawing = 0;
function mark(x, y, p, start) { trail.push({ x, y, p, start, t: performance.now() }); if (!drawing) drawing = requestAnimationFrame(redraw); }
function redraw() {
  drawing = 0;
  ictx.setTransform(dpr, 0, 0, dpr, 0, 0); ictx.clearRect(0, 0, W, H);
  if (mode === "draw") {
    const b = box(); ictx.strokeStyle = "#343d48"; ictx.lineWidth = 1; ictx.strokeRect(b.x, b.y, b.w, b.h);
  }
  const now = performance.now(), life = mode === "draw" ? 2500 : 0;
  trail = trail.filter(q => now - q.t < life);
  ictx.lineCap = "round"; ictx.strokeStyle = "#7db4ff";
  for (let i = 1; i < trail.length; i++) {
    const a = trail[i - 1], c = trail[i]; if (c.start) continue;
    ictx.globalAlpha = 1 - (now - c.t) / life; ictx.lineWidth = 1 + c.p * 5;
    ictx.beginPath(); ictx.moveTo(a.x, a.y); ictx.lineTo(c.x, c.y); ictx.stroke();
  }
  ictx.globalAlpha = 1;
  if (trail.length) drawing = requestAnimationFrame(redraw);
}

/* ---- pointer input ---- */
let origin = { left: 0, top: 0 }, penId = null, penDown = false, penLast = null, penTime = 0;
const fingers = new Map();
const clamp = v => Math.min(1, Math.max(0, v)), r5 = v => Math.round(v * 1e5) / 1e5;
function norm(e) {
  const b = box();
  return [r5(clamp((e.clientX - origin.left - b.x) / b.w)), r5(clamp((e.clientY - origin.top - b.y) / b.h))];
}
function sample(e, down) {
  const [x, y] = norm(e), pen = e.pointerType === "pen";
  const p = !down ? 0 : pen ? Math.min(1, Math.pow(e.pressure || 0.001, cfg.firm)) : 0.5;
  const erase = !!(e.buttons & 32) || e.button === 5, side = barrel || !!(e.buttons & 2);
  return [x, y, Math.round(p * 1000) / 1000, Math.round(e.tiltX || 0), Math.round(e.tiltY || 0), (down ? 1 : 0) | 2 | (side ? 4 : 0) | (erase ? 8 : 0)];
}
function events(e) { const c = e.getCoalescedEvents ? e.getCoalescedEvents() : []; return c.length ? c : [e]; }
function strokes(e, down, start) {
  const list = (start ? [e] : events(e)).map(q => { if (down) mark(q.clientX - origin.left, q.clientY - origin.top, sample(q, 1)[2], start); return sample(q, down); });
  if (!down && link && link.busy()) return;
  penLast = list[list.length - 1]; send("p", list);
}
function penOff() { if (penLast) send("p", [[penLast[0], penLast[1], 0, 0, 0, 0]]); penLast = null; penDown = false; penId = null; }
function dropAll() {
  if (ready) send("r");
  penId = null; penDown = false; penLast = null; fingers.clear(); pad.clear(); padHeld = false; cancelAnimationFrame(glide);
  for (const b of document.querySelectorAll(".held")) b.classList.remove("held");
}
const isPenInput = e => e.pointerType === "pen" || mode === "draw" || !canTouch || barrel;

function down(e) {
  if (e.target.closest("button")) return;
  e.preventDefault();
  const r = stage.getBoundingClientRect(); origin = r;
  try { stage.setPointerCapture(e.pointerId); } catch {}
  $("hint").classList.add("off");
  if (looking) return lookDown(e);
  if (mode === "pad") return padDown(e);
  if (e.pointerType === "pen" && !penSeen) { penSeen = true; }
  if (e.pointerType === "pen") { for (const id of fingers.keys()) send("t", [[id, 0, 0, 3]]); fingers.clear(); if (penDown && penId !== e.pointerId) penOff(); }
  else if (cfg.palm && penSeen && (mode === "draw" || penLast || performance.now() - penTime < 600)) return;
  if (isPenInput(e)) {
    if (penDown) return;
    penId = e.pointerId; penDown = true; strokes(e, true, true);
  } else { const [x, y] = norm(e); fingers.set(e.pointerId, 1); send("t", [[e.pointerId, x, y, 1]]); }
}
function move(e) {
  if (looking) return lookMove(e);
  if (mode === "pad") return padMove(e);
  if (e.pointerType === "pen") penTime = performance.now();
  if (penDown ? e.pointerId === penId : e.pointerType === "pen") {
    if (!penDown) { origin = stage.getBoundingClientRect(); if (e.target.closest && e.target.closest("button")) return; }
    strokes(e, penDown, false);
  } else if (fingers.has(e.pointerId)) { const [x, y] = norm(e); send("t", [[e.pointerId, x, y, 2]]); }
}
function up(e) {
  if (looking) return lookUp(e);
  if (mode === "pad") return padUp(e);
  if (penDown && e.pointerId === penId) {
    const s = sample(e, false); if (e.pointerType !== "pen") s[5] = 0;
    send("p", [s]); penDown = false; penId = null; penLast = e.pointerType === "pen" ? s : null; penTime = performance.now();
    if (barrel) setBarrel(false);
  } else if (fingers.delete(e.pointerId)) { const [x, y] = norm(e); send("t", [[e.pointerId, x, y, e.type === "pointercancel" ? 3 : 0]]); }
}
const raw = "onpointerrawupdate" in window && isSecureContext ? "pointerrawupdate" : "pointermove";
stage.addEventListener("pointerdown", down);
stage.addEventListener(raw, move);
stage.addEventListener("pointerup", up);
stage.addEventListener("pointercancel", up);
stage.addEventListener("pointerleave", e => { if (e.pointerType === "pen" && !penDown && mode !== "pad") penOff(); });
for (const t of ["touchstart", "touchmove", "contextmenu"]) stage.addEventListener(t, e => { if (!e.target.closest("button")) e.preventDefault(); }, { passive: false });

/* ---- zoom: pinch and drag move the view on the phone only ---- */
const eyes = new Map();
function lookDown(e) { eyes.set(e.pointerId, [e.clientX, e.clientY]); }
function lookMove(e) {
  if (!eyes.has(e.pointerId)) return;
  const old = [...eyes.values()].map(p => [...p]); eyes.set(e.pointerId, [e.clientX, e.clientY]);
  const now = [...eyes.values()].slice(0, 2), was = old.slice(0, 2), mid = l => [l.reduce((s, p) => s + p[0], 0) / l.length, l.reduce((s, p) => s + p[1], 0) / l.length];
  const a = mid(was), c = mid(now), b = box(), fx = (a[0] - origin.left - b.x) / b.w, fy = (a[1] - origin.top - b.y) / b.h;
  if (now.length === 2) {
    const d = l => Math.hypot(l[0][0] - l[1][0], l[0][1] - l[1][1]) || 1;
    view.z = Math.min(6, Math.max(1, view.z * d(now) / d(was)));
  }
  const w = base.w * view.z, h = base.h * view.z;
  view.x = clamp(fx + (W / 2 - (c[0] - origin.left)) / w); view.y = clamp(fy + (H / 2 - (c[1] - origin.top)) / h);
  place(); redraw();
}
function lookUp(e) { eyes.delete(e.pointerId); if (!eyes.size && mode === "screen" && canSee) askScreen(); }
function setLook(on) {
  if (on) dropAll();
  looking = on; eyes.clear(); $("look").setAttribute("aria-pressed", on);
  if (on && view.z === 1) { view.z = 2; place(); redraw(); if (mode === "screen" && canSee) askScreen(); }
  if (mode !== "pad") hint(on ? "Pinch to zoom, drag to move. Press Zoom again to work." : "");
}
$("look").onclick = () => setLook(!looking);

/* ---- touchpad ---- */
const pad = new Map();
let padStart = 0, padMoved = 0, padMax = 0, padHeld = false, lastTap = 0, glide = 0, vel = [0, 0], lastMove = 0;
function padDown(e) {
  cancelAnimationFrame(glide);
  const now = performance.now();
  if (!pad.size) { padStart = now; padMoved = 0; padMax = 0; vel = [0, 0]; if (now - lastTap < 260) { padHeld = true; send("b", 0, 1); } }
  pad.set(e.pointerId, [e.clientX, e.clientY]); padMax = Math.max(padMax, pad.size);
}
function padMove(e) {
  const p = pad.get(e.pointerId); if (!p) return;
  const dx = e.clientX - p[0], dy = e.clientY - p[1], now = performance.now(), dt = Math.max(4, now - lastMove); lastMove = now;
  p[0] = e.clientX; p[1] = e.clientY; padMoved += Math.hypot(dx, dy);
  if (padMoved < 4) return;
  if (pad.size === 1 && padMax === 1) {
    const g = cfg.speed * Math.min(3, 0.8 + Math.hypot(dx, dy) / dt * 0.9);      // slow = precise, fast = far
    send("m", Math.round(dx * g * 100) / 100, Math.round(dy * g * 100) / 100);
  } else if (pad.size === 2) {
    const k = 1.6 * cfg.scroll, w = [-dx * k, dy * k];
    vel = [vel[0] * 0.7 + w[0] / dt * 0.6, vel[1] * 0.7 + w[1] / dt * 0.6]; send("w", ...w);
  }
}
function padUp(e) {
  if (!pad.delete(e.pointerId)) return;
  if (pad.size) return;
  const now = performance.now(), tap = now - padStart < 220 && padMoved < 10 && e.type === "pointerup";
  if (padHeld) { padHeld = false; send("b", 0, 0); lastTap = 0; }
  else if (tap) { const b = Math.min(padMax, 3) - 1; send("b", b, 1); send("b", b, 0); lastTap = b ? 0 : now; }
  else if (padMax === 2 && now - lastMove < 60) {
    let t = now; const run = n => { const dt = Math.min(40, n - t); t = n; vel = vel.map(v => v * Math.exp(-dt / 280)); if (Math.hypot(...vel) < 0.05 || !ready) return; send("w", vel[0] * dt, vel[1] * dt); glide = requestAnimationFrame(run); };
    glide = requestAnimationFrame(run);
  }
}
for (const b of $("buttons").children) {
  const n = +b.dataset.b, set = on => e => { e.preventDefault(); if (on === b.classList.contains("held")) return; b.classList.toggle("held", on); send("b", n, on ? 1 : 0); };
  b.addEventListener("pointerdown", set(true)); b.addEventListener("pointerup", set(false)); b.addEventListener("pointercancel", set(false));
}

/* ---- buttons ---- */
function setBarrel(on) { barrel = on; $("barrel").setAttribute("aria-pressed", on); }
$("barrel").onclick = () => setBarrel(!barrel);
$("undo").onclick = () => send("k", "undo"); $("redo").onclick = () => send("k", "redo");
for (const b of $("tabs").children) b.onclick = () => setMode(b.dataset.mode);
$("type").onclick = () => {
  if (!canType) { hint("Turn on “Phone can type” in the Smart-Mouse window on the laptop first."); return; }
  $("typing").hidden = !$("typing").hidden; if (!$("typing").hidden) $("text").focus(); layout(); redraw();
};
$("typing").onsubmit = e => { e.preventDefault(); if ($("text").value) send("x", $("text").value); $("text").value = ""; };
for (const b of $("keys").children) b.onclick = () => send("k", b.dataset.k);
for (const id of ["speed", "scroll", "firm"]) { $(id).value = cfg[id]; $(id).oninput = () => { cfg[id] = +$(id).value; store.set("cfg", cfg); }; }
$("palm").checked = cfg.palm; $("palm").onchange = () => { cfg.palm = $("palm").checked; store.set("cfg", cfg); };
$("more").onclick = () => $("settings").showModal();
$("shut").onclick = () => $("settings").close();
$("full").hidden = !document.documentElement.requestFullscreen;
$("full").onclick = async () => { $("settings").close(); try { document.fullscreenElement ? await document.exitFullscreen() : await document.documentElement.requestFullscreen({ navigationUI: "hide" }); } catch {} };
function leave(text) { refused = true; const l = link; dropAll(); link = null; ready = false; if (l) l.close(); door(text); $("again").hidden = false; }
$("bye").onclick = () => { $("settings").close(); setTimeout(() => leave("Disconnected."), 50); };
$("pair").onsubmit = e => { e.preventDefault(); if ($("code").value.trim()) connect($("code").value.trim()); };
$("again").onclick = () => { retry = 0; door("Connecting to the laptop…"); connect(); };

/* ---- phone sleep: let go when hidden, come back when shown ---- */
let lock = null;
async function awake() { try { lock = await navigator.wakeLock.request("screen"); } catch {} }
document.addEventListener("visibilitychange", () => {
  if (document.hidden) { if (ready) { dropAll(); send("s", 0, 0); } }
  else { if (ready) { awake(); setMode(mode); } else if (!link && !refused) connect(); }
});
connect(key); key = "";

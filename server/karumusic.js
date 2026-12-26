// Karu Music, the web app (karumusic.html): the same app as android/music, for iPhones and any browser.
// The server keeps the queue and learns (musiclite.py, /lite/v1/*); this page plays the song it says, and tells it
// what happened (skip, ended, like...). Library text only ever goes in as text (h() below), never as HTML.
"use strict";
const $ = s => document.querySelector(s);
const IOS = /iP(hone|ad|od)/.test(navigator.userAgent) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
const STANDALONE = matchMedia("(display-mode: standalone)").matches || navigator.standalone === true;
const store = {
  get(k, d) { try { const v = localStorage.getItem("km_" + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem("km_" + k, JSON.stringify(v)); } catch (e) {} },
  del(k) { try { localStorage.removeItem("km_" + k); } catch (e) {} },
};

// ---------------------------------------------------------------- building blocks
function h(tag, props, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k === "class") e.className = v;
    else if (k.startsWith("on")) e.addEventListener(k.slice(2), v);
    else if (k === "style") e.style.cssText = v;
    else e.setAttribute(k, v === true ? "" : v);
  }
  for (const c of kids.flat()) if (c != null && c !== false) e.append(c instanceof Node ? c : document.createTextNode(String(c)));
  return e;
}
const P = 'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"';
const F = 'fill="currentColor"';
const ICONS = {   // our own constants: the only markup that goes in as HTML
  play: `<path ${F} d="M8 5l11 7-11 7z"/>`, pause: `<rect ${F} x="6" y="5" width="4" height="14" rx="1.2"/><rect ${F} x="14" y="5" width="4" height="14" rx="1.2"/>`,
  next: `<path ${F} d="M5 6l10 6-10 6z"/><rect ${F} x="16" y="6" width="2.5" height="12" rx="1"/>`, prev: `<path ${F} d="M19 6L9 12l10 6z"/><rect ${F} x="5.5" y="6" width="2.5" height="12" rx="1"/>`,
  heart: `<path ${P} d="M12 20C5 15 2.5 11.5 4.3 7.8 6.2 4.6 10.2 5 12 8.2c1.8-3.2 5.8-3.6 7.7-.4C21.5 11.5 19 15 12 20z"/>`,
  heartOn: `<path ${F} d="M12 20C5 15 2.5 11.5 4.3 7.8 6.2 4.6 10.2 5 12 8.2c1.8-3.2 5.8-3.6 7.7-.4C21.5 11.5 19 15 12 20z"/>`,
  less: `<circle ${P} cx="12" cy="12" r="8.5"/><path ${P} d="M8 12h8"/>`,
  shuffle: `<path ${P} d="M3 7h4c4 0 6 10 10 10h4M3 17h4c4 0 6-10 10-10h4M18.5 4.5L21 7l-2.5 2.5M18.5 14.5L21 17l-2.5 2.5"/>`,
  lyrics: `<path ${P} d="M5 5h14a1 1 0 011 1v9a1 1 0 01-1 1h-8l-4 3.5V16H5a1 1 0 01-1-1V6a1 1 0 011-1zM8 9h8M8 12.5h5"/>`,
  queue: `<path ${P} d="M4 6h16M4 11h16M4 16h8"/><path ${F} d="M15 14l5 3-5 3z"/>`,
  visual: `<path ${P} d="M12 3q1 8 9 9-8 1-9 9-1-8-9-9 8-1 9-9z"/><circle ${P} cx="19" cy="5" r="1.2"/>`,
  sound: `<path ${P} d="M6 4v16M12 4v16M18 4v16"/><circle ${F} cx="6" cy="14" r="2.4"/><circle ${F} cx="12" cy="8" r="2.4"/><circle ${F} cx="18" cy="15" r="2.4"/>`,
  more: `<circle ${F} cx="5" cy="12" r="1.8"/><circle ${F} cx="12" cy="12" r="1.8"/><circle ${F} cx="19" cy="12" r="1.8"/>`,
  down: `<path ${P} d="M6 9l6 6 6-6"/>`, back: `<path ${P} d="M15 5l-7 7 7 7"/>`, search: `<circle ${P} cx="10.5" cy="10.5" r="6.5"/><path ${P} d="M15.5 15.5L20 20"/>`,
  home: `<path ${P} d="M4 11l8-7 8 7M6 9.5V20h12V9.5M10 20v-6h4v6"/>`, library: `<path ${P} d="M5 4v16M9.5 4v16M14 5l5 14.5"/>`,
  list: `<path ${P} d="M4 6h12M4 11h12M4 16h6M19 17V9l2.5 1"/><circle ${F} cx="16.8" cy="17.5" r="2.3"/>`,
  user: `<circle ${P} cx="12" cy="8" r="4"/><path ${P} d="M4 20.5c1-5.5 15-5.5 16 0"/>`,
  radio: `<circle ${F} cx="12" cy="12" r="2.2"/><path ${P} d="M8.1 8.1a5.5 5.5 0 000 7.8M15.9 8.1a5.5 5.5 0 010 7.8M5.3 5.3a9.5 9.5 0 000 13.4M18.7 5.3a9.5 9.5 0 010 13.4"/>`,
  plus: `<path ${P} d="M12 5v14M5 12h14"/>`, moon: `<path ${P} d="M19.5 14.5A8 8 0 019.5 4.5a8 8 0 1010 10z"/>`,
  share: `<circle ${P} cx="18" cy="5.5" r="2.5"/><circle ${P} cx="6" cy="12" r="2.5"/><circle ${P} cx="18" cy="18.5" r="2.5"/><path ${P} d="M8.2 10.8l7.6-4.1M8.2 13.2l7.6 4.1"/>`,
  close: `<path ${P} d="M6 6l12 12M18 6L6 18"/>`, check: `<path ${P} d="M5 12.5l5 5 9-10.5"/>`, mix: `<circle ${P} cx="9" cy="12" r="6"/><circle ${P} cx="15" cy="12" r="6"/>`,
  iosshare: `<path ${P} d="M12 3v12M8 7l4-4 4 4M7 10H5v11h14V10h-2"/>`,
  disc: `<circle ${P} cx="12" cy="12" r="8.5"/><circle ${P} cx="12" cy="12" r="2.5"/>`,
  bell: `<path ${P} d="M6 16V11a6 6 0 0112 0v5l1.5 2h-15zM10 20.5a2.2 2.2 0 004 0"/>`,
  save: `<path ${P} d="M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19.5h14"/>`, saved: `<path ${P} d="M5 12.5l4.5 4.5L19 7.5M5 20h14"/>`,
  idea: `<path ${P} d="M9 17h6M10 20.5h4M12 3a6 6 0 00-3.5 10.9V17h7v-3.1A6 6 0 0012 3z"/>`,
  upload: `<path ${P} d="M12 16V5M7.5 9.5L12 5l4.5 4.5M5 19.5h14"/>`, people: `<circle ${P} cx="9" cy="8.5" r="3.2"/><circle ${P} cx="16.5" cy="9.5" r="2.6"/><path ${P} d="M3 19.5c.8-4.3 11.2-4.3 12 0M14.5 15.2c3-.6 6 .7 6.5 4.3"/>`,
  fade: `<path ${P} d="M3 17c5 0 6-10 11-10M10 17c5 0 6-10 11-10"/>`,
  spark: `<path ${P} d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM18.5 15.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z"/>`,
  chart: `<path ${P} d="M5 20V12M10 20V6M15 20v-9M20 20V9"/>`,
};
function icon(name) { const s = document.createElementNS("http://www.w3.org/2000/svg", "svg"); s.setAttribute("viewBox", "0 0 24 24"); s.innerHTML = ICONS[name]; return s; }
function setIcon(el, name) { el.replaceChildren(icon(name)); }
const mmss = s => { s = Math.max(0, Math.floor(s || 0)); return Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0"); };
const media = p => (p || "").startsWith("/music/media/") ? "/lite/media/" + p.slice(13) : (p || "");
// Songs come as smaller files (128 kbps) unless "Full quality" is chosen (You → Sound quality)
const fullQuality = () => store.get("quality", "small") === "full";
const stream = p => media(p) + (p && !fullQuality() ? "&br=128" : "");
const initial = s => (s || "?").trim().charAt(0).toUpperCase() || "?";
function img(src, cls) {
  const i = h("img", { alt: "", loading: "lazy", decoding: "async", class: cls });
  if (src) { i.addEventListener("load", () => i.classList.add("in")); i.addEventListener("error", () => i.remove()); i.src = media(src); }
  return i;
}
function snack(s) {
  const n = $("#snack"); n.textContent = s; n.classList.add("on");
  clearTimeout(snack.t); snack.t = setTimeout(() => n.classList.remove("on"), 2100);
}

// ---------------------------------------------------------------- the server
let TOKEN = window.KM_HOUSE ? KM_HOUSE.token : store.get("token", "");   // KM_HOUSE: the dashboard's Karu Music (karumusic-house.js)
async function api(path, opt = {}) {
  const r = await fetch(path, { ...opt, headers: { "X-Token": TOKEN, ...(window.KM_HOUSE ? { "X-House": "1" } : {}), ...(opt.body ? { "Content-Type": "application/json" } : {}) }, cache: "no-store" });
  let d = {}; try { d = await r.json(); } catch (e) {}
  if (r.status === 401) { const m = String(d.detail || ""); throw new Error(m.includes("internet") ? m : "This invite isn't accepted any more. Ask for a new one."); }
  if (r.status === 429) throw new Error("Too many wrong keys from this network. Try again in an hour.");
  if (!r.ok) throw new Error(d.detail || "The server said " + r.status);
  return d;
}
const post = (path, body, method = "POST") => api(path, { method, body: body ? JSON.stringify(body) : undefined });

// ---------------------------------------------------------------- the player engine
const au = $("#au");
let S = null, loaded = "", wantPlay = false, retries = 0, unlocked = false, sleepAt = 0, sleepEnd = false;
let inEl = null;     // the song whose sound is in the element (its loudness sets the volume)
let TOG = null;      // listening along with this person (their name), or null
let Local = null;    // playing what's kept on this device: {name, songs, i}
const track = () => S && S.track;
const keyOf = st => st && st.track ? st.seq + ":" + st.track.id : "";
const playing = () => !au.paused && !au.ended && loaded !== "" && au.src && !isSilence();

// iPhones only let a page play sound from a tap: the first tap plays a moment of silence, and the element may play from then on
let failing = "", resumeAt = 0;   // id of the song whose link is being retried
let SILENCE = "";
const isSilence = () => SILENCE !== "" && au.src === SILENCE;
function silence() {
  const n = 800, b = new ArrayBuffer(44 + n * 2), v = new DataView(b), w = (o, s) => { for (let i = 0; i < s.length; i++) v.setUint8(o + i, s.charCodeAt(i)); };
  w(0, "RIFF"); v.setUint32(4, 36 + n * 2, true); w(8, "WAVE"); w(12, "fmt "); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true);
  v.setUint32(24, 8000, true); v.setUint32(28, 16000, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true); w(36, "data"); v.setUint32(40, n * 2, true);
  return SILENCE = URL.createObjectURL(new Blob([b], { type: "audio/wav" }));
}
function unlock() {
  if (unlocked) return; unlocked = true;
  if (!loaded) { au.src = silence(); au.play().then(() => au.pause()).catch(() => {}); }
  Engine.resume();
}
document.addEventListener("pointerdown", unlock, { capture: true });

async function cmd(name, extra = {}, start = false) {
  if (Local) {
    if (["next", "ended", "prev", "down", "dislike", "skip"].includes(name)) return localStep(name);
    if (["love", "unlike"].includes(name)) { snack("Likes work when the music comes from the server"); return; }
    Local = null;   // anything else: back to the server's queue
  }
  if (TOG && !["love", "unlike", "ended"].includes(name)) { TOG = null; note(""); }
  if (start || ["next", "prev", "down", "skip", "dislike", "radio", "radio_karu"].includes(name)) wantPlay = true;
  if (name === "next" || (name === "ended" && wantPlay)) playEarly();
  try { const r = await post("/lite/v1/cmd", { cmd: name, ...extra }); apply(r.state, start); return r; }
  catch (e) { snack(e.message); }
}
async function fetchState(play) {
  if (Local) return;
  try { apply(await api("/lite/v1/state"), play); } catch (e) { note(e.message); }
}
function apply(st, play) {
  if (!st) return;
  S = st;
  const t = st.track, k = keyOf(st);
  if (t && k !== loaded && loaded === "early:" + t.id) loaded = k;   // already playing it (playEarly)
  if (t && k !== loaded && (wantPlay || play)) {
    loaded = k; if (t.id !== failing) { retries = 0; resumeAt = 0; } inEl = t; Vol.fadeIn(0); au.src = Ahead.url(t.id) || stream(t.stream);
    if (resumeAt) { const at = resumeAt; resumeAt = 0; au.addEventListener("loadedmetadata", () => { try { au.currentTime = at; } catch (e) {} }, { once: true }); }
    au.play().catch(() => render());
  }
  Ahead.want((st.upnext || []).slice(0, 2));
  render();
}

// The next two songs, downloaded while this one plays and kept in memory, so a skip or the end of a song starts the
// next at once instead of waiting on the internet (Android's Karu Music saves them to the phone the same way).
const Ahead = {
  got: new Map(),       // id -> blob: URL
  busy: false, queue: [], held: new Set(),   // held: blob URLs a crossfade's tail still plays
  url(id) { return this.got.get(id) || ""; },
  clear() { for (const [id, u] of this.got) if (au.src !== u && !this.held.has(u)) { URL.revokeObjectURL(u); this.got.delete(id); } },
  want(songs) {
    const keep = new Set([...songs.map(u => u.id), S && S.track && S.track.id]);
    for (const [id, u] of this.got) if (!keep.has(id) && au.src !== u && !this.held.has(u)) { URL.revokeObjectURL(u); this.got.delete(id); }
    this.queue = songs.filter(u => u.id && u.stream && !this.got.has(u.id));
    if (loaded && !isSilence() && au.readyState >= 3) this.run();   // only once a song plays: the one starting comes first
    else if (!this.waiting) { this.waiting = true; au.addEventListener("playing", () => { this.waiting = false; this.run(); }, { once: true }); }
  },
  async run() {
    if (this.busy) return;
    this.busy = true;
    try {
      while (this.queue.length) {
        const u = this.queue.shift();
        if (this.got.has(u.id)) continue;
        const r = await fetch(stream(u.stream));
        if (!r.ok) break;
        const b = await r.blob();
        if (b.size) this.got.set(u.id, URL.createObjectURL(b));
      }
    } catch (e) { /* no signal: they stream as usual */ }
    this.busy = false;
  },
};
function playEarly() {
  const u = S && (S.upnext || [])[0], src = u && Ahead.url(u.id);
  if (!src) return;
  loaded = "early:" + u.id; retries = 0; inEl = u; Vol.fadeIn(Vol.take()); au.src = src; au.play().catch(() => render());
}
function toggle() {
  if (window.KM_HOUSE && KM_HOUSE.toggle()) return;   // the house player: play/pause is the server's
  if (playing()) { au.pause(); wantPlay = false; }
  else if (loaded && keyOf(S) === loaded && !au.ended && au.src && !isSilence()) { wantPlay = true; au.play().catch(e => snack("Tap play again")); }
  else if (Local) { wantPlay = true; localPlay(); }
  else { wantPlay = true; if (track()) apply(S, true); else fetchState(true); }
}
function prev() { if (au.currentTime > 5) au.currentTime = 0; else cmd("prev"); }

// ---------------------------------------------------------------- even volume and crossfade (You → Playback)
// Each song's loudness (ReplayGain, measured on the server) sets its volume, so one song isn't much louder than the
// next. Crossfade: the end of a song goes on in a second player, fading out, while the next one fades in (only when
// the next is already downloaded; never between songs of the same album). iPhones don't let a page change the
// volume: there even volume needs the sound engine, and there's no crossfade.
const evenOn = () => store.get("even", true);
const fadeS = () => IOS ? 0 : store.get("xfade", 0);
const Vol = {
  k: 1, pending: 0, timer: 0, tail: null,
  take() { const n = this.pending; this.pending = 0; return n; },
  lin(t) {   // the song's gain, as a factor (6 dB above ReplayGain's reference: most songs come down a little)
    if (!evenOn() || !t || t.gain == null) return 1;
    let g = Math.pow(10, (t.gain + 6) / 20);
    if (t.peak) g = Math.min(g, 1 / t.peak);
    return Math.max(0.05, Math.min(2, g));
  },
  set() {
    const g = this.lin(inEl), hk = window.KM_HOUSE ? KM_HOUSE.gain() : 1;   // the house player's volume (and Karu speaking)
    try {
      if (Engine.lvl) { Engine.lvl.gain.value = g; au.volume = Math.max(0, Math.min(1, this.k * hk)); }
      else au.volume = Math.max(0, Math.min(1, Math.min(1, g) * this.k * hk));
    } catch (e) {}
  },
  fadeIn(secs) {
    clearInterval(this.timer);
    if (!secs) { this.k = 1; this.set(); return; }
    this.k = 0; this.set(); const t0 = Date.now();
    this.timer = setInterval(() => { const x = Math.min(1, (Date.now() - t0) / (secs * 1000)); this.k = x * x * (3 - 2 * x); this.set(); if (x >= 1) clearInterval(this.timer); }, 50);
  },
  maybeCross() {
    const n = fadeS();
    if (!n || this.tail || !wantPlay || sleepEnd || sleepAt || TOG || isSilence() || !inEl) return;
    const d = au.duration; if (!d || !isFinite(d) || d < n * 4 || d - au.currentTime > n) return;
    const nx = Local ? Local.songs[Local.i + 1] : S && (S.upnext || [])[0];
    if (!nx || (!Local && !Ahead.url(nx.id))) return;
    if (inEl.album && nx.album === inEl.album) return;   // an album: as it was made
    const src = au.currentSrc || au.src, at = au.currentTime, v0 = au.volume, tail = new Audio();
    this.tail = tail; Ahead.held.add(src);
    tail.src = src; tail.volume = v0;
    tail.addEventListener("loadedmetadata", () => { try { tail.currentTime = at + 0.15; } catch (e) {} tail.play().catch(() => {}); }, { once: true });
    const t0 = Date.now(), fade = setInterval(() => {
      const x = Math.min(1, (Date.now() - t0) / (n * 1000)); tail.volume = Math.max(0, v0 * (1 - x));
      if (x >= 1 || tail.ended) { clearInterval(fade); tail.pause(); tail.removeAttribute("src"); tail.load(); Ahead.held.delete(src); if (this.tail === tail) this.tail = null; }
    }, 50);
    this.pending = n;
    if (Local) localStep("ended"); else cmd("ended", { seq: S ? S.seq : 0 });   // the next one starts now, fading in
  },
};

// ---------------------------------------------------------------- playing what's kept on this device
let localSeq = 0, localUrl = "";
async function localPlay() {
  const s = Local && Local.songs[Local.i]; if (!s) return;
  const src = await Offline.url(s.id);
  if (!src) { snack("“" + (s.title || s.name) + "” isn't on this device any more"); return; }
  const cover = await Offline.cover(s);
  const old = localUrl; localUrl = src; if (old) setTimeout(() => URL.revokeObjectURL(old), 20000);
  S = { seq: --localSeq, source: "On this device · " + Local.name, local: true, upnext: [],
        track: { ...s, title: s.title || s.name, coverUrl: cover, liked: false } };
  loaded = keyOf(S); inEl = s; wantPlay = true; Vol.fadeIn(Vol.take());
  au.src = src; au.play().catch(() => render()); render();
}
function localStep(name) {
  const n = Local.songs.length;
  if (name === "prev") Local.i = Math.max(0, Local.i - 1);
  else if (name === "ended" && Local.i + 1 >= n) { wantPlay = false; Local.i = 0; snack("That was the last one"); render(); return; }
  else Local.i = (Local.i + 1) % n;
  if (name === "ended" && sleepEnd) { sleepEnd = false; wantPlay = false; render(); return; }
  return localPlay();
}
function playKept(list, i = 0, shuffle = false) {
  const songs = shuffle ? [...list.songs].sort(() => Math.random() - 0.5) : list.songs;
  TOG = null; Local = { name: list.name, songs, i }; wantPlay = true; localPlay();
}

// ---------------------------------------------------------------- listening along with someone
let togPaused = false, togAsked = 0;
function seekTo(ms, asked) {
  const go = () => { const x = (ms + (Date.now() - asked)) / 1000; if (au.duration && x < au.duration - 2) au.currentTime = x; };
  if (au.readyState >= 1 && !au.paused) go(); else au.addEventListener("playing", go, { once: true });
}
async function listenAlong(x) {
  const asked = Date.now();
  try {
    const r = await post("/lite/v1/together", { with: x.id });
    Local = null; TOG = r.with; wantPlay = true; togPaused = false;
    apply(r.state, true); seekTo(r.pos, asked);
    snack("Listening along with " + r.with); note("♫ Listening along with " + r.with);
  } catch (e) { snack(e.message); }
}
function stopAlong() { if (!TOG) return; TOG = null; note(""); post("/lite/v1/together", { stop: true }).catch(() => {}); snack("On your own again"); }
setInterval(async () => {
  if (!TOG || document.visibilityState === "hidden" && !playing()) return;
  const asked = Date.now();
  try {
    const r = await api("/lite/v1/together");
    if (!TOG) return;
    if (!r.with) { TOG = null; note(""); snack(r.ended || "On your own again"); render(); return; }
    if (r.state) { apply(r.state, true); seekTo(r.pos, asked); return; }
    if (!r.playing) { if (playing()) { au.pause(); togPaused = true; } return; }
    if (togPaused && !playing()) { togPaused = false; au.play().catch(() => {}); }
    if (playing() && inEl && inEl.id === r.id && Math.abs(au.currentTime * 1000 - r.pos - (Date.now() - asked) / 2) > 4000) au.currentTime = (r.pos + (Date.now() - asked) / 2) / 1000;
  } catch (e) { /* next time */ }
}, 8000);
au.addEventListener("ended", () => {
  if (isSilence()) return;
  if (sleepEnd) { sleepEnd = false; wantPlay = false; }
  cmd("ended", { seq: S ? S.seq : 0 });
});
au.addEventListener("error", () => {
  if (!loaded || isSilence()) return;
  for (const [id, u] of Ahead.got) if (au.src === u) Ahead.got.delete(id);   // a bad download: the retry streams it
  failing = S && S.track ? S.track.id : "";   // a retry of the same song keeps the count
  if (au.currentTime > 1 && isFinite(au.currentTime)) resumeAt = au.currentTime;   // the connection broke mid-song: go on from there, not from the start
  if (retries++ < 2) { loaded = ""; setTimeout(() => fetchState(true), 1000); }
  else { retries = 0; failing = ""; snack("This song won't play, skipping it"); cmd("ended", { seq: S ? S.seq : 0 }); }
});
au.addEventListener("playing", () => { if (!isSilence()) failing = ""; });
// Tell the server when this plays or pauses (and every 2 min while playing), for "Listening now" on the others' apps
let saidPlaying = null, saidAt = 0, saidKey = "";
function presence(force) {
  const now = playing(), id = now && inEl ? inEl.id : "", key = now + ":" + id;
  if (!force && key === saidKey && (!now || Date.now() - saidAt < 120000)) return;
  saidPlaying = now; saidKey = key; saidAt = Date.now();
  post("/lite/v1/presence", { playing: now, id, pos: Math.round((au.currentTime || 0) * 1000) }).catch(() => { saidPlaying = null; saidKey = ""; });
}
for (const ev of ["playing", "pause", "ended"]) au.addEventListener(ev, () => setTimeout(presence, 300));
au.addEventListener("seeked", () => setTimeout(() => presence(true), 300));
au.addEventListener("playing", () => Vol.set());
setInterval(presence, 30000);
addEventListener("pagehide", () => { if (saidPlaying) fetch("/lite/v1/presence", { method: "POST", keepalive: true, headers: { "X-Token": TOKEN, "Content-Type": "application/json" }, body: '{"playing":false}' }).catch(() => {}); });
for (const ev of ["play", "pause", "playing", "waiting"]) au.addEventListener(ev, () => render());
au.addEventListener("timeupdate", () => {
  progress(); Vol.maybeCross();
  if (sleepAt && Date.now() >= sleepAt) { sleepAt = 0; au.pause(); wantPlay = false; note(""); }
  if ("mediaSession" in navigator && au.duration && isFinite(au.duration) && !(au.currentTime > au.duration))
    try { navigator.mediaSession.setPositionState({ duration: au.duration, position: au.currentTime, playbackRate: 1 }); } catch (e) {}
});
if ("mediaSession" in navigator) {
  const ms = navigator.mediaSession;
  ms.setActionHandler("play", () => toggle()); ms.setActionHandler("pause", () => toggle());
  ms.setActionHandler("nexttrack", () => cmd("next")); ms.setActionHandler("previoustrack", () => prev());
  try { ms.setActionHandler("seekto", e => { au.currentTime = e.seekTime; }); } catch (e) {}
}
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible" && TOKEN) { if (!playing()) fetchState(false); } });

// ---------------------------------------------------------------- kept on this device (offline)
// A playlist, an album or the likes, downloaded into the browser's storage (Cache Storage) with their covers; a
// service worker (karumusic-sw.js) keeps the app itself, so it opens with no connection. Only on https.
const Offline = {
  ok: window.isSecureContext && "caches" in window,
  lists: store.get("offline", {}),   // "kind:id" -> {kind, id, name, songs, at}
  save() { store.set("offline", this.lists); },
  key: id => "/lite/web/kept/song/" + encodeURIComponent(id),
  ckey: s => "/lite/web/kept/cover/" + encodeURIComponent(s.albumId || s.id),
  covers: new Map(),
  has(kind, id) { return !!this.lists[kind + ":" + id]; },
  count() { return Object.keys(this.lists).length; },
  async url(id) { try { const r = await (await caches.open("km-kept")).match(this.key(id)); return r ? URL.createObjectURL(await r.blob()) : ""; } catch (e) { return ""; } },
  async cover(s) {
    const k = this.ckey(s); if (this.covers.has(k)) return this.covers.get(k);
    try { const r = await (await caches.open("km-kept")).match(k); const u = r ? URL.createObjectURL(await r.blob()) : ""; this.covers.set(k, u); return u; } catch (e) { return ""; }
  },
  async download(kind, id, progress) {
    const r = await api(`/lite/v1/offline/${kind}/${encodeURIComponent(id)}`), c = await caches.open("km-kept");
    if (navigator.storage && navigator.storage.persist) navigator.storage.persist().catch(() => {});
    let i = 0;
    for (const s of r.songs) {
      if (!(await c.match(this.key(s.id)))) {
        const res = await fetch(stream(s.stream));
        if (!res.ok) throw new Error("A song didn't come (" + res.status + ")");
        await c.put(this.key(s.id), new Response(await res.blob(), { headers: { "Content-Type": res.headers.get("Content-Type") || "audio/mpeg" } }));
      }
      if (s.coverUrl && !(await c.match(this.ckey(s)))) {
        try { const cr = await fetch(media(s.coverUrl)); if (cr.ok) await c.put(this.ckey(s), new Response(await cr.blob(), { headers: { "Content-Type": "image/jpeg" } })); } catch (e) {}
      }
      progress(++i, r.songs.length);
    }
    const keep = ["id", "name", "title", "artist", "artistId", "album", "albumId", "duration", "gain", "peak"];
    this.lists[kind + ":" + id] = { kind, id, name: r.name, at: Date.now(), songs: r.songs.map(s => Object.fromEntries(keep.map(k => [k, s[k]]))) };
    this.save();
    return this.lists[kind + ":" + id];
  },
  async remove(k) {
    const gone = this.lists[k]; if (!gone) return; delete this.lists[k]; this.save();
    const still = new Set(Object.values(this.lists).flatMap(l => l.songs.map(s => s.id)));
    const albums = new Set(Object.values(this.lists).flatMap(l => l.songs.map(s => s.albumId || s.id)));
    try { const c = await caches.open("km-kept"); for (const s of gone.songs) { if (!still.has(s.id)) await c.delete(this.key(s.id)); if (!albums.has(s.albumId || s.id)) await c.delete(this.ckey(s)); } } catch (e) {}
  },
};
if (Offline.ok && "serviceWorker" in navigator) navigator.serviceWorker.register("sw.js").catch(() => {});
/** A pill on a playlist / album / likes page: keep it on this device, or take it off. */
function keepPill(kind, id) {
  if (!Offline.ok) return null;
  const b = h("button", { class: "pill press" }), paint = () => b.replaceChildren(icon(Offline.has(kind, id) ? "saved" : "save"), Offline.has(kind, id) ? "On this device" : "Download");
  paint();
  b.addEventListener("click", async () => {
    if (b.dataset.busy) return;
    if (Offline.has(kind, id)) {
      const s = sheet(Offline.lists[kind + ":" + id].name);
      s.append(h("div", { class: "info" }, "Kept on this device: it plays with no connection (Library → On this device)."));
      s.append(opt("play", "Play it from this device", null, false, () => { closeSheet(); playKept(Offline.lists[kind + ":" + id]); }));
      s.append(opt("close", "Remove the download", "Frees the space; it stays in the library", false, async () => { closeSheet(); await Offline.remove(kind + ":" + id); paint(); snack("Removed from this device"); }));
      return;
    }
    b.dataset.busy = "1";
    try { await Offline.download(kind, id, (i, n) => { b.replaceChildren(icon("save"), "Downloading " + i + "/" + n); }); snack("Kept on this device"); }
    catch (e) { snack(e.name === "QuotaExceededError" ? "Not enough space on this device" : e.message); }
    delete b.dataset.busy; paint();
  });
  return b;
}

// ---------------------------------------------------------------- notices (shared playlists, songs sent in, listening along)
let unread = 0, lastNotice = "";
function paintBell() {
  document.querySelectorAll(".bellb").forEach(b => { b.textContent = unread > 9 ? "9+" : unread; b.classList.toggle("hidden", !unread); });
  document.title = unread ? "(" + unread + ") Karu Music" : "Karu Music";
}
async function pollNotices(tell) {
  try {
    const r = await api("/lite/v1/notices"); unread = r.unread; paintBell();
    const n = r.notices[0];
    if (tell && n && !n.seen && n.id + n.at !== lastNotice) snack(n.text);
    if (n) lastNotice = n.id + n.at;
  } catch (e) {}
}
setInterval(() => { if (TOKEN && document.visibilityState === "visible") pollNotices(true); }, 90000);
document.addEventListener("visibilitychange", () => { if (TOKEN && document.visibilityState === "visible") pollNotices(true); });
function bell() { return h("button", { class: "ib", style: "position:relative", "aria-label": "Notices", onclick: noticesSheet }, icon("bell"), h("span", { class: "bellb hidden" })); }
async function noticesSheet() {
  const b = sheet("Notices"); b.append(h("div", { class: "shim" }));
  try {
    const r = await api("/lite/v1/notices"); b.replaceChildren();
    if (!r.notices.length) b.append(h("div", { class: "info" }, "Nothing yet. You'll hear here when someone shares a playlist with you, adds to one, or listens along."));
    for (const n of r.notices) b.append(h("button", { class: "opt" + (n.seen ? "" : " on"), onclick: () => {
      closeSheet(); if (n.kind === "playlist" && n.ref) { if (tab !== 2) setTab(2); go2(() => playlistPage(n.ref)); } } },
      icon(n.kind === "upload" ? "upload" : n.kind === "together" ? "people" : "list"), h("div", { class: "tt" }, h("div", { class: "t" }, n.text), h("div", { class: "s" }, ago(n.ago)))));
    if (r.unread) { await post("/lite/v1/notices/seen", {}); unread = 0; paintBell(); }
  } catch (e) { b.replaceChildren(h("div", { class: "info" }, e.message)); }
}

// ---------------------------------------------------------------- ideas, problems, and errors (they go to the owner)
const APP = "web " + (IOS ? "iPhone" : /Android/.test(navigator.userAgent) ? "Android" : "computer");
let reported = 0;
function reportCrash(msg, stack) {
  const m = String(msg || ""); stack = String(stack || "");
  if (!TOKEN || reported >= 3 || !/karumusic\.js/.test(stack + m) || /Failed to fetch|Load failed|NetworkError|AbortError|play\(\) request|NotAllowedError/i.test(m)) return;
  reported++;
  post("/lite/v1/feedback", { kind: "crash", text: m + "\n" + stack.slice(0, 3000), app: APP, device: navigator.userAgent.slice(0, 80) }).catch(() => {});
}
addEventListener("error", e => reportCrash(e.message, (e.error && e.error.stack) || e.filename + ":" + e.lineno));
addEventListener("unhandledrejection", e => { const r = e.reason || {}; reportCrash(r.message || r, r.stack || ""); });
function feedbackSheet(kind = "idea") {
  const b = sheet("Ideas and problems"), ta = h("textarea", { rows: 6, maxlength: 2000, placeholder: kind === "idea" ? "What would make Karu Music better for you?" : "What happened? What did you tap just before?" });
  b.append(h("div", { class: "info" }, "It goes straight to whoever runs this server, with your name."));
  b.append(chips([["idea", "An idea"], ["problem", "A problem"]], kind, k => feedbackSheet(k)));
  b.append(ta, h("button", { class: "pill p press", style: "width:100%;justify-content:center", onclick: async () => {
    if (!ta.value.trim()) { ta.focus(); return; }
    try { await post("/lite/v1/feedback", { kind, text: ta.value.trim(), app: APP }); closeSheet(); snack("Sent: thank you!"); } catch (e) { snack(e.message); } } }, "Send"));
  setTimeout(() => ta.focus(), 300);
}

// ---------------------------------------------------------------- sending songs to the library
const AUDIO = /\.(mp3|m4a|flac|ogg|opus|wav|aac|wma|aiff?|ape|wv)$/i;
let upBusy = null;   // the batch being sent: {i, n, name}; one at a time (a second pick waits for it)
addEventListener("beforeunload", e => { if (upBusy) { e.preventDefault(); e.returnValue = ""; } });   // leaving would stop the sending
async function uploadSheet() {
  const b = sheet("Send songs to the library");
  let info = null; try { info = await api("/lite/v1/uploads"); } catch (e) { b.append(h("div", { class: "info" }, e.message)); return; }
  if (!info.allowed) { b.append(h("div", { class: "info" }, "Sending songs is turned off for you. Ask whoever runs this server.")); return; }
  b.append(h("div", { class: "info" }, "Music files (mp3, m4a, flac…) up to " + Math.round(info.maxFile / 1048576) + " MB each. They wait on the server until its owner adds them to the library. Songs already there aren't added twice."
    + (info.waiting ? " " + nSongs(info.waiting) + " of yours waiting to go in." : "")));
  const pickFiles = h("input", { type: "file", multiple: true, accept: "audio/*,.flac,.m4a,.opus,.ape,.wv", style: "display:none" });
  const pickDir = h("input", { type: "file", multiple: true, webkitdirectory: true, style: "display:none" });
  const st = h("div", { class: "info", style: "margin-top:12px" }), bar = h("div", { class: "upbar hidden" }, h("i"));
  const live = () => st.isConnected;   // the sheet may be closed meanwhile: the sending goes on, the snack says how it went
  const send = async list => {
    if (upBusy) { snack("Still sending the others: " + upBusy.i + " of " + upBusy.n); return; }
    const files = [...list].filter(f => AUDIO.test(f.name));
    if (!files.length) { st.textContent = "No music files in that."; return; }
    upBusy = { i: 0, n: files.length }; picks.forEach(x => { x.style.opacity = .4; x.style.pointerEvents = "none"; });
    bar.classList.remove("hidden"); let ok = 0, again = 0; const bad = [];
    for (let i = 0; i < files.length; i++) {
      const f = files[i], rel = f.webkitRelativePath || "", dir = rel.includes("/") ? rel.split("/").slice(-2, -1)[0] : "";
      upBusy.i = i + 1;
      if (live()) st.textContent = "Sending " + (i + 1) + " of " + files.length + ": " + f.name + " (keep this page open)";
      try { const r = await putFile(f, dir, x => { bar.firstChild.style.transform = `scaleX(${(i + x) / files.length})`; }); r.already ? again++ : ok++; }
      catch (e) { bad.push(f.name + ": " + e.message); if (/turned off|this week|short of space/.test(e.message)) break; }
    }
    upBusy = null; picks.forEach(x => { x.style.opacity = ""; x.style.pointerEvents = ""; });
    bar.firstChild.style.transform = "scaleX(1)";
    const msg = ok ? nSongs(ok) + " sent. They'll be in the library once the server's owner has added them." : again ? "Those were already sent." : "Nothing was sent.";
    if (live()) st.replaceChildren(msg, ...bad.slice(0, 6).map(x => h("div", { style: "color:var(--red);font-size:13px;margin-top:4px" }, x)));
    snack(ok ? nSongs(ok) + " sent" + (bad.length ? ", " + bad.length + " didn't go" : "") : bad.length ? bad[0] : msg);
  };
  pickFiles.addEventListener("change", () => send(pickFiles.files)); pickDir.addEventListener("change", () => send(pickDir.files));
  const picks = [opt("upload", "Choose songs", "One or several files", false, () => pickFiles.click())];
  if ("webkitdirectory" in pickDir && !IOS) picks.push(opt("disc", "A whole folder", "An album, or a folder of albums", false, () => pickDir.click()));
  b.append(pickFiles, pickDir, ...picks, bar, st);
  if (upBusy) { picks.forEach(x => { x.style.opacity = .4; x.style.pointerEvents = "none"; }); st.textContent = "Sending " + upBusy.i + " of " + upBusy.n + "…"; }
}
function putFile(f, folder, progress) {
  return new Promise((ok, no) => {
    const x = new XMLHttpRequest();
    x.open("PUT", "/lite/v1/upload?name=" + encodeURIComponent(f.name) + "&folder=" + encodeURIComponent(folder || ""));
    x.setRequestHeader("X-Token", TOKEN); if (window.KM_HOUSE) x.setRequestHeader("X-House", "1"); x.setRequestHeader("Content-Type", "application/octet-stream");
    x.upload.onprogress = e => { if (e.lengthComputable) progress(e.loaded / e.total); };
    x.onload = () => { let d = {}; try { d = JSON.parse(x.responseText); } catch (e) {} x.status < 300 ? ok(d) : no(new Error(d.detail || "the server said " + x.status)); };
    x.onerror = () => no(new Error("the connection broke off"));
    x.onabort = () => no(new Error("stopped"));
    x.send(f);
  });
}

// ---------------------------------------------------------------- the sound engine (Web Audio: presets, extra bass, the real levels)
// On iPhones, sound that goes through Web Audio may stop when the screen locks, so it's off there unless chosen.
const PRESETS = [["Natural", "As it was mixed"], ["Bass boost", "More low end"], ["Warm", "Soft highs, round lows"], ["Vocal", "Voices up front"],
  ["Bright", "Crisp and airy"], ["Late night", "Quieter lows and highs for the night"], ["Loud & clear", "Everything a little fuller"]];
function gain(p, hz) {
  const o = Math.log2(hz / 1000);
  switch (p) {
    case 1: return hz < 250 ? 6 - Math.max(0, o + 2) * 2 : 0;
    case 2: return hz < 300 ? 3 : hz > 4000 ? -3 : 0.5;
    case 3: return hz < 150 ? -2 : hz < 600 ? 0 : hz < 5000 ? 3.5 : 0.5;
    case 4: return hz > 3000 ? 4 : hz < 120 ? -1 : 0;
    case 5: return hz < 120 ? -4 : hz > 6000 ? -3 : 0.5;
    case 6: return hz < 200 ? 4 : hz > 5000 ? 4 : 1;
    default: return 0;
  }
}
const Engine = {
  ctx: null, an: null, eq: [], shelf: null, lvl: null, data: null,
  wanted() { return store.get("engine", !IOS); },
  start() {
    if (this.ctx || !this.wanted()) return;
    try {
      const C = window.AudioContext || window.webkitAudioContext; this.ctx = new C();
      const src = this.ctx.createMediaElementSource(au);
      let node = src;
      for (const f of [60, 150, 400, 1000, 2400, 6000, 10000, 15000]) {
        const b = this.ctx.createBiquadFilter(); b.type = "peaking"; b.frequency.value = f; b.Q.value = 1.1; node.connect(b); node = b; this.eq.push(b);
      }
      this.shelf = this.ctx.createBiquadFilter(); this.shelf.type = "lowshelf"; this.shelf.frequency.value = 120; node.connect(this.shelf);
      this.lvl = this.ctx.createGain(); this.shelf.connect(this.lvl);   // even volume
      this.an = this.ctx.createAnalyser(); this.an.fftSize = 1024; this.an.smoothingTimeConstant = 0.6;
      this.lvl.connect(this.an); this.an.connect(this.ctx.destination);
      this.data = new Uint8Array(this.an.frequencyBinCount);
      this.apply(); Vol.set();
    } catch (e) { this.ctx = null; }
  },
  resume() { this.start(); if (this.ctx && this.ctx.state === "suspended") this.ctx.resume().catch(() => {}); },
  apply() {
    if (!this.ctx) return;
    const p = store.get("preset", 0);
    for (const b of this.eq) b.gain.value = gain(p, b.frequency.value);
    this.shelf.gain.value = store.get("bass", 0) * 9;
  },
  levels() {   // {bass, mid, high, lvl} 0..~1.5
    if (!this.an) return null;
    this.an.getByteFrequencyData(this.data);
    const hzPer = this.ctx.sampleRate / 2 / this.data.length;
    let b = 0, m = 0, hi = 0, nb = 0, nm = 0, nh = 0;
    for (let i = 1; i < this.data.length; i++) {
      const hz = i * hzPer, v = this.data[i] / 255;
      if (hz < 250) { b += v; nb++; } else if (hz < 2500) { m += v; nm++; } else if (hz < 12000) { hi += v; nh++; }
    }
    b /= nb || 1; m /= nm || 1; hi /= nh || 1;
    return { bass: Math.min(1.5, b * 1.8), mid: Math.min(1.5, m * 2.2), high: Math.min(1.5, hi * 3), lvl: Math.min(1.5, (b + m + hi) * 0.9) };
  },
};
const L = { bass: 0, mid: 0, high: 0, lvl: 0 };
function tickLevels(ms) {
  const real = playing() && Engine.levels();
  if (real) { L.bass = L.bass * 0.6 + real.bass * 0.4; L.mid = L.mid * 0.7 + real.mid * 0.3; L.high = L.high * 0.7 + real.high * 0.3; L.lvl = L.lvl * 0.8 + real.lvl * 0.2; return; }
  const t = ms / 1000, on = playing() ? 1 : 0, beat = Math.pow(Math.max(0, Math.sin(t * Math.PI * 2 * 1.05)), 8);
  L.bass = L.bass * 0.85 + on * (0.25 + 0.6 * beat) * 0.15; L.mid = L.mid * 0.9 + on * (0.4 + 0.2 * Math.sin(t * 0.7)) * 0.1;
  L.high = L.high * 0.9 + on * (0.3 + 0.2 * Math.sin(t * 1.3 + 1)) * 0.1; L.lvl = L.lvl * 0.9 + on * 0.05;
}

// ---------------------------------------------------------------- colours from the cover
let colorsFor = "";
function theme(src) {
  const k = (src || "").split("?")[0];
  if (!src || k === colorsFor) return; colorsFor = k;
  const i = new Image(); i.onload = () => {
    const c = document.createElement("canvas"); c.width = c.height = 24; const x = c.getContext("2d", { willReadFrequently: true });
    x.drawImage(i, 0, 0, 24, 24); let d; try { d = x.getImageData(0, 0, 24, 24).data; } catch (e) { return; }
    let best = -1, lv = [255, 213, 74], r = 0, g = 0, b = 0;
    for (let p = 0; p < d.length; p += 4) {
      const [R, G, B] = [d[p], d[p + 1], d[p + 2]], mx = Math.max(R, G, B), mn = Math.min(R, G, B), s = mx ? (mx - mn) / mx : 0, v = mx / 255;
      const sc = s * (1 - Math.abs(v - 0.75)); if (sc > best) { best = sc; lv = [R, G, B]; }
      r += R; g += G; b += B;
    }
    const n = d.length / 4, acc = hsv(lv, (hh, ss, vv) => [hh, ss < 0.25 ? 0.18 : Math.max(ss, 0.45), Math.max(vv, 0.85)]);
    const deep = hsv([r / n, g / n, b / n], (hh, ss, vv) => [hh, Math.min(1, ss * 1.2), Math.min(vv, 0.35)]);
    const css = a => `rgb(${a.map(Math.round).join(",")})`, lum = (acc[0] * 299 + acc[1] * 587 + acc[2] * 114) / 1000;
    const root = document.documentElement.style;
    root.setProperty("--accent", css(acc)); root.setProperty("--deep", css(deep)); root.setProperty("--on", lum > 150 ? "#0b0c12" : "#ffffff");
    Fx.colors(acc, deep);
  };
  i.src = media(src);
}
function hsv([r, g, b], f) {
  r /= 255; g /= 255; b /= 255; const mx = Math.max(r, g, b), mn = Math.min(r, g, b), d = mx - mn;
  let hh = 0; if (d) hh = mx === r ? ((g - b) / d) % 6 : mx === g ? (b - r) / d + 2 : (r - g) / d + 4; hh = (hh * 60 + 360) % 360;
  let [H, Sx, V] = f(hh, mx ? d / mx : 0, mx);
  const c = V * Sx, x = c * (1 - Math.abs((H / 60) % 2 - 1)), m = V - c;
  const [a, bb, cc] = H < 60 ? [c, x, 0] : H < 120 ? [x, c, 0] : H < 180 ? [0, c, x] : H < 240 ? [0, x, c] : H < 300 ? [x, 0, c] : [c, 0, x];
  return [(a + m) * 255, (bb + m) * 255, (cc + m) * 255];
}

// ---------------------------------------------------------------- the fractal (WebGL, the same shader as the Android app)
const KINDS = [["Bloom", "A Julia set that blooms with the bass"], ["Nebula", "Folding space, like gas clouds"], ["Kaleidoscope", "Mirrors turning with the beat"], ["Waves", "Soft lines of colour, calmest of all"]];
const FS = `precision highp float;
uniform vec2 res; uniform float t, bass, mid, high, lvl; uniform int mode; uniform vec3 c1, c2;
vec3 pal(float x){ return mix(c2, c1, 0.5 + 0.5*sin(6.2831*x)) + 0.18*cos(6.2831*(x + vec3(0.0, 0.33, 0.67))); }
mat2 rot(float a){ float c = cos(a), s = sin(a); return mat2(c, -s, s, c); }
void main(){
  vec2 uv = (gl_FragCoord.xy*2.0 - res) / min(res.x, res.y);
  vec3 col = vec3(0.0);
  if (mode == 0) {
    vec2 z = rot(t*0.05) * uv * (1.15 - 0.22*bass);
    vec2 c = vec2(-0.8 + 0.035*sin(t*0.09) + 0.02*mid, 0.156 + 0.035*cos(t*0.11) + 0.02*bass);
    float n = 0.0, m = 0.0, trap = 10.0;
    for (int i = 0; i < 64; i++) { z = vec2(z.x*z.x - z.y*z.y, 2.0*z.x*z.y) + c; m = dot(z, z); trap = min(trap, abs(z.x*z.y)); if (m > 64.0) break; n += 1.0; }
    float f = (n - log2(log2(max(m, 1.0001))) + 4.0) / 64.0;
    col = n >= 63.0 ? pal(trap*3.0 + t*0.03) * (0.12 + 0.25*exp(-trap*12.0)) * (1.0 + bass)
                    : pal(f*2.2 + t*0.025) * pow(f, 0.6) * (0.9 + 0.6*bass);
  } else if (mode == 1) {
    vec2 q = rot(t*0.03) * uv * (0.55 + 0.08*sin(t*0.07) - 0.08*bass);
    float acc = 0.0, k = 0.78 + 0.1*sin(t*0.05) + 0.06*mid;
    for (int i = 0; i < 16; i++) { q = abs(q) / dot(q, q) - vec2(k, 0.62 + 0.05*bass); acc += exp(-5.0*abs(length(q) - 0.6 - 0.1*high)); }
    col = pal(acc*0.06 + t*0.015) * acc * (0.06 + 0.05*bass);
  } else if (mode == 2) {
    float r = length(uv), a = atan(uv.y, uv.x) + t*0.08 + 0.3*bass;
    float seg = 6.2831 / 8.0; a = mod(a, seg); a = abs(a - seg*0.5);
    vec2 p = vec2(cos(a), sin(a)) * r * (1.6 - 0.3*bass);
    float acc = 0.0;
    for (int i = 0; i < 7; i++) { p = abs(p) - 0.5 - 0.08*mid; p = rot(0.6 + t*0.04) * p * 1.35; acc += exp(-12.0*abs(p.y)) + 0.4*exp(-20.0*abs(p.x)); }
    col = pal(acc*0.12 + r*0.4 - t*0.04) * acc * (0.18 + 0.12*high) * (1.0 + 0.6*bass);
  } else {
    float acc = 0.0;
    for (int i = 0; i < 6; i++) { float fi = float(i);
      float y = uv.y + 0.25*sin(uv.x*(1.5 + fi*0.4) + t*(0.3 + fi*0.05) + fi) * (0.6 + 0.6*mid) + (fi - 2.5)*0.18;
      acc += (0.004 + 0.01*bass) / abs(y); }
    col = pal(uv.x*0.15 + t*0.02) * min(acc, 3.0) * 0.6 + c2*0.2;
  }
  col *= 0.75 + 0.5*lvl;
  col += c1 * 0.04 * high;
  col *= 1.0 - 0.35*dot(uv*0.5, uv*0.5);
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}`;
const Fx = {
  gl: null, u: {}, on: false, time: 0, last: 0, c1: [1, .83, .29], c2: [.2, .1, .4], t1: [1, .83, .29], t2: [.2, .1, .4], s: { bass: 0, mid: 0, high: 0, lvl: 0 },
  colors(a, d) { this.t1 = a.map(x => x / 255); this.t2 = d.map(x => x / 255); },
  init() {
    if (this.gl) return true;
    const cv = $("#fx"), gl = cv.getContext("webgl", { antialias: false, alpha: false, powerPreference: "low-power" });
    if (!gl) return false;
    const sh = (type, src) => { const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) console.warn(gl.getShaderInfoLog(s)); return s; };
    const p = gl.createProgram();
    gl.attachShader(p, sh(gl.VERTEX_SHADER, "attribute vec2 p; void main(){ gl_Position = vec4(p, 0.0, 1.0); }"));
    gl.attachShader(p, sh(gl.FRAGMENT_SHADER, FS)); gl.bindAttribLocation(p, 0, "p"); gl.linkProgram(p); gl.useProgram(p);
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
    for (const n of ["res", "t", "bass", "mid", "high", "lvl", "mode", "c1", "c2"]) this.u[n] = gl.getUniformLocation(p, n);
    this.gl = gl; return true;
  },
  start() { if (this.on) return; if (!this.init()) return; this.on = true; this.last = performance.now(); requestAnimationFrame(this.frame); },
  stop() { this.on = false; },
  frame: ms => {
    const f = Fx; if (!f.on) return;
    const gl = f.gl, cv = gl.canvas, w = Math.max(1, Math.round(cv.clientWidth * Math.min(2, devicePixelRatio) / 2)), hh = Math.max(1, Math.round(cv.clientHeight * Math.min(2, devicePixelRatio) / 2));
    if (cv.width !== w || cv.height !== hh) { cv.width = w; cv.height = hh; gl.viewport(0, 0, w, hh); }
    const dt = Math.min(0.1, (ms - f.last) / 1000); f.last = ms;
    const k = store.get("vint", 1), s = f.s;
    s.bass += (L.bass * k - s.bass) * 0.35; s.mid += (L.mid * k - s.mid) * 0.2; s.high += (L.high * k - s.high) * 0.25; s.lvl += (L.lvl * k - s.lvl) * 0.15;
    f.time += dt * (0.6 + 0.9 * s.lvl);
    for (let i = 0; i < 3; i++) { f.c1[i] += (f.t1[i] - f.c1[i]) * 0.03; f.c2[i] += (f.t2[i] - f.c2[i]) * 0.03; }
    gl.uniform2f(f.u.res, w, hh); gl.uniform1f(f.u.t, f.time); gl.uniform1f(f.u.bass, s.bass); gl.uniform1f(f.u.mid, s.mid); gl.uniform1f(f.u.high, s.high);
    gl.uniform1f(f.u.lvl, s.lvl); gl.uniform1i(f.u.mode, Math.max(0, store.get("vkind", 0))); gl.uniform3fv(f.u.c1, f.c1); gl.uniform3fv(f.u.c2, f.c2);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    requestAnimationFrame(f.frame);
  },
};

// ---------------------------------------------------------------- the frame loop: levels, the cover's pulse, lyrics
function loop(ms) {
  tickLevels(ms);
  if (playerOpen) {
    const b = playing() ? Math.min(1, L.bass) : 0;
    if (!$("#player").classList.contains("lyr") && !$("#player").classList.contains("full") && !swiping) $("#cover").style.transform = `scale(${1 + 0.025 * b})`;
    $("#glow").style.transform = `scale(${1 + 0.12 * b})`;
    if (lyricsOn) syncLyrics();
  }
  requestAnimationFrame(loop);
}

// ---------------------------------------------------------------- what's on screen: mini player, player
function note(s) { $("#pnote").textContent = s || ""; }
let shownKey = "";
function render() {
  const t = track(), on = playing();
  const mini = $("#mini");
  if (t) {
    if (mini.classList.contains("hidden")) mini.classList.remove("hidden");
    mini.querySelector(".t").textContent = t.title; mini.querySelector(".a").textContent = t.artist;
    const mi = mini.querySelector("img"); if (mi.dataset.k !== (t.coverUrl || "").split("?")[0]) { mi.dataset.k = (t.coverUrl || "").split("?")[0]; mi.src = media(t.coverUrl) || ""; }
    theme(t.coverUrl);
  }
  setIcon($("#mplay"), on ? "pause" : "play");
  setIcon($("#play"), on ? "pause" : (wantPlay && au.readyState < 3 && loaded) ? "disc" : "play");
  $("#psource").textContent = S ? S.source : "";
  $("#ptitle").textContent = t ? t.title : "Nothing yet";
  $("#partist").textContent = t ? t.artist + (t.album ? "  ·  " + t.album : "") : "Press play for a mix made for you";
  const liked = !!(t && t.liked); $("#like").classList.toggle("on", liked); setIcon($("#like"), liked ? "heartOn" : "heart");
  const k = keyOf(S);
  if (k !== shownKey) {
    const first = !shownKey; shownKey = k;
    const ci = $("#cover img"); ci.src = t && t.coverUrl ? media(t.coverUrl) : ""; ci.style.visibility = t && t.coverUrl ? "" : "hidden";
    if (!first && playerOpen && !lyricsOn) { const c = $("#cover"); c.animate([{ transform: "scale(.92)" }, { transform: "scale(1)" }], { duration: 500, easing: "cubic-bezier(.3,1.6,.5,1)" }); }
    if (lyricsOn) loadLyrics();
    if (t && "mediaSession" in navigator)
      navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: t.album || "", artwork: t.coverUrl ? [{ src: t.coverUrl.startsWith("blob:") ? t.coverUrl : location.origin + media(t.coverUrl), sizes: "400x400", type: "image/jpeg" }] : [] });
  }
  if ("mediaSession" in navigator) navigator.mediaSession.playbackState = on ? "playing" : "paused";
  const left = sleepAt ? sleepAt - Date.now() : 0;
  if (sleepEnd) note("☾ stops after this song"); else if (left > 0) note("☾ stops in " + Math.max(1, Math.ceil(left / 60000)) + " min");
  progress();
}
let dragging = false;
/** The song's length in seconds: the browser's, or (a song converted on the fly to smaller files has no length the
 *  browser knows: Firefox says "infinite") the library's. */
function songLen() { return au.duration && isFinite(au.duration) ? au.duration : (inEl && inEl.duration) || (track() && track().duration) || 0; }
function progress() {
  const len = songLen(), pos = au.currentTime || 0;
  $("#mini .prog i").style.transform = `scaleX(${len ? Math.min(1, pos / len) : 0})`;
  if (!playerOpen || dragging) return;
  const sk = $("#seek"), v = len ? Math.round(pos / len * 1000) : 0;
  sk.value = v; sk.style.setProperty("--p", v / 10 + "%");
  $("#tnow").textContent = mmss(pos); $("#tlen").textContent = len ? mmss(len) : "";
}

// ---------------------------------------------------------------- the player screen
let playerOpen = false, lyricsOn = false, swiping = false;
function openPlayer() {
  if (playerOpen) return; playerOpen = true;
  const p = $("#player"); p.classList.add("open"); $("#backdrop").style.opacity = 0;
  render(); visual();
}
function closePlayer() {
  if (!playerOpen) return; playerOpen = false;
  const p = $("#player"); p.classList.add("closing"); p.classList.remove("open"); setTimeout(() => p.classList.remove("closing"), 460); setTimeout(tidyScreens, 700);
  Fx.stop(); $("#backdrop").style.opacity = 1;
}
/** A closed player and pages that were leaving out of sight for sure: a phone may freeze a transition half-way when
 *  the app goes to the background, and leave it on screen behind the next page. */
function tidyScreens() {
  const p = $("#player");
  if (!playerOpen) { p.classList.remove("open", "closing", "full", "vis"); p.style.transform = ""; void p.offsetHeight; }
  const pages = [...$("#pages").children];
  pages.slice(0, -1).forEach(o => o.remove());
}
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") tidyScreens(); });
addEventListener("pageshow", () => tidyScreens());
function visual() {
  const p = $("#player"), k = store.get("vkind", 0);
  if (k < 0 || !playerOpen) { Fx.stop(); p.classList.remove("vis", "full"); return; }
  Fx.start(); p.classList.add("vis"); p.classList.toggle("full", store.get("vfull", false) && !lyricsOn);
}
function toggleLyrics() {
  lyricsOn = !lyricsOn; $("#player").classList.toggle("lyr", lyricsOn); $("#acts").firstChild.classList.toggle("on", lyricsOn);
  if (lyricsOn) { $("#player").classList.remove("full"); loadLyrics(); } else visual();
}
let lyricsFor = "", lines = null, lineNow = -1;
async function loadLyrics() {
  const t = track(); if (!t || t.id === lyricsFor) return;
  lyricsFor = t.id; lines = null; lineNow = -1;
  const box = $("#lyrics"); box.className = "plain"; box.replaceChildren(h("p", {}, "Looking for the words…"));
  try {
    const r = await api("/lite/v1/lyrics?id=" + encodeURIComponent(t.id));
    if (t.id !== lyricsFor) return;
    const ls = r.lines || [];
    if (!ls.length) { box.replaceChildren(h("p", {}, "No lyrics for this song."), h("p", {}, "Just listen ♪")); return; }
    lines = r.synced ? ls : null; box.className = lines ? "" : "plain";
    box.replaceChildren(...ls.map((l, i) => h("p", { class: i < 12 ? "rise" : "", style: i < 12 ? `animation-delay:${i * 30}ms` : "", onclick: () => { if (lines && l.t != null) { au.currentTime = l.t; lineNow = -1; } } }, l.text || "♪")),
      h("p", { class: "src" }, r.source === "lrclib" ? "Lyrics: lrclib.net" : ""));
  } catch (e) { box.replaceChildren(h("p", {}, "Couldn't get the lyrics: " + e.message)); }
}
function syncLyrics() {
  if (!lines) return;
  const pos = au.currentTime + 0.25; let k = -1;
  for (let i = 0; i < lines.length; i++) { if ((lines[i].t || 0) <= pos) k = i; else break; }
  if (k === lineNow) return;
  const box = $("#lyrics"), ps = box.children;
  if (ps[lineNow]) ps[lineNow].classList.remove("cur");
  lineNow = k; if (k < 0 || !ps[k]) return;
  ps[k].classList.add("cur");
  box.scrollTo({ top: Math.max(0, ps[k].offsetTop - box.clientHeight / 3), behavior: "smooth" });
}
function burst() {
  const b = icon("heartOn"); b.classList.add("burst"); $("#stage").append(b); setTimeout(() => b.remove(), 1000);
  const t = track(); if (t) t.liked = true; render();
}
function love() {
  const t = track(); if (!t) return;
  if (t.liked) { cmd("unlike"); snack("Taken out of your likes"); } else { cmd("love"); burst(); }
}
function nudge(dir) {
  if (lyricsOn) return;
  $("#cover").animate([{ transform: "translateX(0)", opacity: 1 }, { transform: `translateX(${40 * dir}px)`, opacity: .3, offset: .3 }, { transform: `translateX(${-40 * dir}px)`, opacity: .3, offset: .31 }, { transform: "translateX(0)", opacity: 1 }],
    { duration: 460, easing: "cubic-bezier(.2,0,0,1)" });
}
function setupPlayer() {
  const btn = (id, ic, fn) => { const b = $(id); if (!b) return; setIcon(b, ic); b.addEventListener("click", fn); };
  btn("#pdown", "down", closePlayer); btn("#pmore", "more", moreSheet);
  btn("#pless", "less", () => { cmd("down"); snack("Less of that"); nudge(-1); }); btn("#pprev", "prev", () => { prev(); nudge(1); });
  btn("#pnext", "next", () => { cmd("next"); nudge(-1); }); btn("#pradio", "radio", () => { cmd("radio", {}, true); snack("Radio: more like this"); });
  btn("#like", "heart", love); btn("#padd", "plus", () => addToPlaylist(null)); btn("#play", "play", toggle);
  const acts = [["lyrics", "Lyrics", toggleLyrics], ["queue", "Up next", queueSheet], ["visual", "Picture", visualSheet], ["sound", "Sound", soundSheet], ["moon", "Sleep", timerSheet]];
  $("#acts").replaceChildren(...acts.map(([ic, n, fn]) => h("button", { onclick: fn }, icon(ic), n)));
  const sk = $("#seek");
  sk.addEventListener("input", () => { dragging = true; $("#tnow").textContent = mmss(songLen() * sk.value / 1000); sk.style.setProperty("--p", sk.value / 10 + "%"); });
  sk.addEventListener("change", () => { dragging = false; const len = songLen(); if (len) { try { au.currentTime = Math.min(len - 0.5, len * sk.value / 1000); } catch (e) {} } });
  // the cover: swipe for next/previous, down to close, double-tap to like
  const c = $("#cover"); let x0 = 0, y0 = 0, lastTap = 0, tapTimer = 0;
  c.addEventListener("pointerdown", e => { x0 = e.clientX; y0 = e.clientY; swiping = true; });
  c.addEventListener("pointerup", e => {
    swiping = false;
    const dx = e.clientX - x0, dy = e.clientY - y0;
    if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy)) { if (dx < 0) { cmd("next"); nudge(-1); } else { prev(); nudge(1); } return; }
    if (dy > 120) { closePlayer(); return; }
    if (Math.abs(dx) < 10 && Math.abs(dy) < 10) {
      const now = Date.now();
      if (now - lastTap < 320) { clearTimeout(tapTimer); lastTap = 0; const t = track(); if (t && !t.liked) cmd("love"); burst(); }
      else { lastTap = now; tapTimer = setTimeout(() => { if (store.get("vfull", false) && store.get("vkind", 0) >= 0) $("#player").classList.add("full"); }, 330); }
    }
  });
  c.addEventListener("pointercancel", () => { swiping = false; });
  $("#fx").addEventListener("click", () => $("#player").classList.remove("full"));
  $("#stage").addEventListener("click", e => { if (e.target === $("#stage") || e.target === $("#glow")) $("#player").classList.remove("full"); });
}

// ---------------------------------------------------------------- sheets
function sheet(title) {
  const s = $("#sheet"); s.querySelector("h3").textContent = title || ""; s.querySelector("h3").classList.toggle("hidden", !title);
  const b = s.querySelector(".body"); b.replaceChildren();
  s.classList.add("on"); $("#dim").classList.add("on");
  return b;
}
function closeSheet() { $("#sheet").classList.remove("on"); $("#dim").classList.remove("on"); }
function opt(ic, t, s, on, fn) {
  return h("button", { class: "opt" + (on ? " on" : ""), onclick: fn }, ic ? icon(ic) : null, h("div", { class: "tt" }, h("div", { class: "t" }, t), s ? h("div", { class: "s" }, s) : null), on ? icon("check") : null);
}
function toggleOpt(t, s, on, fn) {
  const cb = h("input", { type: "checkbox" }); cb.checked = on;
  cb.addEventListener("change", () => fn(cb.checked));
  return h("label", { class: "opt" }, h("div", { class: "tt" }, h("div", { class: "t" }, t), s ? h("div", { class: "s" }, s) : null), cb);
}
function slider(value, max, fn) {
  const r = h("input", { type: "range", min: 0, max, value }); const paint = () => r.style.setProperty("--p", r.value / max * 100 + "%"); paint();
  r.addEventListener("input", () => { paint(); fn(+r.value); }); return r;
}
function ask(title, start, then) {
  const b = sheet(title), i = h("input", { type: "text", placeholder: "Name", maxlength: 60 }); i.value = start || "";
  const ok = () => { const v = i.value.trim(); if (v) { closeSheet(); then(v); } };
  i.addEventListener("keydown", e => { if (e.key === "Enter") ok(); });
  b.append(i, h("button", { class: "pill p", style: "width:100%;justify-content:center", onclick: ok }, "OK"));
  setTimeout(() => i.focus(), 300);
}
function shead(cover, t, s) { return h("div", { class: "shead" }, h("img", { alt: "", src: media(cover) || null }), h("div", {}, h("b", {}, t), h("span", {}, s))); }

async function queueSheet() {
  const b = sheet("Up next"); b.append(h("div", { class: "shim" }));
  try {
    const q = await api("/lite/v1/queue"); b.replaceChildren();
    b.append(h("div", { class: "pills", style: "justify-content:flex-start;margin-top:0" }, h("button", { class: "pill", onclick: () => ask("New playlist", "", async n => {
      try { await post("/lite/v1/playlists", { name: n, fromQueue: true }); snack("Saved “" + n + "”"); } catch (e) { snack(e.message); } }) }, icon("plus"), "Save as playlist")));
    q.items.filter(s => s.i >= q.index - 3).forEach((s, n) => {
      const r = songRow({ name: s.title, artist: s.artist + (s.auto ? "  ·  picked for you" : ""), coverUrl: s.coverUrl, id: s.id }, {
        now: s.i === q.index, tap: () => { cmd("jump", { index: s.i }, true); closeSheet(); },
        hold: s.i === q.index ? null : () => { cmd("remove", { index: s.i }); snack("Taken out"); setTimeout(queueSheet, 400); } });
      if (s.i < q.index) r.style.opacity = .45;
      if (n < 14) { r.classList.add("rise"); r.style.animationDelay = n * 25 + "ms"; }
      b.append(r);
    });
    b.append(h("div", { class: "note" }, "Tap a song to jump to it · ⋯ to take it out"));
  } catch (e) { b.replaceChildren(h("div", { class: "info" }, e.message)); }
}
function soundSheet() {
  const b = sheet("Sound"), on = Engine.wanted();
  b.append(toggleOpt("Sound engine", IOS ? "Needed for the presets and for the picture to follow the real sound. On iPhones the music may stop when the screen locks with it on." : "Needed for the presets and for the picture to follow the real sound.", on, v => {
    store.set("engine", v);
    if (v) { Engine.resume(); soundSheet(); } else if (Engine.ctx) { snack("Turning it off restarts the app"); setTimeout(() => location.reload(), 900); } else soundSheet();
  }));
  if (!on) return;
  b.append(h("div", { class: "info", style: "margin-top:10px" }, "Choose the kind of sound you want."));
  PRESETS.forEach(([n, s], i) => b.append(opt("sound", n, s, store.get("preset", 0) === i, () => { store.set("preset", i); Engine.apply(); soundSheet(); })));
  b.append(h("div", { class: "t", style: "font-weight:500;margin:16px 12px 0" }, "Extra bass"), slider(store.get("bass", 0) * 100, 100, v => { store.set("bass", v / 100); Engine.apply(); }));
}
function visualSheet() {
  const b = sheet("Moving picture");
  b.append(h("div", { class: "info" }, "A fractal behind the player that moves with the music."));
  b.append(opt("close", "None", "Just the cover", store.get("vkind", 0) < 0, () => { store.set("vkind", -1); visual(); visualSheet(); }));
  KINDS.forEach(([n, s], i) => b.append(opt("visual", n, s, store.get("vkind", 0) === i, () => { store.set("vkind", i); visual(); visualSheet(); })));
  b.append(toggleOpt("Picture only", "Hide the cover, let the fractal fill the screen (tap the picture to bring it back)", store.get("vfull", false), v => { store.set("vfull", v); visual(); }));
  b.append(h("div", { class: "info", style: "margin:12px 12px 0" }, Engine.ctx ? "It follows the real sound." : "It follows its own beat. Turn on the sound engine (Sound) to make it follow the music."));
  b.append(h("div", { class: "t", style: "font-weight:500;margin:12px 12px 0" }, "How much it reacts"), slider(store.get("vint", 1) * 100, 200, v => store.set("vint", Math.max(0.1, v / 100))));
}
function qualitySheet() {
  const b = sheet("Sound quality"), pick = q => () => { store.set("quality", q); Ahead.clear(); closeSheet(); snack(q === "full" ? "Full quality from the next song" : "Smaller files from the next song"); if (tab === 3 && !stack.length) setTab(3); };
  b.append(h("div", { class: "info" }, "Smaller files start faster and use less data; full quality sounds a little better on good headphones."));
  b.append(opt("disc", "Smaller files", "128 kbps · quicker to load, less data", !fullQuality(), pick("small")));
  b.append(opt("sound", "Full quality", "As in the library · bigger files", fullQuality(), pick("full")));
}
function playbackSheet() {
  const b = sheet("Playback");
  b.append(toggleOpt("Even volume", IOS && !Engine.ctx ? "Every song about as loud as the next. On iPhones it needs the sound engine (Sound)." : "Every song about as loud as the next", evenOn(), v => { store.set("even", v); Vol.set(); }));
  if (IOS) return;
  b.append(h("div", { class: "t", style: "font-weight:500;margin:16px 12px 4px" }, "Crossfade"), h("div", { class: "info", style: "margin:0 12px 6px" }, "The end of a song fades into the next (never inside an album)."));
  for (const [v, n] of [[0, "Off"], [3, "3 seconds"], [6, "6 seconds"], [10, "10 seconds"]]) b.append(opt("fade", n, null, fadeS() === v, () => { store.set("xfade", v); playbackSheet(); }));
}
async function tastePage(what, title) {
  const p = page(); backBar(p, title); const ph = shims(p, 5);
  const INFO = { likes: "The songs you liked. Take one out and it isn't a like any more.", songs: "Every song it learned something about, and what: played through, skipped, liked. Forget one and it's as if it had never played.",
                 artists: "The artists it leans towards, from what you played and liked. Forget one to start that artist from scratch.", less: "Artists and songs it picks less, or never. Take one back and it can come up again." };
  try {
    const r = await api("/lite/v1/taste/list?what=" + what); ph.remove();
    p.append(h("div", { class: "note", style: "padding:4px 20px 8px" }, INFO[what]));
    if (!r.items.length) { p.append(h("div", { class: "tile" }, "Nothing here yet.")); return; }
    const list = h("div", { class: "rows" }); p.append(list);
    lazyList(list, r.items, x => {
      const lead = x.coverUrl ? h("img", { alt: "", loading: "lazy", src: media(x.coverUrl), style: x.kind === "artist" ? "border-radius:50%" : "" }) : h("div", { class: "ph" }, x.kind === "artist" ? initial(x.name) : "♪");
      const sub = [x.artist, x.marks].filter(Boolean).join("  ·  ");
      const row = h("button", { class: "row", onclick: () => x.kind === "artist" ? go2(() => artistPage(x.id, x.name)) : cmd("play_song", { id: x.id }, true) }, lead,
        h("div", { class: "tt" }, h("div", { class: "t" }, x.name), sub ? h("div", { class: "s" }, sub) : null),
        h("span", { class: "more", "aria-label": "Forget", onclick: async e => {
          e.stopPropagation();
          try { await post("/lite/v1/taste/forget", { kind: x.kind, id: x.id }); row.style.transition = "opacity .25s,transform .25s"; row.style.opacity = 0; row.style.transform = "translateX(40px)"; setTimeout(() => row.remove(), 260);
            homeData = null; snack(x.kind === "like" ? "Not a like any more" : "Forgotten: " + x.name); } catch (er) { snack(er.message); } } }, icon("close")));
      return row;
    });
  } catch (e) { ph.remove(); problem(p, e, () => tastePage(what, title)); }
}
function timerSheet() {
  const b = sheet("Sleep timer"), left = sleepAt ? sleepAt - Date.now() : 0;
  b.append(h("div", { class: "info" }, sleepEnd ? "Stops at the end of this song." : left > 0 ? "Stops in " + Math.ceil(left / 60000) + " min." : "The music stops by itself."));
  for (const m of [10, 20, 30, 45, 60, 90]) b.append(opt("moon", m + " minutes", null, false, () => { sleepAt = Date.now() + m * 60000; sleepEnd = false; snack("Stops in " + m + " min"); closeSheet(); render(); }));
  b.append(opt("disc", "At the end of this song", null, sleepEnd, () => { sleepEnd = true; sleepAt = 0; snack("Stops after this song"); closeSheet(); render(); }));
  if (left > 0 || sleepEnd) b.append(opt("close", "Turn the timer off", null, false, () => { sleepAt = 0; sleepEnd = false; note(""); snack("Timer off"); closeSheet(); render(); }));
}
function songSheet(s, remove) {
  const b = sheet(null), id = s.id;
  b.append(shead(s.coverUrl, s.name || s.title, s.artist));
  const go = (fn) => () => { closeSheet(); fn(); };
  b.append(opt("play", "Play now", null, false, go(() => cmd("play_song", { id }, true))));
  b.append(opt("queue", "Play next", null, false, go(() => { cmd("queue_next", { id }); snack("Plays next"); })));
  b.append(opt("plus", "Add to the queue", null, false, go(() => { cmd("queue_add", { id }); snack("Added to the queue"); })));
  b.append(opt("list", "Add to a playlist", null, false, () => addToPlaylist(id)));
  b.append(opt("radio", "Radio from this song", "Songs like it, starting with it", false, go(() => { cmd("radio", { id }, true); snack("Radio started"); })));
  if (s.artistId) b.append(opt("user", "Go to " + s.artist, null, false, go(() => { closePlayer(); go2(() => artistPage(s.artistId, s.artist)); })));
  if (s.albumId) b.append(opt("disc", "Go to the album", s.album, false, go(() => { closePlayer(); go2(() => albumPage(s.albumId)); })));
  if (remove) b.append(opt("close", "Take it out of this playlist", null, false, go(remove)));
}
async function addToPlaylist(id) {
  const b = sheet("Add to a playlist"), body = id ? { add: id } : { addCurrent: true };
  b.append(opt("plus", "New playlist…", null, false, () => ask("New playlist", "", async n => {
    try { const p = await post("/lite/v1/playlists", { name: n }); await post("/lite/v1/playlists/" + p.id, body); snack("Added to “" + n + "”"); } catch (e) { snack(e.message); } })));
  try {
    const r = await api("/lite/v1/playlists");
    const add = p => async () => {
      closeSheet();
      try { const x = await post("/lite/v1/playlists/" + encodeURIComponent(p.id), body);
        snack(x.already ? "Already in “" + p.name + "”" : x.asked ? "Sent to " + p.owner + " to accept" : "Added to “" + p.name + "”"); } catch (e) { snack(e.message); } };
    for (const p of r.mine) b.append(opt("list", p.name, nSongs(p.count) + (p.sharedWith.length ? "  ·  shared" : ""), false, add(p)));
    for (const p of r.shared || []) b.append(opt("share", p.name, p.owner + "'s  ·  " + (p.canAdd ? nSongs(p.count) : p.owner + " accepts it first"), false, add(p)));
  } catch (e) { snack(e.message); }
}
function moreSheet() {
  const t = track(); if (!t) return;
  const b = sheet(null), go = fn => () => { closeSheet(); fn(); };
  b.append(shead(t.coverUrl, t.title, t.artist));
  if (TOG) b.append(opt("people", "Stop listening along with " + TOG, null, false, go(stopAlong)));
  b.append(opt("list", "Add to a playlist", null, false, () => addToPlaylist(null)));
  b.append(opt("radio", "Radio from this song", "Replaces what comes next with songs like it", false, go(() => { cmd("radio", {}, true); snack("Radio started"); })));
  if (t.artistId) b.append(opt("mix", "Mix of this artist", null, false, go(() => { cmd("play_mix", { id: "artist:" + t.artistId }, true); snack("Playing " + t.artist); })));
  if (t.artistId) b.append(opt("user", "Go to " + t.artist, null, false, go(() => { closePlayer(); go2(() => artistPage(t.artistId, t.artist)); })));
  if (t.albumId) b.append(opt("disc", "Go to the album", t.album, false, go(() => { closePlayer(); go2(() => albumPage(t.albumId)); })));
  b.append(opt("close", "Never play this again", "It won't come up on its own any more", false, go(() => { cmd("dislike"); snack("Never again"); })));
  if (navigator.share) b.append(opt("share", "Share", null, false, go(() => navigator.share({ text: `Listening to ${t.title} by ${t.artist} on Karu Music 🎶` }).catch(() => {}))));
}

// ---------------------------------------------------------------- navigation
let tab = 0, stack = [], current = null, anim = "fade";
function page() {
  const p = h("div", { class: "page " + anim }), pages = $("#pages"), old = [...pages.children];
  pages.append(p);
  for (const o of old) { if (o.classList.contains("leaving")) { o.remove(); continue; } o.classList.add("leaving"); setTimeout(() => o.remove(), 260); }   // one left over from before goes at once
  return p;
}
function go2(build) { if (current) stack.push(current); current = build; anim = ""; build(); }
function goBack() { if (stack.length) { current = stack.pop(); anim = "back"; current(); } }
function setTab(k) {
  if (k === tab && current && !stack.length) { if (k === 0) homeData = null; }
  tab = k; stack = []; anim = "fade"; current = [homePage, libraryPage, playlistsPage, youPage][k]; current();
  const nav = $("#nav"), bs = nav.querySelectorAll("button");
  bs.forEach((b, i) => b.classList.toggle("on", i === k));
  const w = nav.clientWidth / 4; $("#pillbg").style.transform = `translateX(${w * k + (w - 64) / 2}px)`;
  bs[k].querySelector("svg").animate([{ transform: "scale(.6)" }, { transform: "scale(1)" }], { duration: 420, easing: "cubic-bezier(.3,1.8,.5,1)" });
}
function backBar(p, title) { const b = h("div", { class: "bar" }, h("button", { class: "ib", onclick: goBack }, icon("back")), title ? h("div", { style: "font-weight:500;margin-left:6px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis" }, title) : null); p.append(b); return b; }
function sec(p, t, s) { p.append(h("div", { class: "sec" }, h("h2", {}, t), s ? h("p", {}, s) : null)); }
function shims(p, n) { const w = h("div"); for (let i = 0; i < n; i++) w.append(h("div", { class: "shim" + (i === 0 ? " big" : "") })); p.append(w); return w; }
function problem(p, e, retry) { p.append(h("h1", {}, "Hmm."), h("p", { style: "color:var(--dim);padding:0 20px 16px" }, e.message || String(e)), h("div", { style: "padding:0 20px" }, h("button", { class: "pill p", onclick: retry }, "Try again"))); }
function stagger(el, i, step = 50) { el.classList.add("rise"); el.style.animationDelay = Math.min(i * step, 600) + "ms"; return el; }

function collage(covers, round) {
  const c = (covers || []).filter(Boolean), p = h("div", { class: "pic" + (c.length >= 4 ? " q" : "") });
  if (round) p.style.borderRadius = round;
  if (c.length >= 4) c.slice(0, 4).forEach(u => p.append(img(u))); else if (c.length) p.append(img(c[0]));
  else { const g = icon("mix"); g.style.cssText = "width:34%;height:34%;color:rgba(255,255,255,.5);position:absolute;left:33%;top:33%"; p.append(g); }
  return p;
}
function card(pic, t, s, open, play) {
  if (play) pic.append(h("span", { class: "fab press", onclick: e => { e.stopPropagation(); play(); } }, icon("play")));
  return h("button", { class: "card press", onclick: open }, pic, h("div", { class: "t" }, t), s ? h("div", { class: "s" }, s) : null);
}
function mixCard(x) {
  const ordered = x.id === "recent" || x.id === "top";
  return card(collage(x.covers), x.title, x.subtitle, () => go2(() => mixPage(x.id)), () => { cmd("play_mix", { id: x.id, ordered }, true); snack("Playing " + x.title); });
}
function albumCard(a) {
  const p = h("div", { class: "pic" }); p.append(img(a.coverUrl));
  return card(p, a.name || a.title, a.artist || a.subtitle, () => go2(() => albumPage(a.id)), () => { cmd("play_album", { id: a.id }, true); snack("Playing " + (a.name || a.title)); });
}
function bubble(a) {
  const p = h("div", { class: "pic" }, h("b", {}, initial(a.name))); p.append(img(a.coverUrl));
  return h("button", { class: "bubble press", onclick: () => go2(() => artistPage(a.id, a.name)) }, p, h("div", { class: "t" }, a.name));
}
function songRow(s, o = {}) {
  const dur = s.duration ? mmss(s.duration) : "";
  let sub = o.number ? s.artist : (s.artist || "") + (s.album ? "  ·  " + s.album : "");
  if (s.by) sub = "Added by " + s.by + "  ·  " + sub;
  if (dur) sub = sub ? sub + "  ·  " + dur : dur;
  const lead = o.number ? h("div", { class: "n" }, o.number) : (s.coverUrl ? h("img", { alt: "", loading: "lazy", src: media(s.coverUrl) }) : h("div", { class: "ph" }, "♪"));
  const more = o.hold !== null ? h("span", { class: "more", onclick: e => { e.stopPropagation(); o.hold ? o.hold() : songSheet(s, o.remove); } }, icon("more")) : null;
  return h("button", { class: "row" + (o.now ? " now" : ""), onclick: o.tap }, lead, h("div", { class: "tt" }, h("div", { class: "t" }, s.name || s.title), sub ? h("div", { class: "s" }, sub) : null), more);
}
/** Long lists: rows go in a few dozen at a time, as you scroll to them. */
function lazyList(parent, items, make, chunk = 60) {
  let i = 0;
  const sentinel = h("div", { style: "height:1px" });
  const more = () => { const end = Math.min(items.length, i + chunk); for (; i < end; i++) parent.insertBefore(make(items[i], i), sentinel); if (i >= items.length) io.disconnect(); };
  const io = new IntersectionObserver(es => { if (es.some(e => e.isIntersecting)) more(); }, { rootMargin: "600px" });
  parent.append(sentinel); more(); io.observe(sentinel);
}

// ---------------------------------------------------------------- Home
let homeData = null, homeAt = 0;
async function homePage() {
  const p = page();
  const hi = h("h1", {}, "Hello"), askp = h("p", {});
  p.append(h("div", { class: "greet rise" }, h("div", { style: "flex:1" }, hi, askp), bell(), h("button", { class: "ib", onclick: () => setTab(1) }, icon("search"))));
  paintBell();
  const hero = h("button", { class: "hero press rise", style: "animation-delay:60ms" }, h("div", { class: "rings" }, h("i"), h("i"), h("i"), h("i")),
    h("div", { class: "k" }, "RADIO KARU"), h("div", { class: "big" }, "Tune in"), h("div", { class: "s" }, "Starts on a random song, then plays what fits with it"),
    h("span", { class: "go" }, icon("radio")));
  hero.addEventListener("click", () => { hero.classList.add("kick"); setTimeout(() => hero.classList.remove("kick"), 2500); cmd("radio_karu", {}, true); snack("Radio Karu: tuning in…"); });
  p.append(hero);
  sec(p, "Make a playlist", "Say what you'd like to hear, in any words"); describeBox(p);
  if (IOS && !STANDALONE && !store.get("a2hs", false)) p.append(h("div", { class: "tile" }, "Tip: tap ", h("b", {}, "Share"), icon("iosshare"), " then ", h("b", {}, "Add to Home Screen"), " to have Karu Music as an app."));
  const fill = r => {
    hi.textContent = r.greeting; askp.textContent = r.ask; let d = 0;
    const t = track();
    if (t) p.append(stagger(h("button", { class: "cont press", onclick: () => { if (!playing()) toggle(); openPlayer(); } }, h("img", { alt: "", src: media(t.coverUrl) || null }),
      h("div", { class: "tt" }, h("div", { class: "k" }, "CONTINUE"), h("div", { style: "font-weight:500" }, t.title), h("div", { style: "font-size:13px;color:var(--dim)" }, t.artist + "  ·  " + (S.source || ""))),
      icon(playing() ? "pause" : "play")), d += 1));
    if (!r.learned) p.append(h("div", { class: "tile" }, "Tip: like ♥, skip and tap “less of this” as you listen. These picks learn from it."));
    const shelf = (title, sub, xs, make, step = 50) => { if (!xs || !xs.length) return; sec(p, title, sub); const s = h("div", { class: "shelf" }); xs.forEach((x, i) => s.append(stagger(make(x), i, step))); p.append(s); };
    p.append(listenShelf);
    shelf("Made for you", "Mixes from what you like, new every time", r.made, mixCard);
    sec(p, "What do you feel like?", "Pick the kind of sound; it starts right away");
    const ms = h("div", { class: "shelf" }), MC = [["#5b8def", "#1d2b64"], ["#43c6ac", "#191654"], ["#ff6a5b", "#6b1238"], ["#b18cff", "#2b1a5a"], ["#ffb45b", "#4a1f3d"]];
    r.moods.forEach((m, i) => {
      const w = document.createElementNS("http://www.w3.org/2000/svg", "svg"); w.setAttribute("viewBox", "0 0 400 100"); w.setAttribute("preserveAspectRatio", "none"); w.classList.add("w");
      w.innerHTML = `<path fill="#fff" d="M0 45 Q50 ${30 + i * 4} 100 45 T200 45 T300 45 T400 45 V100 H0Z"/><path fill="#fff" opacity=".6" d="M0 60 Q50 ${75 - i * 3} 100 60 T200 60 T300 60 T400 60 V100 H0Z"/>`;
      const b = h("button", { class: "mood press", style: `background:linear-gradient(135deg,${MC[i % 5][0]},${MC[i % 5][1]})`, onclick: () => { cmd("play_mix", { id: m.id }, true); snack(m.title + ": here it comes"); } }, w, h("b", {}, m.title), h("span", {}, m.subtitle));
      let t0; b.addEventListener("pointerdown", () => { t0 = setTimeout(() => { t0 = null; go2(() => mixPage(m.id)); }, 600); });
      b.addEventListener("pointerup", () => clearTimeout(t0));
      ms.append(stagger(b, i, 40));
    });
    p.append(ms);
    shelf("Yours", null, r.yours, mixCard);
    shelf("Jump back in", null, r.recent, x => x.kind === "album" ? albumCard(x) : (() => { const pic = h("div", { class: "pic" }); pic.append(img(x.coverUrl)); return card(pic, x.title, x.subtitle, () => cmd("play_song", { id: x.id }, true)); })());
    shelf("Your artists", null, r.artists, bubble);
    shelf("Fresh in the library", "The latest albums added", r.fresh, albumCard);
    if (r.more && r.more.length) { sec(p, "Explore", "By decade, language and style"); p.append(h("div", { class: "flow" }, r.more.map(x => h("button", { class: "chip press", onclick: () => go2(() => mixPage(x.id)) }, x.title)))); }
  };
  const listenShelf = h("div"); listening(listenShelf);
  if (homeData && Date.now() - homeAt < 180000) return fill(homeData);
  const ph = shims(p, 3);
  try { homeData = await api("/lite/v1/home"); homeAt = Date.now(); ph.remove(); fill(homeData); }
  catch (e) {
    ph.remove();
    if (Offline.count()) { sec(p, "No connection", "What's on this device plays anyway"); keptRows(p); }
    else problem(p, e, () => setTab(0));
  }
}

// ---------------------------------------------------------------- Library
let libSeg = 0, artistSort = "name", artistStyle = "", albumType = "newest";
const SORTS = [["name", "A–Z"], ["loved", "Your favourites"], ["songs", "Most songs"], ["albums", "Most albums"], ["new", "Newest"], ["random", "Surprise me"]];
const ALBUM_TYPES = [["newest", "Newest"], ["recent", "Played lately"], ["frequent", "Most played"], ["random", "Random"], ["alphabeticalByName", "A–Z"]];
function chips(list, cur, fn) { return h("div", { class: "chips" }, list.map(([k, n]) => h("button", { class: "chip press" + (k === cur ? " on" : ""), onclick: () => fn(k) }, n))); }
function libraryPage() {
  const p = page();
  p.append(h("h1", {}, "Library"));
  const q = h("input", { type: "search", placeholder: "Artists, albums, songs", enterkeyhint: "search", autocapitalize: "off", autocomplete: "off" });
  q.addEventListener("keydown", e => { if (e.key === "Enter" && q.value.trim()) { q.blur(); const s = q.value.trim(); go2(() => searchPage(s)); } });
  p.append(h("div", { class: "search" }, icon("search"), q));
  p.append(chips([[0, "Artists"], [1, "Albums"], [2, "Genres"], [3, "Liked"], ...(Offline.ok ? [[4, "On this device"]] : [])], libSeg, k => { libSeg = k; setTab(1); }));
  const body = h("div", { style: "margin-top:6px" }); p.append(body);
  [artists, albums, genres, liked, keptPage][libSeg](body);
}
async function artists(body) {
  body.append(chips(SORTS, artistSort, k => { artistSort = k; setTab(1); }));
  const styles = h("div", { class: "chips", style: "margin-bottom:6px" }); body.append(styles);
  const list = h("div", { class: "rows" }); body.append(list);
  const ph = shims(body, 6);
  try {
    const r = await api(`/lite/v1/library/bands?sort=${artistSort}&style=${encodeURIComponent(artistStyle)}`); ph.remove();
    styles.append(h("button", { class: "chip press" + (!artistStyle ? " on" : ""), onclick: () => { artistStyle = ""; setTab(1); } }, "All styles"),
      ...r.styles.map(s => h("button", { class: "chip press" + (artistStyle === s.id ? " on" : ""), onclick: () => { artistStyle = s.id; setTab(1); } }, s.name + "  " + s.count)));
    list.append(h("div", { class: "note" }, r.artists.length + " artists"));
    const items = []; let letter = "";
    for (const a of r.artists) {
      if (artistSort === "name") { let l = initial(a.name); if (!/\p{L}/u.test(l)) l = "#"; if (l !== letter) { letter = l; items.push(l); } }
      items.push(a);
    }
    lazyList(list, items, x => typeof x === "string" ? h("div", { class: "letter" }, x) : artistRow(x), 80);
  } catch (e) { ph.remove(); problem(body, e, () => setTab(1)); }
}
function artistRow(a) {
  const lead = h("div", { class: "ph", style: "position:relative;overflow:hidden" }, initial(a.name)); const im = img(a.coverUrl); im.style.cssText = "position:absolute;inset:0;width:100%;height:100%;object-fit:cover"; lead.append(im);
  const sub = a.albumCount + (a.albumCount === 1 ? " album" : " albums") + "  ·  " + a.songCount + " songs" + (a.style ? "  ·  " + a.style : "");
  const hrt = a.score > 0 ? icon("heartOn") : null; if (hrt) hrt.classList.add("heart");
  return h("button", { class: "row round", onclick: () => go2(() => artistPage(a.id, a.name)) }, lead, h("div", { class: "tt" }, h("div", { class: "t" }, a.name), h("div", { class: "s" }, sub)), hrt,
    h("span", { class: "more", onclick: e => { e.stopPropagation(); cmd("play_artist", { id: a.id, shuffle: true }, true); snack("Shuffling " + a.name); } }, icon("shuffle")));
}
function albums(body) {
  body.append(chips(ALBUM_TYPES, albumType, k => { albumType = k; setTab(1); }));
  albumGrid(body, `/lite/v1/library/albums?type=${albumType}&size=60`);
}
function albumGrid(parent, path) {
  const g = h("div", { class: "grid", style: "margin-top:8px" }), sentinel = h("div", { style: "height:1px" }); parent.append(g, sentinel);
  let offset = 0, busy = false, more = true;
  const load = async () => {
    if (busy || !more) return; busy = true;
    try { const r = await api(path + "&offset=" + offset); more = r.more; offset += r.albums.length; r.albums.forEach((a, i) => g.append(stagger(albumCard(a), i, 25))); if (!more) io.disconnect(); }
    catch (e) { snack(e.message); } busy = false;
  };
  const io = new IntersectionObserver(es => { if (es.some(e => e.isIntersecting)) load(); }, { rootMargin: "500px" }); io.observe(sentinel);
}
async function genres(body) {
  const ph = shims(body, 6);
  try {
    const r = await api("/lite/v1/library/genres"); ph.remove();
    const list = h("div", { class: "rows" }); body.append(list);
    lazyList(list, r.genres, g => {
      let hs = 0; for (const ch of g.name) hs = (hs * 31 + ch.charCodeAt(0)) % 360;
      return h("button", { class: "row", onclick: () => go2(() => genrePage(g.name)) }, h("div", { class: "ph", style: `background:linear-gradient(135deg,hsl(${hs} 70% 60%),hsl(${(hs + 40) % 360} 60% 25%))` }),
        h("div", { class: "tt" }, h("div", { class: "t" }, g.name), h("div", { class: "s" }, g.albumCount + " albums  ·  " + g.songCount + " songs")));
    });
  } catch (e) { ph.remove(); problem(body, e, () => setTab(1)); }
}
async function liked(body) {
  const ph = shims(body, 6);
  try {
    const r = await api("/lite/v1/likes"); ph.remove();
    if (!r.songs.length) { body.append(h("div", { class: "tile" }, "Nothing liked yet. Tap ♥ in the player, or double-tap the cover.")); return; }
    body.append(h("div", { class: "pills", style: "justify-content:flex-start;padding:4px 20px 10px;margin:0" }, h("button", { class: "pill p press", onclick: () => { cmd("likes", {}, true); snack("Playing your likes"); } }, icon("shuffle"), "Shuffle " + r.songs.length + " likes"), keepPill("likes", "all")));
    const list = h("div", { class: "rows" }); body.append(list);
    lazyList(list, r.songs, s => songRow(s, { tap: () => cmd("play_mix", { id: "likes", from: s.id }, true) }));
  } catch (e) { ph.remove(); problem(body, e, () => setTab(1)); }
}
// ---------------------------------------------------------------- a playlist from a sentence
const ASK_IDEAS = ["something calm for cooking", "loud rock from the 80s", "French songs for a lazy Sunday", "like Bob Marley but calmer", "happy songs to wake up"];
function describeBox(p) {
  const i = h("input", { type: "search", placeholder: "Describe it: “calm French songs for Sunday”", enterkeyhint: "go", maxlength: 300, autocomplete: "off" });
  const go = () => { const t = i.value.trim(); if (t.length < 3) { i.focus(); return; } i.blur(); go2(() => describePage(t)); };
  i.addEventListener("keydown", e => { if (e.key === "Enter") go(); });
  p.append(h("div", { class: "search ask" }, icon("spark"), i, h("button", { class: "ib", "aria-label": "Make it", onclick: go }, icon("next"))));
  p.append(h("div", { class: "chips", style: "margin-top:2px" }, ASK_IDEAS.map(x => h("button", { class: "chip press", onclick: () => go2(() => describePage(x)) }, x))));
}
async function describePage(text) {
  const p = page(); backBar(p, "“" + text + "”");
  const wait = h("div", { class: "tile", style: "text-align:center" }, h("div", { class: "spin" }), "Karu is picking songs…"); p.append(wait);
  try {
    const r = await post("/lite/v1/describe", { text }); wait.remove();
    detailHead(p, r.covers, r.name, r.understood + "  ·  " + nSongs(r.count), [
      h("button", { class: "pill p press", onclick: () => { cmd("play_ask", { id: r.key }, true); snack("Playing " + r.name); } }, icon("play"), "Play"),
      h("button", { class: "pill press", onclick: () => ask("Keep as a playlist", r.name, async n => { try { await post("/lite/v1/playlists", { name: n, ask: r.key }); snack("Kept as “" + n + "”"); } catch (e) { snack(e.message); } }) }, icon("plus"), "Keep"),
      h("button", { class: "pill press", onclick: () => { anim = "fade"; describePage(text); } }, icon("shuffle"), "Again")]);
    if (!r.songs.length) { p.append(h("div", { class: "tile" }, "Nothing in the library fits that. Try other words.")); return; }
    const list = h("div", { class: "rows" }); p.append(list);
    lazyList(list, r.songs, s => songRow(s, { tap: () => cmd("play_ask", { id: r.key, from: s.id }, true) }));
  } catch (e) { wait.remove(); problem(p, e, () => describePage(text)); }
}

// ---------------------------------------------------------------- your listening
const hm = m => m < 60 ? m + " min" : Math.floor(m / 60) + " h" + (m % 60 ? " " + (m % 60) + " min" : "");
async function listeningPage(days = 7) {
  const p = page(); backBar(p, "Your listening");
  p.append(chips([[7, "This week"], [30, "This month"]], days, k => { anim = "fade"; current = () => listeningPage(k); listeningPage(k); }));
  const ph = shims(p, 3);
  try {
    const r = await api("/lite/v1/history/summary?days=" + days); ph.remove();
    if (!r.plays) { p.append(h("div", { class: "tile" }, "Nothing played " + (days === 7 ? "this week" : "this month") + " yet. Songs count once you've listened to them for a bit.")); return; }
    const big = h("div", { class: "stats" });
    for (const [n, l] of [[hm(r.minutes), "listened"], [r.songs, r.songs === 1 ? "song" : "songs"], [r.artists, r.artists === 1 ? "artist" : "artists"]])
      big.append(h("div", { class: "stat" }, h("b", { style: "font-size:22px" }, String(n)), h("span", {}, l)));
    p.append(big);
    if (r.newArtists) p.append(h("div", { class: "note", style: "padding:8px 20px 0" }, "✨ " + r.newArtists + (r.newArtists === 1 ? " artist" : " artists") + " you hadn't played before"));
    const max = Math.max(1, ...r.bars.map(b => b.minutes));
    const chart = h("div", { class: "days" + (days > 7 ? " month" : "") });
    r.bars.forEach((b, i) => { const bar = h("i"); chart.append(h("div", { title: b.date + ": " + hm(b.minutes) }, h("div", { class: "col" }, bar), days === 7 || i % 5 === 0 ? h("span", {}, b.day) : h("span", {}, "")));
      setTimeout(() => { bar.style.transform = `scaleY(${Math.max(b.minutes ? 0.04 : 0, b.minutes / max)})`; }, 100 + i * (days === 7 ? 60 : 15)); });
    sec(p, "Minutes each day"); p.append(chart);
    if (r.topArtists.length) { sec(p, "Most played artists"); p.append(h("div", { class: "shelf" }, r.topArtists.map((a, i) => { const b = bubble(a); b.querySelector(".t").textContent = a.name + " · " + a.plays; return stagger(b, i, 50); }))); }
    if (r.topSongs.length) { sec(p, "Most played songs"); p.append(h("div", { class: "rows" }, r.topSongs.map((x, i) => stagger(songRow({ ...x, album: x.plays + (x.plays === 1 ? " play" : " plays") }, { tap: () => cmd("play_song", { id: x.id }, true) }), i, 40)))); }
    if (r.styles.length) {
      sec(p, "Styles"); const mx = Math.max(1, ...r.styles.map(x => x.plays));
      r.styles.forEach((x, i) => { const bar = h("i"); p.append(h("div", { class: "sbar" }, h("span", { style: "font-weight:500;font-size:14px" }, x.style), h("div", {}, bar)));
        setTimeout(() => { bar.style.transform = `scaleX(${Math.max(0.04, x.plays / mx)})`; }, 150 + i * 70); });
    }
  } catch (e) { ph.remove(); problem(p, e, () => listeningPage(days)); }
}

function keptRows(p) {
  const ls = Object.entries(Offline.lists).sort((a, b) => b[1].at - a[1].at);
  const rows = h("div", { class: "rows" }); p.append(rows);
  ls.forEach(([k, l], i) => rows.append(stagger(h("button", { class: "row", onclick: () => {
      const b = sheet(l.name);
      b.append(opt("play", "Play", nSongs(l.songs.length), false, () => { closeSheet(); playKept(l); }));
      b.append(opt("shuffle", "Shuffle", null, false, () => { closeSheet(); playKept(l, 0, true); }));
      b.append(opt("close", "Remove from this device", "It stays in the library", false, async () => { closeSheet(); await Offline.remove(k); snack("Removed"); if (current) { anim = "fade"; current(); } }));
    } }, h("div", { class: "ph" }, icon(l.kind === "album" ? "disc" : l.kind === "likes" ? "heartOn" : "list")),
    h("div", { class: "tt" }, h("div", { class: "t" }, l.name), h("div", { class: "s" }, nSongs(l.songs.length) + "  ·  " + (l.kind === "album" ? "album" : l.kind === "likes" ? "your likes" : "playlist"))),
    h("span", { class: "more", onclick: e => { e.stopPropagation(); playKept(l); } }, icon("play"))), i, 40)));
}
function keptPage(body) {
  if (!Offline.count()) { body.append(h("div", { class: "tile" }, "Nothing kept on this device yet. On a playlist, an album or your likes, tap Download: they play with no connection.")); return; }
  body.append(h("div", { class: "note", style: "padding:4px 20px" }, "Plays with no connection"));
  keptRows(body);
}
async function searchPage(q) {
  const p = page(); backBar(p, "“" + q + "”"); const ph = shims(p, 4);
  try {
    const r = await api("/lite/v1/library/search?q=" + encodeURIComponent(q)); ph.remove();
    if (!r.artists.length && !r.albums.length && !r.songs.length) { p.append(h("div", { class: "tile" }, "Nothing found for “" + q + "”.")); return; }
    if (r.artists.length) { sec(p, "Artists"); p.append(h("div", { class: "shelf" }, r.artists.map(bubble))); }
    if (r.albums.length) { sec(p, "Albums"); p.append(h("div", { class: "shelf" }, r.albums.map(albumCard))); }
    if (r.songs.length) { sec(p, "Songs"); p.append(h("div", { class: "rows" }, r.songs.map((s, i) => stagger(songRow(s, { tap: () => cmd("play_song", { id: s.id }, true) }), i, 30)))); }
  } catch (e) { ph.remove(); problem(p, e, () => searchPage(q)); }
}

// ---------------------------------------------------------------- artist, album, genre, mix, playlist
async function artistPage(id, name) {
  const p = page(); backBar(p);
  const pic = h("div", { class: "pic", style: "width:180px;border-radius:50%;display:grid;place-items:center;box-shadow:0 12px 30px rgba(0,0,0,.5)" }, h("b", { style: "font-size:64px;color:var(--dim);position:absolute" }, initial(name)));
  const sub = h("div", { class: "sub" });
  p.append(h("div", { class: "head rise" }, pic, h("h1", {}, name), sub, h("div", { class: "pills" },
    h("button", { class: "pill p press", onclick: () => { cmd("play_artist", { id, shuffle: true }, true); snack("Shuffling " + name); } }, icon("shuffle"), "Shuffle"),
    h("button", { class: "pill press", onclick: () => { cmd("radio", { query: name }, true); snack("Radio like " + name); } }, icon("radio"), "Radio"))));
  try {
    const r = await api("/lite/v1/library/artist/" + encodeURIComponent(id));
    const im = img(r.coverUrl); im.style.position = "relative"; pic.append(im);
    const songs = r.albums.reduce((n, a) => n + (a.songCount || 0), 0);
    sub.textContent = r.albums.length + (r.albums.length === 1 ? " album" : " albums") + "  ·  " + songs + " songs";
    sec(p, "Albums"); const g = h("div", { class: "grid" });
    r.albums.forEach((a, i) => g.append(stagger(albumCard({ ...a, artist: a.year ? String(a.year) : a.songCount + " songs" }), i, 40)));
    p.append(g);
  } catch (e) { snack(e.message); }
}
async function albumPage(id) {
  const p = page(); backBar(p);
  const pic = h("div", { class: "pic", style: "width:min(280px,70vw)" }), name = h("h1", {}), art = h("div", { class: "art" }), meta = h("div", { class: "sub", style: "margin-top:4px" });
  p.append(h("div", { class: "head rise" }, pic, name, art, meta, h("div", { class: "pills" },
    h("button", { class: "pill p press", onclick: () => { cmd("play_album", { id }, true); snack("Playing the album"); } }, icon("play"), "Play"),
    h("button", { class: "pill press", onclick: () => { cmd("play_album", { id, shuffle: true }, true); snack("Shuffling the album"); } }, icon("shuffle"), "Shuffle"), keepPill("album", id))));
  const list = h("div", { class: "rows" }); p.append(list);
  try {
    const r = await api("/lite/v1/library/album/" + encodeURIComponent(id));
    pic.append(img(r.coverUrl)); name.textContent = r.name; art.textContent = r.artist;
    if (r.artistId) art.addEventListener("click", () => go2(() => artistPage(r.artistId, r.artist)));
    meta.textContent = [r.year || null, r.tracks.length + " songs", r.duration ? Math.round(r.duration / 60) + " min" : null, r.genre || null].filter(Boolean).join("  ·  ");
    r.tracks.forEach((s, i) => list.append(stagger(songRow(s, { number: s.track || i + 1, tap: () => cmd("play_album", { id, from: s.id }, true) }), i, 30)));
  } catch (e) { snack(e.message); }
}
function genrePage(name) {
  const p = page(); backBar(p); p.append(h("h1", {}, name));
  p.append(h("div", { style: "padding:4px 20px 6px" }, h("button", { class: "pill p press", onclick: () => { cmd("shuffle", { query: name }, true); snack("Playing some " + name); } }, icon("shuffle"), "Shuffle " + name)));
  albumGrid(p, `/lite/v1/library/albums?type=byGenre&genre=${encodeURIComponent(name)}&size=60`);
}
const nSongs = n => n + (n === 1 ? " song" : " songs");
const ago = s => s < 120 ? "just now" : s < 3600 ? Math.round(s / 60) + " min ago" : Math.round(s / 3600) + " h ago";
async function listening(box) {
  try {
    const r = await api("/lite/v1/listening");
    if (!r.people.length) return;
    const withMe = (r.withMe || []).length ? r.withMe.join(", ") + " listening along with you" : null;
    sec(box, "Listening now", withMe || "What the others are playing · tap to listen along");
    const s = h("div", { class: "shelf" });
    r.people.forEach((x, i) => {
      const pic = h("div", { class: "pic" }); pic.append(img(x.song.coverUrl));
      pic.append(h("span", { class: "who" }, x.now ? h("i") : null, x.name));
      const open = () => {
        const b = sheet(null); b.append(shead(x.song.coverUrl, x.song.name, x.song.artist + "  ·  " + x.name + (x.now ? ", now" : ", " + ago(x.ago))));
        if (x.joined) b.append(opt("people", "Stop listening along", "Back to your own music", false, () => { closeSheet(); stopAlong(); }));
        else if (x.canJoin) b.append(opt("people", "Listen along with " + x.name, "The same songs as " + x.name + ", at the same time", false, () => { closeSheet(); listenAlong(x); }));
        b.append(opt("play", "Play this song", null, false, () => { closeSheet(); cmd("play_song", { id: x.song.id }, true); }));
        b.append(opt("more", "More about the song", null, false, () => songSheet(x.song)));
      };
      s.append(stagger(card(pic, x.song.name, x.song.artist + "  ·  " + (x.now ? "now" : ago(x.ago)), open,
        () => { if (x.canJoin) listenAlong(x); else { cmd("play_song", { id: x.song.id }, true); snack("Playing " + x.song.name); } }), i, 50));
    });
    box.append(s);
  } catch (e) { /* the rest of the home page still shows */ }
}
function detailHead(p, covers, name, sub, buttons) {
  const pic = collage(covers); pic.style.width = "220px"; pic.style.boxShadow = "0 18px 40px rgba(0,0,0,.5)";
  p.append(h("div", { class: "head rise" }, pic, h("h1", {}, name), h("div", { class: "sub" }, sub), h("div", { class: "pills" }, buttons)));
}
async function mixPage(id) {
  const p = page(); backBar(p); const ph = shims(p, 5);
  try {
    const r = await api("/lite/v1/mix/" + encodeURIComponent(id)); ph.remove();
    const ordered = id === "recent" || id === "top";
    detailHead(p, r.covers, r.name, r.subtitle + "  ·  " + r.count + " songs", [
      h("button", { class: "pill p press", onclick: () => { cmd("play_mix", { id, ordered }, true); snack("Playing " + r.name); } }, icon("play"), "Play"),
      h("button", { class: "pill press", onclick: () => ask("Save as a playlist", r.name, async n => { try { await post("/lite/v1/playlists", { name: n, mix: id }); snack("Saved “" + n + "”"); } catch (e) { snack(e.message); } }) }, icon("plus"), "Save")]);
    if (!r.songs.length) { p.append(h("div", { class: "tile" }, "Nothing here yet. Listen a little and come back.")); return; }
    const list = h("div", { class: "rows" }); p.append(list);
    lazyList(list, r.songs, s => songRow(s, { tap: () => cmd("play_mix", { id, ordered, from: s.id }, true) }));
  } catch (e) { ph.remove(); problem(p, e, () => mixPage(id)); }
}
async function playlistPage(id) {
  const p = page(); backBar(p); const ph = shims(p, 5);
  const path = "/lite/v1/playlists/" + encodeURIComponent(id), again = () => { anim = "fade"; playlistPage(id); };
  try {
    const r = await api(path); ph.remove();
    const own = r.role === "owner";
    const sub = nSongs(r.count) + (own ? (r.sharedWith.length ? "  ·  shared with " + r.sharedWith.join(", ") : "") : "  ·  " + r.owner + "'s playlist");
    detailHead(p, r.covers, r.name, sub, [
      h("button", { class: "pill p press", onclick: () => { cmd("play_list", { id }, true); snack("Playing " + r.name); } }, icon("play"), "Play"),
      h("button", { class: "pill press", onclick: () => { cmd("play_list", { id, shuffle: true }, true); snack("Shuffling " + r.name); } }, icon("shuffle"), "Shuffle"),
      own ? h("button", { class: "pill press", onclick: () => shareSheet(id, r) }, icon("share"), "Share") : null, keepPill("playlist", id),
      h("button", { class: "ib", onclick: () => {
        const b = sheet(r.name);
        if (own) {
          b.append(opt("share", "Share with…", r.sharedWith.length ? r.sharedWith.join(", ") : "Let someone play it and add songs", false, () => shareSheet(id, r)));
          b.append(opt("lyrics", "Rename", null, false, () => ask("Rename", r.name, async n => { try { await post(path, { name: n }); again(); } catch (e) { snack(e.message); } })));
          b.append(opt("close", "Delete this playlist", r.sharedWith.length ? "It goes for the people you shared it with too" : "The songs stay in the library", false, async () => {
            if (!confirm("Delete “" + r.name + "”?")) return; closeSheet();
            try { await post(path, null, "DELETE"); snack("Deleted"); goBack(); } catch (e) { snack(e.message); } }));
        } else {
          b.append(h("div", { class: "info" }, r.canAdd ? r.owner + " lets you add songs to it." : "Songs you add go to " + r.owner + ", who accepts them or not."));
          b.append(opt("close", "Take it off my list", r.owner + " keeps it", false, async () => {
            closeSheet(); try { await post(path, null, "DELETE"); snack("Taken off your list"); goBack(); } catch (e) { snack(e.message); } }));
        }
      } }, icon("more"))]);
    if (own && r.asks.length) {
      sec(p, "Waiting for you", r.asks.length === 1 ? "A song someone wants to add" : r.asks.length + " songs others want to add");
      const w = h("div", { class: "rows" }); p.append(w);
      for (const s of r.asks) {
        const row = songRow(s, { tap: () => cmd("play_song", { id: s.id }, true), hold: null });
        const yes = h("button", { class: "pill p press", style: "padding:6px 12px;flex:none", onclick: async e => { e.stopPropagation(); try { await post(path, { accept: s.id }); snack("Added"); again(); } catch (x) { snack(x.message); } } }, "Add");
        const no = h("button", { class: "pill press", style: "padding:6px 12px;flex:none;margin-left:6px", onclick: async e => { e.stopPropagation(); try { await post(path, { decline: s.id }); row.remove(); snack("Left out"); } catch (x) { snack(x.message); } } }, "No");
        row.append(yes, no); w.append(row);
      }
      sec(p, "In the playlist");
    }
    if (!r.songs.length) { p.append(h("div", { class: "tile" }, "Empty for now. In the player, tap + to add the song playing; or ⋯ on any song.")); return; }
    const list = h("div", { class: "rows" }); p.append(list);
    lazyList(list, r.songs, s => { const row = songRow(s, { tap: () => cmd("play_list", { id, from: s.id }, true),
      remove: s.mine ? async () => { try { await post(path, { remove: s.id }); row.remove(); snack("Taken out"); } catch (e) { snack(e.message); } } : undefined }); return row; });
  } catch (e) { ph.remove(); problem(p, e, () => playlistPage(id)); }
}
async function shareSheet(id, r) {
  const b = sheet("Share “" + r.name + "”"); b.append(h("div", { class: "shim" }));
  const path = "/lite/v1/playlists/" + encodeURIComponent(id);
  try {
    const [ppl, cur] = await Promise.all([api("/lite/v1/people"), api(path)]); b.replaceChildren();
    const has = Object.fromEntries((cur.shares || []).map(x => [x.id, x]));
    b.append(h("div", { class: "info" }, "They'll find it under Playlists → Shared with you, and can play it. Choose whether they add songs freely or you accept each one."));
    if (!ppl.people.length) b.append(h("div", { class: "info" }, "Nobody else has Karu Music yet."));
    for (const x of ppl.people) {
      const s = has[x.id];
      b.append(opt("user", x.name, !s ? "Not shared" : s.canAdd ? "Shared · adds songs freely" : "Shared · you accept their songs", !!s, () => {
        const c = sheet(x.name), go = async (body, msg) => { closeSheet(); try { await post(path, body); snack(msg); if (current) { anim = "fade"; current(); } } catch (e) { snack(e.message); } };
        c.append(opt("check", "Share · I accept the songs they add", "Each song they add waits for your OK", s && !s.canAdd, () => go({ share: x.id, canAdd: false }, "Shared with " + x.name)));
        c.append(opt("plus", "Share · they add songs freely", "What they add goes straight in", s && s.canAdd, () => go({ share: x.id, canAdd: true }, "Shared with " + x.name)));
        if (s) c.append(opt("close", "Stop sharing with " + x.name, null, false, () => go({ unshare: x.id }, "No longer shared with " + x.name)));
      }));
    }
  } catch (e) { b.replaceChildren(h("div", { class: "info" }, e.message)); }
}
async function playlistsPage() {
  const p = page();
  p.append(h("div", { style: "display:flex;align-items:center;padding-right:20px" }, h("h1", { style: "flex:1" }, "Playlists"),
    h("button", { class: "pill p press", onclick: () => ask("New playlist", "", async n => { try { await post("/lite/v1/playlists", { name: n }); snack("Made “" + n + "”"); setTab(2); } catch (e) { snack(e.message); } }) }, icon("plus"), "New")));
  const ph = shims(p, 4);
  try {
    const r = await api("/lite/v1/playlists"); ph.remove();
    sec(p, "Yours", r.mine.length ? null : "Make your own: tap New, or add the song playing from the player's ⋯");
    p.append(h("div", { class: "rows" }, r.mine.map((x, i) => {
      const pic = collage(x.covers); pic.style.cssText += ";width:60px;border-radius:12px;flex:none";
      const sub = nSongs(x.count) + (x.sharedWith.length ? "  ·  shared with " + x.sharedWith.join(", ") : "");
      return stagger(h("button", { class: "row", onclick: () => go2(() => playlistPage(x.id)) }, pic, h("div", { class: "tt" }, h("div", { class: "t" }, x.name), h("div", { class: "s" }, sub),
          x.asks ? h("div", { class: "s", style: "color:var(--accent);font-weight:600" }, x.asks === 1 ? "1 song waiting for your OK" : x.asks + " songs waiting for your OK") : null),
        h("span", { class: "more", onclick: e => { e.stopPropagation(); cmd("play_list", { id: x.id }, true); snack("Playing " + x.name); } }, icon("play"))), i, 40);
    })));
    if ((r.shared || []).length) {
      sec(p, "Shared with you", "Playlists others made for you to listen to and add to");
      p.append(h("div", { class: "rows" }, r.shared.map((x, i) => {
        const pic = collage(x.covers); pic.style.cssText += ";width:60px;border-radius:12px;flex:none";
        return stagger(h("button", { class: "row", onclick: () => go2(() => playlistPage(x.id)) }, pic, h("div", { class: "tt" }, h("div", { class: "t" }, x.name), h("div", { class: "s" }, "From " + x.owner + "  ·  " + nSongs(x.count))),
          h("span", { class: "more", onclick: e => { e.stopPropagation(); cmd("play_list", { id: x.id }, true); snack("Playing " + x.name); } }, icon("play"))), i, 40);
      })));
    }
    sec(p, "From a sentence", "Describe it, and Karu picks the songs"); describeBox(p);
    sec(p, "Made for you", "Kept up to date as you listen");
    p.append(h("div", { class: "grid" }, r.smart.map((x, i) => stagger(mixCard(x), i, 50))));
  } catch (e) { ph.remove(); problem(p, e, () => setTab(2)); }
}

// ---------------------------------------------------------------- You
async function youPage() {
  const p = page();
  const av = h("div", { style: "width:72px;height:72px;border-radius:50%;display:grid;place-items:center;font-size:30px;font-weight:900;color:var(--on);background:linear-gradient(135deg,var(--accent),color-mix(in srgb,var(--accent),var(--deep) 60%));flex:none" });
  const nm = h("h1", { style: "padding:0" }, "…");
  p.append(h("div", { class: "rise", style: "display:flex;align-items:center;gap:16px;padding:20px 20px 6px" }, av, h("div", {}, nm, h("div", { style: "color:var(--dim);font-size:14px" }, "Your music profile"))));
  const stats = h("div", { class: "stats" }); p.append(stats);
  const body = h("div"); p.append(body);
  const stat = (n, l, i, what) => { const b = h("b", {}, "0"); stats.append(stagger(h("button", { class: "stat press", style: "text-align:left", onclick: () => go2(() => tastePage(what, l)) }, b, h("span", {}, l + " ›")), i, 80));
    const t0 = performance.now(); const f = now => { const k = Math.min(1, (now - t0) / 900); b.textContent = Math.round(n * (1 - Math.pow(1 - k, 3))); if (k < 1) requestAnimationFrame(f); }; requestAnimationFrame(f); };
  try {
    const me = await api("/lite/v1/me"), t = me.taste || {};
    nm.textContent = me.name; av.textContent = initial(me.name);
    stat(t.likes || 0, "liked", 0, "likes"); stat(t.songs || 0, "songs learned", 1, "songs"); stat((t.favourite_artists || []).length, "favourite artists", 2, "artists");
    if ((t.favourite_artists || []).length) { sec(body, "Leaning towards"); body.append(h("div", { class: "flow" }, t.favourite_artists.map((a, i) => h("span", { class: "chip" + (i === 0 ? " on" : "") }, a.name)))); }
    if ((t.styles || []).length) {
      sec(body, "Your styles"); const max = Math.max(1, ...t.styles.map(s => s.score));
      t.styles.forEach((s, i) => { const bar = h("i"); body.append(h("div", { class: "sbar" }, h("span", { style: "font-weight:500;font-size:14px" }, s.style.replace("_", " ").replace(/^./, c => c.toUpperCase())), h("div", {}, bar)));
        setTimeout(() => { bar.style.transform = `scaleX(${Math.max(0.04, s.score / max)})`; }, 120 + i * 70); });
    }
    if ((t.less_of || []).length) { sec(body, "Less of", "Tap to see them all, and take any back"); body.append(h("div", { class: "flow" }, t.less_of.map(a => h("button", { class: "chip press", onclick: () => go2(() => tastePage("less", "Less of")) }, a.name)))); }
    if (!t.songs) body.append(h("div", { class: "tile" }, "Nothing learned yet. Like, skip and tap “less of this” as you listen: the picks follow."));
  } catch (e) { body.append(h("div", { class: "tile", style: "color:var(--red)" }, e.message)); }
  try {
    const w = await api("/lite/v1/history/summary?days=7");
    body.append(h("button", { class: "tile press", style: "display:flex;align-items:center;gap:14px;width:calc(100% - 40px);text-align:left;color:inherit", onclick: () => go2(() => listeningPage(7)) },
      icon("chart"), h("div", { style: "flex:1" }, h("div", { style: "font-weight:700;color:var(--text,#fff)" }, "Your listening"),
        h("div", {}, w.plays ? "This week: " + hm(w.minutes) + ", " + nSongs(w.songs) + (w.topArtists[0] ? ", mostly " + w.topArtists[0].name : "") : "See what you played this week and this month")), icon("next")));
  } catch (e) {}
  try { store.set("showL", (await api("/lite/v1/settings")).showListening); } catch (e) {}
  sec(body, "Settings");
  const k = store.get("vkind", 0);
  body.append(h("div", { style: "padding:0 8px" },
    opt("sound", "Sound", Engine.wanted() ? PRESETS[store.get("preset", 0)][0] + (store.get("bass", 0) > 0 ? " · extra bass" : "") : "Sound engine off", false, soundSheet),
    opt("visual", "Moving picture", k < 0 ? "Off" : KINDS[k][0], false, visualSheet),
    opt("moon", "Sleep timer", sleepAt || sleepEnd ? "On" : "Off", false, timerSheet),
    opt("disc", "Sound quality", fullQuality() ? "Full quality (bigger files)" : "Smaller files (128 kbps, quicker to load)", false, qualitySheet),
    opt("fade", "Playback", (evenOn() ? "Even volume" : "Volume as recorded") + (fadeS() ? " · crossfade " + fadeS() + " s" : ""), false, playbackSheet),
    opt("upload", "Send songs to the library", "Add your own music for everyone", false, uploadSheet),
    opt("idea", "Ideas and problems", "Say what to add or what went wrong", false, () => feedbackSheet()),
    toggleOpt("Show what I'm listening to", "The others see it under Listening now", store.get("showL", true), async v => {
      try { await post("/lite/v1/settings", { showListening: v }); store.set("showL", v); snack(v ? "The others can see what you play" : "Hidden from the others"); } catch (e) { snack(e.message); } }),
    IOS && !STANDALONE ? opt("plus", "Add to Home Screen", "Tap Share in Safari, then Add to Home Screen. Open it from there and paste your invite once more.", false, () => { store.set("a2hs", true); snack("Share → Add to Home Screen"); }) : null,
    opt("mix", "Forget what it learned", "Start the picks from scratch (your likes go too)", false, async () => {
      if (!confirm("Start the picks from scratch? Your likes go too.")) return;
      try { await post("/lite/v1/taste/reset", {}); S = null; homeData = null; snack("Forgotten"); setTab(3); } catch (e) { snack(e.message); } }),
    opt("close", "Sign out", null, false, () => { if (confirm("Sign out of Karu Music on this device?")) { au.pause(); store.del("token"); TOKEN = ""; location.replace(location.pathname); } })));
  body.append(h("div", { class: "note", style: "padding:16px 20px" }, "Karu Music for the web · " + location.host));
}

// ---------------------------------------------------------------- sign in, and start
function tokenFrom(s) { s = (s || "").trim(); const i = s.indexOf("#"); const t = (i >= 0 ? s.slice(i + 1) : s).trim(); return /^[A-Za-z0-9_-]{20,}$/.test(t) ? t : ""; }
function setup(msg) {
  const box = h("div", { id: "setup" }), inp = h("input", { type: "text", placeholder: "https://… #…", autocapitalize: "off", autocomplete: "off", spellcheck: "false" }), err = h("div", { class: "err" }, msg || "");
  const go = async () => {
    const t = tokenFrom(inp.value); if (!t) { err.textContent = "That doesn't look like an invite."; return; }
    err.style.color = "var(--dim)"; err.textContent = "Connecting…"; TOKEN = t;
    try { await api("/lite/v1/me"); store.set("token", t); box.remove(); start(); }
    catch (e) { TOKEN = ""; err.style.color = ""; err.textContent = "Couldn't connect: " + e.message; }
  };
  inp.addEventListener("keydown", e => { if (e.key === "Enter") go(); });
  box.append(h("div", { class: "logo rise" }, "Karu", h("br"), "Music"), h("p", { class: "rise", style: "animation-delay:80ms" }, "Your music, your own profile. It learns what you love as you listen."),
    h("small", {}, "Paste the invite you were sent. It's your personal key: keep it to yourself."), inp, err,
    h("button", { class: "pill p press", onclick: go }, "Connect"),
    IOS && !STANDALONE ? h("div", { class: "tip" }, h("b", {}, "On iPhone: "), "tap Share", icon("iosshare"), " then ", h("b", {}, "Add to Home Screen"), " first, open Karu Music from there, and paste the invite in it.") : null);
  document.body.append(box);
}
function start() {
  if (!$("#padd") || !$("#acts")) {   // an old copy of the page with this script: get the page again, once
    if (!sessionStorage.getItem("km_reloaded")) { sessionStorage.setItem("km_reloaded", "1"); location.reload(); return; }
  } else sessionStorage.removeItem("km_reloaded");
  $("#bottom").classList.remove("hidden");
  const names = [["home", "Home"], ["library", "Library"], ["list", "Playlists"], ["user", "You"]];
  $("#nav").append(...names.map(([ic, n], i) => h("button", { onclick: () => setTab(i) }, icon(ic), n)));
  $("#mini").addEventListener("click", e => { if (!e.target.closest("#mplay,#mnext")) openPlayer(); });
  setIcon($("#mnext"), "next");
  $("#mplay").addEventListener("click", () => toggle()); $("#mnext").addEventListener("click", () => cmd("next"));
  $("#dim").addEventListener("click", closeSheet);
  // a sheet goes away when pulled down by its top
  const sh = $("#sheet"); let y0 = null;
  sh.addEventListener("pointerdown", e => { if (!e.target.closest(".body")) { y0 = e.clientY; sh.style.transition = "none"; sh.setPointerCapture(e.pointerId); } });
  sh.addEventListener("pointermove", e => { if (y0 !== null) sh.style.transform = `translateY(${Math.max(0, e.clientY - y0)}px)`; });
  const drop = e => { if (y0 === null) return; const dy = e.clientY - y0; y0 = null; sh.style.transition = ""; sh.style.transform = ""; if (dy > 80) closeSheet(); };
  sh.addEventListener("pointerup", drop); sh.addEventListener("pointercancel", drop);
  setupPlayer();
  setTab(0);
  fetchState(false); pollNotices(false);
  requestAnimationFrame(loop);
  addEventListener("resize", () => { const w = $("#nav").clientWidth / 4; $("#pillbg").style.transform = `translateX(${w * tab + (w - 64) / 2}px)`; });
}
(function boot() {
  const fromLink = tokenFrom(location.hash);
  if (fromLink) {
    // an invite link: keep it in the address while in Safari (Add to Home Screen may take it along); clear it in the app
    TOKEN = fromLink;
    api("/lite/v1/me").then(() => { store.set("token", fromLink); if (STANDALONE || !IOS) history.replaceState(null, "", location.pathname); start(); })
      .catch(e => { TOKEN = store.get("token", ""); history.replaceState(null, "", location.pathname); if (TOKEN) start(); else setup(e.message); });
    return;
  }
  if (TOKEN) start(); else setup();
})();

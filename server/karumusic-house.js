// The dashboard's Karu Music: /lite/web/?house=1, opened by the dashboard (shell.js) in a window that stays loaded.
// That window is the house's speaker. Its profile is "home" and it plays music.py's one house player (musiclite.py's
// HOUSE), so "Karu, play Radiohead", automations, the phone app's remote and the dashboard's music card all play here.
// Loaded before karumusic.js; karumusic.js reads window.KM_HOUSE in four places (its key, the X-House header, the
// volume, play/pause). Without ?house=1, or with no Karu key in this browser, it does nothing: the normal app.
// What it adds: play/pause and the volume are the server's (music.py's "playing" and "volume"), followed by polling
// the state every 1.5 s; the dashboard lowers the music while Karu speaks or listens (duck()) and reads what plays.
"use strict";
(() => {
if (new URLSearchParams(location.search).get("house") !== "1") return;
let key = "";
try { key = localStorage.tok || ""; } catch (e) {}   // the dashboard's own key (same origin): any Karu user's
if (!key) return;
const SPEAKER = new URLSearchParams(location.search).get("speaker") !== "0";   // speaker=0: a remote (a phone's dashboard): shows and controls, plays nothing
let vol = 0.6, duck = 1, busy = false;

function follow(st) {   // the server's play/pause and volume
  vol = Math.max(0, Math.min(1, (st.volume ?? 60) / 100));
  if (!SPEAKER) { wantPlay = false; if (!au.paused) au.pause(); return; }
  wantPlay = !!st.playing;
  if (!st.playing) { if (!au.paused && !isSilence()) au.pause(); }
  else if (loaded === keyOf(st) && au.paused && !au.ended && au.src && !isSilence()) au.play().catch(() => {});
  Vol.set();
}

async function poll() {
  if (busy || !TOKEN) return; busy = true;
  try {
    const st = await api("/lite/v1/state" + (SPEAKER ? "?speaker=1" : ""));   // a speaker tells the server it's there (music.player_online)
    const same = S && st.rev === S.rev && st.seq === S.seq && st.volume === S.volume && st.playing === S.playing;
    if (same) follow(st); else apply(st, !!st.playing);
  } catch (e) { /* next time */ }
  busy = false;
}

window.KM_HOUSE = {
  token: key,
  speaker: SPEAKER,
  gain: () => vol * duck,
  toggle() { const on = SPEAKER ? playing() || wantPlay : !!(S && S.playing); cmd(on ? "pause" : "resume"); return true; },   // the server decides; this follows
  duck(f) { duck = Math.max(0, Math.min(1, +f || 0)); try { Vol.set(); } catch (e) {} },
  poll,
  get audio() { return au; },
  playing: () => playing(),
  track: () => track(),
  get playerOpen() { return playerOpen; },
  get lyricsOn() { return lyricsOn; },
  openPlayer() { closeSheet(); openPlayer(); },
  closePlayer() { closePlayer(); },
  lyrics(on) { if (on) { closeSheet(); openPlayer(); } if (!!on !== lyricsOn) toggleLyrics(); },
  tab(k) { closeSheet(); closePlayer(); setTab(k); },   // 0 home, 1 library, 2 playlists, 3 you
};

addEventListener("DOMContentLoaded", () => {
  const plain = apply;
  apply = function (st, play) {   // every state from the server (commands' answers too) carries play/pause and the volume
    if (!st || !st.house) return plain(st, play);
    wantPlay = SPEAKER && !!st.playing;
    plain(st, wantPlay);
    follow(st);
  };
  poll(); setInterval(poll, 1500);
});
})();

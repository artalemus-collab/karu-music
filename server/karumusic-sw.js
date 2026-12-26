// Karu Music's service worker (served at /lite/web/sw.js): it keeps the app itself (the page, its script, icons) so
// the web app opens with no connection, and the songs kept on the device (Cache Storage "km-kept", karumusic.js's
// Offline) play. Always the network first: an edit on the server shows at the next open; the kept copy only when
// there's no connection. Nothing else is touched: the API, songs and covers go to the network as usual.
"use strict";
const SHELL = "km-shell-v1";
const FILES = ["/lite/web/", "/lite/web/karumusic.js", "/lite/web/manifest.json", "/lite/web/icon-192.png", "/lite/web/icon-512.png"];

self.addEventListener("install", e => {
  e.waitUntil(caches.open(SHELL).then(c => c.addAll(FILES)).catch(() => {}));
  self.skipWaiting();
});
self.addEventListener("activate", e => e.waitUntil(self.clients.claim()));
self.addEventListener("fetch", e => {
  const u = new URL(e.request.url);
  if (e.request.method !== "GET" || u.origin !== self.location.origin) return;
  const path = u.pathname === "/lite/web" ? "/lite/web/" : u.pathname;
  if (!FILES.includes(path)) return;
  e.respondWith(fetch(e.request).then(r => {
    if (r.ok) { const copy = r.clone(); caches.open(SHELL).then(c => c.put(path, copy)).catch(() => {}); }
    return r;
  }).catch(() => caches.match(path).then(r => r || Response.error())));
});

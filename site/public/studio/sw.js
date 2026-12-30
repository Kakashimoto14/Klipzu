const CACHE_NAME = "klipzu-studio-v2-5-0";
const APP_SHELL = [
  "/studio/",
  "/studio/index.html",
  "/studio/studio.css",
  "/studio/manifest.webmanifest",
  "/studio/icons/icon-192.png",
  "/studio/icons/icon-512.png",
  "/studio/js/app.js",
  "/studio/js/nav.js",
  "/studio/js/library-ui.js",
  "/studio/js/beat-analyzer.js",
  "/studio/js/midi-engine.js",
  "/studio/js/auto-edit.js",
  "/studio/js/auto-dj.js",
  "/studio/js/remix-dsp.js",
  "/studio/js/audio-engine.js",
  "/studio/js/studio-export.js",
  "/studio/js/dj-ui.js",
  "/studio/js/editor-ui.js",
];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(APP_SHELL))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin || !url.pathname.startsWith("/studio")) return;

  const isHtml =
    req.mode === "navigate" ||
    url.pathname === "/studio" ||
    url.pathname === "/studio/" ||
    url.pathname.endsWith(".html");
  const isCodeOrStyle = url.pathname.endsWith(".js") || url.pathname.endsWith(".css");

  // Network-first with offline cache fallback for HTML, JS, and CSS so updates apply immediately
  if (isHtml || isCodeOrStyle) {
    event.respondWith(
      fetch(req)
        .then((res) => {
          if (res.ok) {
            const copy = res.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(req, copy));
          }
          return res;
        })
        .catch(() =>
          caches.match(req).then((hit) => hit || (isHtml ? caches.match("/studio/index.html") : undefined)),
        ),
    );
    return;
  }

  // Cache-first for static studio icons & manifest
  event.respondWith(
    caches.match(req).then(
      (cached) =>
        cached ||
        fetch(req).then((res) => {
          if (res.ok) {
            const copy = res.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(req, copy));
          }
          return res;
        }),
    ),
  );
});

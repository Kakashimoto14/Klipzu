/* Klipzu service worker: makes the app installable and opens instantly.
   Only the app shell is cached. API calls and downloads always go to the network. */
const VERSION = "klipzu-v4";
const SHELL = [
  "/",
  "/assets/styles.css",
  "/assets/app.js",
  "/manifest.webmanifest",
  "/icons/icon-192.png",
  "/icons/favicon-32.png",
];

self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(VERSION).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== VERSION).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  const url = new URL(req.url);
  if (req.method !== "GET" || url.origin !== self.location.origin) return;
  if (url.pathname.startsWith("/api/") || url.pathname === "/healthz") return;

  event.respondWith(answer(event, req, url.pathname));
});

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

// Network first, so a new version shows up right away. The saved copy steps in when the phone is
// offline, or when the server is asleep and takes too long to answer.
async function answer(event, req, path) {
  const saved = caches.match(path);
  const network = fetch(req).then((res) => {
    if (res.ok && SHELL.includes(path)) {
      const copy = res.clone();
      event.waitUntil(caches.open(VERSION).then((c) => c.put(path, copy)));
    }
    return res;
  });
  event.waitUntil(network.catch(() => {}));
  try {
    const first = await Promise.race([network, wait(3000)]);
    return first || (await saved) || (await network);
  } catch {
    return (await saved) || (await caches.match("/")) || Response.error();
  }
}

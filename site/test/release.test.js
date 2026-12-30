import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { afterEach, test } from "node:test";
import { GET } from "../api/download.js";
import { findLatest } from "../lib/release.js";

const realFetch = globalThis.fetch;
afterEach(() => (globalThis.fetch = realFetch));

// tags: what each repository's /releases/latest points at; null means missing or private.
function github({ releases, code }) {
  globalThis.fetch = async (url) => {
    const tag = url.includes("klipzu-releases") ? releases : code;
    if (tag === "down") throw new Error("network");
    if (!tag) return new Response(null, { status: 404 });
    return new Response(null, { status: 302, headers: { location: `https://github.com/x/releases/tag/${tag}` } });
  };
}
const download = (path = "") => GET(new Request(`https://site.test/api/download${path}`));

test("uses the code repository while the public one doesn't exist", async () => {
  github({ releases: null, code: "v1.5.1" });
  assert.equal((await findLatest()).repo, "Kakashimoto14/Klipzu");
});

test("uses the public repository once the code is private", async () => {
  github({ releases: "v1.6.0", code: null });
  const res = await download();
  assert.equal(res.headers.get("location"),
    "https://github.com/Kakashimoto14/klipzu-releases/releases/download/v1.6.0/klipzu-1.6.0-arm64-v8a.apk");
});

test("prefers the public repository on a tie, and the higher version otherwise", async () => {
  github({ releases: "v1.5.1", code: "v1.5.1" });
  assert.equal((await findLatest()).repo, "Kakashimoto14/klipzu-releases");
  github({ releases: "v1.9.0", code: "v1.10.0" });
  assert.equal((await findLatest()).version, "1.10.0");
});

test("shows a page instead of a dead link when GitHub can't be reached", async () => {
  github({ releases: "down", code: "down" });
  const res = await download();
  assert.equal(res.headers.get("location"), "/unavailable");
  assert.equal(res.headers.get("cache-control"), "no-store");
});

test("only serves known files", async () => {
  github({ releases: null, code: "v1.5.1" });
  assert.equal((await download("?abi=../../evil")).status, 404);
  assert.match((await download("?abi=armeabi-v7a")).headers.get("location"), /armeabi-v7a\.apk$/);
});

test("landing page showcases v2.2 features with zero stale v1.6 hashes or inline CSP violations", () => {
  const html = readFileSync(new URL("../public/index.html", import.meta.url), "utf8");
  const js = readFileSync(new URL("../public/assets/site.js", import.meta.url), "utf8");
  const vercel = JSON.parse(readFileSync(new URL("../vercel.json", import.meta.url), "utf8"));

  // No stale v1.6 fallback version or hardcoded SHA-256 hashes
  assert.doesNotMatch(html, /1\.6\.0/);
  assert.doesNotMatch(html, /\b[0-9a-f]{64}\b/i);
  assert.doesNotMatch(html, /app-dj-sound\.webp|app-dj-tricks\.webp/);

  // Upgraded v2.2 showcase sections, visuals, and /studio CTA
  assert.match(html, /dj-studio-v22\.svg/);
  assert.match(html, /video-editor-v22\.svg/);
  assert.ok(existsSync(new URL("../public/assets/dj-studio-v22.svg", import.meta.url)));
  assert.ok(existsSync(new URL("../public/assets/video-editor-v22.svg", import.meta.url)));
  assert.match(html, /href="\/studio"/);
  assert.match(html, /id="dj"/);
  assert.match(html, /id="editor"/);
  assert.match(html, /id="whats-new"/);
  assert.match(html, /Chrome, Brave, or Edge/);
  assert.match(js, /Chrome, Brave, or Edge/);

  // Updated feature highlights (Global System EQ, Pro Scratch, 10-Band EQ, Smart Search, 5 Personas + Aggressive, Viral Remix, Responsive Web App)
  assert.match(html, /Global System EQ/);
  assert.match(html, /Pro Scratch Engine/);
  assert.match(html, /10-Band Fine-Tuned/i);
  assert.match(html, /Smart Live DJ Search/);
  assert.match(html, /Aggressive Mode/);
  assert.match(html, /Viral Live Remix Engine/);
  assert.match(html, /Responsive Klipzu Web App/);

  // Strict CSP compliance: zero inline scripts or inline style attributes
  assert.doesNotMatch(html, /<script(?![^>]*\bsrc=)[^>]*>/i);
  assert.doesNotMatch(html, /\bstyle=/i);

  // Clean /studio routing ready in vercel.json
  assert.ok(vercel.rewrites.some((r) => r.source === "/studio"));
});

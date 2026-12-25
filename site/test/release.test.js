import assert from "node:assert/strict";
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

import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { test } from "node:test";
import { analyzePcm, synthesizeDemoTrack } from "../public/studio/js/beat-analyzer.js";
import { MidiMapper, parseMidiMessage } from "../public/studio/js/midi-engine.js";
import { buildBeatSyncedTimeline, formatYouTubeChapters } from "../public/studio/js/auto-edit.js";
import { applyActiveView, STUDIO_VIEWS } from "../public/studio/js/nav.js";
import { CHOP_PATTERNS, chopGateGain, drumEventsForStep, GENRE_FLIPS } from "../public/studio/js/remix-dsp.js";
import { GET as webDownloadGet, getConfiguredOrigin, POST as webDownloadPost } from "../api/web-download.js";

test("beat-analyzer detects 128 BPM synthetic kick grid and RGB waveform", () => {
  const { left, sampleRate } = synthesizeDemoTrack(128, 12, 44100, 110);
  const res = analyzePcm(left, sampleRate, 200);
  assert.ok(Math.abs(res.bpm - 128) <= 1.5, `Expected ~128 BPM, got ${res.bpm}`);
  assert.ok(res.beatSure >= 0.4, `Expected confident beatSure >= 0.4, got ${res.beatSure}`);
  assert.ok(res.beatsMs.length >= 20, "Expected detected beat timestamps");
  assert.equal(res.waveform.low.length, 200);
  assert.ok(res.waveform.low.some((v) => v > 0.5), "Expected non-zero sub-bass waveform peaks");
});

test("midi-engine handles DDJ-FLX4 14-bit CC, relative jog, and persistent MIDI Learn", () => {
  const store = new Map();
  const mockStorage = {
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => store.set(k, v),
  };

  const mapper = new MidiMapper(mockStorage);
  // Orphan LSB before MSB should be suppressed
  assert.equal(mapper.map(parseMidiMessage([0xb6, 63, 40])), null);

  // 14-bit Crossfader MSB (ch6, cc31) + LSB (ch6, cc63)
  const msb = mapper.map(parseMidiMessage([0xb6, 31, 64]));
  assert.equal(msb?.control, "CROSSFADER");
  assert.ok(Math.abs(msb.value - 64 / 127) < 0.01);

  const lsb = mapper.map(parseMidiMessage([0xb6, 63, 0]));
  assert.equal(lsb?.control, "CROSSFADER");
  assert.ok(Math.abs(lsb.value - 0.5) < 0.015);

  // Relative jog wheel CW (66 -> +2/64) and CCW (62 -> -2/64)
  const cw = mapper.map(parseMidiMessage([0xb0, 33, 66]));
  const ccw = mapper.map(parseMidiMessage([0xb0, 33, 62]));
  assert.equal(cw?.control, "JOG_A");
  assert.ok(Math.abs(cw.relativeDelta - 2 / 64) < 0.001);
  assert.ok(Math.abs(ccw.relativeDelta + 2 / 64) < 0.001);

  // MIDI Learn persists & reloads
  mapper.startLearn("STEM_VOC_A");
  assert.equal(mapper.map(parseMidiMessage([0x90, 42, 127])), null);
  assert.equal(mapper.learningControl, null);

  const reloaded = new MidiMapper(mockStorage);
  const learned = reloaded.map(parseMidiMessage([0x90, 42, 127]));
  assert.equal(learned?.control, "STEM_VOC_A");
});

test("auto-edit snaps every multi-clip cut within <= 30 ms of detected beats and formats chapters", () => {
  const { left, sampleRate } = synthesizeDemoTrack(128, 16, 44100, 110);
  const analysis = analyzePcm(left, sampleRate, 160);
  const clips = [
    { id: 1, name: "clip1.mp4", kind: "video", durationMs: 8000 },
    { id: 2, name: "photo1.jpg", kind: "photo", durationMs: 2500 },
    { id: 3, name: "clip2.mp4", kind: "video", durationMs: 6000 },
  ];
  const timeline = buildBeatSyncedTimeline(clips, analysis, "hype");
  assert.ok(timeline.length >= 3, "Expected multi-clip beat-synced timeline");

  for (const seg of timeline) {
    const nearestDist = Math.min(...analysis.beatsMs.map((b) => Math.abs(b - seg.timelineEndMs)));
    assert.ok(nearestDist <= 30, `Cut at ${seg.timelineEndMs}ms drifted ${nearestDist}ms from beat grid`);
  }

  const chapters = formatYouTubeChapters([
    { title: "Always Be My Baby", artist: "Mariah Carey", startedAtMs: 0 },
    { title: "Dilemma", artist: "Nelly", startedAtMs: 102000 },
  ]);
  assert.match(chapters, /00:00 Mariah Carey - Always Be My Baby/);
  assert.match(chapters, /01:42 Nelly - Dilemma/);
});

test("5-view Klipzu dashboard switches views exclusively (never stacks DJ Studio and Video Editor)", () => {
  const makeEl = (navView) => {
    const classes = new Set();
    const attrs = new Map();
    return {
      hidden: false,
      dataset: navView ? { navView } : {},
      classList: {
        toggle: (cls, force) => (force ? classes.add(cls) : classes.delete(cls)),
        contains: (cls) => classes.has(cls),
      },
      setAttribute: (k, v) => attrs.set(k, v),
      removeAttribute: (k) => attrs.delete(k),
      getAttribute: (k) => attrs.get(k) ?? null,
    };
  };

  const views = Object.fromEntries(STUDIO_VIEWS.map((name) => [name, makeEl()]));
  const navButtons = STUDIO_VIEWS.map((name) => makeEl(name));

  for (const target of STUDIO_VIEWS) {
    const active = applyActiveView(views, navButtons, target);
    assert.equal(active, target);
    const visible = STUDIO_VIEWS.filter((name) => !views[name].hidden && views[name].classList.contains("active"));
    assert.deepEqual(visible, [target], `Expected strictly [${target}] visible, got ${JSON.stringify(visible)}`);
    for (const name of STUDIO_VIEWS) {
      if (name !== target) {
        assert.equal(views[name].hidden, true);
        assert.equal(views[name].classList.contains("is-hidden"), true);
      }
    }
  }

  // Specifically verify DJ Studio hides Video Editor and vice versa
  applyActiveView(views, navButtons, "dj");
  assert.equal(views.dj.hidden, false);
  assert.equal(views.editor.hidden, true);
  applyActiveView(views, navButtons, "editor");
  assert.equal(views.editor.hidden, false);
  assert.equal(views.dj.hidden, true);

  // Verify studio/index.html & studio.css wire all 5 views and enforce hidden display:none
  const html = readFileSync(new URL("../public/studio/index.html", import.meta.url), "utf8");
  const css = readFileSync(new URL("../public/studio/studio.css", import.meta.url), "utf8");
  for (const name of STUDIO_VIEWS) {
    assert.match(html, new RegExp(`id="view-${name}"`));
    assert.match(html, new RegExp(`data-nav-view="${name}"`));
  }
  assert.match(css, /\[hidden\]\s*,\s*\.is-hidden\s*\{\s*display:\s*none\s*!important;/);
  assert.match(css, /\.app-view\s*\{\s*display:\s*none;\s*\}/);
});

test("studio HTML, PWA manifest, icons, SW, and vercel.json satisfy strict CSP and absolute /studio paths", () => {
  const html = readFileSync(new URL("../public/studio/index.html", import.meta.url), "utf8");
  const manifest = JSON.parse(readFileSync(new URL("../public/studio/manifest.webmanifest", import.meta.url), "utf8"));
  const sw = readFileSync(new URL("../public/studio/sw.js", import.meta.url), "utf8");
  const vercel = JSON.parse(readFileSync(new URL("../vercel.json", import.meta.url), "utf8"));

  // Strict CSP: zero inline scripts or style attributes
  assert.doesNotMatch(html, /<script(?![^>]*\bsrc=)[^>]*>/i);
  assert.doesNotMatch(html, /\bstyle=/i);

  // Explicit absolute /studio/... paths (zero trailing-slash 404s)
  assert.match(html, /href="\/studio\/studio\.css"/);
  assert.match(html, /href="\/studio\/manifest\.webmanifest"/);
  assert.match(html, /src="\/studio\/js\/app\.js"/);

  // Real PNG icons exist and manifest scope/start_url are locked to /studio/
  assert.equal(manifest.start_url, "/studio/");
  assert.equal(manifest.scope, "/studio/");
  assert.equal(manifest.display, "standalone");
  assert.ok(existsSync(new URL("../public/studio/icons/icon-192.png", import.meta.url)));
  assert.ok(existsSync(new URL("../public/studio/icons/icon-512.png", import.meta.url)));

  // Service worker syntax valid
  assert.doesNotThrow(() => new Function(sw));

  // Root / serves showcase & /studio rewrites cleanly
  assert.ok(vercel.rewrites.some((r) => r.source === "/studio" && r.destination === "/studio/index.html"));

  // Scoped /studio(.*) CSP & Permissions-Policy present while root /(.*) CSP stays strict
  const rootHeader = vercel.headers.find((h) => h.source === "/(.*)");
  const studioHeader = vercel.headers.find((h) => h.source === "/studio(.*)");
  assert.ok(rootHeader && studioHeader);
  const rootCsp = rootHeader.headers.find((h) => h.key === "Content-Security-Policy")?.value || "";
  const studioCsp = studioHeader.headers.find((h) => h.key === "Content-Security-Policy")?.value || "";
  const studioPerm = studioHeader.headers.find((h) => h.key === "Permissions-Policy")?.value || "";
  assert.doesNotMatch(rootCsp, /blob:/);
  assert.match(studioCsp, /blob:/);
  assert.match(studioPerm, /midi=\(self\)/);

  // PWA cache bump & remix-dsp in APP_SHELL
  assert.match(sw, /klipzu-studio-v2-2-2/);
  assert.match(sw, /\/studio\/js\/remix-dsp\.js/);
});

test("remix-dsp drumEventsForStep covers all 5 genre flips and chopGateGain covers all 4 chop patterns + off unity", () => {
  assert.deepEqual(Object.keys(GENRE_FLIPS), ["off", "budots", "dembow", "jersey", "house", "trap808"]);
  assert.deepEqual(Object.keys(CHOP_PATTERNS), ["off", "half", "quarter", "budots_offbeat", "triplet"]);

  // Off returns zero velocities
  assert.deepEqual(drumEventsForStep("off", 0), { kick: 0, snare: 0, hat: 0, bass808: 0 });

  // All 5 genre flips produce valid 0..1 velocities across 16 steps
  for (const genre of ["budots", "dembow", "jersey", "house", "trap808"]) {
    let totalEnergy = 0;
    for (let step = 0; step < 16; step++) {
      const ev = drumEventsForStep(genre, step);
      for (const ch of ["kick", "snare", "hat", "bass808"]) {
        assert.ok(ev[ch] >= 0 && ev[ch] <= 1, `${genre} step ${step} ${ch} out of range: ${ev[ch]}`);
        totalEnergy += ev[ch];
      }
    }
    assert.ok(totalEnergy > 4, `Expected active drum pattern for ${genre}`);
  }

  // Spot-check signature groove landmarks
  // Dembow: kick 0,4,8,12; snare 3,6,11,14
  for (const s of [0, 4, 8, 12]) assert.ok(drumEventsForStep("dembow", s).kick > 0.8);
  for (const s of [3, 6, 11, 14]) assert.ok(drumEventsForStep("dembow", s).snare > 0.8);
  // Jersey: kick 0,4,8,11,14
  for (const s of [0, 4, 8, 11, 14]) assert.ok(drumEventsForStep("jersey", s).kick > 0.8);
  // House: 4-on-the-floor kick 0,4,8,12; clap 4,12; off-beat hat 2,6,10,14
  for (const s of [0, 4, 8, 12]) assert.ok(drumEventsForStep("house", s).kick > 0.8);
  for (const s of [4, 12]) assert.ok(drumEventsForStep("house", s).snare > 0.8);
  for (const s of [2, 6, 10, 14]) assert.ok(drumEventsForStep("house", s).hat > 0.7);
  // Trap 808: snare on 8 + rapid 16th hats + 808 sub on 0
  assert.ok(drumEventsForStep("trap808", 8).snare > 0.9);
  assert.ok(drumEventsForStep("trap808", 0).bass808 > 0.9);
  for (let s = 0; s < 16; s++) assert.ok(drumEventsForStep("trap808", s).hat > 0);
  // Budots: syncopated bounce kicks & off-beat snares
  assert.ok(drumEventsForStep("budots", 0).kick > 0.9 && drumEventsForStep("budots", 3).kick > 0.7);
  assert.ok(drumEventsForStep("budots", 2).snare > 0.4 && drumEventsForStep("budots", 4).snare > 0.8);

  // chopGateGain: "off" is always unity 1.0
  for (const phase of [0, 0.125, 0.25, 0.5, 0.75, 0.99]) {
    assert.equal(chopGateGain("off", phase), 1.0);
  }

  // All 4 chop patterns produce both open (>0.8) and gated (<0.2) phases in 0..1
  for (const pat of ["half", "quarter", "budots_offbeat", "triplet"]) {
    let minG = 1;
    let maxG = 0;
    for (let i = 0; i < 200; i++) {
      const g = chopGateGain(pat, i / 200);
      assert.ok(g >= 0 && g <= 1, `${pat} gain out of range: ${g}`);
      if (g < minG) minG = g;
      if (g > maxG) maxG = g;
    }
    assert.ok(maxG > 0.85, `Expected open gate peak for ${pat}, got ${maxG}`);
    assert.ok(minG < 0.1, `Expected closed gate trough for ${pat}, got ${minG}`);
  }
});

test("api/web-download.js is strictly SSRF-safe and handles unset/insecure backend env cleanly", async () => {
  const prevEnv = process.env.KLIPZU_DOWNLOADER_API_URL;
  const origFetch = globalThis.fetch;
  let fetchCalls = [];
  globalThis.fetch = async (url, opts) => {
    fetchCalls.push({ url: String(url), opts });
    return Response.json({ title: "Mock Video" }, { status: 200 });
  };

  try {
    // 1. Unset env -> GET & POST return HTTP 200 { configured: false } and NEVER call fetch
    delete process.env.KLIPZU_DOWNLOADER_API_URL;
    const getRes = await webDownloadGet();
    assert.equal(getRes.status, 200);
    const getJson = await getRes.json();
    assert.equal(getJson.configured, false);

    const postRes = await webDownloadPost(
      new Request("https://klipzu.app/api/web-download", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          action: "info",
          url: "https://www.tiktok.com/@demo/video/123",
          backendUrl: "http://169.254.169.254/latest/meta-data",
          host: "http://127.0.0.1:8080",
        }),
      }),
    );
    assert.equal(postRes.status, 200);
    const postJson = await postRes.json();
    assert.equal(postJson.configured, false);
    assert.match(postJson.reason, /Android APK or Render backend/i);
    assert.equal(fetchCalls.length, 0);

    // 2. Non-HTTPS env is rejected (SSRF / downgrade safety)
    assert.equal(getConfiguredOrigin("http://127.0.0.1:8080"), null);
    assert.equal(getConfiguredOrigin("file:///etc/passwd"), null);
    assert.equal(getConfiguredOrigin("https://user:pass@example.com"), null);

    // 3. Valid HTTPS env proxies ONLY to configured origin, ignoring any attacker host in body
    process.env.KLIPZU_DOWNLOADER_API_URL = "https://klipzu-dl.onrender.com/ignored/path";
    const okRes = await webDownloadPost(
      new Request("https://klipzu.app/api/web-download", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          action: "info",
          url: "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
          origin: "https://evil.attacker.invalid",
          backendUrl: "https://evil.attacker.invalid",
        }),
      }),
    );
    assert.equal(okRes.status, 200);
    const okJson = await okRes.json();
    assert.equal(okJson.configured, true);
    assert.equal(okJson.title, "Mock Video");
    assert.equal(fetchCalls.length, 1);
    assert.equal(fetchCalls[0].url, "https://klipzu-dl.onrender.com/api/info");
  } finally {
    globalThis.fetch = origFetch;
    if (prevEnv === undefined) delete process.env.KLIPZU_DOWNLOADER_API_URL;
    else process.env.KLIPZU_DOWNLOADER_API_URL = prevEnv;
  }
});

test("studio/index.html includes flagship-dj highlight, Web Downloader card, and Live Remix bar", () => {
  const html = readFileSync(new URL("../public/studio/index.html", import.meta.url), "utf8");
  const css = readFileSync(new URL("../public/studio/studio.css", import.meta.url), "utf8");

  // Flagship DJ nav highlight in both desktop sidebar and mobile bottom nav
  assert.match(html, /class="nav-item flagship-dj"[^>]*data-nav-view="dj"/);
  assert.match(html, /class="bnav-item flagship-dj"[^>]*data-nav-view="dj"/);
  assert.match(css, /\.nav-item\.flagship-dj/);
  assert.match(css, /\.bnav-item\.flagship-dj/);

  // Built-In Web Downloader Card on #view-home
  assert.match(html, /id="web-downloader-card"/);
  assert.match(html, /id="web-dl-url"/);
  assert.match(html, /id="btn-web-dl-fetch"/);
  assert.match(html, /id="web-dl-apk-cta"/);

  // Live Remix (Genre Flip & Fader Chop) bar inside #view-dj
  for (const g of ["off", "budots", "dembow", "jersey", "house", "trap808"]) {
    assert.match(html, new RegExp(`data-genre-flip="${g}"`));
  }
  for (const c of ["off", "half", "quarter", "budots_offbeat", "triplet"]) {
    assert.match(html, new RegExp(`data-chop-pattern="${c}"`));
  }
});

import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { test } from "node:test";
import { analyzePcm, estimateCamelotKey, synthesizeDemoTrack } from "../public/studio/js/beat-analyzer.js";
import { MidiMapper, parseMidiMessage } from "../public/studio/js/midi-engine.js";
import {
  buildBeatSyncedTimeline,
  createHistoryStack,
  deleteClip,
  duplicateClip,
  formatYouTubeChapters,
  reorderClips,
  splitClip,
} from "../public/studio/js/auto-edit.js";
import { AUTO_DJ_STYLES, AutoDjScheduler, DJ_PERSONAS, MIX_LENGTHS } from "../public/studio/js/auto-dj.js";
import { applyActiveView, STUDIO_VIEWS } from "../public/studio/js/nav.js";
import {
  CHOP_PATTERNS,
  chopGateGain,
  computeEqPreampDb,
  drumEventsForStep,
  EQ_BANDS,
  EQ_PRESETS,
  GENRE_FLIPS,
  scratchPlaybackRate,
} from "../public/studio/js/remix-dsp.js";
import { GET as webDownloadGet, getConfiguredOrigin, POST as webDownloadPost } from "../api/web-download.js";

test("beat-analyzer detects 128 BPM synthetic kick grid, RGB waveform, and Camelot key", () => {
  const { left, sampleRate } = synthesizeDemoTrack(128, 12, 44100, 110);
  const res = analyzePcm(left, sampleRate, 200);
  assert.ok(Math.abs(res.bpm - 128) <= 1.5, `Expected ~128 BPM, got ${res.bpm}`);
  assert.ok(res.beatSure >= 0.4, `Expected confident beatSure >= 0.4, got ${res.beatSure}`);
  assert.ok(res.beatsMs.length >= 20, "Expected detected beat timestamps");
  assert.equal(res.waveform.low.length, 200);
  assert.ok(res.waveform.low.some((v) => v > 0.5), "Expected non-zero sub-bass waveform peaks");
  assert.match(res.camelotKey, /^(1[0-2]|[1-9])[AB]$/, `Expected valid Camelot key, got ${res.camelotKey}`);
  assert.match(estimateCamelotKey(left, sampleRate), /^(1[0-2]|[1-9])[AB]$/);
});

test("midi-engine handles DDJ-FLX4 14-bit CC, relative jog, and persistent MIDI Learn", () => {
  const store = new Map();
  const mockStorage = {
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => store.set(k, v),
  };

  const mapper = new MidiMapper(mockStorage);
  assert.equal(mapper.map(parseMidiMessage([0xb6, 63, 40])), null);

  const msb = mapper.map(parseMidiMessage([0xb6, 31, 64]));
  assert.equal(msb?.control, "CROSSFADER");
  assert.ok(Math.abs(msb.value - 64 / 127) < 0.01);

  const lsb = mapper.map(parseMidiMessage([0xb6, 63, 0]));
  assert.equal(lsb?.control, "CROSSFADER");
  assert.ok(Math.abs(lsb.value - 0.5) < 0.015);

  const cw = mapper.map(parseMidiMessage([0xb0, 33, 66]));
  const ccw = mapper.map(parseMidiMessage([0xb0, 33, 62]));
  assert.equal(cw?.control, "JOG_A");
  assert.ok(Math.abs(cw.relativeDelta - 2 / 64) < 0.001);
  assert.ok(Math.abs(ccw.relativeDelta + 2 / 64) < 0.001);

  mapper.startLearn("STEM_VOC_A");
  assert.equal(mapper.map(parseMidiMessage([0x90, 42, 127])), null);
  assert.equal(mapper.learningControl, null);

  const reloaded = new MidiMapper(mockStorage);
  const learned = reloaded.map(parseMidiMessage([0x90, 42, 127]));
  assert.equal(learned?.control, "STEM_VOC_A");
});

test("auto-edit snaps multi-clip cuts within <= 30 ms, formats chapters, and supports split/reorder/duplicate/delete/undo/redo", () => {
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

  // Pure multi-clip timeline ops: split, duplicate, reorder, delete, undo/redo
  const history = createHistoryStack(timeline);
  assert.equal(history.canUndo(), false);
  assert.equal(history.canRedo(), false);

  const split = splitClip(timeline, 0, timeline[0].durationMs / 2);
  assert.equal(split.length, timeline.length + 1);
  assert.equal(split[0].timelineStartMs, 0);
  assert.equal(split[1].timelineStartMs, split[0].timelineEndMs);
  history.push(split);
  assert.equal(history.canUndo(), true);

  const duped = duplicateClip(split, 0);
  assert.equal(duped.length, split.length + 1);
  history.push(duped);

  const reordered = reorderClips(duped, 0, 2);
  assert.equal(reordered[2].name, duped[0].name);
  assert.equal(reordered[0].timelineStartMs, 0);
  history.push(reordered);

  const deleted = deleteClip(reordered, 0);
  assert.equal(deleted.length, reordered.length - 1);
  history.push(deleted);

  // Undo & Redo stack integrity
  const undone = history.undo();
  assert.equal(undone.length, reordered.length);
  assert.equal(history.canRedo(), true);
  const redone = history.redo();
  assert.equal(redone.length, deleted.length);

  const chapters = formatYouTubeChapters([
    { title: "Always Be My Baby", artist: "Mariah Carey", startedAtMs: 0 },
    { title: "Dilemma", artist: "Nelly", startedAtMs: 102000 },
  ]);
  assert.match(chapters, /00:00 Mariah Carey - Always Be My Baby/);
  assert.match(chapters, /01:42 Nelly - Dilemma/);
});

test("6-view Klipzu dashboard switches views exclusively with zero double-highlighting", () => {
  assert.deepEqual([...STUDIO_VIEWS], ["home", "downloads", "library", "dj", "editor", "settings"]);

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
  const desktopNav = STUDIO_VIEWS.map((name) => makeEl(name));
  const mobileNav = ["home", "downloads", "dj", "library", "settings"].map((name) => makeEl(name));
  const allNavButtons = [...desktopNav, ...mobileNav];

  for (const target of STUDIO_VIEWS) {
    const active = applyActiveView(views, allNavButtons, target);
    assert.equal(active, target);

    // Strictly ONE active view visible
    const visible = STUDIO_VIEWS.filter((name) => !views[name].hidden && views[name].classList.contains("active"));
    assert.deepEqual(visible, [target], `Expected strictly [${target}] visible, got ${JSON.stringify(visible)}`);

    // Strictly ONE active button in desktop nav (zero double-highlight bug)
    const activeDesktop = desktopNav.filter((b) => b.classList.contains("active"));
    assert.equal(activeDesktop.length, 1);
    assert.equal(activeDesktop[0].dataset.navView, target);
    assert.equal(activeDesktop[0].getAttribute("aria-current"), "page");

    // At most ONE active button in mobile nav (0 when on editor, 1 otherwise)
    const activeMobile = mobileNav.filter((b) => b.classList.contains("active"));
    assert.equal(activeMobile.length, target === "editor" ? 0 : 1);
  }

  // Verify studio/index.html & studio.css wire all 6 views and white Android theme tokens
  const html = readFileSync(new URL("../public/studio/index.html", import.meta.url), "utf8");
  const css = readFileSync(new URL("../public/studio/studio.css", import.meta.url), "utf8");
  for (const name of STUDIO_VIEWS) {
    assert.match(html, new RegExp(`id="view-${name}"`));
    assert.match(html, new RegExp(`data-nav-view="${name}"`));
  }
  assert.match(css, /#FFFFFF/i);
  assert.match(css, /#0F6B4E/i);
  assert.match(css, /#D4FF5C/i);
  assert.match(css, /\[hidden\]\s*,\s*\.is-hidden\s*\{\s*display:\s*none\s*!important;/);
  assert.match(css, /\.app-view\s*\{\s*display:\s*none;\s*\}/);
});

test("auto-dj.js scheduler covers 5 personas, 3 styles, queue ops, and Beat-1 transition planning", () => {
  assert.deepEqual(Object.keys(DJ_PERSONAS), ["club_resident", "threestyle", "rnb_90s", "pinoy_fiesta", "workout"]);
  assert.deepEqual(Object.keys(AUTO_DJ_STYLES), ["smooth", "skilled", "aggressive"]);
  assert.deepEqual(MIX_LENGTHS.map((m) => m.sec), [60, 120, 0]);

  const sched = new AutoDjScheduler();
  sched.setEnabled(true);
  sched.setPersona("pinoy_fiesta");
  sched.setStyle("aggressive");
  sched.setViralRemixMode(true);
  sched.setMixLength(60);

  const t1 = sched.addTrack({ title: "Track 1", bpm: 126 });
  const t2 = sched.addTrack({ title: "Track 2", bpm: 128 });
  const t3 = sched.addTrack({ title: "Track 3", bpm: 130 });
  assert.equal(sched.queue.length, 3);

  assert.equal(sched.playNext(t3.id), true);
  assert.equal(sched.queue[0].id, t3.id);

  assert.equal(sched.reorder(0, 2), true);
  assert.equal(sched.queue[2].id, t3.id);

  const popped = sched.popNext();
  assert.equal(popped.id, t1.id);
  assert.equal(sched.removeTrack(t2.id), true);

  const plan = sched.planBeat1Transition(
    { liveBpm: 128, analysis: { bpm: 128, beatMs: 468.75, beatOffsetMs: 100 } },
    { analysis: { bpm: 126, beatMs: 476.19, beatOffsetMs: 200, dropMs: 16000 } },
  );
  assert.equal(plan.viralGenreFlip, "budots");
  assert.equal(plan.durationMs, AUTO_DJ_STYLES.aggressive.crossfadeMs);
  assert.ok(Math.abs(plan.targetBpm - 128) <= 0.2);

  const mixPt = sched.computeMixPointSec(180, { beatMs: 468.75, beatOffsetMs: 0 });
  assert.ok(mixPt >= 56 && mixPt <= 64, `Expected ~60s Beat-1 snapped mix point, got ${mixPt}`);
  assert.equal(sched.shouldTriggerTransition(mixPt + 0.1, 180, { beatMs: 468.75, beatOffsetMs: 0 }), true);
});

test("studio HTML, PWA manifest, icons, SW, and vercel.json satisfy strict CSP and absolute /studio paths", () => {
  const html = readFileSync(new URL("../public/studio/index.html", import.meta.url), "utf8");
  const manifest = JSON.parse(readFileSync(new URL("../public/studio/manifest.webmanifest", import.meta.url), "utf8"));
  const sw = readFileSync(new URL("../public/studio/sw.js", import.meta.url), "utf8");
  const vercel = JSON.parse(readFileSync(new URL("../vercel.json", import.meta.url), "utf8"));

  // Strict CSP: zero inline scripts or style attributes
  assert.doesNotMatch(html, /<script(?![^>]*\bsrc=)[^>]*>/i);
  assert.doesNotMatch(html, /\bstyle=/i);

  // Explicit absolute /studio/... paths
  assert.match(html, /href="\/studio\/studio\.css"/);
  assert.match(html, /href="\/studio\/manifest\.webmanifest"/);
  assert.match(html, /src="\/studio\/js\/app\.js"/);

  // Real PNG icons exist and manifest scope/start_url are locked to /studio/
  assert.equal(manifest.start_url, "/studio/");
  assert.equal(manifest.scope, "/studio/");
  assert.equal(manifest.display, "standalone");
  assert.ok(existsSync(new URL("../public/studio/icons/icon-192.png", import.meta.url)));
  assert.ok(existsSync(new URL("../public/studio/icons/icon-512.png", import.meta.url)));

  // Service worker syntax valid & bumped to v2-4-0 with auto-dj.js
  assert.doesNotThrow(() => new Function(sw));
  assert.match(sw, /klipzu-studio-v2-4-0/);
  assert.match(sw, /\/studio\/js\/auto-dj\.js/);
  assert.match(sw, /\/studio\/js\/remix-dsp\.js/);

  // Root / serves showcase & /studio rewrites cleanly
  assert.ok(vercel.rewrites.some((r) => r.source === "/studio" && r.destination === "/studio/index.html"));

  const rootHeader = vercel.headers.find((h) => h.source === "/(.*)");
  const studioHeader = vercel.headers.find((h) => h.source === "/studio(.*)");
  assert.ok(rootHeader && studioHeader);
  const rootCsp = rootHeader.headers.find((h) => h.key === "Content-Security-Policy")?.value || "";
  const studioCsp = studioHeader.headers.find((h) => h.key === "Content-Security-Policy")?.value || "";
  const studioPerm = studioHeader.headers.find((h) => h.key === "Permissions-Policy")?.value || "";
  assert.doesNotMatch(rootCsp, /blob:/);
  assert.match(studioCsp, /blob:/);
  assert.match(studioPerm, /midi=\(self\)/);
});

test("remix-dsp covers 5 genre flips, 4 chop patterns, 10-band EQ presets with negative preamp, and scratch physics", () => {
  assert.deepEqual(Object.keys(GENRE_FLIPS), ["off", "budots", "dembow", "jersey", "house", "trap808"]);
  assert.deepEqual(Object.keys(CHOP_PATTERNS), ["off", "half", "quarter", "budots_offbeat", "triplet"]);
  assert.equal(EQ_BANDS.length, 10);
  assert.equal(Object.keys(EQ_PRESETS).length, 10);

  // Automatic negative preamp compensation prevents clipping on boosted presets
  assert.equal(computeEqPreampDb(EQ_PRESETS.flat.gains), 0);
  for (const preset of Object.values(EQ_PRESETS)) {
    assert.equal(preset.gains.length, 10);
    const preamp = computeEqPreampDb(preset.gains);
    assert.ok(preamp <= 0 && preamp >= -12, `Unexpected preamp ${preamp} for ${preset.id}`);
    if (Math.max(...preset.gains) > 0) {
      assert.ok(preamp < 0, `Expected negative preamp compensation for boosted preset ${preset.id}`);
    }
  }

  // Vinyl scratch velocity-to-rate helper
  assert.equal(scratchPlaybackRate(0), 1.0);
  assert.ok(scratchPlaybackRate(400) > 1.5);
  assert.ok(scratchPlaybackRate(-400) < 0.5);

  assert.deepEqual(drumEventsForStep("off", 0), { kick: 0, snare: 0, hat: 0, bass808: 0 });
  for (const genre of ["budots", "dembow", "jersey", "house", "trap808"]) {
    let totalEnergy = 0;
    for (let step = 0; step < 16; step++) {
      const ev = drumEventsForStep(genre, step);
      for (const ch of ["kick", "snare", "hat", "bass808"]) {
        assert.ok(ev[ch] >= 0 && ev[ch] <= 1);
        totalEnergy += ev[ch];
      }
    }
    assert.ok(totalEnergy > 4);
  }

  for (const phase of [0, 0.25, 0.5, 0.75]) {
    assert.equal(chopGateGain("off", phase), 1.0);
  }
  for (const pat of ["half", "quarter", "budots_offbeat", "triplet"]) {
    let minG = 1;
    let maxG = 0;
    for (let i = 0; i < 200; i++) {
      const g = chopGateGain(pat, i / 200);
      assert.ok(g >= 0 && g <= 1);
      if (g < minG) minG = g;
      if (g > maxG) maxG = g;
    }
    assert.ok(maxG > 0.85 && minG < 0.1);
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

    assert.equal(getConfiguredOrigin("http://127.0.0.1:8080"), null);
    assert.equal(getConfiguredOrigin("file:///etc/passwd"), null);
    assert.equal(getConfiguredOrigin("https://user:pass@example.com"), null);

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

test("studio/index.html includes flagship-dj highlight, Web Downloader card, 6-tab DJ dock, Live Remix bar, and Video Editor timeline", () => {
  const html = readFileSync(new URL("../public/studio/index.html", import.meta.url), "utf8");
  const css = readFileSync(new URL("../public/studio/studio.css", import.meta.url), "utf8");

  assert.match(html, /class="nav-item flagship-dj"[^>]*data-nav-view="dj"/);
  assert.match(html, /class="bnav-item flagship-dj"[^>]*data-nav-view="dj"/);
  assert.match(css, /\.nav-item\.flagship-dj/);
  assert.match(css, /\.bnav-item\.flagship-dj/);

  assert.match(html, /id="web-downloader-card"/);
  assert.match(html, /id="web-dl-url"/);
  assert.match(html, /id="btn-web-dl-fetch"/);
  assert.match(html, /id="web-dl-apk-cta"/);
  assert.match(html, /id="btn-load-demo-set"/);

  // Full 6-tab DJ Performance Dock (Auto DJ default active)
  assert.match(html, /class="dj-tab active"[^>]*data-dj-tab="auto"/);
  for (const t of ["auto", "tricks", "sound", "loops", "pads", "mic"]) {
    assert.match(html, new RegExp(`data-dj-tab="${t}"`));
    assert.match(html, new RegExp(`id="dj-tab-${t}"`));
  }

  // Spinning vinyl platters + Camelot key badges
  assert.match(html, /id="platter-a"/);
  assert.match(html, /id="platter-b"/);
  assert.match(html, /id="key-a"/);
  assert.match(html, /id="key-b"/);

  // Live Remix (Genre Flip & Fader Chop)
  for (const g of ["off", "budots", "dembow", "jersey", "house", "trap808"]) {
    assert.match(html, new RegExp(`data-genre-flip="${g}"`));
  }
  for (const c of ["off", "half", "quarter", "budots_offbeat", "triplet"]) {
    assert.match(html, new RegExp(`data-chop-pattern="${c}"`));
  }

  // CapCut-Style Video Editor controls
  assert.match(html, /id="btn-ed-undo"/);
  assert.match(html, /id="btn-ed-redo"/);
  assert.match(html, /id="btn-tl-split"/);
  assert.match(html, /id="btn-tl-dup"/);
  assert.match(html, /id="btn-tl-del"/);
  assert.match(html, /id="editor-audio-wave"/);
});

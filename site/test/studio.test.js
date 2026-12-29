import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { test } from "node:test";
import { analyzePcm, synthesizeDemoTrack } from "../public/studio/js/beat-analyzer.js";
import { MidiMapper, parseMidiMessage } from "../public/studio/js/midi-engine.js";
import { buildBeatSyncedTimeline, formatYouTubeChapters } from "../public/studio/js/auto-edit.js";
import { applyActiveView, STUDIO_VIEWS } from "../public/studio/js/nav.js";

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
});

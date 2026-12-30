/**
 * Klipzu Web Studio Dashboard entry point:
 * - Exclusive 5-view navigation (Home, Library, DJ Studio, Video Editor, Settings)
 * - Local Media Library wired to Deck A/B, DJ Queue, and Beat-Synced Video Editor
 * - Resumes AudioContext on first user gesture
 * - Registers PWA Service Worker (/studio/sw.js) & beforeinstallprompt Install buttons
 * - Connects Web MIDI API (Pioneer DDJ-FLX4 / DDJ-200 + MIDI Learn)
 */
import { WebDjEngine } from "/studio/js/audio-engine.js";
import { initDjUi } from "/studio/js/dj-ui.js";
import { initEditorUi } from "/studio/js/editor-ui.js";
import { initLibraryUi } from "/studio/js/library-ui.js";
import { MidiMapper, WebMidiController } from "/studio/js/midi-engine.js";
import { applyActiveView, STUDIO_VIEWS } from "/studio/js/nav.js";
import { DjMixVideoRecorder } from "/studio/js/studio-export.js";

const engine = new WebDjEngine();
const mixRecorder = new DjMixVideoRecorder(engine);

// Exclusive 5-View Router (never stacks DJ Studio and Video Editor simultaneously)
const viewMap = Object.fromEntries(STUDIO_VIEWS.map((name) => [name, document.getElementById(`view-${name}`)]));
const navButtons = Array.from(document.querySelectorAll("[data-nav-view]"));
let currentView = "home";

function navigate(view) {
  currentView = applyActiveView(viewMap, navButtons, view);
  window.scrollTo?.({ top: 0, behavior: "instant" });
}

navButtons.forEach((btn) => {
  btn.addEventListener("click", () => navigate(btn.dataset.navView));
});
document.querySelectorAll("[data-go-view]").forEach((btn) => {
  btn.addEventListener("click", () => navigate(btn.dataset.goView));
});
navigate("home");

// Recent Session Activity feed on Home Dashboard
const activityFeed = [];
const activityEl = document.getElementById("home-activity");
function recordActivity(text) {
  const stamp = new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  activityFeed.unshift(`${stamp} · ${text}`);
  if (activityFeed.length > 8) activityFeed.pop();
  if (!activityEl) return;
  activityEl.textContent = "";
  for (const line of activityFeed) {
    const li = document.createElement("li");
    li.textContent = line;
    activityEl.appendChild(li);
  }
}

// Initialize DJ Studio, Video Editor, and Local Media Library
const homeLibPill = document.getElementById("home-lib-pill");
const homeQueuePill = document.getElementById("home-queue-pill");

let libraryUi = null;
const djUi = initDjUi(engine, mixRecorder, {
  onActivity: recordActivity,
  onQueueChange: (count) => {
    if (homeQueuePill) homeQueuePill.textContent = `DJ Queue: ${count} track${count === 1 ? "" : "s"}`;
  },
  onMixRecorded: (name, blob) => {
    libraryUi?.addRecordedMix(name, blob);
  },
});

const editorUi = initEditorUi(engine, {
  onActivity: recordActivity,
});

libraryUi = initLibraryUi({
  onLoadDeck: async (deckId, file) => {
    await djUi.loadTrackToDeck(deckId, file);
    navigate("dj");
  },
  onQueueTrack: (file) => {
    djUi.addToQueue(file);
  },
  onSendToEditor: async (files) => {
    await editorUi.addMediaFiles(files);
    recordActivity(`Sent ${files.length} clip${files.length === 1 ? "" : "s"} to Video Editor`);
    navigate("editor");
  },
  onActivity: recordActivity,
  onCountChange: (count) => {
    if (homeLibPill) homeLibPill.textContent = `Library: ${count} file${count === 1 ? "" : "s"}`;
  },
});

// Home quick-import card feeds Library and opens Library view
document.getElementById("home-import-files")?.addEventListener("change", (e) => {
  const added = libraryUi.addFiles(e.target.files);
  e.target.value = "";
  if (added > 0) navigate("library");
});

// Built-In Web Downloader Card on Home
const webDlInput = document.getElementById("web-dl-url");
const webDlBtn = document.getElementById("btn-web-dl-fetch");
const webDlStatus = document.getElementById("web-dl-status");
const webDlApkCta = document.getElementById("web-dl-apk-cta");

function isDirectMediaUrl(rawUrl) {
  try {
    const u = new URL(rawUrl);
    return /\.(mp4|mp3|wav|webm|ogg)$/i.test(u.pathname);
  } catch {
    return false;
  }
}

async function handleWebDownload() {
  const raw = (webDlInput?.value || "").trim();
  if (webDlApkCta) webDlApkCta.hidden = true;
  if (!raw || !/^https?:\/\//i.test(raw)) {
    if (webDlStatus) webDlStatus.textContent = "Paste a valid http:// or https:// media URL first.";
    return;
  }

  if (webDlBtn) webDlBtn.disabled = true;
  try {
    if (isDirectMediaUrl(raw)) {
      if (webDlStatus) webDlStatus.textContent = "Fetching direct media file into your local Library…";
      try {
        const res = await fetch(raw);
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        const blob = await res.blob();
        const urlObj = new URL(raw);
        const filename = decodeURIComponent(urlObj.pathname.split("/").pop() || "web_media.mp3");
        const file = new File([blob], filename, { type: blob.type || "application/octet-stream" });
        const added = libraryUi.addFiles([file]);
        if (added > 0) {
          if (webDlStatus) webDlStatus.textContent = `Imported "${filename}" into your Local Library.`;
          recordActivity(`Fetched direct URL: ${filename}`);
          navigate("library");
        } else {
          if (webDlStatus) webDlStatus.textContent = "Downloaded file format is not a supported audio/video type.";
        }
      } catch {
        if (webDlStatus) {
          webDlStatus.textContent =
            "That host blocked direct browser fetch (CORS/CSP). Save the file to your PC and drop it into Library, or use the Klipzu Android APK.";
        }
        if (webDlApkCta) webDlApkCta.hidden = false;
      }
      return;
    }

    if (webDlStatus) webDlStatus.textContent = "Checking link with Klipzu Web Downloader…";
    const res = await fetch("/api/web-download", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action: "info", url: raw }),
    });
    const data = await res.json().catch(() => ({}));
    if (data?.configured === false) {
      if (webDlStatus) {
        webDlStatus.textContent =
          "TikTok, YouTube, Instagram & Facebook links need the Klipzu Android APK (or a configured Render backend). Download the APK below for built-in multi-site downloading.";
      }
      if (webDlApkCta) webDlApkCta.hidden = false;
      return;
    }
    if (!res.ok || data?.error) {
      if (webDlStatus) webDlStatus.textContent = data?.error || "Could not inspect that link right now.";
      return;
    }
    const title = data.title || data.filename || "Media ready";
    if (webDlStatus) webDlStatus.textContent = `Found: ${title}`;
    recordActivity(`Checked link: ${title}`);
  } catch {
    if (webDlStatus) webDlStatus.textContent = "Network error contacting /api/web-download. Try the Klipzu Android APK for social links.";
    if (webDlApkCta) webDlApkCta.hidden = false;
  } finally {
    if (webDlBtn) webDlBtn.disabled = false;
  }
}

webDlBtn?.addEventListener("click", handleWebDownload);
webDlInput?.addEventListener("keydown", (e) => {
  if (e.key === "Enter") {
    e.preventDefault();
    handleWebDownload();
  }
});

// Resume AudioContext cleanly on first user interaction
const unlockAudio = () => engine.resume();
window.addEventListener("pointerdown", unlockAudio, { once: true });
window.addEventListener("keydown", unlockAudio, { once: true });

// Web MIDI Hardware Controller + Settings MIDI Learn
const midiStatusTargets = [
  document.getElementById("midi-status"),
  document.getElementById("sidebar-midi-status"),
  document.getElementById("home-midi-pill"),
  document.getElementById("settings-midi-status"),
];
const midiLearnBtn = document.getElementById("btn-midi-learn");
const midiTargetSel = document.getElementById("settings-midi-target");
const settingsSplitBtn = document.getElementById("btn-settings-split-cue");
const mapper = new MidiMapper(window.localStorage);

function syncSplitCueButtons() {
  const on = engine.splitCue;
  if (settingsSplitBtn) {
    settingsSplitBtn.classList.toggle("active", on);
    settingsSplitBtn.textContent = `Split Cue L/R: ${on ? "On" : "Off"}`;
  }
}

settingsSplitBtn?.addEventListener("click", () => {
  engine.toggleSplitCue();
  djUi.render();
  syncSplitCueButtons();
});
document.getElementById("btn-split-cue")?.addEventListener("click", syncSplitCueButtons);

const midi = new WebMidiController(
  mapper,
  (action) => {
    engine.applyMidiAction(action);
    djUi.render();
    syncSplitCueButtons();
  },
  (_device, statusText) => {
    for (const el of midiStatusTargets) {
      if (el) el.textContent = statusText;
    }
  },
);
midi.connect();

midiLearnBtn?.addEventListener("click", () => {
  if (mapper.learningControl) {
    mapper.cancelLearn();
    midiLearnBtn.classList.remove("active");
    midiLearnBtn.textContent = "Start MIDI Learn";
  } else {
    const target = midiTargetSel?.value || "CROSSFADER";
    mapper.startLearn(target);
    midiLearnBtn.classList.add("active");
    midiLearnBtn.textContent = `Move MIDI Control for ${target}…`;
  }
});

// PWA Service Worker + Install Buttons + Cache Clear
if ("serviceWorker" in navigator) {
  navigator.serviceWorker.register("/studio/sw.js", { scope: "/studio/" }).catch(() => {});
}

let deferredInstall = null;
const installBtns = [
  document.getElementById("btn-install-pwa"),
  document.getElementById("btn-install-sidebar"),
];
const settingsInstallBtn = document.getElementById("btn-settings-install");
const pwaStatusEl = document.getElementById("settings-pwa-status");
const homePwaPill = document.getElementById("home-pwa-pill");

if (window.matchMedia?.("(display-mode: standalone)")?.matches) {
  if (homePwaPill) homePwaPill.textContent = "Installed PC App";
  if (pwaStatusEl) pwaStatusEl.textContent = "Running as installed Klipzu PC App.";
}

window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  deferredInstall = e;
  installBtns.forEach((b) => { if (b) b.hidden = false; });
  if (homePwaPill) homePwaPill.textContent = "Ready to Install on PC";
});

async function triggerInstall() {
  if (!deferredInstall) {
    if (pwaStatusEl) pwaStatusEl.textContent = "Use your browser's address bar Install icon (Chrome, Brave, or Edge).";
    return;
  }
  deferredInstall.prompt();
  await deferredInstall.userChoice.catch(() => {});
  deferredInstall = null;
  installBtns.forEach((b) => { if (b) b.hidden = true; });
  if (homePwaPill) homePwaPill.textContent = "Installed PC App";
}

installBtns.forEach((b) => b?.addEventListener("click", triggerInstall));
settingsInstallBtn?.addEventListener("click", triggerInstall);

document.getElementById("btn-clear-cache")?.addEventListener("click", async () => {
  const msgEl = document.getElementById("settings-cache-msg");
  try {
    if ("caches" in window) {
      const keys = await caches.keys();
      await Promise.all(keys.map((k) => caches.delete(k)));
    }
    window.localStorage?.removeItem("klipzu_midi_learn_v1");
    if (msgEl) msgEl.textContent = "Offline cache and custom MIDI mappings cleared.";
    recordActivity("Cleared offline Studio cache");
  } catch {
    if (msgEl) msgEl.textContent = "Cache cleared for this session.";
  }
});

void currentView;

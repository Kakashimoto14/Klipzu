/**
 * Klipzu Web Studio entry point:
 * - Resumes AudioContext on first user gesture
 * - Registers PWA Service Worker (/studio/sw.js) & beforeinstallprompt Install button
 * - Connects Web MIDI API (Pioneer DDJ-FLX4 / DDJ-200 + MIDI Learn)
 * - Switches cleanly between Pro DJ Studio & Video Editor
 */
import { WebDjEngine } from "/studio/js/audio-engine.js";
import { initDjUi } from "/studio/js/dj-ui.js";
import { initEditorUi } from "/studio/js/editor-ui.js";
import { MidiMapper, WebMidiController } from "/studio/js/midi-engine.js";
import { DjMixVideoRecorder } from "/studio/js/studio-export.js";

const engine = new WebDjEngine();
const mixRecorder = new DjMixVideoRecorder(engine);
const djUi = initDjUi(engine, mixRecorder);
initEditorUi(engine);

// Resume AudioContext cleanly on first user interaction
const unlockAudio = () => engine.resume();
window.addEventListener("pointerdown", unlockAudio, { once: true });
window.addEventListener("keydown", unlockAudio, { once: true });

// Top Mode Switcher (DJ Studio vs Video Editor)
const djSection = document.getElementById("view-dj");
const edSection = document.getElementById("view-editor");
document.querySelectorAll("[data-studio-view]").forEach((btn) => {
  btn.addEventListener("click", () => {
    const view = btn.dataset.studioView;
    document.querySelectorAll("[data-studio-view]").forEach((b) => b.classList.toggle("active", b === btn));
    if (djSection) djSection.hidden = view !== "dj";
    if (edSection) edSection.hidden = view !== "editor";
  });
});

// Web MIDI Hardware Controller + MIDI Learn
const midiStatusEl = document.getElementById("midi-status");
const midiLearnBtn = document.getElementById("btn-midi-learn");
const mapper = new MidiMapper(window.localStorage);
const midi = new WebMidiController(
  mapper,
  (action) => {
    engine.applyMidiAction(action);
    djUi.render();
  },
  (_device, statusText) => {
    if (midiStatusEl) midiStatusEl.textContent = statusText;
  },
);
midi.connect();

midiLearnBtn?.addEventListener("click", () => {
  if (mapper.learningControl) {
    mapper.cancelLearn();
    midiLearnBtn.classList.remove("active");
    midiLearnBtn.textContent = "MIDI Learn";
  } else {
    mapper.startLearn("CROSSFADER");
    midiLearnBtn.classList.add("active");
    midiLearnBtn.textContent = "Move MIDI Knob…";
  }
});

// PWA Service Worker + Install Button
if ("serviceWorker" in navigator) {
  navigator.serviceWorker.register("/studio/sw.js", { scope: "/studio/" }).catch(() => {});
}

let deferredInstall = null;
const installBtn = document.getElementById("btn-install-pwa");
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  deferredInstall = e;
  if (installBtn) installBtn.hidden = false;
});
installBtn?.addEventListener("click", async () => {
  if (!deferredInstall) return;
  deferredInstall.prompt();
  await deferredInstall.userChoice.catch(() => {});
  deferredInstall = null;
  installBtn.hidden = true;
});

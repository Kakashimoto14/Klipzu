/**
 * Klipzu Web App Entry Point:
 * - Synchronous DOMContentLoaded boot: binds ALL Navigation, Home, Downloads, Library, DJ,
 *   Video Editor, and Settings click handlers FIRST before touching Web MIDI or heavy audio init
 * - Non-blocking Web MIDI init with 1500ms timeout + clickable "USB MIDI: Connect Controller" retry
 * - Universal 10-Band EQ (25 curated presets by category + Custom User Presets in localStorage)
 * - Persistent floating bottom Mini-Player bar (active Library audio + active DJ mix bar)
 * - Live /api/release Android APK card + PWA Service Worker registration
 */
import { WebDjEngine } from "/studio/js/audio-engine.js";
import { initDjUi } from "/studio/js/dj-ui.js";
import { initEditorUi } from "/studio/js/editor-ui.js";
import { initLibraryUi } from "/studio/js/library-ui.js";
import { MIDI_CONNECT_PROMPT, MIDI_TIMEOUT_MS, MidiMapper, WebMidiController } from "/studio/js/midi-engine.js";
import { applyActiveView, STUDIO_VIEWS } from "/studio/js/nav.js";
import {
  deleteCustomEqPreset,
  EQ_PRESETS,
  loadCustomEqPresets,
  saveCustomEqPreset,
} from "/studio/js/remix-dsp.js";
import { DjMixVideoRecorder } from "/studio/js/studio-export.js";

function getSafeStorage() {
  try {
    return window.localStorage || null;
  } catch {
    return null;
  }
}

function bootStudio() {
  const storage = getSafeStorage();

  // 1. SYNCHRONOUSLY bind navigation and shell FIRST — never block on Web Audio or Web MIDI
  const appShell = document.getElementById("app-shell");
  const viewMap = Object.fromEntries(STUDIO_VIEWS.map((name) => [name, document.getElementById(`view-${name}`)]));
  const navButtons = Array.from(document.querySelectorAll("[data-nav-view]"));
  let currentView = "home";
  let activeLibraryAudio = null;
  let engine = null;
  let mixRecorder = null;
  let djUi = null;
  let editorUi = null;
  let libraryUi = null;

  const miniPlayerEl = document.getElementById("mini-player");
  const miniBadgeEl = document.getElementById("mini-badge");
  const miniTitleEl = document.getElementById("mini-title");
  const miniSubEl = document.getElementById("mini-sub");
  const miniPlayBtn = document.getElementById("btn-mini-play");
  const miniOpenBtn = document.getElementById("btn-mini-open");

  function updateMiniPlayer() {
    if (!miniPlayerEl) return;
    const djPlaying = Boolean(engine?.deckA?.playing || engine?.deckB?.playing);
    const inWorkspace = currentView === "dj" || currentView === "editor";
    if (inWorkspace || (!djPlaying && !activeLibraryAudio)) {
      miniPlayerEl.hidden = true;
      return;
    }
    miniPlayerEl.hidden = false;
    if (djPlaying && engine) {
      const lead = engine.leadingDeck();
      if (miniBadgeEl) miniBadgeEl.textContent = `DJ ${lead.id}`;
      if (miniTitleEl) miniTitleEl.textContent = lead.title || "DJ Party Studio";
      if (miniSubEl) miniSubEl.textContent = `${lead.liveBpm.toFixed(1)} BPM · ${lead.camelotKey}`;
      if (miniPlayBtn) miniPlayBtn.textContent = "❚❚";
    } else if (activeLibraryAudio) {
      if (miniBadgeEl) miniBadgeEl.textContent = "AUDIO";
      if (miniTitleEl) miniTitleEl.textContent = activeLibraryAudio.name;
      if (miniSubEl) miniSubEl.textContent = "Library Preview";
      if (miniPlayBtn) miniPlayBtn.textContent = "▶";
    }
  }

  function navigate(view) {
    currentView = applyActiveView(viewMap, navButtons, view);
    appShell?.classList.toggle("dark-workspace", currentView === "dj" || currentView === "editor");
    if (currentView === "dj") djUi?.initDemoDecks?.();
    updateMiniPlayer();
    window.scrollTo?.({ top: 0, behavior: "instant" });
  }

  navButtons.forEach((btn) => {
    btn.addEventListener("click", () => navigate(btn.dataset.navView));
  });
  document.querySelectorAll("[data-go-view]").forEach((btn) => {
    btn.addEventListener("click", () => navigate(btn.dataset.goView));
  });
  navigate("home");

  miniPlayBtn?.addEventListener("click", () => {
    if (engine && (engine.deckA.playing || engine.deckB.playing)) {
      engine.leadingDeck().togglePlay();
      djUi?.render();
    } else {
      navigate("library");
    }
    updateMiniPlayer();
  });
  miniOpenBtn?.addEventListener("click", () => {
    if (engine && (engine.deckA.playing || engine.deckB.playing)) navigate("dj");
    else navigate("library");
  });

  // 2. Recent Activity Feed on Home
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

  // 3. Downloads & Exports Store (#view-downloads)
  const downloads = [];
  let dlFilter = "all";
  let dlNextId = 1;
  const dlListEl = document.getElementById("downloads-list");
  const dlEmptyEl = document.getElementById("downloads-empty");
  const dlBadgeEl = document.getElementById("nav-dl-badge");

  function addDownloadEntry({ name, category, blob, file }) {
    const url = URL.createObjectURL(blob || file);
    downloads.unshift({
      id: dlNextId++,
      name,
      category, // "import" | "mix" | "export"
      size: (blob || file)?.size || 0,
      file: file || new File([blob], name, { type: blob?.type || "video/webm" }),
      url,
      createdAt: new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }),
    });
    renderDownloads();
  }

  function renderDownloads() {
    if (dlBadgeEl) {
      dlBadgeEl.hidden = downloads.length === 0;
      dlBadgeEl.textContent = String(downloads.length);
    }
    const shown = dlFilter === "all" ? downloads : downloads.filter((d) => d.category === dlFilter);
    if (dlEmptyEl) dlEmptyEl.hidden = shown.length > 0;
    if (!dlListEl) return;
    dlListEl.textContent = "";

    for (const item of shown) {
      const row = document.createElement("article");
      row.className = "dl-row";

      const meta = document.createElement("div");
      meta.className = "dl-meta";
      const badge = document.createElement("span");
      badge.className = item.category === "mix" ? "chip lime" : item.category === "export" ? "chip mint" : "chip";
      badge.textContent = item.category === "mix" ? "DJ MIX" : item.category === "export" ? "EXPORT" : "IMPORT";
      const title = document.createElement("strong");
      title.className = "dl-title";
      title.textContent = item.name;
      const sub = document.createElement("span");
      sub.className = "hint";
      sub.textContent = `${item.createdAt} · ${Math.max(1, Math.round(item.size / 1024))} KB`;
      meta.append(badge, title, sub);

      const actions = document.createElement("div");
      actions.className = "control-row";
      const saveLink = document.createElement("a");
      saveLink.className = "btn emerald sm";
      saveLink.href = item.url;
      saveLink.download = item.name;
      saveLink.textContent = "Save";

      const openBtn = document.createElement("button");
      openBtn.type = "button";
      openBtn.className = "btn ghost sm";
      const isAudio = (item.file?.type || "").startsWith("audio/") || /\.(mp3|wav|ogg|m4a)$/i.test(item.name);
      openBtn.textContent = isAudio ? "Open in DJ" : "Open in Editor";
      openBtn.addEventListener("click", async () => {
        if (isAudio) {
          await djUi?.loadTrackToDeck("A", item.file);
          navigate("dj");
        } else {
          await editorUi?.addMediaFiles([item.file]);
          navigate("editor");
        }
      });

      actions.append(saveLink, openBtn);
      row.append(meta, actions);
      dlListEl.appendChild(row);
    }
  }

  document.querySelectorAll("[data-dl-filter]").forEach((btn) => {
    btn.addEventListener("click", () => {
      dlFilter = btn.dataset.dlFilter || "all";
      document.querySelectorAll("[data-dl-filter]").forEach((b) => b.classList.toggle("active", b === btn));
      renderDownloads();
    });
  });
  document.getElementById("btn-dl-clear")?.addEventListener("click", () => {
    downloads.forEach((d) => URL.revokeObjectURL(d.url));
    downloads.length = 0;
    renderDownloads();
  });

  // 4. Settings Universal 10-Band EQ (25 curated presets + category tabs + Custom Presets)
  const settingsEqPresetsEl = document.getElementById("settings-eq-presets");
  const settingsEqStatus = document.getElementById("settings-eq-status");
  const settingsEqCustomName = document.getElementById("settings-eq-custom-name");
  const settingsEqSaveBtn = document.getElementById("btn-settings-eq-save");
  let settingsEqCategory = "all";

  function renderSettingsEqPresets() {
    if (!settingsEqPresetsEl) return;
    settingsEqPresetsEl.textContent = "";
    const activeId = engine?.eqPreset || "flat";

    const curated = Object.values(EQ_PRESETS).filter(
      (p) => settingsEqCategory === "all" || p.category === settingsEqCategory,
    );
    for (const preset of curated) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `chip${activeId === preset.id ? " active" : ""}`;
      btn.dataset.eqPreset = preset.id;
      btn.textContent = preset.label;
      btn.addEventListener("click", () => {
        if (!engine) return;
        engine.resume();
        engine.applyEqPreset(preset.id);
        djUi?.syncEqUi();
      });
      settingsEqPresetsEl.appendChild(btn);
    }

    const customList = loadCustomEqPresets(storage);
    for (const preset of customList) {
      const wrap = document.createElement("span");
      wrap.className = "eq-preset-chip-wrap";
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `chip${activeId === preset.id ? " active" : ""}`;
      btn.dataset.eqPreset = preset.id;
      btn.textContent = `★ ${preset.label}`;
      btn.addEventListener("click", () => {
        if (!engine) return;
        engine.resume();
        engine.applyCustomEqPreset(preset);
        djUi?.syncEqUi();
      });
      const del = document.createElement("button");
      del.type = "button";
      del.className = "eq-del-btn";
      del.title = `Delete custom preset ${preset.label}`;
      del.setAttribute("aria-label", `Delete ${preset.label}`);
      del.textContent = "×";
      del.addEventListener("click", () => {
        deleteCustomEqPreset(storage, preset.id);
        if (engine && engine.eqPreset === preset.id) engine.applyEqPreset("flat");
        renderSettingsEqPresets();
        djUi?.renderEqPresets?.();
        djUi?.syncEqUi();
      });
      wrap.append(btn, del);
      settingsEqPresetsEl.appendChild(wrap);
    }
  }

  document.querySelectorAll("[data-settings-eq-cat]").forEach((btn) => {
    btn.addEventListener("click", () => {
      settingsEqCategory = btn.dataset.settingsEqCat || "all";
      document.querySelectorAll("[data-settings-eq-cat]").forEach((b) => b.classList.toggle("active", b === btn));
      renderSettingsEqPresets();
    });
  });

  settingsEqSaveBtn?.addEventListener("click", () => {
    if (!engine) return;
    const rawName =
      (settingsEqCustomName?.value || "").trim() ||
      `Custom ${new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}`;
    const saved = saveCustomEqPreset(storage, rawName, engine.eqGains);
    if (!saved) return;
    if (settingsEqCustomName) settingsEqCustomName.value = "";
    engine.applyCustomEqPreset(saved.entry);
    renderSettingsEqPresets();
    djUi?.renderEqPresets?.();
    djUi?.syncEqUi();
    recordActivity(`Saved Custom EQ Preset: ${saved.entry.label}`);
  });

  // 5. Initialize Audio Engine, DJ Studio, Video Editor, and Library (safely guarded)
  const homeLibPill = document.getElementById("home-lib-pill");
  const homeQueuePill = document.getElementById("home-queue-pill");

  try {
    engine = new WebDjEngine();
    mixRecorder = new DjMixVideoRecorder(engine);
  } catch (err) {
    console.warn("WebDjEngine unavailable on boot:", err);
  }

  if (engine && mixRecorder) {
    try {
      djUi = initDjUi(engine, mixRecorder, {
        storage,
        onActivity: recordActivity,
        onQueueChange: (count) => {
          if (homeQueuePill) homeQueuePill.textContent = `DJ Queue: ${count} track${count === 1 ? "" : "s"}`;
        },
        onMixRecorded: (name, blob) => {
          libraryUi?.addRecordedMix(name, blob);
          addDownloadEntry({ name, category: "mix", blob });
          recordActivity(`Rendered DJ Mix Video: ${name}`);
        },
        onDeckStateChange: updateMiniPlayer,
        onEqPresetsChanged: renderSettingsEqPresets,
        onEqChange: (presetId, preampDb, presetLabel) => {
          const label = presetLabel || EQ_PRESETS[presetId]?.label || "Custom";
          if (settingsEqStatus) {
            settingsEqStatus.textContent = `Active Preset: ${label} (Auto Preamp: ${preampDb.toFixed(1)} dB)`;
          }
        },
      });
    } catch (err) {
      console.warn("DJ UI init error:", err);
    }

    try {
      editorUi = initEditorUi(engine, {
        onActivity: recordActivity,
        onVideoExported: (name, blob) => {
          addDownloadEntry({ name, category: "export", blob });
        },
      });
    } catch (err) {
      console.warn("Editor UI init error:", err);
    }
  }

  try {
    libraryUi = initLibraryUi({
      onLoadDeck: async (deckId, file) => {
        await djUi?.loadTrackToDeck(deckId, file);
        navigate("dj");
      },
      onQueueTrack: (file) => djUi?.addToQueue(file),
      onSendToEditor: async (files) => {
        await editorUi?.addMediaFiles(files);
        recordActivity(`Sent ${files.length} clip${files.length === 1 ? "" : "s"} to Video Editor`);
        navigate("editor");
      },
      onPlayAudio: (item) => {
        activeLibraryAudio = item;
        updateMiniPlayer();
      },
      onActivity: recordActivity,
      onCountChange: (count) => {
        if (homeLibPill) homeLibPill.textContent = `Library: ${count} file${count === 1 ? "" : "s"}`;
      },
    });
  } catch (err) {
    console.warn("Library UI init error:", err);
  }

  renderSettingsEqPresets();

  // 1-Click "Load 3-Track Auto DJ Demo Set" button on Home
  document.getElementById("btn-load-demo-set")?.addEventListener("click", () => {
    djUi?.loadThreeTrackDemoSet();
    navigate("dj");
  });

  // Home quick-import
  document.getElementById("home-import-files")?.addEventListener("change", (e) => {
    const added = libraryUi?.addFiles(e.target.files, "pc") || 0;
    e.target.value = "";
    if (added > 0) navigate("library");
  });

  // 6. Built-In Web Downloader / Direct URL Importer Card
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
        if (webDlStatus) webDlStatus.textContent = "Fetching direct media file into Downloads & Library…";
        try {
          const res = await fetch(raw);
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
          const blob = await res.blob();
          const urlObj = new URL(raw);
          const filename = decodeURIComponent(urlObj.pathname.split("/").pop() || "web_media.mp3");
          const file = new File([blob], filename, { type: blob.type || "application/octet-stream" });
          const added = libraryUi?.addFiles([file], "klipzu") || 0;
          if (added > 0) {
            addDownloadEntry({ name: filename, category: "import", file });
            if (webDlStatus) webDlStatus.textContent = `Imported "${filename}" into Downloads & Library.`;
            recordActivity(`Fetched direct URL: ${filename}`);
            navigate("downloads");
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

  // 7. Settings Split Cue, PWA Install & Cache Clear
  const settingsSplitBtn = document.getElementById("btn-settings-split-cue");
  function syncSplitCueButtons() {
    const on = Boolean(engine?.splitCue);
    if (settingsSplitBtn) {
      settingsSplitBtn.classList.toggle("active", on);
      settingsSplitBtn.textContent = `Split Cue L/R: ${on ? "On" : "Off"}`;
    }
  }
  settingsSplitBtn?.addEventListener("click", () => {
    if (!engine) return;
    engine.toggleSplitCue();
    djUi?.render();
    syncSplitCueButtons();
  });
  document.getElementById("btn-split-cue")?.addEventListener("click", syncSplitCueButtons);

  // Resume AudioContext on first user gesture
  const unlockAudio = () => engine?.resume();
  window.addEventListener("pointerdown", unlockAudio, { once: true });
  window.addEventListener("keydown", unlockAudio, { once: true });

  // 8. PWA Service Worker + Install Buttons + Cache Clear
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
      storage?.removeItem("klipzu_web_midi_map_v1");
      storage?.removeItem("klipzu_midi_learn_v1");
      if (msgEl) msgEl.textContent = "Offline cache and custom MIDI mappings cleared.";
      recordActivity("Cleared offline Studio cache");
    } catch {
      if (msgEl) msgEl.textContent = "Cache cleared for this session.";
    }
  });

  // 9. Non-Blocking Safe Web MIDI Init (runs LAST after ALL UI click handlers are bound)
  const midiStatusTargets = [
    document.getElementById("midi-status"),
    document.getElementById("sidebar-midi-status"),
    document.getElementById("home-midi-pill"),
    document.getElementById("settings-midi-status"),
  ];
  const midiLearnBtn = document.getElementById("btn-midi-learn");
  const midiTargetSel = document.getElementById("settings-midi-target");
  const mapper = new MidiMapper(storage);

  function setMidiStatusText(text) {
    for (const el of midiStatusTargets) {
      if (el) el.textContent = text;
    }
  }
  setMidiStatusText(MIDI_CONNECT_PROMPT);

  const midi = new WebMidiController(
    mapper,
    (action) => {
      engine?.applyMidiAction(action);
      djUi?.render();
      syncSplitCueButtons();
    },
    (_device, statusText) => {
      setMidiStatusText(statusText || MIDI_CONNECT_PROMPT);
    },
  );

  // Clicking any MIDI badge retries Web MIDI on user gesture (never hangs past 1500 ms)
  for (const el of midiStatusTargets) {
    el?.addEventListener("click", () => {
      midi.connect(MIDI_TIMEOUT_MS).catch(() => setMidiStatusText(MIDI_CONNECT_PROMPT));
    });
  }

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

  // Defer demo track synthesis & Web MIDI check off the critical boot turn so UI is 100% responsive immediately
  renderDownloads();
  setTimeout(() => {
    djUi?.initDemoDecks?.();
  }, 0);
  midi.connect(MIDI_TIMEOUT_MS).catch(() => setMidiStatusText(MIDI_CONNECT_PROMPT));

  // 10. Live /api/release Android APK card in Settings
  fetch("/api/release")
    .then((r) => (r.ok ? r.json() : null))
    .then((data) => {
      const infoEl = document.getElementById("settings-apk-info");
      const linkEl = document.getElementById("settings-apk-link");
      if (data?.version && infoEl) {
        infoEl.textContent = `Latest Android APK: Klipzu v${data.version} — includes Global System EQ, multi-site downloading, and Watermark Studio.`;
      }
      if (data?.version && linkEl) {
        linkEl.textContent = `Download Klipzu v${data.version} APK →`;
      }
    })
    .catch(() => {
      const infoEl = document.getElementById("settings-apk-info");
      if (infoEl) infoEl.textContent = "Download the signed Klipzu Android APK for built-in multi-site downloading and Global System EQ.";
    });
}

if (document.readyState === "loading") {
  document.addEventListener("DOMContentLoaded", bootStudio, { once: true });
} else {
  bootStudio();
}

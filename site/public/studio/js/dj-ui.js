/**
 * Interactive Dark Hardware DJ Party Studio UI controller:
 * - Dual RGB Canvas waveforms (kick spikes, bar gridlines, Mix-In/Drop/Mix-Out pips, Hot Cues)
 * - Spinning Canvas Vinyl Platters with drag-to-scratch + torque release
 * - Live animated AnalyserNode LED VU meters (Deck A, Deck B, Master Stereo L/R)
 * - Clickable mini song overview waveforms, Tempo faders, Camelot Key badges
 * - Full 6-Tab Android Performance Dock (Auto DJ default, Tricks, Sound, Loops, Pads, Mic)
 * - Continuous Auto DJ loop with draggable Up Next queue + 1-click 3-Track Demo Set
 */
import { formatYouTubeChapters } from "/studio/js/auto-edit.js";
import {
  deleteCustomEqPreset,
  EQ_BANDS,
  EQ_PRESETS,
  loadCustomEqPresets,
  saveCustomEqPreset,
} from "/studio/js/remix-dsp.js";

const HOT_CUE_COLORS = ["#EF4444", "#38BDF8", "#F59E0B", "#C084FC", "#22C55E", "#EC4899", "#6366F1", "#EAB308"];
const CLUB_SFX = [
  { id: "airhorn", label: "AIRHORN" },
  { id: "siren", label: "SIREN" },
  { id: "riser", label: "RISER" },
  { id: "laser", label: "LASER" },
  { id: "subdrop", label: "SUB DROP" },
  { id: "clap", label: "CLAP" },
  { id: "scratch_hit", label: "SCRATCH" },
  { id: "crowd", label: "CROWD" },
];

export function initDjUi(engine, mixRecorder, callbacks = {}) {
  let padMode = "cues";
  let padDeckId = "A";
  let xyMode = "filter";
  let xyLatched = false;
  let xyPointer = null;
  const xyTrail = [];
  let lastChaptersText = "";
  let dragQueueIdx = -1;
  let activeEqCategory = "all";
  let demoDecksLoaded = false;

  const storage = callbacks.storage ?? null;

  const waveA = document.getElementById("wave-a");
  const waveB = document.getElementById("wave-b");
  const overviewA = document.getElementById("overview-a");
  const overviewB = document.getElementById("overview-b");
  const platterA = document.getElementById("platter-a");
  const platterB = document.getElementById("platter-b");
  const vuA = document.getElementById("vu-a");
  const vuB = document.getElementById("vu-b");
  const vuMasterL = document.getElementById("vu-master-l");
  const vuMasterR = document.getElementById("vu-master-r");
  const xyCanvas = document.getElementById("xy-pad");
  const xyReadout = document.getElementById("xy-readout");
  const padGrid = document.getElementById("pad-grid");
  const queueListEl = document.getElementById("dj-queue-list");
  const queueEmptyEl = document.getElementById("dj-queue-empty");
  const eqSlidersWrap = document.getElementById("dj-eq-sliders");
  const eqPreampEl = document.getElementById("dj-eq-preamp");
  const eqPresetsEl = document.getElementById("dj-eq-presets");
  const eqCustomNameEl = document.getElementById("dj-eq-custom-name");
  const eqSaveBtn = document.getElementById("btn-dj-eq-save");
  const copyChaptersBtn = document.getElementById("btn-copy-chapters");

  function initDemoDecks() {
    if (demoDecksLoaded) return;
    demoDecksLoaded = true;
    try {
      if (!engine.deckA.buffer) engine.deckA.loadDemo(128, 110, "Klipzu Club Groove A");
      if (!engine.deckB.buffer) engine.deckB.loadDemo(128, 130.8, "Klipzu Peak Anthem B");
      render();
    } catch {
      // Non-fatal if browser defers audio buffer creation until user gesture
    }
  }

  function fmtTime(sec) {
    const s = Math.max(0, Math.floor(sec));
    return `${String(Math.floor(s / 60)).padStart(2, "0")}:${String(s % 60).padStart(2, "0")}`;
  }

  async function loadTrackToDeck(id, fileOrItem) {
    if (!fileOrItem) return;
    engine.resume();
    const deck = engine.getDeck(id);
    if (fileOrItem.demoSpec) {
      const { bpm, rootHz, title } = fileOrItem.demoSpec;
      deck.loadDemo(bpm, rootHz, title);
      callbacks.onActivity?.(`Loaded demo "${title}" onto Deck ${id}`);
    } else {
      const file = fileOrItem.file || fileOrItem;
      await deck.loadFile(file);
      callbacks.onActivity?.(`Loaded "${file.name}" onto Deck ${id}`);
    }
    render();
  }

  function addToQueue(fileOrItem) {
    if (!fileOrItem) return;
    const item = fileOrItem.demoSpec
      ? engine.autoDjScheduler.addTrack(fileOrItem)
      : engine.autoDjScheduler.addTrack({
          title: fileOrItem.name?.replace(/\.[^/.]+$/, "") || "Local Track",
          artist: "Local PC",
          file: fileOrItem,
        });
    if (item) callbacks.onActivity?.(`Queued "${item.title}" in Auto DJ Up Next`);
    renderQueue();
  }

  function loadThreeTrackDemoSet() {
    engine.resume();
    engine.deckA.loadDemo(126, 110, "Sunset House Opener (126 BPM)");
    engine.deckB.loadDemo(128, 130.8, "Midnight Peak Anthem (128 BPM)");
    engine.autoDjScheduler.clearQueue();
    engine.autoDjScheduler.addTrack({
      title: "Manila Fiesta Bounce (130 BPM)",
      artist: "Klipzu Demo",
      bpm: 130,
      camelotKey: "9A",
      demoSpec: { bpm: 130, rootHz: 146.8, title: "Manila Fiesta Bounce (130 BPM)" },
    });
    engine.autoDjScheduler.setEnabled(true);
    engine.setCrossfader(0);
    engine.deckA.play(0);
    callbacks.onActivity?.("Loaded 3-Track Auto DJ Demo Set & started playback");
    renderQueue();
    render();
  }

  // 6-Tab Performance Dock Switching
  document.querySelectorAll("[data-dj-tab]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const target = btn.dataset.djTab;
      document.querySelectorAll("[data-dj-tab]").forEach((b) => {
        const active = b === btn;
        b.classList.toggle("active", active);
        b.setAttribute("aria-selected", String(active));
      });
      document.querySelectorAll("[data-dj-pane]").forEach((pane) => {
        const active = pane.dataset.djPane === target;
        pane.hidden = !active;
        pane.classList.toggle("active", active);
      });
    });
  });

  // Build 10-Band Master EQ Sliders
  const eqBandInputs = [];
  if (eqSlidersWrap) {
    eqSlidersWrap.textContent = "";
    EQ_BANDS.forEach((hz, idx) => {
      const col = document.createElement("div");
      col.className = "eq-band-col";
      const valLbl = document.createElement("span");
      valLbl.textContent = "0";
      const input = document.createElement("input");
      input.type = "range";
      input.className = "hw-slider vertical";
      input.min = "-12";
      input.max = "12";
      input.step = "0.5";
      input.value = "0";
      input.setAttribute("aria-label", `${hz >= 1000 ? `${hz / 1000}k` : hz} Hz`);
      input.addEventListener("input", () => {
        engine.setEqBand(idx, Number(input.value));
        valLbl.textContent = Number(input.value).toFixed(0);
        syncEqUi();
      });
      const hzLbl = document.createElement("span");
      hzLbl.textContent = hz >= 1000 ? `${hz / 1000}k` : String(hz);
      col.append(valLbl, input, hzLbl);
      eqSlidersWrap.appendChild(col);
      eqBandInputs.push({ input, valLbl });
    });
  }

  function renderEqPresets() {
    if (!eqPresetsEl) return;
    eqPresetsEl.textContent = "";

    const curated = Object.values(EQ_PRESETS).filter(
      (p) => activeEqCategory === "all" || p.category === activeEqCategory,
    );
    for (const preset of curated) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `dj-pill${engine.eqPreset === preset.id ? " active" : ""}`;
      btn.dataset.eqPreset = preset.id;
      btn.textContent = preset.label;
      btn.addEventListener("click", () => {
        engine.resume();
        engine.applyEqPreset(preset.id);
        syncEqUi();
      });
      eqPresetsEl.appendChild(btn);
    }

    const customList = loadCustomEqPresets(storage);
    for (const preset of customList) {
      const wrap = document.createElement("span");
      wrap.className = "eq-preset-chip-wrap";
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `dj-pill${engine.eqPreset === preset.id ? " active" : ""}`;
      btn.dataset.eqPreset = preset.id;
      btn.textContent = `★ ${preset.label}`;
      btn.addEventListener("click", () => {
        engine.resume();
        engine.applyCustomEqPreset(preset);
        syncEqUi();
      });
      const del = document.createElement("button");
      del.type = "button";
      del.className = "eq-del-btn";
      del.title = `Delete custom preset ${preset.label}`;
      del.setAttribute("aria-label", `Delete ${preset.label}`);
      del.textContent = "×";
      del.addEventListener("click", () => {
        deleteCustomEqPreset(storage, preset.id);
        if (engine.eqPreset === preset.id) engine.applyEqPreset("flat");
        renderEqPresets();
        callbacks.onEqPresetsChanged?.();
        syncEqUi();
      });
      wrap.append(btn, del);
      eqPresetsEl.appendChild(wrap);
    }
  }

  function syncEqUi() {
    eqBandInputs.forEach(({ input, valLbl }, i) => {
      const g = engine.eqGains[i] || 0;
      input.value = String(g);
      valLbl.textContent = g > 0 ? `+${g.toFixed(0)}` : g.toFixed(0);
    });
    if (eqPreampEl) eqPreampEl.textContent = `Auto Preamp: ${engine.eqPreampDb.toFixed(1)} dB`;
    document.querySelectorAll("[data-eq-preset]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.eqPreset === engine.eqPreset);
    });
    callbacks.onEqChange?.(engine.eqPreset, engine.eqPreampDb, engine.eqPresetLabel);
  }

  document.querySelectorAll("[data-dj-eq-cat]").forEach((btn) => {
    btn.addEventListener("click", () => {
      activeEqCategory = btn.dataset.djEqCat || "all";
      document.querySelectorAll("[data-dj-eq-cat]").forEach((b) => b.classList.toggle("active", b === btn));
      renderEqPresets();
    });
  });

  eqSaveBtn?.addEventListener("click", () => {
    const rawName = (eqCustomNameEl?.value || "").trim() || `Custom ${new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}`;
    const saved = saveCustomEqPreset(storage, rawName, engine.eqGains);
    if (!saved) return;
    if (eqCustomNameEl) eqCustomNameEl.value = "";
    engine.applyCustomEqPreset(saved.entry);
    renderEqPresets();
    callbacks.onEqPresetsChanged?.();
    syncEqUi();
    callbacks.onActivity?.(`Saved Custom EQ Preset: ${saved.entry.label}`);
  });

  // Studio FX Sends
  document.querySelectorAll("[data-studio-fx]").forEach((slider) => {
    slider.addEventListener("input", () => {
      engine.resume();
      engine.setStudioFx(slider.dataset.studioFx, Number(slider.value));
    });
  });

  // Auto DJ Queue UI (with drag-to-reorder, play next, load now)
  function renderQueue() {
    const q = engine.autoDjScheduler.queue;
    if (queueEmptyEl) queueEmptyEl.hidden = q.length > 0;
    if (queueListEl) {
      queueListEl.textContent = "";
      q.forEach((item, idx) => {
        const row = document.createElement("div");
        row.className = "queue-item";
        row.draggable = true;
        row.addEventListener("dragstart", () => { dragQueueIdx = idx; });
        row.addEventListener("dragover", (e) => e.preventDefault());
        row.addEventListener("drop", (e) => {
          e.preventDefault();
          if (dragQueueIdx >= 0 && dragQueueIdx !== idx) {
            engine.autoDjScheduler.reorder(dragQueueIdx, idx);
            renderQueue();
          }
          dragQueueIdx = -1;
        });

        const title = document.createElement("span");
        title.className = "q-title";
        title.textContent = `${idx + 1}. ${item.title}`;

        const nextBtn = document.createElement("button");
        nextBtn.type = "button";
        nextBtn.className = "dj-pill sm";
        nextBtn.textContent = "↑ Next";
        nextBtn.addEventListener("click", () => {
          engine.autoDjScheduler.playNext(item.id);
          renderQueue();
        });

        const nowBtn = document.createElement("button");
        nowBtn.type = "button";
        nowBtn.className = "dj-pill sm";
        nowBtn.textContent = "Load";
        nowBtn.addEventListener("click", () => {
          const idleId = engine.leadingDeck().id === "A" ? "B" : "A";
          engine.autoDjScheduler.removeTrack(item.id);
          loadTrackToDeck(idleId, item);
          renderQueue();
        });

        const delBtn = document.createElement("button");
        delBtn.type = "button";
        delBtn.className = "dj-pill sm";
        delBtn.textContent = "×";
        delBtn.addEventListener("click", () => {
          engine.autoDjScheduler.removeTrack(item.id);
          renderQueue();
        });

        row.append(title, nextBtn, nowBtn, delBtn);
        queueListEl.appendChild(row);
      });
    }
    callbacks.onQueueChange?.(q.length);
  }

  // Wire Auto DJ Controls
  document.getElementById("btn-autodj-toggle")?.addEventListener("click", () => {
    engine.resume();
    const on = !engine.autoDjScheduler.enabled;
    engine.autoDjScheduler.setEnabled(on);
    if (on && !engine.deckA.playing && !engine.deckB.playing) engine.deckA.play();
    render();
  });
  document.getElementById("btn-viral-remix")?.addEventListener("click", () => {
    engine.autoDjScheduler.setViralRemixMode(!engine.autoDjScheduler.viralRemixMode);
    render();
  });
  document.getElementById("btn-autodj-keylock")?.addEventListener("click", () => {
    const next = !engine.autoDjScheduler.keyLock;
    engine.autoDjScheduler.setKeyLock(next);
    engine.deckA.keyLock = next;
    engine.deckB.keyLock = next;
    render();
  });
  document.querySelectorAll("[data-autodj-mode]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.autoDjScheduler.setStyle(btn.dataset.autodjMode);
      render();
    });
  });
  document.querySelectorAll("[data-dj-persona]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.autoDjScheduler.setPersona(btn.dataset.djPersona);
      render();
    });
  });
  document.querySelectorAll("[data-mix-length]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.autoDjScheduler.setMixLength(Number(btn.dataset.mixLength));
      render();
    });
  });
  document.getElementById("autodj-add-songs")?.addEventListener("change", (e) => {
    Array.from(e.target.files || []).forEach((f) => addToQueue(f));
    e.target.value = "";
  });
  document.getElementById("btn-autodj-demo-q")?.addEventListener("click", loadThreeTrackDemoSet);

  // Continuous Auto DJ Beat-1 Transition Checker
  setInterval(() => {
    if (!engine.autoDjScheduler.enabled || engine._autoTransitioning) return;
    const lead = engine.leadingDeck();
    if (!lead || !lead.playing) return;
    if (engine.autoDjScheduler.shouldTriggerTransition(lead.currentTimeSec, lead.durationSec, lead.analysis, engine.extendedBars)) {
      const target = lead === engine.deckA ? engine.deckB : engine.deckA;
      engine.dropNow((fromDeck) => {
        const nextItem = engine.autoDjScheduler.popNext();
        if (nextItem) {
          loadTrackToDeck(fromDeck.id, nextItem);
          renderQueue();
        }
        render();
      });
      void target;
    }
  }, 400);

  // Wire Vinyl Platter Drag-to-Scratch
  function wirePlatter(canvas, deck) {
    if (!canvas) return;
    let dragging = false;
    let lastX = 0;
    let lastTime = 0;
    canvas.addEventListener("pointerdown", (e) => {
      dragging = true;
      lastX = e.clientX;
      lastTime = performance.now();
      canvas.setPointerCapture(e.pointerId);
      deck.beginScratch();
      ensureFrameLoop();
    });
    canvas.addEventListener("pointermove", (e) => {
      if (!dragging) return;
      const now = performance.now();
      const dt = Math.max(0.008, (now - lastTime) / 1000);
      const dx = e.clientX - lastX;
      const velocity = dx / dt;
      deck.platterAngle += dx * 0.03;
      deck.moveScratch(dx * 0.006, velocity);
      lastX = e.clientX;
      lastTime = now;
      ensureFrameLoop();
    });
    const finish = () => {
      if (!dragging) return;
      dragging = false;
      deck.endScratch();
      ensureFrameLoop();
    };
    canvas.addEventListener("pointerup", finish);
    canvas.addEventListener("pointercancel", finish);
  }
  wirePlatter(platterA, engine.deckA);
  wirePlatter(platterB, engine.deckB);

  // Wire Both Decks
  function wireDeck(id) {
    const deck = engine.getDeck(id);
    const p = id.toLowerCase();
    const fileInput = document.getElementById(`file-${p}`);
    const dropZone = document.getElementById(`deck-${p}`);

    fileInput?.addEventListener("change", async (e) => {
      const f = e.target.files?.[0];
      if (!f) return;
      await loadTrackToDeck(id, f);
    });
    dropZone?.addEventListener("dragover", (e) => {
      e.preventDefault();
      dropZone.classList.add("drag-over");
    });
    dropZone?.addEventListener("dragleave", () => dropZone.classList.remove("drag-over"));
    dropZone?.addEventListener("drop", async (e) => {
      e.preventDefault();
      dropZone.classList.remove("drag-over");
      const f = e.dataTransfer?.files?.[0];
      if (f) await loadTrackToDeck(id, f);
    });

    document.getElementById(`play-${p}`)?.addEventListener("click", () => { deck.togglePlay(); render(); });
    document.getElementById(`cue-${p}`)?.addEventListener("click", () => { deck.cue(); render(); });
    document.getElementById(`sync-${p}`)?.addEventListener("click", () => { engine.syncDeck(id); render(); });
    document.getElementById(`keylock-${p}`)?.addEventListener("click", () => {
      deck.keyLock = !deck.keyLock;
      render();
    });
    document.getElementById(`doubles-${p}`)?.addEventListener("click", () => { engine.instantDoubles(id); render(); });
    document.getElementById(`pfl-${p}`)?.addEventListener("click", () => { engine.togglePfl(id); render(); });

    for (const stem of ["voc", "drm", "bas", "mel"]) {
      document.getElementById(`stem-${stem}-${p}`)?.addEventListener("click", () => {
        deck.toggleStem(stem);
        render();
      });
    }
    for (const band of ["low", "mid", "high"]) {
      document.getElementById(`eq-${band}-${p}`)?.addEventListener("input", (e) => {
        deck.setEq(band, Number(e.target.value));
      });
    }
    document.getElementById(`filter-${p}`)?.addEventListener("input", (e) => {
      deck.setFilter(Number(e.target.value));
    });
    document.getElementById(`vol-${p}`)?.addEventListener("input", (e) => {
      deck.volume = Number(e.target.value);
      engine.applyCrossfader();
    });
    document.getElementById(`tempo-${p}`)?.addEventListener("input", (e) => {
      const val = Number(e.target.value);
      deck.setSpeed(val);
      const readout = document.getElementById(`tempo-val-${p}`);
      if (readout) readout.textContent = `${((val - 1) * 100).toFixed(1)}%`;
      render();
    });
  }
  wireDeck("A");
  wireDeck("B");

  // Crossfader, Split Cue, Mix Now & Co-Pilot
  const xf = document.getElementById("crossfader");
  xf?.addEventListener("input", (e) => engine.setCrossfader(Number(e.target.value)));
  document.getElementById("btn-split-cue")?.addEventListener("click", () => { engine.toggleSplitCue(); render(); });
  document.getElementById("btn-mix-now")?.addEventListener("click", () => { engine.dropNow(() => render()); });
  document.getElementById("copilot-drop")?.addEventListener("click", () => { engine.dropNow(() => render()); });
  document.getElementById("copilot-move")?.addEventListener("click", () => { engine.switchNextMove(); render(); });
  document.getElementById("copilot-bars")?.addEventListener("click", () => { engine.extendBars(8); render(); });

  // Tricks Tab: Pro Tricks, Genre Flip, Fader Chop, Producer Tag
  document.querySelectorAll("[data-trick]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.triggerTrick(btn.dataset.trick);
      callbacks.onActivity?.(`DJ Trick: ${btn.textContent}`);
    });
  });
  document.querySelectorAll("[data-genre-flip]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.resume();
      const key = engine.setGenreFlip(btn.dataset.genreFlip);
      if (key !== "off") callbacks.onActivity?.(`Genre Flip → ${btn.textContent}`);
      render();
    });
  });
  document.querySelectorAll("[data-chop-pattern]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.resume();
      const key = engine.setChopPattern(btn.dataset.chopPattern);
      if (key !== "off") callbacks.onActivity?.(`Fader Chop → ${btn.textContent}`);
      render();
    });
  });
  const recTagBtn = document.getElementById("btn-rec-tag");
  recTagBtn?.addEventListener("click", async () => {
    const active = await engine.toggleRecordTag();
    recTagBtn.classList.toggle("active-live", active);
    recTagBtn.textContent = active ? "Stop Tag Recording" : "Record Producer Tag";
  });
  document.getElementById("btn-play-tag")?.addEventListener("click", () => engine.playProducerTag());

  // Loops Tab
  document.querySelectorAll("[data-loop-beats]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.resume();
      engine.leadingDeck().setLoop(Number(btn.dataset.loopBeats));
      render();
    });
  });
  document.getElementById("btn-loop-half")?.addEventListener("click", () => { engine.leadingDeck().halfLoop(); render(); });
  document.getElementById("btn-loop-double")?.addEventListener("click", () => { engine.leadingDeck().doubleLoop(); render(); });
  document.getElementById("btn-loop-exit")?.addEventListener("click", () => { engine.leadingDeck().exitLoop(); render(); });
  document.getElementById("btn-loop-roll")?.addEventListener("click", () => { engine.loopRoll(); render(); });

  // Mic Tab + Top Bar Mic Toggle
  async function handleMicToggle() {
    const on = await engine.toggleMic();
    const micStatus = document.getElementById("mic-status");
    const topBtn = document.getElementById("btn-dj-mic-top");
    const tabBtn = document.getElementById("btn-mic-toggle");
    topBtn?.classList.toggle("active-live", on);
    if (tabBtn) {
      tabBtn.classList.toggle("active-live", on);
      tabBtn.textContent = on ? "Mic LIVE (Music Ducked -8 dB)" : "Turn Mic ON (-8 dB Auto-Duck)";
    }
    if (micStatus) micStatus.textContent = on ? `Mic LIVE (${engine.micFxMode}) · Music ducked -8 dB` : "Mic is OFF · Music at 0 dB";
  }
  document.getElementById("btn-dj-mic-top")?.addEventListener("click", handleMicToggle);
  document.getElementById("btn-mic-toggle")?.addEventListener("click", handleMicToggle);
  document.querySelectorAll("[data-mic-fx]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.setMicFx(btn.dataset.micFx);
      document.querySelectorAll("[data-mic-fx]").forEach((b) => b.classList.toggle("active", b === btn));
    });
  });

  // Record Mix as Visualizer Video + Copyable YouTube Chapters
  const recBtn = document.getElementById("btn-rec-mix");
  recBtn?.addEventListener("click", async () => {
    if (!engine.recording) {
      const aspect9x16 = document.getElementById("rec-aspect")?.value === "9:16";
      mixRecorder.start(aspect9x16);
      recBtn.classList.add("active-live");
      recBtn.textContent = "Stop REC";
      if (copyChaptersBtn) copyChaptersBtn.hidden = true;
      ensureFrameLoop();
    } else {
      recBtn.textContent = "Saving…";
      const result = await mixRecorder.stop();
      if (result?.blob) {
        const ext = (result.blob.type || "").includes("mp4") ? "mp4" : "webm";
        const name = `Klipzu_DJ_Mix_${new Date().toLocaleTimeString().replace(/[: ]/g, "-")}.${ext}`;
        callbacks.onMixRecorded?.(name, result.blob);
      }
      lastChaptersText = formatYouTubeChapters(engine.chapters);
      if (copyChaptersBtn) copyChaptersBtn.hidden = !lastChaptersText;
      recBtn.classList.remove("active-live");
      recBtn.textContent = "REC";
      ensureFrameLoop();
    }
  });
  copyChaptersBtn?.addEventListener("click", async () => {
    if (!lastChaptersText) return;
    await navigator.clipboard?.writeText(lastChaptersText).catch(() => {});
    copyChaptersBtn.textContent = "Chapters Copied";
    setTimeout(() => { copyChaptersBtn.textContent = "Copy YT Chapters"; }, 1800);
  });

  // Kaoss XY Touch FX Pad
  document.querySelectorAll("[data-xy-mode]").forEach((btn) => {
    btn.addEventListener("click", () => {
      xyMode = btn.dataset.xyMode;
      document.querySelectorAll("[data-xy-mode]").forEach((b) => b.classList.toggle("active", b === btn));
    });
  });
  document.getElementById("btn-xy-latch")?.addEventListener("click", (e) => {
    xyLatched = !xyLatched;
    e.currentTarget.classList.toggle("active", xyLatched);
    if (!xyLatched) {
      xyPointer = null;
      engine.applyXyFx(xyMode, 0.5, 0, false);
      if (xyReadout) xyReadout.textContent = "1000 Hz · Wet 0%";
      ensureFrameLoop();
    }
  });
  if (xyCanvas) {
    let dragging = false;
    const handleXY = (e, active) => {
      const rect = xyCanvas.getBoundingClientRect();
      const nx = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
      const ny = Math.max(0, Math.min(1, 1 - (e.clientY - rect.top) / rect.height));
      xyPointer = active ? { x: nx, y: 1 - ny } : null;
      if (active) {
        xyTrail.push({ x: nx, y: 1 - ny });
        if (xyTrail.length > 24) xyTrail.shift();
        const hz = Math.round(120 * Math.pow(120, nx));
        if (xyReadout) xyReadout.textContent = `${hz} Hz · Wet ${Math.round(ny * 100)}%`;
      } else if (xyReadout) {
        xyReadout.textContent = "1000 Hz · Wet 0%";
      }
      engine.applyXyFx(xyMode, nx, ny, active);
      ensureFrameLoop();
    };
    xyCanvas.addEventListener("pointerdown", (e) => {
      engine.resume();
      dragging = true;
      xyCanvas.setPointerCapture(e.pointerId);
      handleXY(e, true);
    });
    xyCanvas.addEventListener("pointermove", (e) => { if (dragging) handleXY(e, true); });
    xyCanvas.addEventListener("pointerup", () => {
      dragging = false;
      if (!xyLatched) {
        xyPointer = null;
        engine.applyXyFx(xyMode, 0.5, 0, false);
        if (xyReadout) xyReadout.textContent = "1000 Hz · Wet 0%";
        ensureFrameLoop();
      }
    });
  }

  // Pads Tab (8 Hot Cues, Beat Jump, 8-Beat Slicer, Club SFX)
  document.querySelectorAll("[data-pad-mode]").forEach((btn) => {
    btn.addEventListener("click", () => {
      padMode = btn.dataset.padMode;
      document.querySelectorAll("[data-pad-mode]").forEach((b) => b.classList.toggle("active", b === btn));
      renderPads();
    });
  });
  document.querySelectorAll("[data-pad-deck]").forEach((btn) => {
    btn.addEventListener("click", () => {
      padDeckId = btn.dataset.padDeck;
      document.querySelectorAll("[data-pad-deck]").forEach((b) => b.classList.toggle("active", b === btn));
      renderPads();
    });
  });

  function renderPads() {
    if (!padGrid) return;
    padGrid.textContent = "";
    const deck = engine.getDeck(padDeckId);
    if (padMode === "cues") {
      for (let i = 0; i < 8; i++) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = `pad-btn cue-${i + 1}${deck.hotCues[i] !== null ? " is-set" : ""}`;
        b.textContent = deck.hotCues[i] !== null ? `CUE ${i + 1} · ${fmtTime(deck.hotCues[i])}` : `CUE ${i + 1}`;
        b.addEventListener("click", () => { deck.hotCue(i); renderPads(); });
        b.addEventListener("contextmenu", (e) => { e.preventDefault(); deck.clearHotCue(i); renderPads(); });
        padGrid.appendChild(b);
      }
    } else if (padMode === "jump") {
      for (const delta of [-8, -4, -1, 1, 4, 8, -16, 16]) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "pad-btn";
        b.textContent = `${delta > 0 ? "+" : ""}${delta} Beats`;
        b.addEventListener("click", () => deck.jumpBeats(delta));
        padGrid.appendChild(b);
      }
    } else if (padMode === "slicer") {
      for (let i = 0; i < 8; i++) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = `pad-btn cue-${i + 1}`;
        b.textContent = `SLICE ${i + 1}`;
        b.addEventListener("click", () => deck.sliceJump(i));
        padGrid.appendChild(b);
      }
    } else {
      CLUB_SFX.forEach((fx, i) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = `pad-btn cue-${i + 1}`;
        b.textContent = fx.label;
        b.addEventListener("click", () => engine.playSfx(fx.id));
        padGrid.appendChild(b);
      });
    }
  }

  // Keyboard shortcuts
  window.addEventListener("keydown", (e) => {
    if (e.target.tagName === "INPUT" || e.target.tagName === "TEXTAREA" || e.target.tagName === "SELECT") return;
    if (e.code === "Space") {
      e.preventDefault();
      engine.leadingDeck().togglePlay();
      render();
    } else if (e.key === "q" || e.key === "Q") {
      engine.deckA.togglePlay();
      render();
    } else if (e.key === "w" || e.key === "W") {
      engine.deckB.togglePlay();
      render();
    } else if (e.key >= "1" && e.key <= "8") {
      engine.leadingDeck().hotCue(Number(e.key) - 1);
      renderPads();
    }
  });

  // Canvas Renderers: Zoomed Center-Playhead RGB Waveforms, Full Overviews, Vinyl Platters, LED VU Meters, XY Pad
  let viewActive = false;
  let rafId = null;

  function drawWaveform(canvas, deck, accent, zoomed = true) {
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.fillStyle = "#0B0D12";
    ctx.fillRect(0, 0, w, h);
    const wf = deck.analysis?.waveform;
    if (!deck.buffer || !wf || deck.durationSec <= 0) {
      if (zoomed) {
        ctx.fillStyle = "rgba(148,163,184,0.45)";
        ctx.font = "600 13px system-ui, sans-serif";
        ctx.textAlign = "center";
        ctx.textBaseline = "middle";
        ctx.fillText(`Deck ${deck.id} empty — drop audio or click Load`, w / 2, h / 2);
      }
      return;
    }

    const n = wf.low.length;
    const dur = deck.durationSec;

    if (zoomed) {
      const windowSec = Math.min(8, Math.max(4, dur));
      const halfWin = windowSec / 2;
      const startSec = deck.currentTimeSec - halfWin;
      const endSec = deck.currentTimeSec + halfWin;
      const pxPerSec = w / windowSec;

      // Bar gridlines within visible window
      if (deck.analysis?.beatsMs?.length) {
        for (let i = 0; i < deck.analysis.beatsMs.length; i++) {
          const bSec = deck.analysis.beatsMs[i] / 1000;
          if (bSec < startSec || bSec > endSec) continue;
          const bx = (bSec - startSec) * pxPerSec;
          ctx.strokeStyle = i % 4 === 0 ? "rgba(255,255,255,0.18)" : "rgba(255,255,255,0.06)";
          ctx.lineWidth = i % 4 === 0 ? 1.2 : 1;
          ctx.beginPath();
          ctx.moveTo(bx, 0);
          ctx.lineTo(bx, h);
          ctx.stroke();
        }
      }

      const barW = Math.max(2, (dur / n) * pxPerSec);
      const i0 = Math.max(0, Math.floor((startSec / dur) * n));
      const i1 = Math.min(n - 1, Math.ceil((endSec / dur) * n));
      for (let i = i0; i <= i1; i++) {
        const tSec = (i / n) * dur;
        const x = (tSec - startSec) * pxPerSec;
        const lo = wf.low[i] * (h * 0.44);
        const mid = wf.mid[i] * (h * 0.36);
        const hi = wf.high[i] * (h * 0.24);
        ctx.fillStyle = "rgba(249,115,22,0.88)";
        ctx.fillRect(x, h / 2 - lo, Math.max(1.5, barW - 0.6), lo * 2);
        ctx.fillStyle = accent === "#00E5FF" ? "rgba(0,229,255,0.78)" : "rgba(255,171,0,0.78)";
        ctx.fillRect(x, h / 2 - mid, Math.max(1.2, barW - 0.9), mid * 2);
        ctx.fillStyle = "rgba(212,255,92,0.58)";
        ctx.fillRect(x, h / 2 - hi, Math.max(1, barW - 1.2), hi * 2);
      }

      // Mix-In, Drop, Mix-Out & Hot Cues inside visible window
      const mixInSec = (deck.analysis.beatOffsetMs || 0) / 1000;
      const dropSec = (deck.analysis.dropMs || 0) / 1000;
      const mixOutSec = engine.autoDjScheduler.computeMixPointSec(dur, deck.analysis, engine.extendedBars);
      const drawPip = (sec, color, atBottom) => {
        if (sec < startSec || sec > endSec) return;
        const x = (sec - startSec) * pxPerSec;
        ctx.fillStyle = color;
        ctx.fillRect(x - 1.5, atBottom ? h - 10 : 0, 3, 10);
      };
      drawPip(mixInSec, "#22C55E", false);
      drawPip(dropSec, "#FFAB00", false);
      drawPip(mixOutSec, "#FF3B5C", true);

      deck.hotCues.forEach((sec, idx) => {
        if (sec === null || sec < startSec || sec > endSec) return;
        const cx = (sec - startSec) * pxPerSec;
        ctx.fillStyle = HOT_CUE_COLORS[idx % HOT_CUE_COLORS.length];
        ctx.fillRect(cx - 1.5, 0, 3, h);
      });

      // Fixed center playhead for crisp beat-matching
      ctx.fillStyle = "#FFFFFF";
      ctx.fillRect(w / 2 - 1, 0, 2, h);
      return;
    }

    // Full-track overview bar
    const step = w / n;
    for (let i = 0; i < n; i++) {
      const x = i * step;
      const amp = Math.max(wf.low[i], wf.mid[i] * 0.9) * (h * 0.44);
      const played = i / n <= deck.currentTimeSec / dur;
      ctx.fillStyle = played
        ? accent
        : accent === "#00E5FF"
          ? "rgba(0,229,255,0.34)"
          : "rgba(255,171,0,0.34)";
      ctx.fillRect(x, h / 2 - amp, Math.max(1.2, step - 0.4), amp * 2);
    }
    const px = (deck.currentTimeSec / dur) * w;
    ctx.fillStyle = "#FFFFFF";
    ctx.fillRect(px - 1, 0, 2, h);
  }

  function drawPlatter(canvas, deck, accent) {
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    const cx = w / 2;
    const cy = h / 2;
    const r = Math.min(cx, cy) - 6;

    ctx.clearRect(0, 0, w, h);
    if (deck.playing && !deck.scratching) {
      deck.platterAngle += 0.045 * deck.speed;
    }

    // Outer metallic ring
    ctx.beginPath();
    ctx.arc(cx, cy, r, 0, Math.PI * 2);
    ctx.fillStyle = "#0D121A";
    ctx.fill();
    ctx.lineWidth = 3;
    ctx.strokeStyle = deck.playing ? accent : "#2A3244";
    ctx.stroke();

    // Vinyl grooves
    ctx.strokeStyle = "rgba(255,255,255,0.06)";
    ctx.lineWidth = 1;
    for (let gr = r * 0.42; gr < r - 6; gr += 7) {
      ctx.beginPath();
      ctx.arc(cx, cy, gr, 0, Math.PI * 2);
      ctx.stroke();
    }

    // Rotating marker arm
    ctx.save();
    ctx.translate(cx, cy);
    ctx.rotate(deck.platterAngle);
    ctx.fillStyle = deck.buffer ? accent : "#475569";
    ctx.fillRect(14, -2.5, r - 20, 5);
    ctx.restore();

    // Center label
    ctx.beginPath();
    ctx.arc(cx, cy, r * 0.34, 0, Math.PI * 2);
    ctx.fillStyle = deck.buffer ? accent : "#1C2230";
    ctx.fill();
    ctx.fillStyle = deck.buffer ? "#0B0D12" : "#94A3B8";
    ctx.font = "900 18px system-ui, sans-serif";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(deck.id, cx, cy);
  }

  function drawVu(canvas, level) {
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.fillStyle = "#0B0D12";
    ctx.fillRect(0, 0, w, h);
    const segs = 12;
    const lit = Math.round(level * segs);
    const segH = (h - segs * 2) / segs;
    for (let i = 0; i < segs; i++) {
      const y = h - (i + 1) * (segH + 2);
      if (i < lit) {
        ctx.fillStyle = i >= 10 ? "#FF3B5C" : i >= 7 ? "#FFAB00" : "#22C55E";
      } else {
        ctx.fillStyle = "#1C2230";
      }
      ctx.fillRect(2, y, w - 4, segH);
    }
  }

  function drawXyPad() {
    if (!xyCanvas) return;
    const ctx = xyCanvas.getContext("2d");
    const w = xyCanvas.width;
    const h = xyCanvas.height;
    ctx.fillStyle = "#070A10";
    ctx.fillRect(0, 0, w, h);
    ctx.strokeStyle = "rgba(255,255,255,0.08)";
    ctx.lineWidth = 1;
    for (let i = 1; i < 4; i++) {
      ctx.beginPath();
      ctx.moveTo((w * i) / 4, 0);
      ctx.lineTo((w * i) / 4, h);
      ctx.moveTo(0, (h * i) / 4);
      ctx.lineTo(w, (h * i) / 4);
      ctx.stroke();
    }
    if (xyTrail.length > 1) {
      ctx.strokeStyle = "rgba(212,255,92,0.35)";
      ctx.lineWidth = 3;
      ctx.beginPath();
      xyTrail.forEach((pt, idx) => {
        if (idx === 0) ctx.moveTo(pt.x * w, pt.y * h);
        else ctx.lineTo(pt.x * w, pt.y * h);
      });
      ctx.stroke();
    }
    if (xyPointer) {
      const px = xyPointer.x * w;
      const py = xyPointer.y * h;
      ctx.strokeStyle = "rgba(212,255,92,0.5)";
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.moveTo(px, 0);
      ctx.lineTo(px, h);
      ctx.moveTo(0, py);
      ctx.lineTo(w, py);
      ctx.stroke();
      ctx.fillStyle = "rgba(212,255,92,0.22)";
      ctx.beginPath();
      ctx.arc(px, py, 22, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = "#D4FF5C";
      ctx.beginPath();
      ctx.arc(px, py, 7, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  // Click-to-seek on zoomed waveforms (relative to centered 8s window) & full track overviews
  for (const [el, deck] of [[waveA, engine.deckA], [waveB, engine.deckB]]) {
    el?.addEventListener("click", (e) => {
      if (!deck.durationSec) return;
      const r = el.getBoundingClientRect();
      const frac = Math.max(0, Math.min(1, (e.clientX - r.left) / Math.max(1, r.width)));
      const windowSec = Math.min(8, Math.max(4, deck.durationSec));
      const target = Math.max(0, Math.min(deck.durationSec, deck.currentTimeSec + (frac - 0.5) * windowSec));
      deck.seek(target);
      render();
    });
  }
  for (const [el, deck] of [[overviewA, engine.deckA], [overviewB, engine.deckB]]) {
    el?.addEventListener("click", (e) => {
      if (!deck.durationSec) return;
      const r = el.getBoundingClientRect();
      deck.seek(((e.clientX - r.left) / Math.max(1, r.width)) * deck.durationSec);
      render();
    });
  }

  function render() {
    for (const id of ["A", "B"]) {
      const d = engine.getDeck(id);
      const p = id.toLowerCase();
      const loaded = Boolean(d.buffer);
      const titleEl = document.getElementById(`title-${p}`);
      if (titleEl) titleEl.textContent = loaded ? d.title : "No track loaded";
      const bpmEl = document.getElementById(`bpm-${p}`);
      if (bpmEl) bpmEl.textContent = loaded && d.liveBpm > 0 ? `${d.liveBpm.toFixed(1)} BPM` : "-- BPM";
      const keyEl = document.getElementById(`key-${p}`);
      if (keyEl) keyEl.textContent = loaded ? d.camelotKey : "--";
      const timeEl = document.getElementById(`time-${p}`);
      if (timeEl) timeEl.textContent = loaded ? `-${fmtTime(d.remainingSec)}` : "--:--";
      const playBtn = document.getElementById(`play-${p}`);
      if (playBtn) {
        playBtn.textContent = d.playing ? "Pause" : "Play";
        playBtn.classList.toggle("active", d.playing);
      }
      document.getElementById(`sync-${p}`)?.classList.toggle("active", d.synced);
      document.getElementById(`keylock-${p}`)?.classList.toggle("active", d.keyLock);
      document.getElementById(`pfl-${p}`)?.classList.toggle("active", d.pflCue && engine.splitCue);
      for (const stem of ["voc", "drm", "bas", "mel"]) {
        document.getElementById(`stem-${stem}-${p}`)?.classList.toggle("active", d.stems[stem]);
      }
    }

    document.getElementById("btn-split-cue")?.classList.toggle("active", engine.splitCue);
    const outLbl = document.getElementById("dj-output-label");
    if (outLbl) outLbl.textContent = engine.splitCue ? "Split Cue L/R (L: Master · R: PFL)" : "Web Audio Master · Stereo";

    // Auto DJ controls sync
    const adBtn = document.getElementById("btn-autodj-toggle");
    if (adBtn) {
      adBtn.textContent = `Auto DJ: ${engine.autoDjScheduler.enabled ? "ON" : "OFF"}`;
      adBtn.classList.toggle("active-live", engine.autoDjScheduler.enabled);
    }
    const vrBtn = document.getElementById("btn-viral-remix");
    if (vrBtn) {
      vrBtn.textContent = `Viral Remix Mode: ${engine.autoDjScheduler.viralRemixMode ? "ON" : "OFF"}`;
      vrBtn.classList.toggle("active", engine.autoDjScheduler.viralRemixMode);
    }
    const klBtn = document.getElementById("btn-autodj-keylock");
    if (klBtn) {
      klBtn.textContent = `Key Lock: ${engine.autoDjScheduler.keyLock ? "ON" : "OFF"}`;
      klBtn.classList.toggle("active", engine.autoDjScheduler.keyLock);
    }
    document.querySelectorAll("[data-autodj-mode]").forEach((b) => {
      b.classList.toggle("active", b.dataset.autodjMode === engine.autoDjScheduler.style);
    });
    document.querySelectorAll("[data-dj-persona]").forEach((b) => {
      b.classList.toggle("active", b.dataset.djPersona === engine.autoDjScheduler.persona);
    });
    document.querySelectorAll("[data-mix-length]").forEach((b) => {
      b.classList.toggle("active", Number(b.dataset.mixLength) === engine.autoDjScheduler.mixLengthSec);
    });

    const cpBar = document.getElementById("copilot-bar");
    const cpText = document.getElementById("copilot-text");
    const showCopilot = Boolean(engine.autoDjScheduler.enabled || engine._autoTransitioning);
    if (cpBar) cpBar.hidden = !showCopilot;
    if (cpText && showCopilot) {
      const nextDeck = engine.leadingDeck() === engine.deckA ? engine.deckB : engine.deckA;
      const ext = engine.extendedBars > 0 ? ` (+${engine.extendedBars}B)` : "";
      const nextLabel = nextDeck.buffer ? `${nextDeck.title} (${nextDeck.camelotKey})` : "Load Deck";
      cpText.textContent = `Next: ${engine.nextMoveName} → ${nextLabel}${ext}`;
    }
    if (xf && Math.abs(Number(xf.value) - engine.crossfader) > 0.01) {
      xf.value = String(engine.crossfader);
    }
    document.querySelectorAll("[data-genre-flip]").forEach((b) => {
      b.classList.toggle("active", b.dataset.genreFlip === engine.genreFlip);
    });
    document.querySelectorAll("[data-chop-pattern]").forEach((b) => {
      b.classList.toggle("active", b.dataset.chopPattern === engine.chopPattern);
    });
    document.querySelectorAll("[data-loop-beats]").forEach((b) => {
      b.classList.toggle("active", Number(b.dataset.loopBeats) === engine.leadingDeck().loopBeats);
    });
    callbacks.onDeckStateChange?.();
    ensureFrameLoop();
  }

  function shouldAnimateFrame() {
    return (
      viewActive &&
      (engine.deckA.playing ||
        engine.deckB.playing ||
        engine.deckA.scratching ||
        engine.deckB.scratching ||
        Boolean(xyPointer) ||
        engine.recording)
    );
  }

  function drawFrame() {
    drawWaveform(waveA, engine.deckA, "#00E5FF", true);
    drawWaveform(waveB, engine.deckB, "#FFAB00", true);
    drawWaveform(overviewA, engine.deckA, "#00E5FF", false);
    drawWaveform(overviewB, engine.deckB, "#FFAB00", false);
    drawPlatter(platterA, engine.deckA, "#00E5FF");
    drawPlatter(platterB, engine.deckB, "#FFAB00");
    drawVu(vuA, engine.deckA.getMeterLevel());
    drawVu(vuB, engine.deckB.getMeterLevel());
    const masterLv = engine.getMasterLevel();
    drawVu(vuMasterL, masterLv);
    drawVu(vuMasterR, masterLv * 0.94);
    drawXyPad();
    for (const id of ["A", "B"]) {
      const d = engine.getDeck(id);
      const timeEl = document.getElementById(`time-${id.toLowerCase()}`);
      if (timeEl && d.playing) timeEl.textContent = `-${fmtTime(d.remainingSec)}`;
    }
  }

  function frameLoop() {
    rafId = null;
    if (!viewActive) return;
    drawFrame();
    if (shouldAnimateFrame()) {
      rafId = requestAnimationFrame(frameLoop);
    }
  }

  function ensureFrameLoop() {
    if (!viewActive) {
      if (rafId !== null) {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      return;
    }
    if (rafId === null) {
      rafId = requestAnimationFrame(frameLoop);
    }
  }

  function setViewActive(active) {
    viewActive = Boolean(active);
    if (viewActive) {
      drawFrame();
      ensureFrameLoop();
    } else if (rafId !== null) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
  }

  render();
  renderPads();
  renderQueue();
  renderEqPresets();
  syncEqUi();

  return {
    render,
    renderPads,
    renderEqPresets,
    syncEqUi,
    setViewActive,
    initDemoDecks,
    loadTrackToDeck,
    addToQueue,
    loadThreeTrackDemoSet,
    getQueueCount: () => engine.autoDjScheduler.queue.length,
  };
}

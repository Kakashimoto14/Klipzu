/**
 * Interactive Pro DJ Studio UI controller:
 * Dual RGB Canvas waveforms, 4-Stem Kill pills, Headphone PFL Split Cue,
 * Co-Pilot HUD, Crossfader, Kaoss XY Touch FX Pad, and 8 Hot Cues / Beat Jump / Slicer.
 */

const HOT_CUE_COLORS = ["#EF4444", "#38BDF8", "#F59E0B", "#C084FC", "#22C55E", "#EC4899", "#6366F1", "#EAB308"];

export function initDjUi(engine, mixRecorder, callbacks = {}) {
  let padMode = "cues";
  let padDeckId = "A";
  let xyMode = "filter";
  let xyLatched = false;
  let xyPointer = null;
  const djQueue = [];

  const waveA = document.getElementById("wave-a");
  const waveB = document.getElementById("wave-b");
  const xyCanvas = document.getElementById("xy-pad");
  const padGrid = document.getElementById("pad-grid");
  const queueListEl = document.getElementById("dj-queue-list");
  const queuePanelEl = document.getElementById("dj-queue-panel");

  // Load demo tracks immediately so user can press Play & jam right away
  engine.deckA.loadDemo(128, 110, "Klipzu Club Groove A");
  engine.deckB.loadDemo(128, 130.8, "Klipzu Peak Anthem B");

  async function loadTrackToDeck(id, file) {
    if (!file) return;
    engine.resume();
    await engine.getDeck(id).loadFile(file);
    callbacks.onActivity?.(`Loaded "${file.name}" onto Deck ${id}`);
    render();
  }

  function renderQueue() {
    if (!queueListEl || !queuePanelEl) return;
    queuePanelEl.hidden = djQueue.length === 0;
    queueListEl.textContent = "";
    djQueue.forEach((file, idx) => {
      const chip = document.createElement("div");
      chip.className = "timeline-chip";
      const lbl = document.createElement("span");
      lbl.textContent = `${idx + 1}. ${file.name.slice(0, 26)}`;
      const toA = document.createElement("button");
      toA.type = "button";
      toA.className = "chip-act";
      toA.textContent = "A";
      toA.title = "Load onto Deck A";
      toA.addEventListener("click", () => {
        djQueue.splice(idx, 1);
        loadTrackToDeck("A", file);
        renderQueue();
      });
      const toB = document.createElement("button");
      toB.type = "button";
      toB.className = "chip-act";
      toB.textContent = "B";
      toB.title = "Load onto Deck B";
      toB.addEventListener("click", () => {
        djQueue.splice(idx, 1);
        loadTrackToDeck("B", file);
        renderQueue();
      });
      const del = document.createElement("button");
      del.type = "button";
      del.className = "chip-del";
      del.textContent = "×";
      del.addEventListener("click", () => {
        djQueue.splice(idx, 1);
        renderQueue();
      });
      chip.append(lbl, toA, toB, del);
      queueListEl.appendChild(chip);
    });
    callbacks.onQueueChange?.(djQueue.length);
  }

  function addToQueue(file) {
    if (!file) return;
    djQueue.push(file);
    callbacks.onActivity?.(`Queued "${file.name}" in Up Next`);
    renderQueue();
  }

  function fmtTime(sec) {
    const s = Math.max(0, Math.floor(sec));
    return `${String(Math.floor(s / 60)).padStart(2, "0")}:${String(s % 60).padStart(2, "0")}`;
  }

  function wireDeck(id) {
    const deck = engine.getDeck(id);
    const p = id.toLowerCase();
    const fileInput = document.getElementById(`file-${p}`);
    const dropZone = document.getElementById(`deck-${p}`);

    fileInput?.addEventListener("change", async (e) => {
      const f = e.target.files?.[0];
      if (!f) return;
      engine.resume();
      await deck.loadFile(f);
      render();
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
      if (!f) return;
      engine.resume();
      await deck.loadFile(f);
      render();
    });

    document.getElementById(`play-${p}`)?.addEventListener("click", () => {
      deck.togglePlay();
      render();
    });
    document.getElementById(`cue-${p}`)?.addEventListener("click", () => {
      deck.cue();
      render();
    });
    document.getElementById(`sync-${p}`)?.addEventListener("click", () => {
      engine.syncDeck(id);
      render();
    });
    document.getElementById(`doubles-${p}`)?.addEventListener("click", () => {
      engine.instantDoubles(id);
      render();
    });
    document.getElementById(`pfl-${p}`)?.addEventListener("click", () => {
      engine.togglePfl(id);
      render();
    });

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
  }

  wireDeck("A");
  wireDeck("B");

  // Crossfader + Split Cue
  const xf = document.getElementById("crossfader");
  xf?.addEventListener("input", (e) => engine.setCrossfader(Number(e.target.value)));
  document.getElementById("btn-split-cue")?.addEventListener("click", () => {
    engine.toggleSplitCue();
    render();
  });

  // Co-Pilot HUD Overrides
  document.getElementById("copilot-drop")?.addEventListener("click", () => engine.dropNow());
  document.getElementById("copilot-move")?.addEventListener("click", () => {
    engine.switchNextMove();
    render();
  });
  document.getElementById("copilot-bars")?.addEventListener("click", () => {
    engine.extendBars(8);
    render();
  });

  // Live Remix: Instant Genre Flip & Fader Chop
  document.querySelectorAll("[data-genre-flip]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.resume();
      const key = engine.setGenreFlip(btn.dataset.genreFlip);
      if (key !== "off") callbacks.onActivity?.(`Live Remix: Genre Flip → ${btn.textContent}`);
      render();
    });
  });
  document.querySelectorAll("[data-chop-pattern]").forEach((btn) => {
    btn.addEventListener("click", () => {
      engine.resume();
      const key = engine.setChopPattern(btn.dataset.chopPattern);
      if (key !== "off") callbacks.onActivity?.(`Live Remix: Fader Chop → ${btn.textContent}`);
      render();
    });
  });

  // Record Mix as Visualizer Video
  const recBtn = document.getElementById("btn-rec-mix");
  recBtn?.addEventListener("click", async () => {
    if (!engine.recording) {
      const aspect9x16 = document.getElementById("rec-aspect")?.value === "9:16";
      mixRecorder.start(aspect9x16);
      recBtn.classList.add("active-live");
      recBtn.textContent = "■ Stop & Export Video";
    } else {
      recBtn.textContent = "Exporting…";
      const result = await mixRecorder.stop();
      if (result?.blob) {
        const ext = (result.blob.type || "").includes("mp4") ? "mp4" : "webm";
        callbacks.onMixRecorded?.(`Klipzu_DJ_Mix_${new Date().toLocaleTimeString().replace(/[: ]/g, "-")}.${ext}`, result.blob);
      }
      recBtn.classList.remove("active-live");
      recBtn.textContent = "● Record Mix Video";
    }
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
    }
  });

  if (xyCanvas) {
    let dragging = false;
    const handleXY = (e, active) => {
      const rect = xyCanvas.getBoundingClientRect();
      const nx = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
      const ny = Math.max(0, Math.min(1, 1 - (e.clientY - rect.top) / rect.height));
      xyPointer = active ? { x: nx, y: 1 - ny } : null;
      engine.applyXyFx(xyMode, nx, ny, active);
    };
    xyCanvas.addEventListener("pointerdown", (e) => {
      engine.resume();
      dragging = true;
      xyCanvas.setPointerCapture(e.pointerId);
      handleXY(e, true);
    });
    xyCanvas.addEventListener("pointermove", (e) => {
      if (dragging) handleXY(e, true);
    });
    xyCanvas.addEventListener("pointerup", () => {
      dragging = false;
      if (!xyLatched) {
        xyPointer = null;
        engine.applyXyFx(xyMode, 0.5, 0, false);
      }
    });
  }

  // Performance Pad Mode Switcher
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
        b.addEventListener("click", () => {
          deck.hotCue(i);
          renderPads();
        });
        b.addEventListener("contextmenu", (e) => {
          e.preventDefault();
          deck.clearHotCue(i);
          renderPads();
        });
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
    } else {
      for (let i = 0; i < 8; i++) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = `pad-btn cue-${i + 1}`;
        b.textContent = `SLICE ${i + 1}`;
        b.addEventListener("click", () => deck.sliceJump(i));
        padGrid.appendChild(b);
      }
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

  function drawWaveform(canvas, deck, accent) {
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.fillStyle = "#0B0E12";
    ctx.fillRect(0, 0, w, h);
    const wf = deck.analysis?.waveform;
    if (!wf) return;

    const n = wf.low.length;
    const step = w / n;
    for (let i = 0; i < n; i++) {
      const x = i * step;
      const lo = wf.low[i] * (h * 0.44);
      const mid = wf.mid[i] * (h * 0.38);
      const hi = wf.high[i] * (h * 0.28);
      ctx.fillStyle = "rgba(239,68,68,0.85)";
      ctx.fillRect(x, h / 2 - lo, Math.max(1.5, step - 0.5), lo * 2);
      ctx.fillStyle = accent === "#35D7FF" ? "rgba(53,215,255,0.72)" : "rgba(255,177,61,0.72)";
      ctx.fillRect(x, h / 2 - mid, Math.max(1.2, step - 0.8), mid * 2);
      ctx.fillStyle = "rgba(198,255,74,0.6)";
      ctx.fillRect(x, h / 2 - hi, Math.max(1, step - 1), hi * 2);
    }

    // Hot cue ticks
    if (deck.durationSec > 0) {
      deck.hotCues.forEach((sec, idx) => {
        if (sec === null) return;
        const cx = (sec / deck.durationSec) * w;
        ctx.fillStyle = HOT_CUE_COLORS[idx % HOT_CUE_COLORS.length];
        ctx.fillRect(cx - 1.5, 0, 3, h);
      });
      // Playhead
      const px = (deck.currentTimeSec / deck.durationSec) * w;
      ctx.fillStyle = "#FFFFFF";
      ctx.fillRect(px - 1, 0, 2, h);
    }
  }

  function drawXyPad() {
    if (!xyCanvas) return;
    const ctx = xyCanvas.getContext("2d");
    const w = xyCanvas.width;
    const h = xyCanvas.height;
    ctx.fillStyle = "#0A0E14";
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
    if (xyPointer) {
      const px = xyPointer.x * w;
      const py = xyPointer.y * h;
      ctx.strokeStyle = "rgba(212,255,92,0.45)";
      ctx.beginPath();
      ctx.moveTo(px, 0);
      ctx.lineTo(px, h);
      ctx.moveTo(0, py);
      ctx.lineTo(w, py);
      ctx.stroke();
      ctx.fillStyle = "rgba(212,255,92,0.22)";
      ctx.beginPath();
      ctx.arc(px, py, 24, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = "#D4FF5C";
      ctx.beginPath();
      ctx.arc(px, py, 8, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  function render() {
    for (const id of ["A", "B"]) {
      const d = engine.getDeck(id);
      const p = id.toLowerCase();
      const titleEl = document.getElementById(`title-${p}`);
      if (titleEl) titleEl.textContent = d.title || `Drop audio onto Deck ${id}`;
      const bpmEl = document.getElementById(`bpm-${p}`);
      if (bpmEl) bpmEl.textContent = d.liveBpm > 0 ? `${d.liveBpm.toFixed(1)} BPM` : "-- BPM";
      const timeEl = document.getElementById(`time-${p}`);
      if (timeEl) timeEl.textContent = `${fmtTime(d.currentTimeSec)} / ${fmtTime(d.durationSec)}`;
      const playBtn = document.getElementById(`play-${p}`);
      if (playBtn) {
        playBtn.textContent = d.playing ? "❚❚ Pause" : "▶ Play";
        playBtn.classList.toggle("active", d.playing);
      }
      document.getElementById(`sync-${p}`)?.classList.toggle("active", d.synced);
      document.getElementById(`pfl-${p}`)?.classList.toggle("active", d.pflCue && engine.splitCue);
      for (const stem of ["voc", "drm", "bas", "mel"]) {
        document.getElementById(`stem-${stem}-${p}`)?.classList.toggle("active", d.stems[stem]);
      }
    }
    document.getElementById("btn-split-cue")?.classList.toggle("active", engine.splitCue);
    const cpText = document.getElementById("copilot-text");
    if (cpText) {
      const nextDeck = engine.leadingDeck() === engine.deckA ? engine.deckB : engine.deckA;
      const ext = engine.extendedBars > 0 ? ` (+${engine.extendedBars}B)` : "";
      cpText.textContent = `Next: ${engine.nextMoveName} → ${nextDeck.title || "Load Deck"}${ext}`;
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
  }

  // Click-to-seek on waveforms
  for (const [el, deck] of [[waveA, engine.deckA], [waveB, engine.deckB]]) {
    el?.addEventListener("click", (e) => {
      if (!deck.durationSec) return;
      const r = el.getBoundingClientRect();
      deck.seek(((e.clientX - r.left) / r.width) * deck.durationSec);
    });
  }

  render();
  renderPads();
  renderQueue();

  function frameLoop() {
    drawWaveform(waveA, engine.deckA, "#35D7FF");
    drawWaveform(waveB, engine.deckB, "#FFB13D");
    drawXyPad();
    for (const id of ["A", "B"]) {
      const d = engine.getDeck(id);
      const timeEl = document.getElementById(`time-${id.toLowerCase()}`);
      if (timeEl && d.playing) timeEl.textContent = `${fmtTime(d.currentTimeSec)} / ${fmtTime(d.durationSec)}`;
    }
    requestAnimationFrame(frameLoop);
  }
  requestAnimationFrame(frameLoop);

  return { render, renderPads, loadTrackToDeck, addToQueue, getQueueCount: () => djQueue.length };
}

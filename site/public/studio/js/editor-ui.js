/**
 * CapCut-Style Multi-Clip Video Editor & 1-Tap Beat-Synced Auto Edit UI:
 * - 3-Panel Desktop Workspace (Media Bin | Framed Canvas Preview + Transport | Tabbed Inspector)
 * - Full-Width Bottom Visual Multi-Clip Timeline (Split, Duplicate, Delete, Undo/Redo, Zoom, Snap to Beats)
 * - Proportional visual clip blocks with drag-reorder & clickable transition badges
 * - Timed Text track + Audio waveform canvas with Beat & Drop markers
 * - 9:16, 16:9, 1:1, 4:5 aspect ratios + 720p/1080p export with live progress bar
 */
import { analyzePcm } from "/studio/js/beat-analyzer.js";
import {
  buildBeatSyncedTimeline,
  createHistoryStack,
  deleteClip,
  duplicateClip,
  reflowTimeline,
  reorderClips,
  splitClip,
} from "/studio/js/auto-edit.js";
import { attachKeepalive, downloadBlob, pickSupportedMime } from "/studio/js/studio-export.js";

const COLOR_FILTERS = {
  original: "none",
  cinematic: "contrast(1.14) saturate(0.9) brightness(0.96)",
  warm: "sepia(0.22) saturate(1.25) brightness(1.03)",
  cyber: "contrast(1.22) saturate(1.45) hue-rotate(-14deg)",
  vibrant: "contrast(1.1) saturate(1.38)",
  bw: "grayscale(1) contrast(1.18)",
};

const TRANSITION_CYCLE = ["none", "crossfade", "flash", "dip", "zoom"];

export function initEditorUi(engine, callbacks = {}) {
  const clips = [];
  let timeline = [];
  const history = createHistoryStack([], 40);
  let selectedIdx = 0;
  let playheadMs = 0;
  let playing = false;
  let playRaf = null;
  let playStartWall = 0;
  let playStartOffset = 0;
  let snapToBeats = true;
  let zoomPxPerSec = 80;
  let dragClipIdx = -1;

  let musicBuffer = null;
  let musicAnalysis = null;
  let musicTitle = "";
  let aspect = "9:16";
  let resolution = "720p";
  let grade = "cinematic";
  let overlayText = "KLIPZU STUDIO";
  let exporting = false;
  let nextId = 1;

  const canvas = document.getElementById("editor-canvas");
  const clipTrackEl = document.getElementById("editor-clips");
  const mediaBinEl = document.getElementById("editor-media-bin");
  const textTrackEl = document.getElementById("editor-text-track");
  const waveCanvas = document.getElementById("editor-audio-wave");
  const playheadEl = document.getElementById("timeline-playhead");
  const statusEl = document.getElementById("editor-status");
  const timecodeEl = document.getElementById("editor-timecode");
  const progressEl = document.getElementById("editor-export-progress");
  const playBtn = document.getElementById("btn-ed-play");
  const undoBtn = document.getElementById("btn-ed-undo");
  const redoBtn = document.getElementById("btn-ed-redo");
  const selectedInfoEl = document.getElementById("editor-selected-info");

  function setStatus(msg) {
    if (statusEl) statusEl.textContent = msg;
  }

  function totalDurationMs() {
    return timeline.length ? timeline[timeline.length - 1].timelineEndMs : 0;
  }

  function updatePlayhead(ms = playheadMs) {
    if (!playheadEl) return;
    const px = Math.max(0, Math.round((ms / 1000) * zoomPxPerSec));
    playheadEl.style.setProperty("--playhead-x", `${px}px`);
  }

  function fmtTc(ms) {
    const s = Math.max(0, ms / 1000);
    const mins = Math.floor(s / 60);
    const rem = (s % 60).toFixed(1).padStart(4, "0");
    return `${String(mins).padStart(2, "0")}:${rem}`;
  }

  function updateUndoRedoButtons() {
    if (undoBtn) undoBtn.disabled = !history.canUndo();
    if (redoBtn) redoBtn.disabled = !history.canRedo();
  }

  function commitTimeline(nextTimeline) {
    timeline = nextTimeline;
    history.push(timeline);
    if (selectedIdx >= timeline.length) selectedIdx = Math.max(0, timeline.length - 1);
    updateUndoRedoButtons();
    renderTimeline();
    drawPreviewAt(playheadMs);
  }

  function resizeCanvas() {
    if (!canvas) return;
    const scale = resolution === "1080p" ? 1.5 : 1.0;
    if (aspect === "9:16") { canvas.width = Math.round(540 * scale); canvas.height = Math.round(960 * scale); }
    else if (aspect === "1:1") { canvas.width = Math.round(720 * scale); canvas.height = Math.round(720 * scale); }
    else if (aspect === "4:5") { canvas.width = Math.round(576 * scale); canvas.height = Math.round(720 * scale); }
    else { canvas.width = Math.round(960 * scale); canvas.height = Math.round(540 * scale); }
    drawPreviewAt(playheadMs);
  }

  async function addMediaFiles(fileList) {
    for (const file of Array.from(fileList || [])) {
      const isImg = file.type.startsWith("image/");
      const isVid = file.type.startsWith("video/");
      if (!isImg && !isVid) continue;
      const url = URL.createObjectURL(file);
      if (isImg) {
        const img = new Image();
        img.src = url;
        await img.decode().catch(() => {});
        clips.push({ id: nextId++, name: file.name, kind: "photo", url, element: img, durationMs: 2500 });
      } else {
        const vid = document.createElement("video");
        vid.src = url;
        vid.muted = true;
        vid.playsInline = true;
        vid.preload = "auto";
        await new Promise((res) => {
          vid.onloadedmetadata = res;
          vid.onerror = res;
        });
        const durMs = Number.isFinite(vid.duration) && vid.duration > 0 ? Math.round(vid.duration * 1000) : 4000;
        clips.push({ id: nextId++, name: file.name, kind: "video", url, element: vid, durationMs: durMs });
      }
    }
    renderMediaBin();
    rebuildTimeline(document.getElementById("editor-preset")?.value || "hype");
  }

  function renderMediaBin() {
    if (!mediaBinEl) return;
    mediaBinEl.textContent = "";
    clips.forEach((c) => {
      const row = document.createElement("div");
      row.className = "bin-item";
      const lbl = document.createElement("span");
      lbl.textContent = `[${c.kind === "photo" ? "IMG" : "VID"}] ${c.name.slice(0, 18)}`;
      const addBtn = document.createElement("button");
      addBtn.type = "button";
      addBtn.className = "dj-pill sm";
      addBtn.textContent = "+";
      addBtn.title = "Append to timeline";
      addBtn.addEventListener("click", () => {
        const next = reflowTimeline([
          ...timeline,
          {
            clipId: c.id,
            name: c.name,
            kind: c.kind,
            trimStartMs: 0,
            trimEndMs: Math.min(c.durationMs, 3000),
            durationMs: Math.min(c.durationMs, 3000),
            speed: 1,
            transition: "crossfade",
            grade,
            isDrop: false,
          },
        ]);
        commitTimeline(next);
      });
      row.append(lbl, addBtn);
      mediaBinEl.appendChild(row);
    });
  }

  function rebuildTimeline(presetKey) {
    const analysis = musicAnalysis || engine.deckA.analysis;
    const built = buildBeatSyncedTimeline(clips, analysis, presetKey);
    commitTimeline(built);
    const totalSec = built.length ? (built[built.length - 1].timelineEndMs / 1000).toFixed(1) : "0.0";
    setStatus(
      built.length
        ? `${built.length} beat-locked cuts · ${totalSec}s · ${Math.round(analysis?.bpm || 128)} BPM`
        : "Add videos or photos to build a beat-synced edit",
    );
    drawAudioWave();
  }

  function renderTimeline() {
    if (textTrackEl) textTrackEl.textContent = overlayText.trim() || "(No title overlay)";
    if (!clipTrackEl) return;
    clipTrackEl.textContent = "";

    timeline.forEach((seg, idx) => {
      if (idx > 0) {
        const trBtn = document.createElement("button");
        trBtn.type = "button";
        trBtn.className = "tl-trans-badge";
        trBtn.textContent = seg.transition === "none" ? "·" : seg.transition.slice(0, 3).toUpperCase();
        trBtn.title = `Transition: ${seg.transition} (click to cycle)`;
        trBtn.addEventListener("click", () => {
          const curIdx = TRANSITION_CYCLE.indexOf(seg.transition);
          const nextTr = TRANSITION_CYCLE[(curIdx + 1) % TRANSITION_CYCLE.length];
          const copy = timeline.map((s, i) => (i === idx ? { ...s, transition: nextTr } : s));
          commitTimeline(copy);
        });
        clipTrackEl.appendChild(trBtn);
      }

      const block = document.createElement("div");
      block.className = `tl-clip-block${idx === selectedIdx ? " selected" : ""}${seg.isDrop ? " is-drop" : ""}`;
      block.draggable = true;
      const widthPx = Math.max(76, Math.round((seg.durationMs / 1000) * zoomPxPerSec));
      block.style.width = `${widthPx}px`;
      block.style.flexShrink = "0";
      block.textContent = `${idx + 1}. ${seg.name.slice(0, 14)} (${(seg.durationMs / 1000).toFixed(1)}s)`;
      block.addEventListener("click", () => {
        selectedIdx = idx;
        playheadMs = seg.timelineStartMs;
        renderTimeline();
        drawPreviewAt(playheadMs);
      });
      block.addEventListener("dragstart", () => { dragClipIdx = idx; });
      block.addEventListener("dragover", (e) => e.preventDefault());
      block.addEventListener("drop", (e) => {
        e.preventDefault();
        if (dragClipIdx >= 0 && dragClipIdx !== idx) {
          commitTimeline(reorderClips(timeline, dragClipIdx, idx));
        }
        dragClipIdx = -1;
      });
      clipTrackEl.appendChild(block);
    });

    const sel = timeline[selectedIdx];
    if (selectedInfoEl) {
      selectedInfoEl.textContent = sel
        ? `Clip #${selectedIdx + 1}: ${sel.name} · ${(sel.durationMs / 1000).toFixed(1)}s · ${sel.speed}x`
        : "Click a clip on the timeline to inspect or split.";
    }
    if (timecodeEl) timecodeEl.textContent = `${fmtTc(playheadMs)} / ${fmtTc(totalDurationMs())}`;
    updatePlayhead(playheadMs);
    drawAudioWave();
  }

  function drawAudioWave() {
    if (!waveCanvas) return;
    const ctx = waveCanvas.getContext("2d");
    const w = waveCanvas.width;
    const h = waveCanvas.height;
    ctx.fillStyle = "#0D121A";
    ctx.fillRect(0, 0, w, h);
    const analysis = musicAnalysis || engine.deckA.analysis;
    if (!analysis?.waveform) return;

    const wf = analysis.waveform;
    const n = wf.low.length;
    const step = w / n;
    for (let i = 0; i < n; i++) {
      const amp = Math.max(wf.low[i], wf.mid[i]) * (h * 0.42);
      ctx.fillStyle = "rgba(0,229,255,0.62)";
      ctx.fillRect(i * step, h / 2 - amp, Math.max(1.5, step - 0.5), amp * 2);
    }
    // Beat & Drop markers
    const dur = Math.max(1, analysis.durationMs || 16000);
    if (snapToBeats && analysis.beatsMs) {
      ctx.fillStyle = "rgba(212,255,92,0.55)";
      for (const b of analysis.beatsMs) {
        const bx = (b / dur) * w;
        ctx.fillRect(bx, 0, 1.5, 8);
      }
    }
    if (analysis.dropMs) {
      const dx = (analysis.dropMs / dur) * w;
      ctx.fillStyle = "#FFAB00";
      ctx.fillRect(dx - 1, 0, 3, h);
    }
  }

  waveCanvas?.addEventListener("click", (e) => {
    const dur = totalDurationMs();
    if (dur <= 0) return;
    const r = waveCanvas.getBoundingClientRect();
    const frac = Math.max(0, Math.min(1, (e.clientX - r.left) / Math.max(1, r.width)));
    playheadMs = Math.round(frac * dur);
    updatePlayhead(playheadMs);
    drawPreviewAt(playheadMs);
  });

  function drawClipOnCanvas(ctx, clip, localFrac, trans, activeGrade) {
    const w = canvas.width;
    const h = canvas.height;
    ctx.save();
    ctx.fillStyle = "#090B0E";
    ctx.fillRect(0, 0, w, h);
    ctx.filter = COLOR_FILTERS[activeGrade] || "none";

    if (clip?.element) {
      const el = clip.element;
      const sw = clip.kind === "photo" ? el.naturalWidth || w : el.videoWidth || w;
      const sh = clip.kind === "photo" ? el.naturalHeight || h : el.videoHeight || h;
      const zoomBoost = trans === "zoom" && localFrac < 0.2 ? 1 + (0.2 - localFrac) * 0.5 : 1;
      const scale = Math.max(w / sw, h / sh) * (clip.kind === "photo" ? 1 + localFrac * 0.08 : 1) * zoomBoost;
      const dw = sw * scale;
      const dh = sh * scale;
      ctx.drawImage(el, (w - dw) / 2, (h - dh) / 2, dw, dh);
    }
    ctx.filter = "none";

    if (localFrac < 0.12 && trans === "flash") {
      ctx.fillStyle = `rgba(255,255,255,${(1 - localFrac / 0.12) * 0.7})`;
      ctx.fillRect(0, 0, w, h);
    } else if (localFrac < 0.14 && trans === "dip") {
      ctx.fillStyle = `rgba(0,0,0,${(1 - localFrac / 0.14) * 0.85})`;
      ctx.fillRect(0, 0, w, h);
    }

    if (overlayText.trim()) {
      ctx.fillStyle = "rgba(9,11,14,0.78)";
      const boxW = Math.min(w * 0.82, 460);
      const boxH = 54;
      ctx.fillRect((w - boxW) / 2, h * 0.78, boxW, boxH);
      ctx.fillStyle = "#D4FF5C";
      ctx.font = "800 24px system-ui, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(overlayText.trim().slice(0, 36), w / 2, h * 0.78 + 35);
    }
    ctx.restore();
  }

  function drawPreviewAt(ms) {
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const seg = timeline.find((s) => ms >= s.timelineStartMs && ms < s.timelineEndMs) || timeline[selectedIdx] || timeline[0];
    const clip = seg ? clips.find((c) => c.id === seg.clipId) : clips[0];
    const frac = seg ? Math.max(0, Math.min(1, (ms - seg.timelineStartMs) / Math.max(1, seg.durationMs))) : 0.2;
    drawClipOnCanvas(ctx, clip || null, frac, seg?.transition || "none", seg?.grade || grade);
    if (!clip) {
      ctx.fillStyle = "#94A3B8";
      ctx.font = "700 18px system-ui, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText("Add Videos & Photos in Media Bin", canvas.width / 2, canvas.height / 2);
    }
    if (timecodeEl) timecodeEl.textContent = `${fmtTc(ms)} / ${fmtTc(totalDurationMs())}`;
    updatePlayhead(ms);
  }

  // Preview Play/Pause Transport
  function stopPreview() {
    playing = false;
    if (playRaf) cancelAnimationFrame(playRaf);
    playRaf = null;
    if (playBtn) playBtn.textContent = "Play";
  }

  playBtn?.addEventListener("click", () => {
    if (playing) {
      stopPreview();
      return;
    }
    const dur = totalDurationMs();
    if (dur <= 0) return;
    playing = true;
    playBtn.textContent = "Pause";
    if (playheadMs >= dur - 100) playheadMs = 0;
    playStartWall = performance.now();
    playStartOffset = playheadMs;
    const step = (now) => {
      if (!playing) return;
      playheadMs = playStartOffset + (now - playStartWall);
      if (playheadMs >= dur) {
        playheadMs = 0;
        stopPreview();
        drawPreviewAt(0);
        return;
      }
      drawPreviewAt(playheadMs);
      playRaf = requestAnimationFrame(step);
    };
    playRaf = requestAnimationFrame(step);
  });

  // Inspector Tabs
  document.querySelectorAll("[data-insp-tab]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const target = btn.dataset.inspTab;
      document.querySelectorAll("[data-insp-tab]").forEach((b) => b.classList.toggle("active", b === btn));
      document.querySelectorAll("[data-insp-pane]").forEach((p) => {
        const active = p.dataset.inspPane === target;
        p.hidden = !active;
        p.classList.toggle("active", active);
      });
    });
  });

  // Timeline Toolbar Operations (Split, Duplicate, Delete, Undo, Redo, Snap, Zoom)
  document.getElementById("btn-tl-split")?.addEventListener("click", () => {
    if (!timeline[selectedIdx]) return;
    const seg = timeline[selectedIdx];
    const rel = playheadMs > seg.timelineStartMs && playheadMs < seg.timelineEndMs ? playheadMs - seg.timelineStartMs : seg.durationMs / 2;
    commitTimeline(splitClip(timeline, selectedIdx, rel));
  });
  document.getElementById("btn-tl-dup")?.addEventListener("click", () => {
    if (!timeline[selectedIdx]) return;
    commitTimeline(duplicateClip(timeline, selectedIdx));
  });
  document.getElementById("btn-tl-del")?.addEventListener("click", () => {
    if (!timeline[selectedIdx]) return;
    commitTimeline(deleteClip(timeline, selectedIdx));
  });
  undoBtn?.addEventListener("click", () => {
    if (!history.canUndo()) return;
    timeline = history.undo();
    updateUndoRedoButtons();
    renderTimeline();
    drawPreviewAt(playheadMs);
  });
  redoBtn?.addEventListener("click", () => {
    if (!history.canRedo()) return;
    timeline = history.redo();
    updateUndoRedoButtons();
    renderTimeline();
    drawPreviewAt(playheadMs);
  });
  document.getElementById("btn-tl-snap")?.addEventListener("click", (e) => {
    snapToBeats = !snapToBeats;
    e.currentTarget.classList.toggle("active", snapToBeats);
    drawAudioWave();
  });
  document.getElementById("tl-zoom")?.addEventListener("input", (e) => {
    zoomPxPerSec = Math.max(40, Math.min(160, Number(e.target.value) || 80));
    renderTimeline();
    updatePlayhead(playheadMs);
  });

  // Inspector Fields
  document.getElementById("editor-clip-speed")?.addEventListener("input", (e) => {
    if (!timeline[selectedIdx]) return;
    const sp = Number(e.target.value);
    const copy = timeline.map((s, i) => (i === selectedIdx ? { ...s, speed: sp } : s));
    commitTimeline(copy);
  });
  document.getElementById("editor-transition")?.addEventListener("change", (e) => {
    if (!timeline[selectedIdx]) return;
    const copy = timeline.map((s, i) => (i === selectedIdx ? { ...s, transition: e.target.value } : s));
    commitTimeline(copy);
  });

  async function exportVideo() {
    if (exporting || timeline.length === 0 || !canvas) return;
    stopPreview();
    exporting = true;
    engine.resume();
    if (progressEl) { progressEl.hidden = false; progressEl.value = 0; }
    setStatus(`Rendering ${resolution} beat-synced video…`);

    const ctx = canvas.getContext("2d");
    const dest = engine.ctx.createMediaStreamDestination();
    const stopKeepalive = attachKeepalive(engine.ctx, dest);

    let bgmSrc = null;
    const audioBuf = musicBuffer || engine.deckA.buffer;
    if (audioBuf) {
      bgmSrc = engine.ctx.createBufferSource();
      bgmSrc.buffer = audioBuf;
      bgmSrc.connect(dest);
      bgmSrc.start(0);
    }

    const stream = new MediaStream([
      ...canvas.captureStream(30).getVideoTracks(),
      ...dest.stream.getAudioTracks(),
    ]);
    const mimeType = pickSupportedMime();
    const chunks = [];
    const bps = resolution === "1080p" ? 6_000_000 : 3_500_000;
    const rec = new MediaRecorder(stream, mimeType ? { mimeType, videoBitsPerSecond: bps } : undefined);
    rec.ondataavailable = (e) => { if (e.data?.size) chunks.push(e.data); };
    rec.start(250);

    const totalMs = totalDurationMs();
    const startWall = performance.now();

    await new Promise((resolve) => {
      let lastClipId = null;
      const tick = () => {
        const elapsed = performance.now() - startWall;
        if (elapsed >= totalMs) return resolve();
        const seg = timeline.find((s) => elapsed >= s.timelineStartMs && elapsed < s.timelineEndMs) || timeline[timeline.length - 1];
        const clip = clips.find((c) => c.id === seg.clipId);
        if (clip?.kind === "video" && lastClipId !== seg.clipId) {
          lastClipId = seg.clipId;
          clip.element.currentTime = seg.trimStartMs / 1000;
          clip.element.playbackRate = seg.speed;
          clip.element.play().catch(() => {});
        }
        const frac = Math.max(0, Math.min(1, (elapsed - seg.timelineStartMs) / Math.max(1, seg.durationMs)));
        drawClipOnCanvas(ctx, clip, frac, seg.transition, seg.grade || grade);
        const pct = Math.min(99, Math.round((elapsed / totalMs) * 100));
        if (progressEl) progressEl.value = pct;
        setStatus(`Exporting ${resolution}… ${pct}%`);
        requestAnimationFrame(tick);
      };
      requestAnimationFrame(tick);
    });

    clips.forEach((c) => { if (c.kind === "video") c.element.pause(); });
    if (bgmSrc) {
      try { bgmSrc.stop(); bgmSrc.disconnect(); } catch { /* ignore */ }
    }
    stopKeepalive();

    await new Promise((resolve) => {
      rec.onstop = () => {
        const mime = rec.mimeType || "video/webm";
        const ext = mime.includes("mp4") ? "mp4" : "webm";
        const filename = `Klipzu_AutoEdit_${resolution}_${Date.now()}.${ext}`;
        const blob = new Blob(chunks, { type: mime });
        downloadBlob(blob, filename);
        callbacks.onVideoExported?.(filename, blob);
        resolve();
      };
      rec.stop();
    });

    exporting = false;
    if (progressEl) { progressEl.value = 100; progressEl.hidden = true; }
    setStatus(`Exported ${resolution} video cleanly!`);
    callbacks.onActivity?.(`Exported ${resolution} video (${aspect}, ${timeline.length} cuts)`);
  }

  // Wire File Inputs & Controls
  document.getElementById("editor-files")?.addEventListener("change", (e) => addMediaFiles(e.target.files));
  document.getElementById("editor-music")?.addEventListener("change", async (e) => {
    const f = e.target.files?.[0];
    if (!f) return;
    engine.resume();
    musicTitle = f.name;
    const arr = await f.arrayBuffer();
    musicBuffer = await engine.ctx.decodeAudioData(arr);
    musicAnalysis = analyzePcm(musicBuffer.getChannelData(0), musicBuffer.sampleRate, 240);
    setStatus(`Music locked: ${musicTitle} (${musicAnalysis.bpm} BPM)`);
    callbacks.onActivity?.(`Loaded editor soundtrack: ${musicTitle}`);
    rebuildTimeline(document.getElementById("editor-preset")?.value || "hype");
  });

  document.getElementById("editor-preset")?.addEventListener("change", (e) => rebuildTimeline(e.target.value));
  document.getElementById("editor-aspect")?.addEventListener("change", (e) => { aspect = e.target.value; resizeCanvas(); });
  document.getElementById("editor-resolution")?.addEventListener("change", (e) => { resolution = e.target.value; resizeCanvas(); });
  document.getElementById("editor-grade")?.addEventListener("change", (e) => { grade = e.target.value; drawPreviewAt(playheadMs); });
  document.getElementById("editor-text")?.addEventListener("input", (e) => {
    overlayText = e.target.value;
    if (textTrackEl) textTrackEl.textContent = overlayText.trim() || "(No title overlay)";
    drawPreviewAt(playheadMs);
  });
  document.getElementById("btn-auto-edit")?.addEventListener("click", () => {
    rebuildTimeline(document.getElementById("editor-preset")?.value || "hype");
  });
  document.getElementById("btn-export-video")?.addEventListener("click", exportVideo);

  resizeCanvas();
  drawAudioWave();
  updateUndoRedoButtons();
  return {
    addMediaFiles,
    getClipCount: () => clips.length,
  };
}

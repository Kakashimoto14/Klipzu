/**
 * Browser Multi-Clip Video Editor & 1-Tap Beat-Synced Auto Edit:
 * - Drag-and-drop videos & photos with URL.revokeObjectURL() cleanup
 * - Beat-Synced Auto Edit (Hype, Smooth Vlog, Cinematic Slow-Mo, Quick Montage)
 * - Aspect Ratio (9:16, 16:9, 1:1), Color Grades, Timed Title Overlay, Transitions
 * - Zero-COOP-headache Canvas + MediaRecorder video export with silent keepalive oscillator
 */
import { analyzePcm } from "/studio/js/beat-analyzer.js";
import { buildBeatSyncedTimeline } from "/studio/js/auto-edit.js";
import { attachKeepalive, downloadBlob, pickSupportedMime } from "/studio/js/studio-export.js";

const COLOR_FILTERS = {
  original: "none",
  cinematic: "contrast(1.14) saturate(0.9) brightness(0.96)",
  warm: "sepia(0.22) saturate(1.25) brightness(1.03)",
  cyber: "contrast(1.22) saturate(1.45) hue-rotate(-14deg)",
  vibrant: "contrast(1.1) saturate(1.38)",
  bw: "grayscale(1) contrast(1.18)",
};

export function initEditorUi(engine, callbacks = {}) {
  const clips = [];
  let timeline = [];
  let musicBuffer = null;
  let musicAnalysis = null;
  let musicTitle = "";
  let aspect = "9:16";
  let grade = "cinematic";
  let overlayText = "KLIPZU STUDIO";
  let exporting = false;
  let nextId = 1;

  const canvas = document.getElementById("editor-canvas");
  const clipListEl = document.getElementById("editor-clips");
  const statusEl = document.getElementById("editor-status");

  function setStatus(msg) {
    if (statusEl) statusEl.textContent = msg;
  }

  function resizeCanvas() {
    if (!canvas) return;
    if (aspect === "9:16") { canvas.width = 540; canvas.height = 960; }
    else if (aspect === "1:1") { canvas.width = 720; canvas.height = 720; }
    else { canvas.width = 960; canvas.height = 540; }
    drawPreviewFrame();
  }

  async function addMediaFiles(fileList) {
    for (const file of Array.from(fileList)) {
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
    rebuildTimeline(document.getElementById("editor-preset")?.value || "hype");
    renderClipList();
    drawPreviewFrame();
  }

  function removeClip(id) {
    const idx = clips.findIndex((c) => c.id === id);
    if (idx < 0) return;
    const [removed] = clips.splice(idx, 1);
    if (removed?.url) URL.revokeObjectURL(removed.url);
    rebuildTimeline(document.getElementById("editor-preset")?.value || "hype");
    renderClipList();
    drawPreviewFrame();
  }

  function rebuildTimeline(presetKey) {
    const analysis = musicAnalysis || engine.deckA.analysis;
    timeline = buildBeatSyncedTimeline(clips, analysis, presetKey);
    const totalSec = timeline.length ? (timeline[timeline.length - 1].timelineEndMs / 1000).toFixed(1) : "0.0";
    setStatus(
      timeline.length
        ? `${timeline.length} beat-locked cuts · ${totalSec}s · ${Math.round(analysis?.bpm || 128)} BPM`
        : "Add videos or photos to build a beat-synced edit",
    );
  }

  function renderClipList() {
    if (!clipListEl) return;
    clipListEl.textContent = "";
    timeline.forEach((seg, i) => {
      const item = document.createElement("div");
      item.className = `timeline-chip${seg.isDrop ? " is-drop" : ""}`;
      const label = document.createElement("span");
      label.textContent = `${i + 1}. ${seg.name.slice(0, 18)} (${(seg.durationMs / 1000).toFixed(1)}s · ${seg.transition})`;
      const del = document.createElement("button");
      del.type = "button";
      del.className = "chip-del";
      del.textContent = "×";
      del.addEventListener("click", () => removeClip(seg.clipId));
      item.append(label, del);
      clipListEl.appendChild(item);
    });
  }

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
      const scale = Math.max(w / sw, h / sh) * (clip.kind === "photo" ? 1 + localFrac * 0.08 : 1);
      const dw = sw * scale;
      const dh = sh * scale;
      ctx.drawImage(el, (w - dw) / 2, (h - dh) / 2, dw, dh);
    }
    ctx.filter = "none";

    // Transition accent flash / dip in first 12% of clip
    if (localFrac < 0.12 && trans === "flash") {
      ctx.fillStyle = `rgba(255,255,255,${(1 - localFrac / 0.12) * 0.7})`;
      ctx.fillRect(0, 0, w, h);
    } else if (localFrac < 0.14 && trans === "dip") {
      ctx.fillStyle = `rgba(0,0,0,${(1 - localFrac / 0.14) * 0.85})`;
      ctx.fillRect(0, 0, w, h);
    }

    // Timed Text Overlay
    if (overlayText.trim()) {
      ctx.fillStyle = "rgba(9,11,14,0.78)";
      const boxW = Math.min(w * 0.82, 420);
      const boxH = 54;
      ctx.fillRect((w - boxW) / 2, h * 0.78, boxW, boxH);
      ctx.fillStyle = "#D4FF5C";
      ctx.font = "800 24px system-ui, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(overlayText.trim().slice(0, 32), w / 2, h * 0.78 + 35);
    }
    ctx.restore();
  }

  function drawPreviewFrame() {
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const firstClip = clips[0] || null;
    drawClipOnCanvas(ctx, firstClip, 0.2, "none", grade);
    if (!firstClip) {
      ctx.fillStyle = "#9AA7B4";
      ctx.font = "700 18px system-ui, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText("Drop Videos & Photos Here", canvas.width / 2, canvas.height / 2);
    }
  }

  async function exportVideo() {
    if (exporting || timeline.length === 0 || !canvas) return;
    exporting = true;
    engine.resume();
    setStatus("Rendering beat-synced video…");

    const ctx = canvas.getContext("2d");
    const dest = engine.ctx.createMediaStreamDestination();
    const stopKeepalive = attachKeepalive(engine.ctx, dest);

    // Optional background music playback into MediaStreamDestination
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
    const rec = new MediaRecorder(stream, mimeType ? { mimeType, videoBitsPerSecond: 4_000_000 } : undefined);
    rec.ondataavailable = (e) => { if (e.data?.size) chunks.push(e.data); };
    rec.start(250);

    const totalMs = timeline[timeline.length - 1].timelineEndMs;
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
        setStatus(`Exporting… ${Math.min(99, Math.round((elapsed / totalMs) * 100))}%`);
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
        downloadBlob(new Blob(chunks, { type: mime }), `Klipzu_AutoEdit_${Date.now()}.${ext}`);
        resolve();
      };
      rec.stop();
    });

    exporting = false;
    setStatus("Video exported cleanly!");
    callbacks.onActivity?.(`Exported beat-synced video (${aspect}, ${timeline.length} cuts)`);
  }

  // Wire controls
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
    renderClipList();
  });

  document.getElementById("editor-preset")?.addEventListener("change", (e) => {
    rebuildTimeline(e.target.value);
    renderClipList();
  });
  document.getElementById("editor-aspect")?.addEventListener("change", (e) => {
    aspect = e.target.value;
    resizeCanvas();
  });
  document.getElementById("editor-grade")?.addEventListener("change", (e) => {
    grade = e.target.value;
    drawPreviewFrame();
  });
  document.getElementById("editor-text")?.addEventListener("input", (e) => {
    overlayText = e.target.value;
    drawPreviewFrame();
  });
  document.getElementById("btn-auto-edit")?.addEventListener("click", () => {
    rebuildTimeline(document.getElementById("editor-preset")?.value || "hype");
    renderClipList();
    drawPreviewFrame();
  });
  document.getElementById("btn-export-video")?.addEventListener("click", exportVideo);

  resizeCanvas();
  return {
    addMediaFiles,
    getClipCount: () => clips.length,
  };
}

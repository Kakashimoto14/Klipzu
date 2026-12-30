/**
 * Zero-COOP-Headache Browser Video & DJ Mix Visualizer Exporter:
 * Uses Canvas.captureStream(30) + Web Audio MediaStreamDestination + native MediaRecorder
 * with a zero-gain silent keepalive oscillator so photo-only or muted spans never stall.
 */
import { formatYouTubeChapters } from "/studio/js/auto-edit.js";

const elementSourceCache = new WeakMap();

export function getOrCreateElementSource(audioCtx, mediaEl) {
  let node = elementSourceCache.get(mediaEl);
  if (!node) {
    node = audioCtx.createMediaElementSource(mediaEl);
    elementSourceCache.set(mediaEl, node);
  }
  return node;
}

export function pickSupportedMime() {
  if (typeof MediaRecorder === "undefined") return "";
  const prefs = [
    "video/mp4;codecs=avc1,mp4a.40.2",
    "video/webm;codecs=vp9,opus",
    "video/webm;codecs=vp8,opus",
    "video/webm",
  ];
  for (const m of prefs) {
    if (MediaRecorder.isTypeSupported(m)) return m;
  }
  return "";
}

export function downloadBlob(blob, filename) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
}

/**
 * Starts a zero-gain silent oscillator connected to [dest] so MediaRecorder always receives
 * continuous audio clock frames even during silent/photo-only segments.
 */
export function attachKeepalive(audioCtx, dest) {
  const osc = audioCtx.createOscillator();
  const gain = audioCtx.createGain();
  gain.gain.value = 0.00001;
  osc.connect(gain);
  gain.connect(dest);
  osc.start();
  return () => {
    try {
      osc.stop();
      osc.disconnect();
      gain.disconnect();
    } catch {
      // ignore
    }
  };
}

/**
 * Live DJ Set Visualizer Video Recorder (9:16 or 16:9) + YouTube Chapters .txt export.
 */
export class DjMixVideoRecorder {
  constructor(engine) {
    this.engine = engine;
    this.recorder = null;
    this.chunks = [];
    this.rafId = 0;
    this.stopKeepalive = null;
    this.canvas = document.createElement("canvas");
    this.angle = 0;
  }

  start(aspect9x16 = true) {
    if (this.recorder) return false;
    this.engine.resume();
    this.canvas.width = aspect9x16 ? 720 : 1280;
    this.canvas.height = aspect9x16 ? 1280 : 720;
    const ctx2d = this.canvas.getContext("2d");
    const bins = new Uint8Array(this.engine.analyser.frequencyBinCount);

    this.engine.recording = true;
    this.engine.recordStartMs = performance.now();
    this.engine.chapters = [];
    this.engine.logChapterIfRecording(this.engine.leadingDeck());

    this.stopKeepalive = attachKeepalive(this.engine.ctx, this.engine.recordDest);

    const draw = () => {
      if (!this.engine.recording) return;
      const w = this.canvas.width;
      const h = this.canvas.height;
      ctx2d.fillStyle = "#090B0E";
      ctx2d.fillRect(0, 0, w, h);

      // Rotating vinyl platter graphic
      this.angle += 0.03;
      const cx = w / 2;
      const cy = h * 0.38;
      const r = Math.min(w, h) * 0.2;
      ctx2d.save();
      ctx2d.translate(cx, cy);
      ctx2d.rotate(this.angle);
      ctx2d.beginPath();
      ctx2d.arc(0, 0, r, 0, Math.PI * 2);
      ctx2d.fillStyle = "#12161C";
      ctx2d.fill();
      ctx2d.lineWidth = 5;
      ctx2d.strokeStyle = "#D4FF5C";
      ctx2d.stroke();
      ctx2d.beginPath();
      ctx2d.moveTo(0, -r * 0.85);
      ctx2d.lineTo(0, -r * 0.45);
      ctx2d.strokeStyle = "#35D7FF";
      ctx2d.lineWidth = 6;
      ctx2d.stroke();
      ctx2d.restore();

      // Reactive FFT spectrum bars
      this.engine.analyser.getByteFrequencyData(bins);
      const barCount = 48;
      const barW = (w * 0.8) / barCount;
      const baseY = h * 0.72;
      for (let i = 0; i < barCount; i++) {
        const mag = bins[i] / 255;
        const bh = Math.max(6, mag * h * 0.2);
        ctx2d.fillStyle = i % 2 === 0 ? "#D4FF5C" : "#3EE6B8";
        ctx2d.fillRect(w * 0.1 + i * barW, baseY - bh, barW * 0.72, bh);
      }

      // Now Playing Track Card
      const lead = this.engine.leadingDeck();
      ctx2d.fillStyle = "rgba(18, 22, 28, 0.92)";
      ctx2d.fillRect(w * 0.08, h * 0.78, w * 0.84, 110);
      ctx2d.fillStyle = "#D4FF5C";
      ctx2d.font = "700 18px system-ui, sans-serif";
      ctx2d.fillText("KLIPZU PRO DJ STUDIO · NOW PLAYING", w * 0.11, h * 0.78 + 34);
      ctx2d.fillStyle = "#F2F4F8";
      ctx2d.font = "800 28px system-ui, sans-serif";
      ctx2d.fillText((lead.title || "Live DJ Mix").slice(0, 38), w * 0.11, h * 0.78 + 74);

      this.rafId = requestAnimationFrame(draw);
    };
    this.rafId = requestAnimationFrame(draw);

    const stream = new MediaStream([
      ...this.canvas.captureStream(30).getVideoTracks(),
      ...this.engine.recordDest.stream.getAudioTracks(),
    ]);
    const mimeType = pickSupportedMime();
    this.chunks = [];
    this.recorder = new MediaRecorder(stream, mimeType ? { mimeType, videoBitsPerSecond: 3_500_000 } : undefined);
    this.recorder.ondataavailable = (e) => {
      if (e.data && e.data.size > 0) this.chunks.push(e.data);
    };
    this.recorder.start(250);
    return true;
  }

  stop() {
    return new Promise((resolve) => {
      if (!this.recorder) return resolve(null);
      const rec = this.recorder;
      const chaptersText = formatYouTubeChapters(this.engine.chapters);
      this.recorder = null;
      this.engine.recording = false;
      cancelAnimationFrame(this.rafId);
      if (this.stopKeepalive) {
        this.stopKeepalive();
        this.stopKeepalive = null;
      }
      rec.onstop = () => {
        const mime = rec.mimeType || "video/webm";
        const ext = mime.includes("mp4") ? "mp4" : "webm";
        const blob = new Blob(this.chunks, { type: mime });
        this.chunks = [];
        downloadBlob(blob, `Klipzu_DJ_Mix_${Date.now()}.${ext}`);
        if (chaptersText) {
          downloadBlob(new Blob([chaptersText], { type: "text/plain;charset=utf-8" }), `Klipzu_DJ_Mix_Chapters.txt`);
        }
        resolve({ blob, chaptersText });
      };
      rec.stop();
    });
  }
}

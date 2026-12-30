/**
 * Dual-Deck Web Audio DJ Engine (Klipzu Web App):
 * - 3-Band Isolator EQ + Resonant Filter Sweep + Per-Deck AnalyserNode LED VU Meter
 * - Real-Time 4-Stem Kills (VOC, DRM, BAS, MEL)
 * - Universal 10-Band Master EQ with automatic negative preamp compensation (zero tin-can clipping)
 * - Studio FX Sends (Algorithmic Reverb, 3/4 Dotted Echo, Phaser, Flanger)
 * - Vinyl Platter Scratch Physics + Smooth Torque Release
 * - Pro Tricks (Bass Drop, Backspin, Vinyl Stop, Pro Scratch, Filter Wash, 3/4 Echo Out, Hook Tease, Stutter Roll)
 * - Quantized Auto Loops (1/8..16 beats, Half/Double, Exit, Rhythmic 1->1/2->1->1/4 Loop Roll)
 * - True Pre-Fader Split Cue (Left = Master Mix, Right = Pre-Fader Cued Deck)
 * - 8 Colored Quantized Hot Cues, Beat Jump, Live Slicer, Pure Web Audio Club SFX Pads, Instant Doubles
 * - Live Browser MC Mic (Clean, Club Reverb, Slapback Echo, Megaphone) + -8 dB Smooth Auto-Duck
 * - Record/Play DJ Producer Tag + Continuous Auto DJ Scheduler + Track Chapter Logger
 */
import { analyzePcm, synthesizeDemoTrack } from "/studio/js/beat-analyzer.js";
import { AutoDjScheduler } from "/studio/js/auto-dj.js";
import {
  CHOP_PATTERNS,
  chopGateGain,
  computeEqPreampDb,
  drumEventsForStep,
  EQ_BANDS,
  EQ_PRESETS,
  GENRE_FLIPS,
  scratchPlaybackRate,
} from "/studio/js/remix-dsp.js";

const COPILOT_MOVES = [
  "Running Drop Swap",
  "Acapella Echo Out",
  "Intro Loop Blend",
  "Loop Roll Drop",
  "Tone Play Intro",
  "Club Bass Swap",
];

function dbToLinear(db) {
  return Math.pow(10, db / 20);
}

export class WebDjDeck {
  constructor(id, engine) {
    this.id = id;
    this.engine = engine;
    this.ctx = engine.ctx;
    this.buffer = null;
    this.source = null;
    this.objectUrl = null;
    this.title = "";
    this.artist = "";
    this.analysis = null;
    this.playing = false;
    this.startedAt = 0;
    this.offsetSec = 0;
    this.speed = 1.0;
    this.volume = 1.0;
    this.synced = false;
    this.keyLock = true;
    this.pflCue = id === "B";
    this.hotCues = new Array(8).fill(null);
    this.cueSec = 0;
    this.stems = { voc: true, drm: true, bas: true, mel: true };
    this._genreDuck = false;

    // Loop state
    this.loopBeats = 0;
    this.loopStartSec = 0;
    this.loopEndSec = 0;

    // Scratch state
    this.scratching = false;
    this._wasPlayingBeforeScratch = false;
    this.platterAngle = 0;

    // Audio graph: input -> 3-band EQ -> Filter -> 4-Stem Router -> Echo -> Master & PFL + Deck Analyser
    this.input = this.ctx.createGain();
    this.eqLow = this.ctx.createBiquadFilter();
    this.eqLow.type = "lowshelf";
    this.eqLow.frequency.value = 220;
    this.eqMid = this.ctx.createBiquadFilter();
    this.eqMid.type = "peaking";
    this.eqMid.frequency.value = 1100;
    this.eqMid.Q.value = 1.0;
    this.eqHigh = this.ctx.createBiquadFilter();
    this.eqHigh.type = "highshelf";
    this.eqHigh.frequency.value = 5500;

    this.filter = this.ctx.createBiquadFilter();
    this.filter.type = "allpass";
    this.filter.frequency.value = 1000;
    this.filter.Q.value = 1.8;

    // 4-Stem parallel band network
    this.stemBassFilter = this.ctx.createBiquadFilter();
    this.stemBassFilter.type = "lowpass";
    this.stemBassFilter.frequency.value = 220;
    this.stemBassGain = this.ctx.createGain();

    this.stemVocFilter = this.ctx.createBiquadFilter();
    this.stemVocFilter.type = "bandpass";
    this.stemVocFilter.frequency.value = 1350;
    this.stemVocFilter.Q.value = 0.85;
    this.stemVocGain = this.ctx.createGain();

    this.stemDrmFilter = this.ctx.createBiquadFilter();
    this.stemDrmFilter.type = "peaking";
    this.stemDrmFilter.frequency.value = 3400;
    this.stemDrmFilter.Q.value = 0.9;
    this.stemDrmGain = this.ctx.createGain();

    this.stemMelFilter = this.ctx.createBiquadFilter();
    this.stemMelFilter.type = "highpass";
    this.stemMelFilter.frequency.value = 320;
    this.stemMelGain = this.ctx.createGain();

    this.stemDryBypass = this.ctx.createGain();
    this.stemOut = this.ctx.createGain();

    // Tempo-synced 3/4 dotted echo
    this.echoDelay = this.ctx.createDelay(2.0);
    this.echoDelay.delayTime.value = 0.375;
    this.echoFeedback = this.ctx.createGain();
    this.echoFeedback.gain.value = 0.44;
    this.echoWet = this.ctx.createGain();
    this.echoWet.gain.value = 0;

    // Per-deck AnalyserNode for live LED VU meter
    this.analyser = this.ctx.createAnalyser();
    this.analyser.fftSize = 256;
    this._meterBuf = new Uint8Array(this.analyser.fftSize);

    // Pre-fader tap -> PFL cue & Master channel fader
    this.masterGain = this.ctx.createGain();
    this.pflGain = this.ctx.createGain();
    this.pflGain.gain.value = 0;

    // Wire deck graph
    this.input.connect(this.eqLow);
    this.eqLow.connect(this.eqMid);
    this.eqMid.connect(this.eqHigh);
    this.eqHigh.connect(this.filter);

    this.filter.connect(this.stemDryBypass);
    this.stemDryBypass.connect(this.stemOut);

    this.filter.connect(this.stemBassFilter);
    this.stemBassFilter.connect(this.stemBassGain);
    this.stemBassGain.connect(this.stemOut);

    this.filter.connect(this.stemVocFilter);
    this.stemVocFilter.connect(this.stemVocGain);
    this.stemVocGain.connect(this.stemOut);

    this.filter.connect(this.stemDrmFilter);
    this.stemDrmFilter.connect(this.stemDrmGain);
    this.stemDrmGain.connect(this.stemOut);

    this.filter.connect(this.stemMelFilter);
    this.stemMelFilter.connect(this.stemMelGain);
    this.stemMelGain.connect(this.stemOut);

    // Echo loop
    this.stemOut.connect(this.echoDelay);
    this.echoDelay.connect(this.echoFeedback);
    this.echoFeedback.connect(this.echoDelay);
    this.echoDelay.connect(this.echoWet);

    // Outputs
    this.stemOut.connect(this.masterGain);
    this.echoWet.connect(this.masterGain);
    this.masterGain.connect(this.analyser);
    this.stemOut.connect(this.pflGain);

    this.updateStemGains();
  }

  get durationSec() {
    return this.buffer ? this.buffer.duration : 0;
  }

  get currentTimeSec() {
    if (!this.buffer) return 0;
    if (!this.playing) return Math.min(this.durationSec, Math.max(0, this.offsetSec));
    const elapsed = (this.ctx.currentTime - this.startedAt) * this.speed;
    let pos = this.offsetSec + elapsed;
    if (this.loopBeats > 0 && this.loopEndSec > this.loopStartSec && pos >= this.loopStartSec) {
      const span = this.loopEndSec - this.loopStartSec;
      pos = this.loopStartSec + ((pos - this.loopStartSec) % span);
    }
    return Math.min(this.durationSec, Math.max(0, pos));
  }

  get remainingSec() {
    return Math.max(0, this.durationSec - this.currentTimeSec);
  }

  get liveBpm() {
    return this.analysis ? this.analysis.bpm * this.speed : 0;
  }

  get camelotKey() {
    return this.analysis?.camelotKey || "8A";
  }

  getMeterLevel() {
    if (!this.playing) return 0;
    this.analyser.getByteTimeDomainData(this._meterBuf);
    let sumSq = 0;
    for (let i = 0; i < this._meterBuf.length; i++) {
      const v = (this._meterBuf[i] - 128) / 128;
      sumSq += v * v;
    }
    return Math.min(1, Math.sqrt(sumSq / this._meterBuf.length) * 2.6);
  }

  async loadFile(file) {
    this.stop();
    if (this.objectUrl) {
      URL.revokeObjectURL(this.objectUrl);
      this.objectUrl = null;
    }
    const arr = await file.arrayBuffer();
    const decoded = await this.ctx.decodeAudioData(arr);
    this.loadAudioBuffer(decoded, file.name.replace(/\.[^/.]+$/, ""), "Local PC File");
  }

  loadDemo(bpm = 128, rootHz = 110, title = "Klipzu Club Groove") {
    this.stop();
    const synth = synthesizeDemoTrack(bpm, 28, this.ctx.sampleRate, rootHz);
    const buf = this.ctx.createBuffer(2, synth.left.length, synth.sampleRate);
    buf.copyToChannel(synth.left, 0);
    buf.copyToChannel(synth.right, 1);
    this.loadAudioBuffer(buf, title, `${bpm} BPM Synth Demo`);
  }

  loadAudioBuffer(buffer, title, artist = "") {
    this.stop();
    this.buffer = buffer;
    this.title = title;
    this.artist = artist;
    this.offsetSec = 0;
    this.cueSec = 0;
    this.speed = 1.0;
    this.synced = false;
    this.loopBeats = 0;
    this.loopStartSec = 0;
    this.loopEndSec = 0;
    this.hotCues.fill(null);
    this.stems = { voc: true, drm: true, bas: true, mel: true };
    this.updateStemGains();

    const len = buffer.length;
    const mono = new Float32Array(len);
    const ch0 = buffer.getChannelData(0);
    if (buffer.numberOfChannels > 1) {
      const ch1 = buffer.getChannelData(1);
      for (let i = 0; i < len; i++) mono[i] = 0.5 * (ch0[i] + ch1[i]);
    } else {
      mono.set(ch0);
    }
    this.analysis = analyzePcm(mono, buffer.sampleRate, 320);
    if (this.analysis.bpm > 0) {
      this.echoDelay.delayTime.setTargetAtTime((60 / this.analysis.bpm) * 0.75, this.ctx.currentTime, 0.02);
    }
  }

  play(fromSec = null) {
    if (!this.buffer) return;
    this.engine.resume();
    if (fromSec !== null) this.offsetSec = Math.max(0, Math.min(this.durationSec - 0.05, fromSec));
    this.stopSourceOnly();
    const src = this.ctx.createBufferSource();
    src.buffer = this.buffer;
    src.playbackRate.value = this.speed;
    if (this.loopBeats > 0 && this.loopEndSec > this.loopStartSec) {
      src.loop = true;
      src.loopStart = this.loopStartSec;
      src.loopEnd = this.loopEndSec;
    }
    src.connect(this.input);
    src.onended = () => {
      if (this.source === src) {
        this.playing = false;
        this.offsetSec = 0;
        this.source = null;
      }
    };
    this.source = src;
    this.startedAt = this.ctx.currentTime;
    this.playing = true;
    src.start(0, this.offsetSec);
    this.engine.logChapterIfRecording(this);
  }

  pause() {
    if (!this.playing) return;
    this.offsetSec = this.currentTimeSec;
    this.stopSourceOnly();
    this.playing = false;
  }

  stop() {
    this.stopSourceOnly();
    this.playing = false;
    this.offsetSec = 0;
  }

  stopSourceOnly() {
    if (this.source) {
      try {
        this.source.onended = null;
        this.source.stop();
        this.source.disconnect();
      } catch {
        // already stopped
      }
      this.source = null;
    }
  }

  togglePlay() {
    if (this.playing) this.pause();
    else this.play();
  }

  seek(sec) {
    const clamped = Math.max(0, Math.min(this.durationSec, sec));
    if (this.playing) this.play(clamped);
    else this.offsetSec = clamped;
  }

  cue() {
    if (this.playing) {
      this.pause();
      this.offsetSec = this.cueSec;
    } else {
      this.cueSec = this.currentTimeSec;
    }
  }

  setSpeed(speed) {
    const clamped = Math.max(0.5, Math.min(2.0, speed));
    if (this.playing) {
      this.offsetSec = this.currentTimeSec;
      this.startedAt = this.ctx.currentTime;
      if (this.source) this.source.playbackRate.setTargetAtTime(clamped, this.ctx.currentTime, 0.015);
    }
    this.speed = clamped;
  }

  // Vinyl platter scratch interaction with smooth torque release
  beginScratch() {
    if (!this.buffer) return;
    this.engine.resume();
    this.scratching = true;
    this._wasPlayingBeforeScratch = this.playing;
    if (!this.playing) this.play(this.currentTimeSec);
  }

  moveScratch(deltaSec, velocityPxPerSec) {
    if (!this.scratching || !this.buffer) return;
    const targetSec = Math.max(0, Math.min(this.durationSec - 0.05, this.currentTimeSec + deltaSec));
    const rate = scratchPlaybackRate(velocityPxPerSec);
    if (deltaSec < -0.025 || deltaSec > 0.06) {
      this.play(targetSec);
    }
    if (this.source) {
      this.source.playbackRate.setTargetAtTime(rate, this.ctx.currentTime, 0.015);
    }
  }

  endScratch() {
    if (!this.scratching) return;
    this.scratching = false;
    if (this._wasPlayingBeforeScratch) {
      if (this.source) {
        this.source.playbackRate.setTargetAtTime(this.speed, this.ctx.currentTime, 0.06);
      }
    } else {
      this.pause();
    }
  }

  // Quantized Auto Loops
  setLoop(beats) {
    if (!this.buffer) return;
    const beatSec = (this.analysis?.beatMs || 468.75) / 1000;
    const offSec = (this.analysis?.beatOffsetMs || 0) / 1000;
    const cur = this.currentTimeSec;
    const snapped = Math.max(0, offSec + Math.floor((cur - offSec) / beatSec) * beatSec);
    const span = Math.max(0.08, beats * beatSec);
    this.loopBeats = beats;
    this.loopStartSec = Math.min(this.durationSec - 0.1, snapped);
    this.loopEndSec = Math.min(this.durationSec, this.loopStartSec + span);
    if (this.source) {
      this.source.loop = true;
      this.source.loopStart = this.loopStartSec;
      this.source.loopEnd = this.loopEndSec;
    }
  }

  halfLoop() {
    if (this.loopBeats <= 0) return this.setLoop(2);
    this.setLoop(Math.max(0.125, this.loopBeats / 2));
  }

  doubleLoop() {
    if (this.loopBeats <= 0) return this.setLoop(4);
    this.setLoop(Math.min(16, this.loopBeats * 2));
  }

  exitLoop() {
    this.loopBeats = 0;
    this.loopStartSec = 0;
    this.loopEndSec = 0;
    if (this.source) this.source.loop = false;
  }

  setEq(band, normMinus1To1) {
    const db = Math.max(-1, Math.min(1, normMinus1To1)) * 12;
    const node = band === "low" ? this.eqLow : band === "mid" ? this.eqMid : this.eqHigh;
    node.gain.setTargetAtTime(db, this.ctx.currentTime, 0.02);
  }

  setFilter(sweepMinus1To1) {
    const s = Math.max(-1, Math.min(1, sweepMinus1To1));
    if (Math.abs(s) < 0.03) {
      this.filter.type = "allpass";
      return;
    }
    if (s < 0) {
      this.filter.type = "lowpass";
      const freq = 200 * Math.pow(90, 1 + s);
      this.filter.frequency.setTargetAtTime(Math.min(18000, Math.max(120, freq)), this.ctx.currentTime, 0.02);
    } else {
      this.filter.type = "highpass";
      const freq = 80 * Math.pow(100, s);
      this.filter.frequency.setTargetAtTime(Math.min(8000, Math.max(60, freq)), this.ctx.currentTime, 0.02);
    }
  }

  setEchoWet(wet) {
    this.echoWet.gain.setTargetAtTime(Math.max(0, Math.min(0.8, wet)), this.ctx.currentTime, 0.02);
  }

  toggleStem(name) {
    if (!(name in this.stems)) return;
    this.stems[name] = !this.stems[name];
    this.updateStemGains();
  }

  updateStemGains() {
    const ducked = this._genreDuck;
    const allOn = !ducked && this.stems.voc && this.stems.drm && this.stems.bas && this.stems.mel;
    const t = this.ctx.currentTime;
    this.stemDryBypass.gain.setTargetAtTime(allOn ? 1 : 0, t, 0.025);
    this.stemBassGain.gain.setTargetAtTime(allOn ? 0 : ducked ? 0.06 : this.stems.bas ? 1 : 0, t, 0.025);
    this.stemVocGain.gain.setTargetAtTime(allOn ? 0 : this.stems.voc ? 0.88 : 0, t, 0.025);
    this.stemDrmGain.gain.setTargetAtTime(allOn ? 0 : ducked ? 0.08 : this.stems.drm ? 0.55 : 0, t, 0.025);
    this.stemMelGain.gain.setTargetAtTime(allOn ? 0 : this.stems.mel ? 0.55 : 0, t, 0.025);
  }

  hotCue(index) {
    if (!this.buffer || index < 0 || index >= this.hotCues.length) return;
    const existing = this.hotCues[index];
    if (existing === null) {
      let pos = this.currentTimeSec;
      if (this.analysis?.beatMs > 0) {
        const beatSec = this.analysis.beatMs / 1000;
        const offSec = this.analysis.beatOffsetMs / 1000;
        pos = Math.max(0, offSec + Math.round((pos - offSec) / beatSec) * beatSec);
      }
      this.hotCues[index] = pos;
    } else {
      this.play(existing);
    }
  }

  clearHotCue(index) {
    if (index >= 0 && index < this.hotCues.length) this.hotCues[index] = null;
  }

  jumpBeats(beats) {
    if (!this.buffer) return;
    const beatSec = (this.analysis?.beatMs || 500) / 1000;
    this.seek(this.currentTimeSec + beats * beatSec);
  }

  sliceJump(sliceIdx) {
    if (!this.buffer || !this.analysis?.beatMs) return;
    const beatSec = this.analysis.beatMs / 1000;
    const offSec = this.analysis.beatOffsetMs / 1000;
    const phrase = 8 * beatSec;
    const phraseStart = offSec + Math.floor((this.currentTimeSec - offSec) / phrase) * phrase;
    this.play(Math.max(0, phraseStart + sliceIdx * beatSec));
  }
}

export class WebDjEngine {
  constructor() {
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    this.ctx = new AudioCtx();
    this.crossfader = 0;
    this.splitCue = false;
    this.autoDjScheduler = new AutoDjScheduler();
    this.copilotMoveIdx = 0;
    this.extendedBars = 0;
    this.recording = false;
    this.recordStartMs = 0;
    this.chapters = [];
    this.genreFlip = "off";
    this.chopPattern = "off";
    this._remixTimer = null;
    this._lastRemixStep = -1;
    this._autoTransitioning = false;

    // 10-Band Master EQ state
    this.eqPreset = "flat";
    this.eqPresetLabel = EQ_PRESETS.flat.label;
    this.eqGains = [...EQ_PRESETS.flat.gains];
    this.eqPreampDb = 0;

    // Studio FX state
    this.studioFx = { reverb: 0, echo: 0, phaser: 0, flanger: 0 };

    // MC Mic state
    this.micActive = false;
    this.micFxMode = "clean";
    this._micStream = null;
    this._micSource = null;
    this._micGain = this.ctx.createGain();
    this._micGain.gain.value = 1.0;

    // Producer Tag state
    this.tagBuffer = null;
    this.recordingTag = false;
    this._tagRecorder = null;

    // Master bus -> Duck Gain -> Chop Gain -> 10-Band EQ Preamp -> 10 Biquads -> Limiter -> Output
    this.masterBus = this.ctx.createGain();
    this.duckGain = this.ctx.createGain();
    this.duckGain.gain.value = 1.0;
    this.chopGain = this.ctx.createGain();
    this.chopGain.gain.value = 1.0;
    this.drumBus = this.ctx.createGain();
    this.drumBus.gain.value = 0.85;
    this._noiseBuffer = this._createNoiseBuffer();
    this.pflBus = this.ctx.createGain();

    // 10-Band Master EQ chain with automatic negative preamp compensation
    this.eqPreamp = this.ctx.createGain();
    this.eqPreamp.gain.value = 1.0;
    this.eqFilters = EQ_BANDS.map((freq, idx) => {
      const f = this.ctx.createBiquadFilter();
      f.type = idx === 0 ? "lowshelf" : idx === EQ_BANDS.length - 1 ? "highshelf" : "peaking";
      f.frequency.value = freq;
      f.Q.value = 1.1;
      f.gain.value = 0;
      return f;
    });

    // Studio FX parallel sends (Reverb, Echo, Phaser, Flanger)
    this.reverbConvolver = this.ctx.createConvolver();
    this.reverbConvolver.buffer = this._createReverbImpulse(1.8, 2.4);
    this.reverbWet = this.ctx.createGain();
    this.reverbWet.gain.value = 0;

    this.masterEchoDelay = this.ctx.createDelay(2.0);
    this.masterEchoDelay.delayTime.value = 0.35;
    this.masterEchoFb = this.ctx.createGain();
    this.masterEchoFb.gain.value = 0.4;
    this.masterEchoWet = this.ctx.createGain();
    this.masterEchoWet.gain.value = 0;

    this.phaserFilter = this.ctx.createBiquadFilter();
    this.phaserFilter.type = "allpass";
    this.phaserFilter.frequency.value = 900;
    this.phaserWet = this.ctx.createGain();
    this.phaserWet.gain.value = 0;

    this.flangerDelay = this.ctx.createDelay(0.05);
    this.flangerDelay.delayTime.value = 0.005;
    this.flangerWet = this.ctx.createGain();
    this.flangerWet.gain.value = 0;

    // LFO modulating phaser + flanger
    const lfo = this.ctx.createOscillator();
    lfo.frequency.value = 0.65;
    const phaserDepth = this.ctx.createGain();
    phaserDepth.gain.value = 600;
    const flangerDepth = this.ctx.createGain();
    flangerDepth.gain.value = 0.003;
    lfo.connect(phaserDepth);
    phaserDepth.connect(this.phaserFilter.frequency);
    lfo.connect(flangerDepth);
    flangerDepth.connect(this.flangerDelay.delayTime);
    lfo.start();

    this.limiter = this.ctx.createDynamicsCompressor();
    this.limiter.threshold.value = -1.5;
    this.limiter.knee.value = 3;
    this.limiter.ratio.value = 12;
    this.limiter.attack.value = 0.002;
    this.limiter.release.value = 0.08;

    this.analyser = this.ctx.createAnalyser();
    this.analyser.fftSize = 256;
    this._masterMeterBuf = new Uint8Array(this.analyser.fftSize);
    this.recordDest = this.ctx.createMediaStreamDestination();

    // Split Cue Merger (Left = Master Mono, Right = PFL Mono)
    this.normalOut = this.ctx.createGain();
    this.splitOut = this.ctx.createGain();
    this.splitOut.gain.value = 0;
    this.splitMerger = this.ctx.createChannelMerger(2);

    this.deckA = new WebDjDeck("A", this);
    this.deckB = new WebDjDeck("B", this);

    this.deckA.masterGain.connect(this.masterBus);
    this.deckB.masterGain.connect(this.masterBus);
    this.deckA.pflGain.connect(this.pflBus);
    this.deckB.pflGain.connect(this.pflBus);

    this.masterBus.connect(this.duckGain);
    this.drumBus.connect(this.duckGain);
    this.duckGain.connect(this.chopGain);

    // Wire 10-band EQ in series
    this.chopGain.connect(this.eqPreamp);
    let node = this.eqPreamp;
    for (const f of this.eqFilters) {
      node.connect(f);
      node = f;
    }
    node.connect(this.limiter);

    // Parallel Studio FX sends from post-EQ
    node.connect(this.reverbConvolver);
    this.reverbConvolver.connect(this.reverbWet);
    this.reverbWet.connect(this.limiter);

    node.connect(this.masterEchoDelay);
    this.masterEchoDelay.connect(this.masterEchoFb);
    this.masterEchoFb.connect(this.masterEchoDelay);
    this.masterEchoDelay.connect(this.masterEchoWet);
    this.masterEchoWet.connect(this.limiter);

    node.connect(this.phaserFilter);
    this.phaserFilter.connect(this.phaserWet);
    this.phaserWet.connect(this.limiter);

    node.connect(this.flangerDelay);
    this.flangerDelay.connect(this.flangerWet);
    this.flangerWet.connect(this.limiter);

    // Mic bus -> Limiter
    this._micGain.connect(this.limiter);

    this.limiter.connect(this.analyser);
    this.limiter.connect(this.recordDest);

    // Normal stereo output
    this.limiter.connect(this.normalOut);
    this.normalOut.connect(this.ctx.destination);

    // Split Cue output (Left = Master, Right = PFL)
    this.limiter.connect(this.splitMerger, 0, 0);
    this.pflBus.connect(this.splitMerger, 0, 1);
    this.splitMerger.connect(this.splitOut);
    this.splitOut.connect(this.ctx.destination);

    this.applyCrossfader();
  }

  get autoDj() {
    return this.autoDjScheduler.enabled;
  }

  set autoDj(v) {
    this.autoDjScheduler.setEnabled(v);
  }

  _createNoiseBuffer() {
    const len = Math.max(1, Math.floor(this.ctx.sampleRate * 0.3));
    const buf = this.ctx.createBuffer(1, len, this.ctx.sampleRate);
    const data = buf.getChannelData(0);
    for (let i = 0; i < len; i++) data[i] = Math.random() * 2 - 1;
    return buf;
  }

  _createReverbImpulse(seconds, decay) {
    const len = Math.floor(this.ctx.sampleRate * seconds);
    const impulse = this.ctx.createBuffer(2, len, this.ctx.sampleRate);
    for (let ch = 0; ch < 2; ch++) {
      const data = impulse.getChannelData(ch);
      for (let i = 0; i < len; i++) {
        data[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / len, decay);
      }
    }
    return impulse;
  }

  getMasterLevel() {
    this.analyser.getByteTimeDomainData(this._masterMeterBuf);
    let sumSq = 0;
    for (let i = 0; i < this._masterMeterBuf.length; i++) {
      const v = (this._masterMeterBuf[i] - 128) / 128;
      sumSq += v * v;
    }
    return Math.min(1, Math.sqrt(sumSq / this._masterMeterBuf.length) * 2.5);
  }

  // 10-Band Master EQ with automatic negative preamp compensation
  applyEqPreset(presetKey) {
    const preset = EQ_PRESETS[presetKey] || EQ_PRESETS.flat;
    this.eqPreset = preset.id;
    this.eqPresetLabel = preset.label;
    this.eqGains = [...preset.gains];
    this._applyEqGains();
    return preset;
  }

  applyCustomEqPreset(preset) {
    if (!preset || !Array.isArray(preset.gains)) return this.applyEqPreset("flat");
    this.eqPreset = preset.id || "custom";
    this.eqPresetLabel = preset.label || "Custom";
    this.eqGains = EQ_BANDS.map((_, i) => Math.max(-12, Math.min(12, Number(preset.gains[i]) || 0)));
    this._applyEqGains();
    return preset;
  }

  setEqBand(index, gainDb) {
    if (index < 0 || index >= this.eqFilters.length) return;
    this.eqGains[index] = Math.max(-12, Math.min(12, Number(gainDb) || 0));
    this.eqPreset = "custom";
    this.eqPresetLabel = "Custom";
    this._applyEqGains();
  }

  _applyEqGains() {
    const t = this.ctx.currentTime;
    this.eqPreampDb = computeEqPreampDb(this.eqGains);
    this.eqPreamp.gain.setTargetAtTime(dbToLinear(this.eqPreampDb), t, 0.02);
    for (let i = 0; i < this.eqFilters.length; i++) {
      this.eqFilters[i].gain.setTargetAtTime(this.eqGains[i], t, 0.02);
    }
  }

  // Studio FX Sends
  setStudioFx(name, wet) {
    const w = Math.max(0, Math.min(0.85, Number(wet) || 0));
    this.studioFx[name] = w;
    const t = this.ctx.currentTime;
    if (name === "reverb") this.reverbWet.gain.setTargetAtTime(w, t, 0.025);
    if (name === "echo") {
      const bpm = this.leadingDeck()?.liveBpm || 128;
      this.masterEchoDelay.delayTime.setTargetAtTime((60 / bpm) * 0.75, t, 0.02);
      this.masterEchoWet.gain.setTargetAtTime(w, t, 0.025);
    }
    if (name === "phaser") this.phaserWet.gain.setTargetAtTime(w * 0.7, t, 0.025);
    if (name === "flanger") this.flangerWet.gain.setTargetAtTime(w * 0.7, t, 0.025);
  }

  // Pro Tricks
  triggerTrick(name) {
    this.resume();
    const deck = this.leadingDeck();
    const t = this.ctx.currentTime;
    if (!deck || !deck.buffer) return;
    switch (name) {
      case "bass_drop":
        this.playSfx("subdrop");
        deck.setEq("low", -1);
        setTimeout(() => deck.setEq("low", 0.35), 420);
        setTimeout(() => deck.setEq("low", 0), 1200);
        break;
      case "backspin":
        if (deck.source) {
          deck.source.playbackRate.setTargetAtTime(2.2, t, 0.04);
          setTimeout(() => deck.source?.playbackRate.setTargetAtTime(0.35, this.ctx.currentTime, 0.08), 180);
          setTimeout(() => deck.source?.playbackRate.setTargetAtTime(deck.speed, this.ctx.currentTime, 0.08), 520);
        }
        break;
      case "vinyl_stop":
        if (deck.source) {
          deck.source.playbackRate.setTargetAtTime(0.05, t, 0.14);
          setTimeout(() => {
            deck.pause();
            deck.setSpeed(deck.speed);
          }, 620);
        }
        break;
      case "pro_scratch":
        this.playSfx("scratch_hit");
        if (deck.source) {
          deck.source.playbackRate.setValueAtTime(1.65, t);
          deck.source.playbackRate.setValueAtTime(0.55, t + 0.09);
          deck.source.playbackRate.setValueAtTime(1.5, t + 0.18);
          deck.source.playbackRate.setTargetAtTime(deck.speed, t + 0.27, 0.04);
        }
        break;
      case "filter_wash":
        deck.setFilter(0.75);
        deck.setEchoWet(0.55);
        setTimeout(() => {
          deck.setFilter(0);
          deck.setEchoWet(0);
        }, 1200);
        break;
      case "echo_out":
        deck.setEchoWet(0.72);
        setTimeout(() => deck.pause(), 350);
        setTimeout(() => deck.setEchoWet(0), 1800);
        break;
      case "hook_tease":
        deck.setLoop(1);
        setTimeout(() => deck.exitLoop(), 1600);
        break;
      case "stutter_roll":
        this.loopRoll(deck);
        break;
    }
  }

  // Rhythmic 1 -> 1/2 -> 1 -> 1/4 Loop Roll
  loopRoll(deck = this.leadingDeck()) {
    if (!deck || !deck.buffer) return;
    const beatMs = deck.analysis?.beatMs || 468.75;
    deck.setLoop(1);
    setTimeout(() => deck.setLoop(0.5), beatMs);
    setTimeout(() => deck.setLoop(1), beatMs * 2);
    setTimeout(() => deck.setLoop(0.25), beatMs * 3);
    setTimeout(() => deck.exitLoop(), beatMs * 4);
  }

  // Pure Web Audio Club SFX Pads
  playSfx(kind) {
    this.resume();
    const t = this.ctx.currentTime;
    if (kind === "airhorn") {
      [440, 554.37, 659.25].forEach((freq) => {
        const osc = this.ctx.createOscillator();
        const g = this.ctx.createGain();
        osc.type = "sawtooth";
        osc.frequency.setValueAtTime(freq, t);
        g.gain.setValueAtTime(0.16, t);
        g.gain.exponentialRampToValueAtTime(0.001, t + 0.65);
        osc.connect(g);
        g.connect(this.drumBus);
        osc.start(t);
        osc.stop(t + 0.68);
      });
    } else if (kind === "siren") {
      const osc = this.ctx.createOscillator();
      const g = this.ctx.createGain();
      osc.type = "triangle";
      osc.frequency.setValueAtTime(520, t);
      osc.frequency.linearRampToValueAtTime(1180, t + 0.35);
      osc.frequency.linearRampToValueAtTime(520, t + 0.7);
      g.gain.setValueAtTime(0.28, t);
      g.gain.exponentialRampToValueAtTime(0.001, t + 0.75);
      osc.connect(g);
      g.connect(this.drumBus);
      osc.start(t);
      osc.stop(t + 0.78);
    } else if (kind === "riser") {
      const osc = this.ctx.createOscillator();
      const g = this.ctx.createGain();
      osc.type = "sawtooth";
      osc.frequency.setValueAtTime(180, t);
      osc.frequency.exponentialRampToValueAtTime(1600, t + 1.1);
      g.gain.setValueAtTime(0.02, t);
      g.gain.linearRampToValueAtTime(0.26, t + 1.0);
      g.gain.exponentialRampToValueAtTime(0.001, t + 1.15);
      osc.connect(g);
      g.connect(this.drumBus);
      osc.start(t);
      osc.stop(t + 1.18);
    } else if (kind === "laser") {
      const osc = this.ctx.createOscillator();
      const g = this.ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(1900, t);
      osc.frequency.exponentialRampToValueAtTime(140, t + 0.25);
      g.gain.setValueAtTime(0.32, t);
      g.gain.exponentialRampToValueAtTime(0.001, t + 0.27);
      osc.connect(g);
      g.connect(this.drumBus);
      osc.start(t);
      osc.stop(t + 0.28);
    } else if (kind === "subdrop") {
      const osc = this.ctx.createOscillator();
      const g = this.ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(110, t);
      osc.frequency.exponentialRampToValueAtTime(32, t + 0.9);
      g.gain.setValueAtTime(0.65, t);
      g.gain.exponentialRampToValueAtTime(0.001, t + 0.95);
      osc.connect(g);
      g.connect(this.drumBus);
      osc.start(t);
      osc.stop(t + 0.98);
    } else if (kind === "scratch_hit") {
      const noise = this.ctx.createBufferSource();
      noise.buffer = this._noiseBuffer;
      const bp = this.ctx.createBiquadFilter();
      bp.type = "bandpass";
      bp.frequency.setValueAtTime(900, t);
      bp.frequency.exponentialRampToValueAtTime(3200, t + 0.08);
      bp.frequency.exponentialRampToValueAtTime(700, t + 0.18);
      bp.Q.value = 3.2;
      const g = this.ctx.createGain();
      g.gain.setValueAtTime(0.45, t);
      g.gain.exponentialRampToValueAtTime(0.001, t + 0.2);
      noise.connect(bp);
      bp.connect(g);
      g.connect(this.drumBus);
      noise.start(t);
      noise.stop(t + 0.22);
    } else {
      // clap / crowd noise burst
      const noise = this.ctx.createBufferSource();
      noise.buffer = this._noiseBuffer;
      const bp = this.ctx.createBiquadFilter();
      bp.type = "bandpass";
      bp.frequency.value = kind === "crowd" ? 1100 : 1850;
      const g = this.ctx.createGain();
      g.gain.setValueAtTime(0.35, t);
      g.gain.exponentialRampToValueAtTime(0.001, t + (kind === "crowd" ? 0.4 : 0.14));
      noise.connect(bp);
      bp.connect(g);
      g.connect(this.drumBus);
      noise.start(t);
      noise.stop(t + (kind === "crowd" ? 0.42 : 0.16));
    }
  }

  // Live Browser MC Mic + Voice FX + -8 dB Smooth Auto-Duck
  async toggleMic() {
    this.resume();
    if (this.micActive) {
      this._stopMic();
      return false;
    }
    if (!navigator.mediaDevices?.getUserMedia) return false;
    try {
      this._micStream = await navigator.mediaDevices.getUserMedia({ audio: true });
      this._micSource = this.ctx.createMediaStreamSource(this._micStream);
      this._wireMicFx();
      this.micActive = true;
      // Smooth -8 dB Auto-Duck on master music bus
      this.duckGain.gain.setTargetAtTime(dbToLinear(-8), this.ctx.currentTime, 0.08);
      return true;
    } catch {
      return false;
    }
  }

  _stopMic() {
    try {
      this._micSource?.disconnect();
      this._micStream?.getTracks().forEach((tr) => tr.stop());
    } catch {
      // ignore
    }
    this._micSource = null;
    this._micStream = null;
    this.micActive = false;
    this.duckGain.gain.setTargetAtTime(1.0, this.ctx.currentTime, 0.12);
  }

  setMicFx(mode) {
    this.micFxMode = mode || "clean";
    if (this.micActive && this._micSource) this._wireMicFx();
  }

  _wireMicFx() {
    try { this._micSource.disconnect(); } catch { /* ignore */ }
    if (this.micFxMode === "megaphone") {
      const bp = this.ctx.createBiquadFilter();
      bp.type = "bandpass";
      bp.frequency.value = 1600;
      bp.Q.value = 2.4;
      this._micSource.connect(bp);
      bp.connect(this._micGain);
    } else if (this.micFxMode === "reverb") {
      this._micSource.connect(this._micGain);
      this._micSource.connect(this.reverbConvolver);
      this.reverbWet.gain.setTargetAtTime(0.45, this.ctx.currentTime, 0.03);
    } else if (this.micFxMode === "echo") {
      this._micSource.connect(this._micGain);
      this._micSource.connect(this.masterEchoDelay);
      this.masterEchoWet.gain.setTargetAtTime(0.42, this.ctx.currentTime, 0.03);
    } else {
      this._micSource.connect(this._micGain);
    }
  }

  // Record / Play DJ Producer Tag
  async toggleRecordTag() {
    this.resume();
    if (this.recordingTag && this._tagRecorder) {
      this._tagRecorder.stop();
      this.recordingTag = false;
      return false;
    }
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") return false;
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      const chunks = [];
      const rec = new MediaRecorder(stream);
      rec.ondataavailable = (e) => { if (e.data?.size) chunks.push(e.data); };
      rec.onstop = async () => {
        stream.getTracks().forEach((tr) => tr.stop());
        const blob = new Blob(chunks, { type: rec.mimeType || "audio/webm" });
        const arr = await blob.arrayBuffer();
        this.tagBuffer = await this.ctx.decodeAudioData(arr).catch(() => null);
      };
      this._tagRecorder = rec;
      this.recordingTag = true;
      rec.start();
      return true;
    } catch {
      return false;
    }
  }

  playProducerTag() {
    this.resume();
    if (!this.tagBuffer) {
      this.playSfx("airhorn");
      return false;
    }
    const src = this.ctx.createBufferSource();
    src.buffer = this.tagBuffer;
    src.connect(this.drumBus);
    src.start(0);
    return true;
  }

  _syncGenreDucking() {
    const lead = this.leadingDeck();
    const active = this.genreFlip !== "off";
    for (const d of [this.deckA, this.deckB]) {
      const shouldDuck = active && d === lead;
      if (d._genreDuck !== shouldDuck) {
        d._genreDuck = shouldDuck;
        d.updateStemGains();
      }
    }
  }

  setGenreFlip(key) {
    const next = key && key in GENRE_FLIPS ? key : "off";
    this.genreFlip = next;
    this._lastRemixStep = -1;
    this._syncGenreDucking();
    this._ensureRemixLoop();
    return this.genreFlip;
  }

  setChopPattern(key) {
    const next = key && key in CHOP_PATTERNS ? key : "off";
    this.chopPattern = next;
    if (next === "off") {
      this.chopGain.gain.setTargetAtTime(1.0, this.ctx.currentTime, 0.012);
    }
    this._ensureRemixLoop();
    return this.chopPattern;
  }

  _ensureRemixLoop() {
    const needsLoop = this.genreFlip !== "off" || this.chopPattern !== "off";
    if (needsLoop && !this._remixTimer) {
      this._remixTimer = setInterval(() => this._tickRemix(), 20);
    } else if (!needsLoop && this._remixTimer) {
      clearInterval(this._remixTimer);
      this._remixTimer = null;
      this._lastRemixStep = -1;
    }
  }

  _tickRemix() {
    const lead = this.leadingDeck();
    const t = this.ctx.currentTime;
    if (!lead || !lead.playing) {
      if (this.chopPattern !== "off") {
        this.chopGain.gain.setTargetAtTime(1.0, t, 0.015);
      }
      this._lastRemixStep = -1;
      return;
    }

    const bpm = lead.liveBpm > 0 ? lead.liveBpm : 128;
    const beatSec = 60 / bpm;
    const offsetSec = (lead.analysis?.beatOffsetMs || 0) / 1000;
    const relBeats = Math.max(0, (lead.currentTimeSec - offsetSec) / beatSec);

    if (this.chopPattern !== "off") {
      const beatPhase = relBeats % 1;
      const gain = chopGateGain(this.chopPattern, beatPhase);
      this.chopGain.gain.setTargetAtTime(gain, t, 0.008);
    }

    if (this.genreFlip !== "off") {
      const totalStep = Math.floor(relBeats * 4);
      if (totalStep !== this._lastRemixStep) {
        this._lastRemixStep = totalStep;
        const step16 = ((totalStep % 16) + 16) % 16;
        const ev = drumEventsForStep(this.genreFlip, step16);
        this._triggerDrumStep(ev, beatSec);
      }
    }
  }

  _triggerDrumStep(ev, beatSec) {
    const t = this.ctx.currentTime;
    if (ev.kick > 0) {
      const osc = this.ctx.createOscillator();
      const gain = this.ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(this.genreFlip === "budots" ? 165 : 145, t);
      osc.frequency.exponentialRampToValueAtTime(42, t + 0.11);
      gain.gain.setValueAtTime(ev.kick * 0.9, t);
      gain.gain.exponentialRampToValueAtTime(0.001, t + 0.16);
      osc.connect(gain);
      gain.connect(this.drumBus);
      osc.start(t);
      osc.stop(t + 0.17);
    }
    if (ev.snare > 0) {
      const noise = this.ctx.createBufferSource();
      noise.buffer = this._noiseBuffer;
      const bp = this.ctx.createBiquadFilter();
      bp.type = "bandpass";
      bp.frequency.value = this.genreFlip === "house" ? 1800 : 1400;
      bp.Q.value = 0.9;
      const gain = this.ctx.createGain();
      gain.gain.setValueAtTime(ev.snare * 0.55, t);
      gain.gain.exponentialRampToValueAtTime(0.001, t + 0.12);
      noise.connect(bp);
      bp.connect(gain);
      gain.connect(this.drumBus);
      noise.start(t);
      noise.stop(t + 0.13);
    }
    if (ev.hat > 0) {
      const noise = this.ctx.createBufferSource();
      noise.buffer = this._noiseBuffer;
      const hp = this.ctx.createBiquadFilter();
      hp.type = "highpass";
      hp.frequency.value = 7200;
      const gain = this.ctx.createGain();
      gain.gain.setValueAtTime(ev.hat * 0.28, t);
      gain.gain.exponentialRampToValueAtTime(0.001, t + 0.055);
      noise.connect(hp);
      hp.connect(gain);
      gain.connect(this.drumBus);
      noise.start(t);
      noise.stop(t + 0.06);
    }
    if (ev.bass808 > 0) {
      const osc = this.ctx.createOscillator();
      const gain = this.ctx.createGain();
      osc.type = "sine";
      const baseHz = this.genreFlip === "trap808" ? 46 : 55;
      osc.frequency.setValueAtTime(baseHz * 1.15, t);
      osc.frequency.exponentialRampToValueAtTime(baseHz, t + 0.06);
      const decay = Math.min(0.45, beatSec * 0.75);
      gain.gain.setValueAtTime(ev.bass808 * 0.55, t);
      gain.gain.exponentialRampToValueAtTime(0.001, t + decay);
      osc.connect(gain);
      gain.connect(this.drumBus);
      osc.start(t);
      osc.stop(t + decay + 0.02);
    }
  }

  resume() {
    if (this.ctx.state === "suspended") {
      this.ctx.resume().catch(() => {});
    }
  }

  getDeck(id) {
    return id === "A" ? this.deckA : this.deckB;
  }

  leadingDeck() {
    if (this.crossfader <= 0.5) return this.deckA.playing || !this.deckB.playing ? this.deckA : this.deckB;
    return this.deckB.playing || !this.deckA.playing ? this.deckB : this.deckA;
  }

  setCrossfader(val) {
    this.crossfader = Math.max(0, Math.min(1, val));
    this.applyCrossfader();
    if (this.genreFlip !== "off") this._syncGenreDucking();
  }

  applyCrossfader() {
    const x = this.crossfader;
    const gainA = Math.cos(x * 0.5 * Math.PI) * this.deckA.volume;
    const gainB = Math.sin(x * 0.5 * Math.PI) * this.deckB.volume;
    const t = this.ctx.currentTime;
    this.deckA.masterGain.gain.setTargetAtTime(gainA, t, 0.015);
    this.deckB.masterGain.gain.setTargetAtTime(gainB, t, 0.015);
    this.deckA.pflGain.gain.setTargetAtTime(this.splitCue && this.deckA.pflCue ? 1 : 0, t, 0.015);
    this.deckB.pflGain.gain.setTargetAtTime(this.splitCue && this.deckB.pflCue ? 1 : 0, t, 0.015);
  }

  toggleSplitCue(on = !this.splitCue) {
    this.splitCue = on;
    const t = this.ctx.currentTime;
    this.normalOut.gain.setTargetAtTime(on ? 0 : 1, t, 0.02);
    this.splitOut.gain.setTargetAtTime(on ? 1 : 0, t, 0.02);
    this.applyCrossfader();
  }

  togglePfl(deckId) {
    const d = this.getDeck(deckId);
    d.pflCue = !d.pflCue;
    if (d.pflCue && !this.splitCue) this.toggleSplitCue(true);
    this.applyCrossfader();
  }

  syncDeck(deckId) {
    const target = this.getDeck(deckId);
    const other = deckId === "A" ? this.deckB : this.deckA;
    if (!target.analysis?.bpm || !other.analysis?.bpm) return false;
    const ratio = other.liveBpm / target.analysis.bpm;
    target.setSpeed(Math.max(0.75, Math.min(1.35, ratio)));
    target.synced = true;
    return true;
  }

  instantDoubles(fromId) {
    const from = this.getDeck(fromId);
    const to = fromId === "A" ? this.deckB : this.deckA;
    if (!from.buffer) return false;
    to.loadAudioBuffer(from.buffer, from.title, from.artist);
    to.setSpeed(from.speed);
    to.synced = true;
    if (from.playing) to.play(from.currentTimeSec);
    else to.seek(from.currentTimeSec);
    return true;
  }

  applyXyFx(mode, x, y, active) {
    const lead = this.leadingDeck();
    if (!active) {
      lead.setFilter(0);
      lead.setEchoWet(0);
      return;
    }
    const sweep = x * 2 - 1;
    if (mode === "echo") {
      lead.setFilter(Math.max(0, x * 0.85));
      lead.setEchoWet(y * 0.72);
    } else {
      lead.setFilter(sweep * 0.9);
      lead.setEchoWet(y * 0.35);
    }
  }

  // Co-Pilot Overrides & Continuous Auto DJ
  get nextMoveName() {
    return this.autoDjScheduler.enabled
      ? this.autoDjScheduler.chooseTransitionMove(this.copilotMoveIdx)
      : COPILOT_MOVES[this.copilotMoveIdx % COPILOT_MOVES.length];
  }

  switchNextMove() {
    this.copilotMoveIdx = (this.copilotMoveIdx + 1) % COPILOT_MOVES.length;
    this.autoDjScheduler.advanceMove();
    return this.nextMoveName;
  }

  extendBars(bars = 8) {
    this.extendedBars += bars;
    return this.extendedBars;
  }

  dropNow(onDone = null) {
    if (this._autoTransitioning) return false;
    const from = this.leadingDeck();
    const to = from === this.deckA ? this.deckB : this.deckA;
    if (!to.buffer) return false;
    this._autoTransitioning = true;
    const plan = this.autoDjScheduler.planBeat1Transition(from, to);
    if (from.analysis?.bpm && to.analysis?.bpm) {
      to.setSpeed(plan.targetSpeed);
      to.synced = true;
    }
    if (plan.viralGenreFlip !== "off") {
      this.setGenreFlip(plan.viralGenreFlip);
    }
    if (!to.playing) to.play(plan.startAtSec);
    const targetXf = to === this.deckB ? 1 : 0;
    const startXf = this.crossfader;
    const start = performance.now();
    const dur = plan.durationMs || 2400;
    const step = (now) => {
      const p = Math.min(1, (now - start) / dur);
      this.setCrossfader(startXf + (targetXf - startXf) * p);
      if (p < 1) {
        requestAnimationFrame(step);
      } else {
        from.pause();
        this.extendedBars = 0;
        this._autoTransitioning = false;
        onDone?.(from, to);
      }
    };
    requestAnimationFrame(step);
    return true;
  }

  logChapterIfRecording(deck) {
    if (!this.recording || !deck.title) return;
    const startedAtMs = Math.max(0, Math.round(performance.now() - this.recordStartMs));
    const prev = this.chapters[this.chapters.length - 1];
    if (prev && prev.title === deck.title) return;
    this.chapters.push({
      title: deck.title,
      artist: deck.artist,
      startedAtMs: this.chapters.length === 0 ? 0 : startedAtMs,
    });
  }

  applyMidiAction(action) {
    this.resume();
    const v = action.value;
    const bi = v * 2 - 1;
    switch (action.control) {
      case "PLAY_A": this.deckA.togglePlay(); break;
      case "PLAY_B": this.deckB.togglePlay(); break;
      case "CUE_A": this.deckA.cue(); break;
      case "CUE_B": this.deckB.cue(); break;
      case "SYNC_A": this.syncDeck("A"); break;
      case "SYNC_B": this.syncDeck("B"); break;
      case "CROSSFADER": this.setCrossfader(v); break;
      case "VOLUME_A": this.deckA.volume = v; this.applyCrossfader(); break;
      case "VOLUME_B": this.deckB.volume = v; this.applyCrossfader(); break;
      case "EQ_LOW_A": this.deckA.setEq("low", bi); break;
      case "EQ_MID_A": this.deckA.setEq("mid", bi); break;
      case "EQ_HIGH_A": this.deckA.setEq("high", bi); break;
      case "EQ_LOW_B": this.deckB.setEq("low", bi); break;
      case "EQ_MID_B": this.deckB.setEq("mid", bi); break;
      case "EQ_HIGH_B": this.deckB.setEq("high", bi); break;
      case "FILTER_A": this.deckA.setFilter(bi); break;
      case "FILTER_B": this.deckB.setFilter(bi); break;
      case "JOG_A": this.deckA.seek(this.deckA.currentTimeSec + action.relativeDelta * 1.5); break;
      case "JOG_B": this.deckB.seek(this.deckB.currentTimeSec + action.relativeDelta * 1.5); break;
      case "STEM_VOC_A": this.deckA.toggleStem("voc"); break;
      case "STEM_DRM_A": this.deckA.toggleStem("drm"); break;
      case "STEM_BAS_A": this.deckA.toggleStem("bas"); break;
      case "STEM_MEL_A": this.deckA.toggleStem("mel"); break;
      case "STEM_VOC_B": this.deckB.toggleStem("voc"); break;
      case "STEM_DRM_B": this.deckB.toggleStem("drm"); break;
      case "STEM_BAS_B": this.deckB.toggleStem("bas"); break;
      case "STEM_MEL_B": this.deckB.toggleStem("mel"); break;
      case "HOT_CUE_A_1": this.deckA.hotCue(0); break;
      case "HOT_CUE_A_2": this.deckA.hotCue(1); break;
      case "HOT_CUE_A_3": this.deckA.hotCue(2); break;
      case "HOT_CUE_A_4": this.deckA.hotCue(3); break;
      case "HOT_CUE_B_1": this.deckB.hotCue(0); break;
      case "HOT_CUE_B_2": this.deckB.hotCue(1); break;
      case "HOT_CUE_B_3": this.deckB.hotCue(2); break;
      case "HOT_CUE_B_4": this.deckB.hotCue(3); break;
    }
  }
}

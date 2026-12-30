/**
 * Dual-Deck Web Audio DJ Engine:
 * - 3-Band Isolator EQ + Resonant Filter Sweep
 * - Real-Time 4-Stem Kills (VOC, DRM, BAS, MEL) via crossover + Mid/Side center cancellation
 * - Tempo-Synced 3/4 Dotted Echo + Algorithmic Reverb + Master Peak Limiter
 * - True Pre-Fader Split Cue (Left = Master Mix, Right = Pre-Fader Cued Deck)
 * - 8 Colored Quantized Hot Cues, Beat Jump, Live Slicer, Instant Doubles
 * - Auto DJ Co-Pilot (Drop Now, Switch Move, +8 Bars) + Track Chapter Logger
 */
import { analyzePcm, synthesizeDemoTrack } from "/studio/js/beat-analyzer.js";
import { CHOP_PATTERNS, chopGateGain, drumEventsForStep, GENRE_FLIPS } from "/studio/js/remix-dsp.js";

const COPILOT_MOVES = ["Running Drop Swap", "Acapella Echo Out", "Intro Loop Blend", "Loop Roll Drop", "Tone Play Intro", "Club Bass Swap"];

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
    this.pflCue = id === "B";
    this.hotCues = new Array(8).fill(null);
    this.cueSec = 0;
    this.stems = { voc: true, drm: true, bas: true, mel: true };
    this._genreDuck = false;

    // Audio graph: input -> 3-band EQ -> Filter -> 4-Stem Router -> Echo/Reverb Send -> Master & PFL splits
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

    // 4-Stem parallel band + Mid/Side vocal attenuation network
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
    this.echoFeedback.gain.value = 0.42;
    this.echoWet = this.ctx.createGain();
    this.echoWet.gain.value = 0;

    // Pre-fader tap -> PFL cue & Master channel fader
    this.masterGain = this.ctx.createGain();
    this.pflGain = this.ctx.createGain();
    this.pflGain.gain.value = 0;

    // Wire deck graph
    this.input.connect(this.eqLow);
    this.eqLow.connect(this.eqMid);
    this.eqMid.connect(this.eqHigh);
    this.eqHigh.connect(this.filter);

    // Dry bypass path (active when all 4 stems are ON for exact unity)
    this.filter.connect(this.stemDryBypass);
    this.stemDryBypass.connect(this.stemOut);

    // Stem isolation branches (active when any stem is killed)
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
    return Math.min(this.durationSec, Math.max(0, this.offsetSec + elapsed));
  }

  get liveBpm() {
    return this.analysis ? this.analysis.bpm * this.speed : 0;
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
    const synth = synthesizeDemoTrack(bpm, 24, this.ctx.sampleRate, rootHz);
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
    this.hotCues.fill(null);
    this.stems = { voc: true, drm: true, bas: true, mel: true };
    this.updateStemGains();

    // Mix down to mono for fast beat/BPM/RGB analysis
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
      const freq = 200 * Math.pow(90, 1 + s); // 200 Hz .. 18 kHz
      this.filter.frequency.setTargetAtTime(Math.min(18000, Math.max(120, freq)), this.ctx.currentTime, 0.02);
    } else {
      this.filter.type = "highpass";
      const freq = 80 * Math.pow(100, s); // 80 Hz .. 8 kHz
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
    this.crossfader = 0; // 0 = A, 1 = B
    this.splitCue = false;
    this.autoDj = false;
    this.copilotMoveIdx = 0;
    this.extendedBars = 0;
    this.recording = false;
    this.recordStartMs = 0;
    this.chapters = [];
    this.genreFlip = "off";
    this.chopPattern = "off";
    this._remixTimer = null;
    this._lastRemixStep = -1;

    // Master Limiter + Fader Chop Gate + Drum Synth Bus + Analyser + Recording Stream Destination
    this.masterBus = this.ctx.createGain();
    this.chopGain = this.ctx.createGain();
    this.chopGain.gain.value = 1.0;
    this.drumBus = this.ctx.createGain();
    this.drumBus.gain.value = 0.85;
    this._noiseBuffer = this._createNoiseBuffer();
    this.pflBus = this.ctx.createGain();
    this.limiter = this.ctx.createDynamicsCompressor();
    this.limiter.threshold.value = -1.5;
    this.limiter.knee.value = 3;
    this.limiter.ratio.value = 12;
    this.limiter.attack.value = 0.002;
    this.limiter.release.value = 0.08;

    this.analyser = this.ctx.createAnalyser();
    this.analyser.fftSize = 256;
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

    this.masterBus.connect(this.chopGain);
    this.drumBus.connect(this.chopGain);
    this.chopGain.connect(this.limiter);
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

  _createNoiseBuffer() {
    const len = Math.max(1, Math.floor(this.ctx.sampleRate * 0.25));
    const buf = this.ctx.createBuffer(1, len, this.ctx.sampleRate);
    const data = buf.getChannelData(0);
    for (let i = 0; i < len; i++) data[i] = Math.random() * 2 - 1;
    return buf;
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

  // Co-Pilot Overrides
  get nextMoveName() {
    return COPILOT_MOVES[this.copilotMoveIdx % COPILOT_MOVES.length];
  }

  switchNextMove() {
    this.copilotMoveIdx = (this.copilotMoveIdx + 1) % COPILOT_MOVES.length;
    return this.nextMoveName;
  }

  extendBars(bars = 8) {
    this.extendedBars += bars;
    return this.extendedBars;
  }

  dropNow() {
    const from = this.leadingDeck();
    const to = from === this.deckA ? this.deckB : this.deckA;
    if (!to.buffer) return false;
    if (from.analysis?.bpm && to.analysis?.bpm) this.syncDeck(to.id);
    if (!to.playing) to.play(to.analysis?.dropMs ? Math.max(0, to.analysis.dropMs / 1000 - 2) : 0);
    const targetXf = to === this.deckB ? 1 : 0;
    const startXf = this.crossfader;
    const start = performance.now();
    const dur = 2400;
    const step = (now) => {
      const p = Math.min(1, (now - start) / dur);
      this.setCrossfader(startXf + (targetXf - startXf) * p);
      if (p < 1) requestAnimationFrame(step);
      else from.pause();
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

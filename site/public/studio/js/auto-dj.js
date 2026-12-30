/**
 * Pure, testable Continuous Auto DJ Engine & Queue Scheduler for Klipzu Web App:
 * - 5 DJ Personas (Club Resident, 3Style Battle, 90s/00s R&B, Pinoy Fiesta, Workout)
 * - 3 Mix Styles (Smooth, Skilled, Aggressive) + Viral Remix Mode
 * - Mix Length control (1 min, 2 min, Whole song) + Key Lock
 * - Live Up Next Queue (add, remove, reorder, playNext, popNext)
 * - Beat-1 synced transition planning
 */

export const DJ_PERSONAS = Object.freeze({
  club_resident: Object.freeze({
    id: "club_resident",
    label: "Club Resident",
    moves: Object.freeze(["Intro Loop Blend", "Club Bass Swap", "Running Drop Swap"]),
    defaultGenreFlip: "house",
    transitionBars: 8,
  }),
  threestyle: Object.freeze({
    id: "threestyle",
    label: "3Style Battle",
    moves: Object.freeze(["Tone Play Intro", "Loop Roll Drop", "Pro Scratch Slam"]),
    defaultGenreFlip: "jersey",
    transitionBars: 4,
  }),
  rnb_90s: Object.freeze({
    id: "rnb_90s",
    label: "90s/00s R&B",
    moves: Object.freeze(["Acapella Echo Out", "Intro Loop Blend", "Vocal Bridge Fade"]),
    defaultGenreFlip: "off",
    transitionBars: 8,
  }),
  pinoy_fiesta: Object.freeze({
    id: "pinoy_fiesta",
    label: "Pinoy Fiesta",
    moves: Object.freeze(["Budots Bounce Drop", "Running Drop Swap", "Loop Roll Drop"]),
    defaultGenreFlip: "budots",
    transitionBars: 4,
  }),
  workout: Object.freeze({
    id: "workout",
    label: "Workout",
    moves: Object.freeze(["Running Drop Swap", "Club Bass Swap", "Loop Roll Drop"]),
    defaultGenreFlip: "house",
    transitionBars: 4,
  }),
});

export const AUTO_DJ_STYLES = Object.freeze({
  smooth: Object.freeze({ id: "smooth", label: "Smooth", crossfadeMs: 4200, cutEarlySec: 12 }),
  skilled: Object.freeze({ id: "skilled", label: "Skilled", crossfadeMs: 2600, cutEarlySec: 8 }),
  aggressive: Object.freeze({ id: "aggressive", label: "Aggressive", crossfadeMs: 1400, cutEarlySec: 4 }),
});

export const MIX_LENGTHS = Object.freeze([
  Object.freeze({ sec: 60, label: "1 min" }),
  Object.freeze({ sec: 120, label: "2 min" }),
  Object.freeze({ sec: 0, label: "Whole song" }),
]);

export class AutoDjScheduler {
  constructor() {
    this.enabled = false;
    this.style = "skilled";
    this.viralRemixMode = false;
    this.persona = "club_resident";
    this.mixLengthSec = 60;
    this.keyLock = true;
    this.queue = [];
    this._nextId = 1;
    this._moveCursor = 0;
  }

  setEnabled(on) {
    this.enabled = Boolean(on);
    return this.enabled;
  }

  setStyle(styleKey) {
    if (styleKey in AUTO_DJ_STYLES) this.style = styleKey;
    return this.style;
  }

  setPersona(personaKey) {
    if (personaKey in DJ_PERSONAS) this.persona = personaKey;
    return this.persona;
  }

  setMixLength(sec) {
    const valid = MIX_LENGTHS.some((m) => m.sec === Number(sec));
    if (valid) this.mixLengthSec = Number(sec);
    return this.mixLengthSec;
  }

  setViralRemixMode(on) {
    this.viralRemixMode = Boolean(on);
    return this.viralRemixMode;
  }

  setKeyLock(on) {
    this.keyLock = Boolean(on);
    return this.keyLock;
  }

  addTrack(track) {
    if (!track) return null;
    const item = {
      id: track.id ?? this._nextId++,
      title: track.title || track.file?.name?.replace(/\.[^/.]+$/, "") || "Untitled Track",
      artist: track.artist || "Local Track",
      bpm: track.bpm || 128,
      camelotKey: track.camelotKey || "8A",
      file: track.file || null,
      demoSpec: track.demoSpec || null,
    };
    this.queue.push(item);
    return item;
  }

  removeTrack(id) {
    const idx = this.queue.findIndex((t) => t.id === id);
    if (idx < 0) return false;
    this.queue.splice(idx, 1);
    return true;
  }

  reorder(fromIdx, toIdx) {
    if (
      fromIdx < 0 ||
      toIdx < 0 ||
      fromIdx >= this.queue.length ||
      toIdx >= this.queue.length ||
      fromIdx === toIdx
    ) {
      return false;
    }
    const [moved] = this.queue.splice(fromIdx, 1);
    this.queue.splice(toIdx, 0, moved);
    return true;
  }

  playNext(id) {
    const idx = this.queue.findIndex((t) => t.id === id);
    if (idx <= 0) return false;
    return this.reorder(idx, 0);
  }

  popNext() {
    return this.queue.length > 0 ? this.queue.shift() : null;
  }

  clearQueue() {
    this.queue.length = 0;
  }

  chooseTransitionMove(overrideIndex = null) {
    const p = DJ_PERSONAS[this.persona] || DJ_PERSONAS.club_resident;
    const idx = overrideIndex !== null ? overrideIndex : this._moveCursor;
    return p.moves[((idx % p.moves.length) + p.moves.length) % p.moves.length];
  }

  advanceMove() {
    this._moveCursor++;
    return this.chooseTransitionMove();
  }

  /**
   * Computes the target mix-out timestamp (in seconds) snapped to Beat-1 of a bar.
   */
  computeMixPointSec(durationSec, analysis, extendedBars = 0) {
    const dur = Math.max(0, Number(durationSec) || 0);
    if (dur <= 4) return Math.max(0, dur - 1);
    const styleCfg = AUTO_DJ_STYLES[this.style] || AUTO_DJ_STYLES.skilled;
    const beatSec = analysis?.beatMs > 100 ? analysis.beatMs / 1000 : 60 / 128;
    const barSec = beatSec * 4;
    const offsetSec = (analysis?.beatOffsetMs || 0) / 1000;

    let rawPoint;
    if (this.mixLengthSec > 0 && dur > this.mixLengthSec + 4) {
      rawPoint = this.mixLengthSec;
    } else {
      rawPoint = Math.max(dur * 0.55, dur - styleCfg.cutEarlySec);
    }
    rawPoint = Math.min(dur - 2, rawPoint + extendedBars * barSec);

    // Snap cleanly to Beat-1 of the nearest bar
    const barsFromOffset = Math.max(1, Math.round((rawPoint - offsetSec) / barSec));
    const snapped = offsetSec + barsFromOffset * barSec;
    return Math.round(Math.min(dur - 1.5, Math.max(2, snapped)) * 100) / 100;
  }

  shouldTriggerTransition(currentTimeSec, durationSec, analysis, extendedBars = 0) {
    if (!this.enabled || durationSec <= 4) return false;
    const mixPoint = this.computeMixPointSec(durationSec, analysis, extendedBars);
    return currentTimeSec >= mixPoint;
  }

  /**
   * Plans a Beat-1 synced transition from `fromDeck` to `toDeck`.
   */
  planBeat1Transition(fromDeck, toDeck) {
    const styleCfg = AUTO_DJ_STYLES[this.style] || AUTO_DJ_STYLES.skilled;
    const personaCfg = DJ_PERSONAS[this.persona] || DJ_PERSONAS.club_resident;
    const fromBpm = fromDeck?.liveBpm || fromDeck?.analysis?.bpm || 128;
    const toBpm = toDeck?.analysis?.bpm || fromBpm;
    const ratio = Math.max(0.75, Math.min(1.35, fromBpm / Math.max(1, toBpm)));
    const toOffsetSec = (toDeck?.analysis?.beatOffsetMs || 0) / 1000;
    const toDropSec = (toDeck?.analysis?.dropMs || 0) / 1000;

    // Aggressive & 3Style jump closer to the drop; Smooth starts at Beat-1 intro
    let startAtSec = toOffsetSec;
    if (this.style === "aggressive" && toDropSec > 4) {
      const beatSec = (toDeck?.analysis?.beatMs || 468.75) / 1000;
      startAtSec = Math.max(toOffsetSec, toDropSec - beatSec * 8);
    }

    return {
      move: this.chooseTransitionMove(),
      startAtSec: Math.round(startAtSec * 100) / 100,
      targetSpeed: Math.round(ratio * 1000) / 1000,
      targetBpm: Math.round(toBpm * ratio * 10) / 10,
      durationMs: styleCfg.crossfadeMs,
      viralGenreFlip: this.viralRemixMode ? personaCfg.defaultGenreFlip : "off",
      keyLock: this.keyLock,
    };
  }
}

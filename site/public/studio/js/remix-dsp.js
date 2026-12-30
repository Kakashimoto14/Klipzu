/**
 * Pure deterministic PC Live Remixing & Mastering DSP module:
 * - Instant Genre Flip 16th-note drum & 808 pattern generator
 * - Click-free Fader Chop beat-phase gate gain curves
 * - Universal 10-Band Master EQ Presets with automatic negative preamp compensation
 * - Vinyl Scratch platter velocity-to-rate physics helper
 */

export const GENRE_FLIPS = Object.freeze({
  off: Object.freeze({ id: "off", label: "Off" }),
  budots: Object.freeze({ id: "budots", label: "Budots" }),
  dembow: Object.freeze({ id: "dembow", label: "Dembow" }),
  jersey: Object.freeze({ id: "jersey", label: "Jersey" }),
  house: Object.freeze({ id: "house", label: "House" }),
  trap808: Object.freeze({ id: "trap808", label: "Trap 808" }),
});

export const CHOP_PATTERNS = Object.freeze({
  off: Object.freeze({ id: "off", label: "Off" }),
  half: Object.freeze({ id: "half", label: "1/2" }),
  quarter: Object.freeze({ id: "quarter", label: "1/4" }),
  budots_offbeat: Object.freeze({ id: "budots_offbeat", label: "Budots Chop" }),
  triplet: Object.freeze({ id: "triplet", label: "Triplet" }),
});

export const EQ_BANDS = Object.freeze([32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]);

/**
 * 10-Band Fine-Tuned EQ Presets (dB per band: 32, 64, 125, 250, 500, 1k, 2k, 4k, 8k, 16k).
 * Tuned to avoid hollow "tin-can" midrange scooping and paired with automatic negative preamp.
 */
export const EQ_PRESETS = Object.freeze({
  flat: Object.freeze({ id: "flat", label: "Flat", gains: Object.freeze([0, 0, 0, 0, 0, 0, 0, 0, 0, 0]) }),
  club_sub: Object.freeze({ id: "club_sub", label: "Club Sub", gains: Object.freeze([4.5, 4.0, 2.2, 0.5, -0.5, 0.0, 1.0, 1.8, 2.2, 1.5]) }),
  rnb_smooth: Object.freeze({ id: "rnb_smooth", label: "R&B Smooth", gains: Object.freeze([2.8, 3.0, 1.8, 0.8, 0.2, 0.5, 1.4, 1.2, 1.8, 1.2]) }),
  vocal_clarity: Object.freeze({ id: "vocal_clarity", label: "Vocal Clarity", gains: Object.freeze([-1.0, -0.5, 0.0, 0.6, 1.5, 2.6, 3.2, 2.4, 1.2, 0.6]) }),
  hiphop_trap: Object.freeze({ id: "hiphop_trap", label: "Hip-Hop / Trap", gains: Object.freeze([5.0, 4.2, 2.0, -0.4, -0.6, 0.6, 1.6, 2.2, 2.5, 1.8]) }),
  edm_festival: Object.freeze({ id: "edm_festival", label: "EDM / Festival", gains: Object.freeze([4.0, 3.6, 1.6, -0.2, -0.6, 0.4, 1.8, 2.6, 3.0, 2.4]) }),
  rock_live: Object.freeze({ id: "rock_live", label: "Rock / Live", gains: Object.freeze([2.2, 1.8, 1.0, 0.4, 0.8, 1.4, 2.2, 2.6, 2.0, 1.4]) }),
  acoustic_warm: Object.freeze({ id: "acoustic_warm", label: "Acoustic / Warm", gains: Object.freeze([1.0, 1.6, 2.0, 1.4, 0.8, 0.6, 1.2, 1.6, 1.4, 0.8]) }),
  late_night: Object.freeze({ id: "late_night", label: "Late Night", gains: Object.freeze([1.8, 1.4, 0.8, 0.5, 0.6, 1.0, 0.8, 0.2, -0.6, -1.2]) }),
  phone_speaker: Object.freeze({ id: "phone_speaker", label: "Phone Speaker Boost", gains: Object.freeze([-1.5, 0.5, 2.4, 2.2, 1.6, 2.0, 2.8, 2.4, 1.6, 0.8]) }),
});

/**
 * Automatic negative preamp compensation so EQ boosts never clip the master bus.
 * Returns a dB value in [-12, 0].
 */
export function computeEqPreampDb(gainsDb) {
  if (!Array.isArray(gainsDb) || gainsDb.length === 0) return 0;
  let maxPos = 0;
  for (const g of gainsDb) {
    const v = Number(g) || 0;
    if (v > maxPos) maxPos = v;
  }
  if (maxPos <= 0) return 0;
  return Math.max(-12, Math.round(-maxPos * 0.85 * 100) / 100);
}

/**
 * Converts platter drag velocity (px/sec) into a smooth playback rate for vinyl scratching.
 * Clamped to [0.25, 2.4] for pitch-shifted forward/slowdown scrub in Web Audio.
 */
export function scratchPlaybackRate(velocityPxPerSec) {
  const v = Number(velocityPxPerSec) || 0;
  const rate = 1.0 + v / 380;
  return Math.max(0.25, Math.min(2.4, Math.round(rate * 100) / 100));
}

// 16-step velocity tables (0..1) per genre flip
const PATTERNS = {
  // Syncopated Pinoy Budots bounce kick + off-beat snare/chant hits
  budots: {
    kick:    [1.0, 0, 0, 0.85, 0, 0, 0.8, 0, 1.0, 0, 0, 0.85, 0, 0, 0.82, 0],
    snare:   [0, 0, 0.55, 0, 0.95, 0, 0, 0, 0, 0, 0.6, 0, 0.95, 0, 0, 0.5],
    hat:     [0, 0, 0.65, 0, 0, 0, 0.65, 0.35, 0, 0, 0.65, 0, 0, 0, 0.65, 0.4],
    bass808: [0.9, 0, 0, 0.72, 0, 0, 0.68, 0, 0.9, 0, 0, 0.72, 0, 0, 0.75, 0],
  },
  // Classic Reggaeton Dembow: boom-ch-boom-chick (kick 0,4,8,12; snare 3,6,11,14)
  dembow: {
    kick:    [1.0, 0, 0, 0, 1.0, 0, 0, 0, 1.0, 0, 0, 0, 1.0, 0, 0, 0],
    snare:   [0, 0, 0, 0.95, 0, 0, 0.88, 0, 0, 0, 0, 0.95, 0, 0, 0.88, 0],
    hat:     [0.35, 0, 0.55, 0, 0.35, 0, 0.55, 0, 0.35, 0, 0.55, 0, 0.35, 0, 0.55, 0],
    bass808: [0.85, 0, 0, 0, 0, 0, 0.55, 0, 0.85, 0, 0, 0, 0, 0, 0.55, 0],
  },
  // Jersey Club 1-2-3 triplet-feel bed (kick on 0,4,8,11,14)
  jersey: {
    kick:    [1.0, 0, 0, 0, 0.95, 0, 0, 0, 1.0, 0, 0, 0.92, 0, 0, 0.92, 0],
    snare:   [0, 0, 0, 0, 0.85, 0, 0, 0, 0, 0, 0, 0, 0.85, 0, 0, 0.45],
    hat:     [0, 0, 0.55, 0, 0, 0, 0.55, 0, 0, 0, 0.55, 0, 0, 0, 0.55, 0],
    bass808: [0.82, 0, 0, 0, 0, 0, 0, 0, 0.82, 0, 0, 0.72, 0, 0, 0.7, 0],
  },
  // 4-on-the-floor House (kick 0,4,8,12; clap 4,12; off-beat hat 2,6,10,14)
  house: {
    kick:    [1.0, 0, 0, 0, 1.0, 0, 0, 0, 1.0, 0, 0, 0, 1.0, 0, 0, 0],
    snare:   [0, 0, 0, 0, 0.95, 0, 0, 0, 0, 0, 0, 0, 0.95, 0, 0, 0],
    hat:     [0.25, 0, 0.85, 0, 0.25, 0, 0.85, 0, 0.25, 0, 0.85, 0, 0.25, 0, 0.85, 0],
    bass808: [0, 0, 0.65, 0, 0, 0, 0.65, 0, 0, 0, 0.65, 0, 0, 0, 0.65, 0],
  },
  // Half-time Trap 808 sub-bass + snare on 8 + rapid 16th hi-hat rolls
  trap808: {
    kick:    [1.0, 0, 0, 0, 0, 0, 0, 0.45, 0, 0, 0.88, 0, 0, 0, 0, 0],
    snare:   [0, 0, 0, 0, 0, 0, 0, 0, 1.0, 0, 0, 0, 0, 0, 0, 0],
    hat:     [0.75, 0.45, 0.7, 0.5, 0.75, 0.45, 0.7, 0.55, 0.75, 0.45, 0.7, 0.5, 0.85, 0.9, 0.92, 0.95],
    bass808: [1.0, 0, 0, 0, 0, 0, 0.7, 0, 0, 0, 0.92, 0, 0, 0, 0, 0],
  },
};

/**
 * Returns deterministic drum & 808 hit velocities (0..1) for a 16th-note step (0..15).
 */
export function drumEventsForStep(genreKey, step16) {
  const pat = PATTERNS[genreKey];
  if (!pat) return { kick: 0, snare: 0, hat: 0, bass808: 0 };
  const s = ((Math.floor(Number(step16) || 0) % 16) + 16) % 16;
  return {
    kick: pat.kick[s],
    snare: pat.snare[s],
    hat: pat.hat[s],
    bass808: pat.bass808[s],
  };
}

function smoothStep(edge0, edge1, x) {
  if (edge1 <= edge0) return x >= edge1 ? 1 : 0;
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

function smoothWindow(phase, start, end, ramp = 0.05) {
  if (phase < start || phase > end) return 0;
  const r = Math.min(ramp, (end - start) * 0.45);
  const up = smoothStep(start, start + r, phase);
  const down = 1 - smoothStep(end - r, end, phase);
  return Math.max(0, Math.min(1, Math.min(up, down)));
}

/**
 * Returns smooth, click-free gate gain (0..1) for a fractional beat phase (0..1).
 */
export function chopGateGain(patternKey, beatPhase) {
  if (!patternKey || patternKey === "off" || !(patternKey in CHOP_PATTERNS)) return 1.0;
  const raw = Number(beatPhase);
  const p = Number.isFinite(raw) ? ((raw % 1) + 1) % 1 : 0;

  if (patternKey === "half") {
    const sub = (p * 2) % 1;
    return smoothWindow(sub, 0.0, 0.55, 0.07);
  }
  if (patternKey === "quarter") {
    const sub = (p * 4) % 1;
    return smoothWindow(sub, 0.0, 0.52, 0.08);
  }
  if (patternKey === "triplet") {
    const sub = (p * 3) % 1;
    return smoothWindow(sub, 0.0, 0.55, 0.07);
  }
  if (patternKey === "budots_offbeat") {
    // Syncopated Pinoy Budots chop: short downbeat stab + longer off-beat bounce gate
    const w1 = smoothWindow(p, 0.0, 0.24, 0.04);
    const w2 = smoothWindow(p, 0.42, 0.84, 0.05);
    return Math.max(w1, w2);
  }
  return 1.0;
}

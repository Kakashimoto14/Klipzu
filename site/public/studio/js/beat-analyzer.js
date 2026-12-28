/**
 * Pure PCM Beatgrid, BPM, Beat-1 Kick Transient, Drop Detector, and RGB Waveform Extractor.
 * Zero browser-only dependencies so it runs identically in Web Audio and Node unit tests.
 */

export const MIN_BPM = 62;
export const MAX_BPM = 176;

/**
 * Analyzes mono or stereo Float32 PCM samples and returns:
 * { bpm, beatMs, beatOffsetMs, dropMs, beatSure, durationMs, beatsMs, waveform: { low, mid, high } }
 */
export function analyzePcm(samples, sampleRate, buckets = 320) {
  const total = samples.length;
  const durationMs = (total / sampleRate) * 1000;
  if (total < sampleRate * 1.5) {
    return {
      bpm: 120,
      beatMs: 500,
      beatOffsetMs: 0,
      dropMs: 0,
      beatSure: 0,
      durationMs,
      beatsMs: [],
      waveform: { low: new Float32Array(buckets), mid: new Float32Array(buckets), high: new Float32Array(buckets) },
    };
  }

  // 1. Sub-bass + onset energy envelope at 100 Hz (10 ms hop)
  const hop = Math.max(1, Math.round(sampleRate / 100));
  const envRate = sampleRate / hop;
  const envLen = Math.floor(total / hop);
  const onset = new Float32Array(envLen);
  const bassEnv = new Float32Array(envLen);
  const fullEnv = new Float32Array(envLen);

  // 1-pole LPF (~150 Hz) for kick isolation & ~2.5 kHz for mid/high split
  const lpLowA = 1 - Math.exp((-2 * Math.PI * 150) / sampleRate);
  const lpMidA = 1 - Math.exp((-2 * Math.PI * 2500) / sampleRate);
  let lpLow = 0;
  let lpMid = 0;
  let prevBass = 0;

  const waveLow = new Float32Array(buckets);
  const waveMid = new Float32Array(buckets);
  const waveHigh = new Float32Array(buckets);

  for (let frame = 0; frame < envLen; frame++) {
    const start = frame * hop;
    const end = Math.min(total, start + hop);
    let sumLow = 0;
    let sumMid = 0;
    let sumHigh = 0;
    let sumFull = 0;
    for (let i = start; i < end; i++) {
      const s = samples[i];
      lpLow += (s - lpLow) * lpLowA;
      lpMid += (s - lpMid) * lpMidA;
      const low = lpLow;
      const mid = lpMid - lpLow;
      const high = s - lpMid;
      sumLow += low * low;
      sumMid += mid * mid;
      sumHigh += high * high;
      sumFull += s * s;
    }
    const n = end - start;
    const rmsLow = Math.sqrt(sumLow / n);
    const rmsMid = Math.sqrt(sumMid / n);
    const rmsHigh = Math.sqrt(sumHigh / n);
    const rmsFull = Math.sqrt(sumFull / n);
    bassEnv[frame] = rmsLow;
    fullEnv[frame] = rmsFull;
    // Half-wave rectified bass + full flux highlights kick attacks cleanly
    const flux = Math.max(0, rmsLow - prevBass) * 1.4 + Math.max(0, rmsFull - prevBass * 0.6) * 0.4;
    onset[frame] = flux;
    prevBass = rmsLow;

    const b = Math.min(buckets - 1, Math.floor((frame / envLen) * buckets));
    if (rmsLow > waveLow[b]) waveLow[b] = rmsLow;
    if (rmsMid > waveMid[b]) waveMid[b] = rmsMid;
    if (rmsHigh > waveHigh[b]) waveHigh[b] = rmsHigh;
  }

  // Normalize waveform peaks to 0..1
  let peakMax = 0.001;
  for (let i = 0; i < buckets; i++) {
    const m = Math.max(waveLow[i], waveMid[i], waveHigh[i]);
    if (m > peakMax) peakMax = m;
  }
  for (let i = 0; i < buckets; i++) {
    waveLow[i] = Math.min(1, waveLow[i] / peakMax);
    waveMid[i] = Math.min(1, waveMid[i] / peakMax);
    waveHigh[i] = Math.min(1, waveHigh[i] / peakMax);
  }

  // 2. Autocorrelation on onset curve across MIN_BPM..MAX_BPM
  const minLag = Math.max(10, Math.floor((60 / MAX_BPM) * envRate));
  const maxLag = Math.min(Math.floor(envLen / 2), Math.ceil((60 / MIN_BPM) * envRate));
  let bestLag = Math.round((60 / 120) * envRate);
  let bestScore = 0;
  let meanScore = 0;
  let scoreCount = 0;

  const scores = new Float32Array(maxLag + 1);
  for (let lag = minLag; lag <= maxLag; lag++) {
    let sum = 0;
    const limit = envLen - lag;
    for (let i = 0; i < limit; i++) {
      sum += onset[i] * onset[i + lag];
    }
    // Slight perceptual tempo prior peaking around 115-130 BPM
    const bpmCand = (60 * envRate) / lag;
    const prior = 1 + 0.14 * Math.exp(-0.5 * ((bpmCand - 122) / 38) ** 2);
    const val = (sum / Math.max(1, limit)) * prior;
    scores[lag] = val;
    meanScore += val;
    scoreCount++;
    if (val > bestScore) {
      bestScore = val;
      bestLag = lag;
    }
  }

  // Parabolic interpolation around bestLag for sub-frame BPM precision
  let refinedLag = bestLag;
  if (bestLag > minLag && bestLag < maxLag) {
    const y0 = scores[bestLag - 1];
    const y1 = scores[bestLag];
    const y2 = scores[bestLag + 1];
    const denom = 2 * (y0 - 2 * y1 + y2);
    if (Math.abs(denom) > 1e-9) {
      refinedLag = bestLag + Math.max(-0.5, Math.min(0.5, (y0 - y2) / denom));
    }
  }

  const bpm = Math.round(((60 * envRate) / refinedLag) * 10) / 10;
  const beatMs = 60000 / bpm;
  const avg = scoreCount > 0 ? meanScore / scoreCount : 0;
  const beatSure = avg > 1e-7 ? Math.max(0, Math.min(1, (bestScore / avg - 1.0) / 3.0)) : 0;

  // 3. Snap Beat-1 phase offset to strongest sub-bass kick transient grid
  const periodFrames = (beatMs / 1000) * envRate;
  const phaseSteps = Math.max(8, Math.round(periodFrames));
  let bestPhase = 0;
  let bestPhaseScore = -1;
  for (let p = 0; p < phaseSteps; p++) {
    let acc = 0;
    let hits = 0;
    for (let pos = p; pos < envLen; pos += periodFrames) {
      const idx = Math.round(pos);
      if (idx >= 0 && idx < envLen) {
        acc += onset[idx] + bassEnv[idx] * 0.5;
        hits++;
      }
    }
    const sc = hits > 0 ? acc / hits : 0;
    if (sc > bestPhaseScore) {
      bestPhaseScore = sc;
      bestPhase = p;
    }
  }
  const beatOffsetMs = (bestPhase / envRate) * 1000;

  // 4. Build beat timestamps & find strongest Drop (energy step-up on a bar boundary)
  const beatsMs = [];
  for (let t = beatOffsetMs; t < durationMs; t += beatMs) {
    beatsMs.push(Math.round(t * 10) / 10);
  }

  let dropMs = beatOffsetMs;
  let bestDropScore = 0;
  const winFrames = Math.max(1, Math.round(periodFrames * 4)); // 1 bar
  for (let bIdx = 4; bIdx < beatsMs.length - 4; bIdx += 4) {
    const fCenter = Math.round((beatsMs[bIdx] / 1000) * envRate);
    let before = 0;
    let after = 0;
    for (let k = 0; k < winFrames; k++) {
      if (fCenter - k - 1 >= 0) before += bassEnv[fCenter - k - 1];
      if (fCenter + k < envLen) after += bassEnv[fCenter + k];
    }
    const lift = after / winFrames - before / winFrames;
    const absAfter = after / winFrames;
    const score = lift * 0.7 + absAfter * 0.3;
    if (score > bestDropScore) {
      bestDropScore = score;
      dropMs = beatsMs[bIdx];
    }
  }

  return {
    bpm,
    beatMs,
    beatOffsetMs: Math.round(beatOffsetMs * 10) / 10,
    dropMs: Math.round(dropMs * 10) / 10,
    beatSure: Math.round(beatSure * 100) / 100,
    durationMs: Math.round(durationMs),
    beatsMs,
    waveform: { low: waveLow, mid: waveMid, high: waveHigh },
  };
}

/**
 * Generates a punchy 128 BPM stereo demo house/club loop (16 bars = 30s) in Float32Array
 * so PC visitors can test 4-stems, Beat Sync, XY FX, and Auto Edit immediately without files.
 */
export function synthesizeDemoTrack(bpm = 128, durationSec = 16, sampleRate = 44100, rootHz = 110) {
  const frames = Math.floor(durationSec * sampleRate);
  const left = new Float32Array(frames);
  const right = new Float32Array(frames);
  const beatSamples = (60 / bpm) * sampleRate;

  for (let i = 0; i < frames; i++) {
    const beatPos = (i % beatSamples) / beatSamples;
    const beatIdx = Math.floor(i / beatSamples);
    const t = i / sampleRate;

    // 4-on-the-floor punchy kick
    const kickEnv = beatPos < 0.28 ? Math.exp(-beatPos * 16) : 0;
    const kickFreq = 48 + 115 * Math.exp(-beatPos * 28);
    const kick = Math.sin(2 * Math.PI * kickFreq * (beatPos * (60 / bpm))) * kickEnv * 0.62;

    // Off-beat open hi-hat
    const hatPos = ((i + beatSamples * 0.5) % beatSamples) / beatSamples;
    const hatEnv = hatPos < 0.14 ? Math.exp(-hatPos * 32) : 0;
    const noise = Math.sin(i * 12.9898) * 43758.5453;
    const hat = ((noise - Math.floor(noise)) * 2 - 1) * hatEnv * 0.18;

    // Warm bassline + wide chord stab (exercises Mid/Side stem kills cleanly)
    const noteMul = [1, 1, 1.189, 1.335][Math.floor(beatIdx / 4) % 4];
    const bassEnv = Math.exp(-beatPos * 4.5);
    const bass = Math.sin(2 * Math.PI * rootHz * noteMul * t) * bassEnv * 0.28;
    const lead = Math.sin(2 * Math.PI * rootHz * 4 * noteMul * t) * Math.exp(-beatPos * 7) * 0.16;
    const padL = Math.sin(2 * Math.PI * rootHz * 3 * noteMul * t) * 0.10;
    const padR = Math.sin(2 * Math.PI * rootHz * 3 * noteMul * t + 1.4) * 0.10;

    left[i] = Math.max(-0.95, Math.min(0.95, kick + bass + lead + hat + padL));
    right[i] = Math.max(-0.95, Math.min(0.95, kick + bass + lead - hat * 0.7 + padR));
  }
  return { left, right, sampleRate, bpm };
}

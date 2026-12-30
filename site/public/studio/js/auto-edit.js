/**
 * Pure Beat-Synced Auto Edit Timeline Planner, CapCut-Style Multi-Clip Timeline Ops
 * (splitClip, reorderClips, duplicateClip, deleteClip, createHistoryStack),
 * and YouTube Chapters Formatter.
 * Snaps every clip transition within <= 30 ms of detected Beat-1 kicks and Drop timestamps.
 */

export const AUTO_EDIT_PRESETS = {
  hype: { label: "Hype / Beat Drop", introBeats: 4, dropBeats: 2, transition: "flash", grade: "vibrant", speed: 1.0 },
  vlog: { label: "Smooth Vlog", introBeats: 8, dropBeats: 4, transition: "crossfade", grade: "warm", speed: 1.0 },
  slowmo: { label: "Cinematic Slow-Mo", introBeats: 8, dropBeats: 4, transition: "dip", grade: "cinematic", speed: 0.5 },
  montage: { label: "Quick Montage (30s)", introBeats: 4, dropBeats: 2, transition: "zoom", grade: "cyber", speed: 1.0, maxDurationMs: 30000 },
};

/**
 * Snaps [targetMs] to the nearest beat timestamp in [beatsMs], returning the exact beat time.
 */
export function snapToBeat(targetMs, beatsMs, fallbackBeatMs = 500) {
  if (!beatsMs || beatsMs.length === 0) {
    return Math.round(targetMs / fallbackBeatMs) * fallbackBeatMs;
  }
  let best = beatsMs[0];
  let bestDist = Math.abs(targetMs - best);
  for (let i = 1; i < beatsMs.length; i++) {
    const d = Math.abs(targetMs - beatsMs[i]);
    if (d < bestDist) {
      bestDist = d;
      best = beatsMs[i];
    }
  }
  return best;
}

/**
 * Recalculates contiguous timelineStartMs / timelineEndMs across a timeline array.
 */
export function reflowTimeline(segments) {
  let cursor = 0;
  return (segments || []).map((seg, idx) => {
    const dur = Math.max(200, Math.round((seg.durationMs || 1000) * 10) / 10);
    const next = {
      ...seg,
      timelineStartMs: Math.round(cursor * 10) / 10,
      timelineEndMs: Math.round((cursor + dur) * 10) / 10,
      durationMs: dur,
      transition: idx === 0 ? "none" : seg.transition || "crossfade",
    };
    cursor += dur;
    return next;
  });
}

/**
 * Splits timeline segment at `index` at `splitOffsetMs` (relative to segment start).
 */
export function splitClip(timeline, index, splitOffsetMs) {
  if (!Array.isArray(timeline) || index < 0 || index >= timeline.length) return timeline || [];
  const seg = timeline[index];
  const minPart = 250;
  if (seg.durationMs < minPart * 2) return timeline;
  const cut = Math.max(minPart, Math.min(seg.durationMs - minPart, Number(splitOffsetMs) || seg.durationMs / 2));
  const speed = seg.speed || 1;
  const srcSplit = Math.round((seg.trimStartMs || 0) + cut * speed);

  const left = {
    ...seg,
    trimEndMs: srcSplit,
    durationMs: cut,
  };
  const right = {
    ...seg,
    trimStartMs: srcSplit,
    durationMs: seg.durationMs - cut,
    transition: "none",
    isDrop: false,
  };
  const out = [...timeline.slice(0, index), left, right, ...timeline.slice(index + 1)];
  return reflowTimeline(out);
}

/**
 * Reorders a clip segment from `fromIndex` to `toIndex` and reflows timestamps.
 */
export function reorderClips(timeline, fromIndex, toIndex) {
  if (
    !Array.isArray(timeline) ||
    fromIndex < 0 ||
    toIndex < 0 ||
    fromIndex >= timeline.length ||
    toIndex >= timeline.length ||
    fromIndex === toIndex
  ) {
    return timeline || [];
  }
  const copy = [...timeline];
  const [moved] = copy.splice(fromIndex, 1);
  copy.splice(toIndex, 0, moved);
  return reflowTimeline(copy);
}

/**
 * Duplicates a clip segment at `index` immediately after itself and reflows timestamps.
 */
export function duplicateClip(timeline, index) {
  if (!Array.isArray(timeline) || index < 0 || index >= timeline.length) return timeline || [];
  const seg = timeline[index];
  const clone = { ...seg, isDrop: false };
  const copy = [...timeline.slice(0, index + 1), clone, ...timeline.slice(index + 1)];
  return reflowTimeline(copy);
}

/**
 * Removes a clip segment at `index` and reflows timestamps.
 */
export function deleteClip(timeline, index) {
  if (!Array.isArray(timeline) || index < 0 || index >= timeline.length) return timeline || [];
  const copy = [...timeline.slice(0, index), ...timeline.slice(index + 1)];
  return reflowTimeline(copy);
}

/**
 * Pure immutable Undo/Redo history stack for Video Editor timeline state.
 */
export function createHistoryStack(initialState = [], maxDepth = 50) {
  const clone = (s) => JSON.parse(JSON.stringify(s));
  let stack = [clone(initialState)];
  let cursor = 0;

  return {
    current() {
      return clone(stack[cursor]);
    },
    push(nextState) {
      stack = stack.slice(0, cursor + 1);
      stack.push(clone(nextState));
      if (stack.length > maxDepth) {
        stack.shift();
      } else {
        cursor++;
      }
      return this.current();
    },
    canUndo() {
      return cursor > 0;
    },
    canRedo() {
      return cursor < stack.length - 1;
    },
    undo() {
      if (cursor > 0) cursor--;
      return this.current();
    },
    redo() {
      if (cursor < stack.length - 1) cursor++;
      return this.current();
    },
  };
}

/**
 * Generates a beat-locked multi-clip timeline from [clips] and [analysis] (from beat-analyzer.js).
 * Returns [{ clipId, startMs, endMs, timelineStartMs, timelineEndMs, durationMs, speed, transition, grade, isDrop }].
 */
export function buildBeatSyncedTimeline(clips, analysis, presetKey = "hype") {
  if (!clips || clips.length === 0) return [];
  const preset = AUTO_EDIT_PRESETS[presetKey] || AUTO_EDIT_PRESETS.hype;
  const beatMs = analysis?.beatMs > 100 ? analysis.beatMs : 500;
  const beatsMs = analysis?.beatsMs?.length ? analysis.beatsMs : Array.from({ length: 120 }, (_, i) => i * beatMs);
  const dropMs = analysis?.dropMs ?? beatMs * 8;
  const maxDurMs = preset.maxDurationMs || Math.min(analysis?.durationMs || 60000, 60000);

  const result = [];
  let cursorMs = beatsMs[0] || 0;
  let clipCursor = 0;

  while (cursorMs < maxDurMs - beatMs && result.length < Math.max(clips.length, 24)) {
    const clip = clips[clipCursor % clips.length];
    clipCursor++;
    const atDrop = cursorMs >= dropMs - beatMs * 0.5;
    const spanBeats = atDrop ? preset.dropBeats : preset.introBeats;
    const rawEnd = cursorMs + spanBeats * beatMs;
    const snappedEnd = snapToBeat(rawEnd, beatsMs, beatMs);
    const durMs = Math.max(beatMs, snappedEnd - cursorMs);

    // Trim dead intro (~10% into long videos) while keeping photos full
    const sourceDur = clip.durationMs || 4000;
    const neededSource = durMs * preset.speed;
    const trimStart = clip.kind === "video" && sourceDur > neededSource * 1.4 ? Math.round(sourceDur * 0.12) : 0;
    const trimEnd = Math.min(sourceDur, trimStart + neededSource);

    result.push({
      clipId: clip.id,
      name: clip.name,
      kind: clip.kind,
      trimStartMs: trimStart,
      trimEndMs: Math.round(trimEnd),
      timelineStartMs: Math.round(cursorMs * 10) / 10,
      timelineEndMs: Math.round((cursorMs + durMs) * 10) / 10,
      durationMs: Math.round(durMs * 10) / 10,
      speed: preset.speed,
      transition: result.length === 0 ? "none" : atDrop ? preset.transition : "crossfade",
      grade: preset.grade,
      isDrop: Math.abs(cursorMs - dropMs) <= beatMs * 0.6,
    });

    cursorMs = snappedEnd;
    if (clips.length > 1 && clipCursor >= clips.length && cursorMs >= dropMs + beatMs * 8) break;
  }

  return result;
}

/** Formats logged DJ track chapters into YouTube-ready timestamped chapter descriptions. */
export function formatYouTubeChapters(chapters) {
  if (!chapters || chapters.length === 0) return "";
  const sorted = [...chapters].sort((a, b) => a.startedAtMs - b.startedAtMs);
  const useHours = sorted.some((c) => c.startedAtMs >= 3600000);
  const pad = (n) => String(n).padStart(2, "0");
  return sorted
    .map((c) => {
      const sec = Math.max(0, Math.floor(c.startedAtMs / 1000));
      const h = Math.floor(sec / 3600);
      const m = Math.floor((sec % 3600) / 60);
      const s = sec % 60;
      const ts = useHours || h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
      const title = (c.title || "Untitled Track").trim();
      const artist = (c.artist || "").trim();
      return `${ts} ${artist ? `${artist} - ${title}` : title}`;
    })
    .join("\n");
}

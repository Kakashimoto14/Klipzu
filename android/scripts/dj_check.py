"""Songs for the DJ Studio smoke test, and a check of the mix it records (CI only).

  dj_check.py make DIR     write smoke-a.wav (128 BPM, 1 kHz blips) and smoke-b.wav (120 BPM, 2.5 kHz blips)
  dj_check.py check FILE   both songs are in the recording, and their beats fall together while they overlap
  dj_check.py sound FILE   the recording has no holes
"""
import subprocess, sys, wave
import numpy as np

RATE = 44_100
A, B = 1_000, 2_500


def make(folder):
    import os
    os.makedirs(folder, exist_ok=True)
    for name, bpm, tone, first in (("smoke-a", 128, A, 0.10), ("smoke-b", 120, B, 0.23)):
        t = np.arange(RATE * 90) / RATE
        since = (t - first) % (60 / bpm)
        x = 0.5 * np.sin(2 * np.pi * 55 * since) * np.exp(-18 * since) + 0.3 * np.sin(2 * np.pi * tone * since) * np.exp(-40 * since)
        with wave.open(f"{folder}/{name}.wav", "wb") as w:
            w.setparams((2, 2, RATE, 0, "NONE", ""))
            w.writeframes((np.repeat(x[:, None], 2, 1) * 32767).astype("<i2").tobytes())


def beats(x, tone):
    """When the blips of one song start, in seconds."""
    t = np.arange(len(x)) / RATE
    soft = np.hanning(442) / np.hanning(442).sum()
    level = np.abs(np.convolve(x * np.exp(-2j * np.pi * tone * t), soft, "same"))
    top = np.percentile(level, 99)
    if top < 0.02:
        return np.array([])
    on = level > top * 0.35
    starts = np.flatnonzero(on[1:] & ~on[:-1]) / RATE
    return starts[np.insert(np.diff(starts) > 0.2, 0, True)] if len(starts) else starts


def read(path):
    import imageio_ffmpeg
    raw = subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-loglevel", "error", "-i", path, "-ac", "1", "-ar", str(RATE), "-f", "s16le", "-"], capture_output=True, check=True).stdout
    return np.frombuffer(raw, "<i2") / 32768


def sound(path):
    x = read(path)
    loud = np.sqrt([np.mean(p ** 2) for p in np.array_split(x, max(1, len(x) // RATE))])
    print(f"recorded {len(x) / RATE:.1f} s, loudness of each second:", " ".join(f"{20 * np.log10(v + 1e-6):.0f}" for v in loud))
    if len(loud) < 20 or np.mean(loud[1:-1] < 0.003) > 0.1:
        sys.exit("the recording has holes")


def check(path):
    x = read(path)
    a, b = beats(x, A), beats(x, B)
    print(f"recorded {len(x) / RATE:.1f} s, {len(a)} beats of A, {len(b)} beats of B, loudest {np.abs(x).max():.2f}")
    if len(x) < RATE * 25 or len(a) < 20 or len(b) < 20:
        sys.exit("the recording misses a song")
    both = [(t, min(b - t, key=abs)) for t in a if b[0] <= t <= b[-1]]
    print("B after A, in ms:", " ".join(f"{t:.0f}s:{d * 1000:+.0f}" for t, d in both[::3]))
    length = lambda v: np.median(np.diff(v)) * 1000
    want = 60_000 / 128
    # Later it goes back to its own tempo, bit by bit.
    after = b[(b > a[-1] + 1) & (b < a[-1] + 8)]
    if len(after) < 10:
        sys.exit("the second song stops with the first")
    print(f"a beat should last {want:.1f} ms: A {length(a):.1f}, B {length(b):.1f}, B after the mix {length(after):.1f}")
    if any(abs(length(v) / want - 1) > 0.01 for v in (a, after)):
        sys.exit("the tempo is wrong")
    late = [abs(d) for t, d in both[len(both) // 2:]]
    if not late or np.median(late) > 0.045:
        sys.exit("the beats don't fall together")


{"make": make, "check": check, "sound": sound}[sys.argv[1]](sys.argv[2])

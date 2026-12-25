"""Runs Watermark Studio's real ffmpeg argument lists (written by StudioTest) on a sample video and
checks every result: it plays, it is upright at the expected size, it is as long as the original,
the sound is still there and in sync, and the frame rate is kept.

  python3 studio_ffmpeg_check.py ARGS_DIR

The phone's ffmpeg is a different build from CI's, so this proves the arguments and filter graphs,
not the phone's encoder. Exit code 1 on any failure.
"""
import json, os, subprocess, sys, tempfile

args_dir = sys.argv[1]
cases_file = os.path.join(args_dir, "cases.tsv")
if not os.path.exists(cases_file):
    sys.exit(f"No {cases_file}: StudioTest didn't write its cases (is STUDIO_ARGS_DIR set?)")
work = tempfile.mkdtemp(prefix="studio-")
FF = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error"]


def run(cmd):
    p = subprocess.run(cmd, capture_output=True, text=True)
    if p.returncode != 0:
        raise RuntimeError(f"{' '.join(cmd)}\n{p.stderr[-1500:]}")
    return p.stdout


def probe(path):
    return json.loads(run(["ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", path]))


def rotation(stream):
    for sd in stream.get("side_data_list", []):
        if "rotation" in sd:
            return int(round(float(sd["rotation"]))) % 360
    return int(stream.get("tags", {}).get("rotate", 0)) % 360


def shown_size(stream):
    w, h = stream["width"], stream["height"]
    return (h, w) if rotation(stream) in (90, 270) else (w, h)


# A 3 s, 30 fps, 640x360 video with a 440 Hz tone, stored with a 90° display rotation (like a phone video).
base = os.path.join(work, "base.mp4")
src = os.path.join(work, "in.mp4")
run(FF + ["-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30:duration=3", "-f", "lavfi", "-i", "sine=frequency=440:duration=3",
          "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", base])
run(FF + ["-display_rotation", "90", "-i", base, "-c", "copy", src])
mark = os.path.join(work, "mark.png")
run(FF + ["-f", "lavfi", "-i", "color=red:size=64x32", "-frames:v", "1", mark])
info = probe(src)
vin = next(s for s in info["streams"] if s["codec_type"] == "video")
assert shown_size(vin) == (360, 640), f"sample should show as 360x640, is {shown_size(vin)}"
in_dur = float(info["format"]["duration"])

cases = [line.rstrip("\n").split("\t") for line in open(cases_file) if line.strip()]
frame = os.path.join(work, "frame.jpg")
fails = []
# The frame first: the preview cases use it.
for name, ew, eh, joined in sorted(cases, key=lambda c: c[0] != "frame"):
    out = os.path.join(work, f"{name}.{'jpg' if name == 'frame' or name.endswith('-preview') else 'mp4'}")
    args = [a.replace("{IN}", src).replace("{OUT}", out).replace("{MARK}", mark).replace("{FRAME}", frame) for a in joined.split("\x1f")]
    try:
        run(FF + args)
        if name == "frame":
            os.replace(out, frame)
            out = frame
        if name == "sample":  # raw rgb24 pixels, which ffprobe can't read
            if os.path.getsize(out) != int(ew) * int(eh) * 3:
                raise AssertionError(f"{os.path.getsize(out)} bytes, expected {ew}x{eh} rgb24")
            print(f"ok   {name}: {ew}x{eh} raw pixels")
            continue
        p = probe(out)
        v = next(s for s in p["streams"] if s["codec_type"] == "video")
        if name == "frame" or name.endswith("-preview"):
            size = (v["width"], v["height"])
            if name == "frame" and size != (360, 640):
                raise AssertionError(f"frame should be upright 360x640, is {size}")
            print(f"ok   {name}: {size[0]}x{size[1]} image")
            continue
        a = [s for s in p["streams"] if s["codec_type"] == "audio"]
        size = shown_size(v)
        if size != (int(ew), int(eh)):
            raise AssertionError(f"shows as {size}, expected {(int(ew), int(eh))} (rotation {rotation(v)})")
        dur = float(p["format"]["duration"])
        if abs(dur - in_dur) > 0.15:
            raise AssertionError(f"lasts {dur:.2f}s, original {in_dur:.2f}s")
        if v.get("avg_frame_rate") not in ("30/1", "30000/1000"):
            raise AssertionError(f"frame rate {v.get('avg_frame_rate')}, expected 30/1")
        if not a:
            raise AssertionError("the sound is missing")
        vs, as_ = float(v.get("start_time", 0)), float(a[0].get("start_time", 0))
        vd, ad = float(v.get("duration", dur)), float(a[0].get("duration", dur))
        if abs(vs - as_) > 0.05 or abs(vd - ad) > 0.1:
            raise AssertionError(f"sound out of step: video {vs:.3f}+{vd:.3f}s, sound {as_:.3f}+{ad:.3f}s")
        print(f"ok   {name}: {size[0]}x{size[1]}, {dur:.2f}s, {v['codec_name']} + {a[0]['codec_name']}, in sync")
    except Exception as e:  # noqa: BLE001 - report every case
        fails.append(name)
        print(f"FAIL {name}: {e}")

if fails:
    sys.exit(f"{len(fails)} Watermark Studio case(s) failed: {', '.join(fails)}")
print(f"All {len(cases)} Watermark Studio ffmpeg cases passed")

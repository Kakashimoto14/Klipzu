"""Tiny UI driver for the emulator smoke test (CI only).

  ui.py texts            print every text on screen
  ui.py tap TEXT         tap the first element whose text starts with TEXT (scrolls to find it)
  ui.py drag TEXT DX DY  drag the first element whose text starts with TEXT slowly by DX, DY pixels
  ui.py wait TEXT SECS   wait until TEXT is on screen; exit 1 if it never shows
  ui.py shot NAME        print a small JPEG screenshot as base64 between markers
"""
import base64, io, re, subprocess, sys, time
import xml.etree.ElementTree as ET


def adb(*args, binary=False):
    out = subprocess.run(["adb", *args], capture_output=True, timeout=60).stdout
    return out if binary else out.decode(errors="replace")


def nodes(_retry=3):
    found = _dump()
    # The emulator sometimes shows "<System app> isn't responding" over everything. Dismiss it.
    if _retry and any("isn't responding" in n[0] for n in found):
        wait = next((n for n in found if n[0] in ("Wait", "Close app")), None)
        if wait:
            adb("shell", "input", "tap", str(wait[1]), str(wait[2]))
            print("dismissed a system 'isn't responding' dialog")
            time.sleep(2)
            return nodes(_retry - 1)
    return found


def _dump():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        root = ET.fromstring(xml[xml.find("<?xml"):] if "<?xml" in xml else xml)
    except ET.ParseError:
        return []
    found = []
    for n in root.iter("node"):
        label = n.get("text") or n.get("content-desc") or ""
        if label.strip():
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "[0,0][0,0]")))
            found.append((label.strip(), (x1 + x2) // 2, (y1 + y2) // 2))
    return found


def find(text):
    return next((n for n in nodes() if n[0].startswith(text)), None)


def main():
    cmd = sys.argv[1]
    if cmd == "texts":
        print(" | ".join(n[0] for n in nodes()))
    elif cmd == "tap":
        for _ in range(6):
            n = find(sys.argv[2])
            if n:
                adb("shell", "input", "tap", str(n[1]), str(n[2]))
                print(f"tapped {n[0]!r}")
                return
            adb("shell", "input", "swipe", "540", "1850", "540", "1050", "300")
            time.sleep(1)
        print(f"not found: {sys.argv[2]!r}")
        sys.exit(1)
    elif cmd == "drag":
        n = find(sys.argv[2])
        if not n:
            print(f"not found: {sys.argv[2]!r}")
            sys.exit(1)
        adb("shell", "input", "swipe", str(n[1]), str(n[2]), str(n[1] + int(sys.argv[3])), str(n[2] + int(sys.argv[4])), "900")
        print(f"dragged {n[0]!r}")
    elif cmd == "wait":
        end = time.time() + float(sys.argv[3])
        while time.time() < end:
            if find(sys.argv[2]):
                print(f"saw {sys.argv[2]!r}")
                return
            time.sleep(3)
        print(f"timed out waiting for {sys.argv[2]!r}")
        sys.exit(1)
    elif cmd == "shot":
        from PIL import Image
        try:
            png = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=15).stdout
            if not png:
                print(f"shot {sys.argv[2]} skipped (empty screencap)")
                return
            img = Image.open(io.BytesIO(png)).convert("RGB")
        except Exception as e:
            print(f"shot {sys.argv[2]} skipped ({e})")
            return
        img.thumbnail((432, 960))
        buf = io.BytesIO()
        img.save(buf, "JPEG", quality=70)
        print(f"===SHOT {sys.argv[2]} BEGIN===")
        print(base64.b64encode(buf.getvalue()).decode())
        print(f"===SHOT {sys.argv[2]} END===")


main()

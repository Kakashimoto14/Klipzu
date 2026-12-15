#!/usr/bin/env bash
# Emulator smoke test: install, open, share links, download, and check nothing crashes.
set -u
PKG=com.klipzu.app
UI="python3 android/scripts/ui.py"
fail=0

# Let the freshly booted emulator settle so system apps don't throw "isn't responding" dialogs.
sleep 45
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
adb logcat -c
adb install -r dist/klipzu-*-x86_64.apk || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell am start -W -n $PKG/.ui.MainActivity
$UI wait "Get download" 90 || fail=1
sleep 8
echo "--- home screen:"; $UI texts; $UI shot home

try_link() {
  local name=$1 url=$2 button=$3
  echo "=== $name: $url"
  adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "$url" -n $PKG/.ui.MainActivity
  if $UI wait "$button" 120; then
    $UI shot "$name-preview"
    $UI tap "$button"
    sleep 3
    $UI tap "Downloads"
    for i in $(seq 1 40); do
      t=$($UI texts)
      if echo "$t" | grep -qE "Saved|Open|failed|Retry|Couldn"; then break; fi
      sleep 5
    done
    echo "--- downloads screen:"; $UI texts; $UI shot "$name-downloads"
    $UI tap "Home"
  else
    echo "--- no preview for $name:"; $UI texts; $UI shot "$name-error"
  fi
}

try_link youtube "https://www.youtube.com/watch?v=jNQXAC9IVRw" "Download video"
try_link direct "https://test-videos.co.uk/vids/bigbuckbunny/mp4/h264/360/Big_Buck_Bunny_360_10s_1MB.mp4" "Download video"
try_link soundcloud "https://soundcloud.com/forss/flickermood" "Download audio"

$UI tap "Settings"; sleep 3; echo "--- settings:"; $UI texts; $UI shot settings

echo "--- saved files:"
adb shell ls -la /sdcard/Movies/Klipzu /sdcard/Music/Klipzu /sdcard/Pictures/Klipzu 2>&1

echo "--- app log:"
adb logcat -d | grep -iE "klipzu|youtubedl|AndroidRuntime|FATAL" | tail -150
if adb logcat -d | grep -q "FATAL EXCEPTION"; then echo "App crashed"; fail=1; fi
adb shell pidof $PKG >/dev/null || { echo "App is not running"; fail=1; }
exit $fail

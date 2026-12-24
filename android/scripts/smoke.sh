#!/usr/bin/env bash
# Emulator smoke test: install, open, share links, download, and check nothing crashes.
set -u
PKG=com.klipzu.app
UI="python3 android/scripts/ui.py"
fail=0

adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
adb logcat -c
adb install -r dist/klipzu-*-x86_64.apk || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell am start -W -n $PKG/.ui.MainActivity
$UI wait "Paste" 60 || fail=1
sleep 8
echo "--- home screen:"; $UI texts; $UI shot home

try_link() {
  local name=$1 url=$2 button=$3
  echo "=== $name: $url"
  adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "$url" -n $PKG/.ui.MainActivity
  if $UI wait "$button" 60; then
    $UI shot "$name-preview"
    $UI tap "$button"
    sleep 3
    $UI tap "Downloads"
    for i in $(seq 1 20); do
      t=$($UI texts)
      if echo "$t" | grep -qE "Saved|Open|failed|Retry|Couldn"; then break; fi
      sleep 3
    done
    echo "--- downloads screen:"; $UI texts; $UI shot "$name-downloads"
    $UI tap "Home"
  else
    echo "--- no preview for $name:"; $UI texts; $UI shot "$name-error"
  fi
}

# YouTube is skipped: it always blocks GitHub's servers, so it only proves that on a real phone.
try_link direct "https://test-videos.co.uk/vids/bigbuckbunny/mp4/h264/360/Big_Buck_Bunny_360_10s_1MB.mp4" "Download video"
try_link soundcloud "https://soundcloud.com/forss/flickermood" "Download audio"

$UI tap "Settings"; sleep 3; echo "--- settings:"; $UI texts; $UI shot settings

# 1.2 tools open from Settings > Tools without crashing.
# Settings now uses a category selector instead of showing every category in one long page.
if $UI tap "All"; then
  if $UI tap "Tools"; then
    sleep 2
  else
    echo "Could not open the Settings Tools category"; $UI texts; fail=1
  fi
else
  echo "Could not open the Settings category selector"; $UI texts; fail=1
fi
if $UI tap "Audio mixer"; then
  if $UI wait "Presets" 20; then echo "--- mixer:"; $UI texts; $UI shot mixer; else echo "Audio mixer didn't open"; $UI texts; fail=1; fi
  adb shell input keyevent KEYCODE_BACK; sleep 2
else echo "No Audio mixer entry in Settings"; fail=1; fi
if $UI tap "Watermark Studio"; then
  if $UI wait "Choose a photo or video" 20; then echo "--- studio:"; $UI texts; $UI shot studio; else echo "Watermark Studio didn't open"; $UI texts; fail=1; fi
  adb shell input keyevent KEYCODE_BACK; sleep 2
else echo "No Watermark Studio entry in Settings"; fail=1; fi

# Screens that only Klipzu itself may open. The emulator lets root start them directly.
adb root >/dev/null; sleep 3; adb wait-for-device
# open_screen NAME TEXT-TO-WAIT-FOR am-arguments...
open_screen() {
  local name=$1 expect=$2; shift 2
  adb shell am start -W "$@"
  if $UI wait "$expect" 40; then echo "--- $name:"; t=$($UI texts); echo "$t"; $UI shot "$name"
    if echo "$t" | grep -qE "can't open this photo|Can't play"; then echo "$name couldn't show the file"; fail=1; fi
  else echo "$name didn't open"; $UI texts; $UI shot "$name"; fail=1; fi
  adb shell input keyevent KEYCODE_BACK; sleep 2
}
open_screen browser "Browser menu" -n $PKG/.ui.browser.BrowserActivity
open_screen dj "Auto-Mix" -n $PKG/.dj.DjStudioActivity

# DJ Studio for real: two made-up songs at 128 and 120 BPM, mixed together in time and recorded.
dj_mix() {
  local dj="python3 android/scripts/dj_check.py"
  $dj make /tmp/dj || return 1
  adb shell mkdir -p /sdcard/Music
  adb push /tmp/dj/smoke-a.wav /tmp/dj/smoke-b.wav /sdcard/Music/ >/dev/null
  adb shell pm grant $PKG android.permission.READ_MEDIA_AUDIO
  adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 3
  local id; id=$(adb shell content query --uri content://media/external/audio/media --projection _id:_display_name | sed -n 's/.*_id=\([0-9]*\), _display_name=smoke-a.*/\1/p' | tail -1)
  adb shell am start -W -n $PKG/.dj.DjStudioActivity -d "content://media/external/audio/media/$id" --es mime audio/wav --es title "Smoke\ A"
  $UI wait "128.0" 60 || { $UI texts; return 1; }
  $UI tap "Tap to choose" && $UI wait "smoke-b" 20 && $UI tap "smoke-b" && $UI wait "120.0" 60 || { $UI texts; $UI shot dj-pick; return 1; }
  $UI tap "Auto DJ" && $UI tap "64" || return 1
  $UI tap "REC" && $UI tap "Play" && sleep 5 && $UI tap "Auto-Mix" || { $UI texts; return 1; }
  sleep 12; $UI shot dj-mixing; sleep 24
  adb exec-out screencap -p >/dev/null
  echo "--- after the mix:"; $UI texts
  $UI tap "Stop recording" || $UI tap "0:" || return 1
  sleep 6
  local mix; mix=$(adb shell "ls -t /sdcard/Music/Klipzu/ | grep 'DJ Mix' | head -1" | tr -d '\r')
  adb pull "/sdcard/Music/Klipzu/$mix" /tmp/dj/mix.m4a || return 1
  adb logcat -d -s KlipzuDj | sed 's/.*KlipzuDj: //'
  $dj check /tmp/dj/mix.m4a
}
if dj_mix; then echo "DJ mix is fine"; else echo "DJ mix failed"; $UI shot dj-failed; fail=1; fi
adb shell am force-stop $PKG; sleep 2
open_screen watch "Smoke video" -n $PKG/.watch.WatchActivity --es watch_item \
  "'{\"id\":\"aqz-KE-bpKQ\",\"title\":\"Smoke video\",\"url\":\"https://www.youtube.com/watch?v=aqz-KE-bpKQ\",\"thumbnail\":\"\"}'"
# The video downloaded above, and a photo (a screenshot of the phone), opened the way another app would.
adb shell "mkdir -p /sdcard/Pictures && screencap -p /sdcard/Pictures/smoke.png"
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 3
media_id() { adb shell content query --uri "content://media/external/$1/media" --projection _id | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | tail -1; }
video_id=$(media_id video); photo_id=$(media_id images)
open_screen player "Back" -a android.intent.action.VIEW -t video/mp4 -d "content://media/external/video/media/$video_id" --grant-read-uri-permission -n $PKG/.player.PlayerActivity
adb shell pm grant $PKG android.permission.READ_MEDIA_IMAGES
open_screen viewer "Back" -a android.intent.action.VIEW -t image/png -d "content://media/external/images/media/$photo_id" --grant-read-uri-permission -n $PKG/.viewer.MediaViewerActivity
adb shell am start -W -n $PKG/.ui.MainActivity

echo "--- saved files:"
adb shell ls -la /sdcard/Movies/Klipzu /sdcard/Music/Klipzu /sdcard/Pictures/Klipzu 2>&1

echo "--- app log:"
adb logcat -d | grep -iE "klipzu|youtubedl|AndroidRuntime|FATAL" | tail -150
if adb logcat -d | grep -q "FATAL EXCEPTION"; then echo "App crashed"; fail=1; fi
adb shell pidof $PKG >/dev/null || { echo "App is not running"; fail=1; }
exit $fail

#!/usr/bin/env bash
# Emulator smoke test: install, open, share links, download, and check nothing crashes.
# smoke.sh [app|mix|live] runs one part of it, so the parts can run next to each other; without a word, all of it.
set -u
PART=${1:-all}
part() { [ "$PART" = all ] || [ "$PART" = "$1" ]; }
PKG=com.klipzu.app
UI="python3 android/scripts/ui.py"
fail=0

adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
# Android's own tip about full screen would cover the video player.
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
apk=$(ls dist/klipzu-*-x86_64.apk | head -1)
echo "Installing signed release APK: $apk"
adb install -r "$apk" || { echo "::error::adb install failed for $apk"; exit 1; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell am start -W -n $PKG/.ui.MainActivity
$UI wait "Paste" 60 || fail=1
sleep 8
echo "--- home screen:"; $UI texts; $UI shot home

if part app; then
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
      if echo "$t" | grep -qE "Saved|Open|failed|Retry|Couldn|[KM]B \| More"; then break; fi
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

fi
# Screens that only Klipzu itself may open. The emulator lets root start them directly.
adb root >/dev/null; sleep 3; adb wait-for-device
# open_screen NAME TEXT-TO-WAIT-FOR am-arguments...
open_screen() {
  local name=$1 expect=$2; shift 2
  adb shell am start -W "$@"
  # The player hides its buttons after a moment. One tap brings them back, a second one pauses, and then they stay.
  local seen=1
  if [ "$name" = player ]; then
    for i in 1 2 3 4 5; do
      $UI wait "$expect" 1 && seen=0 && break
      adb shell input tap 1200 540; sleep 0.7; adb shell input tap 1200 540; sleep 1
    done
  else $UI wait "$expect" 40; seen=$?; fi
  if [ $seen = 0 ]; then echo "--- $name:"; t=$($UI texts); echo "$t"; $UI shot "$name"
    if echo "$t" | grep -qE "can't open this photo|Can't play"; then echo "$name couldn't show the file"; fail=1; fi
  else echo "$name didn't open"; $UI texts; $UI shot "$name"; fail=1; fi
  adb shell input keyevent KEYCODE_BACK; sleep 2
}
if part app; then
open_screen browser "Bookmark this page" -n $PKG/.ui.browser.BrowserActivity
open_screen browser-page "Example Domain" -n $PKG/.ui.browser.BrowserActivity --es url https://example.com/
open_screen dj "Auto-Mix" -n $PKG/.dj.DjStudioActivity
fi
mkdir -p /tmp/dj

# DJ Studio for real: two made-up songs at 128 and 120 BPM, mixed together in time and recorded.
dj_mix() {
  local dj="python3 android/scripts/dj_check.py"
  $dj make /tmp/dj || return 1
  adb shell mkdir -p /sdcard/Music
  adb push /tmp/dj/smoke-a.wav /tmp/dj/smoke-b.wav /sdcard/Music/ >/dev/null
  adb shell pm grant $PKG android.permission.READ_MEDIA_AUDIO
  adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 3
  smoke_a=$(adb shell content query --uri content://media/external/audio/media --projection _id:_display_name | sed -n 's/.*_id=\([0-9]*\), _display_name=smoke-a.*/\1/p' | tail -1)
  adb shell am start -W -n $PKG/.dj.DjStudioActivity -d "content://media/external/audio/media/$smoke_a" --es mime audio/wav --es title "Smoke\ A"
  $UI wait "128.0" 60 || { $UI texts; return 1; }
  $UI tap "Tap to choose" && $UI wait "smoke-b" 20 && $UI tap "smoke-b" && $UI wait "120.0" 60 || { $UI texts; $UI shot dj-pick; return 1; }
  $UI tap "Auto DJ" && { $UI texts | grep -q "64" || adb shell input swipe 500 2000 500 1200 300; } && $UI tap "64" || return 1
  $UI tap "REC" && $UI tap "Play" && sleep 5 && $UI tap "Auto-Mix" || { $UI texts; return 1; }
  sleep 12; $UI shot dj-mixing; sleep 32
  timeout 15 adb exec-out screencap -p >/dev/null || true
  echo "--- after the mix:"; $UI texts
  $UI tap "Stop recording" || $UI tap "0:" || return 1
  sleep 6
  local mix; mix=$(adb shell "ls -t /sdcard/Music/Klipzu/ | grep 'DJ Mix' | head -1" | tr -d '\r')
  adb pull "/sdcard/Music/Klipzu/$mix" /tmp/dj/mix.m4a || return 1
  adb logcat -d -s KlipzuDj | sed 's/.*KlipzuDj: //'
  $dj check /tmp/dj/mix.m4a
}
if part mix; then
  # What follows when you name one song. The sites may refuse a server, so this only shows it.
  one_song() {
    adb logcat -c
    adb shell am start -W -n $PKG/.dj.DjStudioActivity; $UI wait "Auto-Mix" 40 || return
    $UI tap "Auto DJ" && $UI wait "What should I play" 20 || return
    $UI tap "What should I play" && adb shell input text "palayo%ssa%smundo" && adb shell input keyevent KEYCODE_ENTER || return
    for i in $(seq 1 20); do [ "$(adb logcat -d -s KlipzuDj | grep -c 'got a song')" -ge 3 ] && break; sleep 3; done
    adb shell input swipe 500 1900 500 1300 300; sleep 1
    echo "--- after one song:"; $UI texts; $UI shot dj-one-song
    adb logcat -d -s KlipzuDj KlipzuEngine | sed 's/.*Klipzu[DE][a-z]*: //'
  }
  # The pads: a short sound, music that goes on until the next tap, and a sound of your own.
  dj_pads() {
    adb logcat -c
    adb shell am start -W -n $PKG/.dj.DjStudioActivity; $UI wait "Auto-Mix" 40 || return 1
    $UI tap "Pads" && $UI wait "Airhorn" 20 && $UI shot dj-pads && $UI tap "Airhorn" || { $UI texts; return 1; }
    $UI drag "Laughs" -500 0; sleep 1; $UI drag "Teasing" -500 0; sleep 1
    $UI tap "Touching" && $UI tap "Sad piano" && $UI wait "Stop the sounds" 10 || { $UI texts; $UI shot dj-touching; return 1; }
    $UI shot dj-touching; sleep 4; $UI tap "Sad piano"; sleep 3
    adb logcat -d -s KlipzuDj | sed 's/.*KlipzuDj: //'
    adb logcat -d -s KlipzuDj | grep -qE "sound SAD_PIANO played for [0-9]{4,} ms" || { echo "the music for speeches didn't play"; return 1; }
    adb logcat -d -s KlipzuDj | grep -E "can't be (read|loaded)" && return 1
    adb shell mkdir -p /sdcard/Download; adb push /tmp/dj/smoke-b.wav /sdcard/Download/my-meme.wav >/dev/null
    $UI tap "My sounds" && $UI tap "Add sounds" || { $UI texts; return 1; }
    sleep 4
    # Android's own file picker looks different from phone to phone.
    if ! $UI tap "my-meme"; then
      echo "--- the picker:"; $UI texts; $UI shot dj-picker; adb shell input keyevent KEYCODE_BACK; adb shell am force-stop com.google.android.documentsui; return 0
    fi
    # One tap may already pick it.
    sleep 2; if ! $UI wait "Hold a sound" 8; then $UI tap "Select" || $UI tap "Open"; fi
    for i in 1 2 3 4 5 6 7 8; do sleep 2; $UI texts | grep -q "my-meme" && break; done
    $UI shot dj-mine; $UI tap "my-meme" && sleep 4 && $UI tap "Stop the sounds"; sleep 2
    adb logcat -d -s KlipzuDj | grep -E "sound s[a-z0-9]+ played for [0-9]{4,} ms" || { $UI texts; echo "the imported sound didn't play"; return 1; }
  }
  # Scratching over a song that plays, and an effect on it.
  dj_tricks() {
    adb logcat -c
    adb shell am start -W -n $PKG/.dj.DjStudioActivity -d "content://media/external/audio/media/$smoke_a" --es mime audio/wav --es title "Smoke\ A"
    $UI wait "128.0" 60 && $UI tap "Play" && $UI tap "Remix" && $UI wait "Scratch solo" 20 && sleep 3 && $UI tap "Scratch solo" || { $UI texts; return 1; }
    $UI shot dj-tricks; sleep 8; $UI tap "Cue juggle"; sleep 6
    $UI tap "FX" && $UI tap "Phaser" || { $UI texts; return 1; }
    sleep 2; $UI shot dj-effects
    $UI tap "Auto DJ" && { $UI texts | grep -q "Aggressive" || adb shell input swipe 500 2000 500 1200 300; } && $UI tap "Aggressive" || { $UI texts; return 1; }
    sleep 1; $UI shot dj-aggressive
    adb logcat -d -s KlipzuDj | sed 's/.*KlipzuDj: //'
    adb logcat -d -s KlipzuDj | grep -q "trick CUTS" && adb logcat -d -s KlipzuDj | grep -q "trick JUGGLE" && ! adb logcat -d -s KlipzuDj | grep "can't be read"
  }
  # Two songs in Up next change places when you drag the first one down.
  dj_queue() {
    adb shell am start -W -n $PKG/.dj.DjStudioActivity; $UI wait "Auto-Mix" 40 || return 1
    $UI tap "Queue" && $UI wait "Add songs" 20 || { $UI texts; return 1; }
    $UI tap "Add songs" && $UI wait "smoke-a" 20 && $UI tap "smoke-a" && $UI tap "smoke-b" || { $UI texts; $UI shot dj-queue; return 1; }
    adb shell input keyevent KEYCODE_BACK; sleep 2
    $UI texts | grep -q "Move smoke-b" || { adb shell input swipe 500 2000 500 1750 600; sleep 1; }
    local before after
    before=$($UI texts | grep -o "Move smoke-[ab]" | tr '\n' ' '); $UI drag "Move smoke-" 0 170; sleep 2
    after=$($UI texts | grep -o "Move smoke-[ab]" | tr '\n' ' '); $UI shot dj-queue
    echo "up next was: $before, and is: $after"
    [ "$before" = "Move smoke-a Move smoke-b " ] && [ "$after" = "Move smoke-b Move smoke-a " ] || { $UI texts; return 1; }
  }
  if dj_mix; then echo "DJ mix is fine"; else echo "DJ mix failed"; $UI shot dj-failed; fail=1; fi
  adb shell am force-stop $PKG; sleep 2
  if dj_tricks; then echo "the tricks are fine"; else echo "the tricks failed"; $UI shot dj-tricks-failed; fail=1; fi
  adb shell am force-stop $PKG; sleep 2
  if dj_queue; then echo "moving songs is fine"; else echo "moving songs failed"; fail=1; fi
  adb shell am force-stop $PKG; sleep 2
  if dj_pads; then echo "the pads are fine"; else echo "the pads failed"; $UI shot dj-pads-failed; fail=1; fi
  adb shell am force-stop $PKG; sleep 2
  one_song; adb shell am force-stop $PKG; sleep 2
fi

# The live DJ: finds real songs (SoundCloud; YouTube blocks GitHub's servers), plays them and mixes to the next.
live_dj() {
  adb logcat -c
  adb shell am start -W -n $PKG/.dj.DjStudioActivity; $UI wait "Auto-Mix" 40 || return 1
  $UI tap "Tap to choose" && $UI wait "Online" 20 && $UI tap "Online" && $UI tap "Search songs and videos online" || { $UI texts; $UI shot dj-online; return 1; }
  sleep 1.5
  adb shell input text "house%smusic"; sleep 1
  if ! $UI texts | grep -qi "house"; then
    # Retry once if the slow emulator IME dropped a character while opening the sheet.
    adb shell input keyevent KEYCODE_MOVE_END
    for _ in $(seq 1 12); do adb shell input keyevent KEYCODE_DEL; done
    sleep 0.5
    adb shell input text "house%smusic"; sleep 1
  fi
  adb shell input keyevent KEYCODE_ENTER
  local asked; asked=$(date +%s%N)
  # A mood it knows has songs at once; what the sites answer comes below.
  $UI wait "One More Time" 15 || { $UI texts; echo "no songs for a mood"; return 1; }
  echo "first songs seen after $(( ($(date +%s%N) - asked) / 1000000 )) ms"; sleep 6; echo "--- found online:"; $UI texts; $UI shot dj-online
  adb shell input keyevent KEYCODE_BACK; sleep 2
  $UI texts | grep -q "Auto-Mix" || adb shell input keyevent KEYCODE_BACK
  $UI tap "Auto DJ" && $UI wait "Live DJ" 20 || { $UI texts; return 1; }
  $UI wait "House" 20 || { $UI texts; adb shell input swipe 900 1430 200 1430 300; sleep 1; }
  $UI tap "What should I play" && sleep 1 && adb shell input text "house%smusic" && sleep 0.5 && adb shell input keyevent KEYCODE_ENTER || { $UI texts; return 1; }
  for i in $(seq 1 60); do
    t=$($UI texts)
    echo "$t" | grep -q "Finding songs" || break
    sleep 4
  done
  $UI shot dj-live
  # The sites may refuse a server; that says nothing about the app.
  if ! echo "$t" | grep -q "Stop"; then echo "no songs for the live DJ: $t"; return 0; fi
  $UI texts | grep -q "1 min" || adb shell input swipe 500 2000 500 1200 300
  $UI tap "1 min"; $UI tap "REC"
  for i in $(seq 1 45); do adb logcat -d -s KlipzuDj | grep -q "KlipzuDj: mix" && break; sleep 4; done
  $UI shot dj-live-mix; sleep 25
  echo "--- live:"; $UI texts; $UI tap "Stop recording"; sleep 6
  adb logcat -d -s KlipzuDj KlipzuEngine | sed 's/.*Klipzu[DE][a-z]*: //'
  adb logcat -d -s KlipzuDj | grep -q "KlipzuDj: mix" || { echo "the live DJ never mixed"; return 1; }
  # The music goes on in the rest of Klipzu, with a bar that leads back to it.
  adb shell input keyevent KEYCODE_BACK; sleep 1
  adb shell am start -W -n $PKG/.ui.MainActivity; $UI wait "Stop the DJ" 20 || { $UI texts; echo "no DJ bar on Home"; return 1; }
  sleep 6; $UI shot dj-home
  adb shell dumpsys media_session | grep -A12 "dj-studio" | grep -q "state=PLAYING\|state=3" || { adb shell dumpsys media_session | grep -A12 "dj-studio"; echo "the DJ stopped on Home"; return 1; }
  adb shell am start -W -n $PKG/.dj.DjStudioActivity; $UI wait "Auto-Mix" 20 || return 1
  # Your own hands: a trick, and a record pulled back so the next song starts.
  $UI tap "Remix" && $UI tap "Bass drop" && sleep 1 && $UI shot dj-tricks && sleep 6 && $UI tap "Backspin" || { $UI texts; return 1; }
  sleep 5; $UI tap "FX" && $UI shot dj-sound && $UI tap "Pads" && sleep 1 && $UI shot dj-pads && $UI tap "DJ Studio" && sleep 1 && $UI shot dj-voices || return 1
  adb logcat -d -s KlipzuDj | grep -q "ending SPIN" || { echo "the backspin did nothing"; return 1; }
  local mix; mix=$(adb shell "ls -t /sdcard/Music/Klipzu/ | grep 'DJ Mix' | head -1" | tr -d '\r')
  adb pull "/sdcard/Music/Klipzu/$mix" /tmp/dj/live.m4a && python3 android/scripts/dj_check.py sound /tmp/dj/live.m4a
}
if part live; then
  if live_dj; then echo "live DJ is fine"; else echo "live DJ failed"; $UI shot dj-live-failed; fail=1; fi
  adb shell am force-stop $PKG; sleep 2
fi
if part app; then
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
fi
adb shell am start -W -n $PKG/.ui.MainActivity

echo "--- saved files:"
adb shell ls -la /sdcard/Movies/Klipzu /sdcard/Music/Klipzu /sdcard/Pictures/Klipzu 2>&1

echo "--- app log:"
adb logcat -d | grep -iE "klipzu|youtubedl|AndroidRuntime|FATAL" | tail -150
# Only Klipzu's own crashes: the tool that reads the screen crashes now and then too.
if adb logcat -d | grep -A3 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then echo "App crashed"; fail=1; fi
adb shell pidof $PKG >/dev/null || { echo "App is not running"; fail=1; }
exit $fail

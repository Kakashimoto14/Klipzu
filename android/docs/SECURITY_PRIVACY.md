# Klipzu Android: security and privacy review (1.2.0)

Reviewed 19 December 2026 by reading the code and the build configuration. Items marked
**verified in CI** have an automated test or check. Nothing here has been checked by an
independent security reviewer.

## What stays on the phone

| Data | Where | Notes |
| --- | --- | --- |
| Download history, favorites, playlists, playback positions | Room database `klipzu.db` | In Android backup (settings and lists only) |
| Settings | DataStore `settings.preferences_pb` | In Android backup |
| Mixer settings and presets | `files/mixer.json` | Not in backup (backup rules list only the two files above) |
| Signed-in site cookies | `no_backup/site-sessions`, AES-GCM with a key in the Android Keystore | Never in backup; decrypted to a temporary file for one engine run, then deleted |
| Browser bookmarks and recently opened pages | `no_backup/browser-pages.json` | Never in backup or sent anywhere; "Clear" on the start page deletes the recent ones |
| Browser guest visit to YouTube | The WebView's own cookies | Reused for one retry when YouTube asks for a bot check; never when an account is signed in there |
| YouTube visitor id | App preferences, not in backups | The anonymous id YouTube gives any browser; kept so lookups continue one visit (and to open a connection to YouTube when Klipzu opens, once you have looked up a YouTube video), replaced when YouTube turns it down, not used when you signed in to YouTube in Klipzu |
| Diagnostics log | In memory and on demand | Links and cookies are redacted first (`Redact`, **verified in CI**) |
| Watermark Studio working files | `cache/studio` | Deleted when the screen closes; nothing uploaded |

No analytics, crash reporting or ad SDKs are in the dependency list.

## Network

- Downloads go from the phone to the site you chose (yt-dlp, aria2c). Browser mode's secure-DNS
  proxy listens on 127.0.0.1 only and is a setting you can turn off.
- Cleartext HTTP is allowed app-wide (`network_security_config.xml`) because some media hosts
  and browser-mode sites still use it. Only system certificate authorities are trusted.
  This is a deliberate trade-off, documented in that file.
- Updates come only from `api.github.com` releases of `Kakashimoto14/klipzu-releases` (downloads only)
  and `Kakashimoto14/Klipzu`; the newest version wins and passes the checks below either way.

## Updater integrity (verified in CI for the pure checks)

Before Android's installer sees a downloaded update, Klipzu requires:

1. A checksum: the release's `SHA256SUMS.txt` and GitHub's asset digest must agree when both
   exist, and a release with neither is refused (`UpdateCheck.expectedChecksum`).
2. The file's SHA-256 to match.
3. Package name `com.klipzu.app`, a higher version code, and the same signing certificate as
   the installed app (where the phone reports it; Android's installer enforces it regardless).
4. The APK for this phone's CPU by exact name (`…-arm64-v8a.apk`), never a near match.

CI checks every APK before upload: package, version, single ABI, release signer (not the debug
key), and checksums, again before the smoke test and before publishing.

## Exported components

| Component | Why exported | Risk |
| --- | --- | --- |
| `MainActivity` | Launcher, Share and text-selection menu | Links are parsed as text; nothing runs from the intent alone |
| `PlayerActivity` | "Open with" for `content://` videos | Reads only the given URI |
| `MusicService` | Media3 session (notification, lock screen, Bluetooth) | Media3's default lets any app connect as a controller and see the current queue's titles. Restricting controllers could break Bluetooth and lock-screen controls, so it is left as is; **an independent review should look at this** |
| `KlipzuWidgetReceiver` | Home-screen widget | Standard |

`FileProvider` is not exported and shares only the update file, share cache and Klipzu's own
folders. New 1.2 screens (`MixerActivity`, `StudioActivity`) are not exported.

## WebView (browser mode)

JavaScript and DOM storage are on (sites need them). File and content access, and file-URL
access, are off. No JavaScript interface is added.

## Watermark Studio boundaries

- Processing is on-device (bundled ffmpeg for video, Android bitmaps for photos). There is no
  remote processing path.
- You must confirm you own the media or may edit it, and that the mark is yours, before saving.
  Files that Klipzu downloaded from a site show an extra note that the site's and creator's
  marks aren't yours to remove.
- Klipzu doesn't look for watermarks, logos or credits by itself, and has no site-specific preset. You
  choose the area; "Remove" then works out the mark's shape inside that area only.
- The studio remembers up to 12 areas you saved with (place, picture shape and action) in the app's
  settings, on the phone and in its settings backup. No file names, pictures or sites are kept, and
  each one can be deleted.
- It changes only the pixels in the area you choose. Invisible provenance data (SynthID,
  Content Credentials) is not touched and the app says so.
- The original is never overwritten: the result is a new file named "… (edited)".

## Audio Mixer

The mixer is an audio processor inside Klipzu's own ExoPlayer, so it affects only Klipzu Music.
It does not use the system-wide `android.media.audiofx` effects, so it can't change other apps,
and it doesn't conflict with them. The phone's own effects (Dolby, Mi Sound) still apply on top.

## Known gaps

- Reboot recovery: queued downloads resume when Klipzu is opened, not automatically after a
  reboot (Android 15 restricts starting data-sync foreground services from boot).
- The `MusicService` controller question above.
- No independent penetration test or code audit has been done.

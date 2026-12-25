# Klipzu 1.2.0: real-device checklist

Phone: Redmi Note 14 Pro 5G, HyperOS 3. Install `klipzu-1.2.0-arm64-v8a.apk` from PR #16's
Android run **over** the installed 1.1.0 (don't uninstall).

Status key: ✅ confirmed by you on the phone · ⬜ not tested yet.

## Already confirmed on 1.1.0 (regression baseline)

- ✅ Installs and launches; Settings opens
- ✅ TikTok download; clipboard detection; downloads show in Library; videos play

## Still to test

| # | Test | Status |
| --- | --- | --- |
| 1 | Update 1.1.0 → 1.2.0 without uninstalling; Library, history, favorites and settings are still there | ⬜ |
| 2 | TikTok and YouTube download and play | ⬜ |
| 3 | SoundCloud audio download, then play it in Music | ⬜ |
| 4 | A playlist: pick a few items, queue them, all arrive | ⬜ |
| 5 | Custom folder and SD card (if present) | ⬜ |
| 6 | Start a long download, lock the screen for 5 minutes: it finishes | ⬜ |
| 7 | Notifications for running, finished and failed downloads | ⬜ |
| 8 | Reboot with a queued download, open Klipzu: it continues | ⬜ |
| 9 | Picture-in-picture in the video player | ⬜ |
| 10 | Lock-screen, headset and Bluetooth controls in Music | ⬜ |
| 11 | Trim, fast and precise; Cancel during precise | ⬜ |
| **Audio Mixer** | | |
| 12 | Music › equalizer icon › turn the mixer on, pick Bass Boost while a song plays: bass is clearly louder within a second | ⬜ |
| 13 | Same on the phone speaker, wired earphones and Bluetooth | ⬜ |
| 14 | Turn the mixer off: the sound goes back to normal | ⬜ |
| 15 | Save, rename, duplicate and delete a preset; close and reopen Klipzu: settings and presets are kept | ⬜ |
| 16 | Max all sliders with Prevent clipping off: no crackling | ⬜ |
| 17 | Videos in the video player are **not** affected (by design) | ⬜ |
| **Watermark Studio** | | |
| 18 | Your own video with your own mark: Remove (just the mark, whole area), Blur, Cover, My image, Crop; Preview result; Save | ⬜ |
| 19 | The new video plays, sound in sync, right way up, original still there | ⬜ |
| 20 | Your own photo: Remove, Blur and Cover; the new photo is the original's size | ⬜ |
| 21 | Cancel during a long video; the screen returns to editing, no stray file | ⬜ |
| 22 | "Save a copy somewhere else" | ⬜ |
| 22b | Save, then open another video of the same shape: the area and action are already set, and Your spots lists it | ⬜ |
| **Updater** | | |
| 23 | When 1.2.0 is released: Settings shows it, it downloads, the checksum passes, it installs | ⬜ |

Emulator results (CI) don't count as these: an emulator has no real speaker, Bluetooth,
HyperOS battery rules or SD card.

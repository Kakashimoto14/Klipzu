# Klipzu

Save videos, sound and photos from a link. Klipzu is a small, phone-first web app:
paste a link from TikTok, Instagram, Facebook, X or almost any other video site
(yt-dlp supports about 1,800, and finds embedded videos on other pages), or share it to
Klipzu from the app's Share button, and download

- **Video** in the best quality the platform offers, without the TikTok watermark,
- **MP3** audio (highest-quality VBR),
- **Photos** from TikTok photo slideshows, one at a time or all together as a .zip.

No ads, no accounts, no trackers, no third-party scripts. Downloaded files are deleted
from the server after 15 minutes.

## How it works

```
phone ──> web app (web/)  ──> FastAPI (app/)  ──> yt-dlp + ffmpeg ──> platform
          installable PWA      /api/info            TikTok photo extractor
          share target         /api/jobs            (app/extractor.py)
```

1. `POST /api/info {url}` validates the link (only supported platforms), reads its
   details with yt-dlp, and caches them for 20 minutes.
2. `POST /api/jobs {id, type: video|audio|images, quality?, index?}` starts a download
   in a background worker. `GET /api/jobs/{id}` reports progress.
3. `GET /api/jobs/{id}/file` sends the finished file.

Video is never re-encoded. When the platform serves picture and sound separately
(YouTube), they're merged into an MP4 without quality loss. At equal resolution,
H.264/AAC is preferred because it plays on every phone. TikTok always gets a single file
with its own sound (TikTok's separate audio track is the music, not the video's sound).
Every MP4 gets `+faststart` so it plays and seeks smoothly on phones.

**Speed:** short videos (under 5 minutes) start downloading in best quality as soon as
the link is looked up, so the Download button is usually instant. Repeat requests reuse
the finished file. Big files download in 10 MB chunks and stream pieces in parallel.

## Android app

The Android app (in `android/`) downloads on the phone itself, over the phone's own
connection, so sites that block cloud servers (YouTube and others) work there.
It runs the same yt-dlp engine with ffmpeg and aria2c built in.

**Install:** open the [latest release](https://github.com/Kakashimoto14/Klipzu/releases/latest)
on your phone, download the APK for your phone (`arm64-v8a` fits almost every modern phone,
including the Redmi Note 14 Pro 5G; `armeabi-v7a` is for older 32-bit phones; `x86_64` is for
emulators and Chromebooks), open it and allow "Install unknown apps" for your browser when
asked. There is no universal APK: each APK carries Python and ffmpeg for one CPU type, so one
for all three would be about three times as big. `SHA256SUMS.txt` lists each APK's checksum.

**Test builds:** every pull request's Android run has `klipzu-<version>-arm64-v8a.apk` as an
artifact (kept 3 days), and a zipped bundle of all three APKs with `SHA256SUMS.txt` (kept 1 day).

**Releasing:** bump `appVersionName` in `android/app/build.gradle.kts`, rewrite
`android/release-notes.md`, and merge to main. The APKs are also copied to the public
`Kakashimoto14/klipzu-releases` repository when the `KLIPZU_DOWNLOADS_TOKEN` secret is set (a
fine-grained token with Contents: write on that repository only). To copy a release again, run the
"Publish downloads" workflow.

**Updates are automatic.** Klipzu checks the releases on launch and twice a day in the
background, downloads the new APK and installs it (Android 12+ installs silently after the
first update; older versions show one "Update" tap). The download engine updates itself too.
Before installing, Klipzu checks the APK against the release's `SHA256SUMS.txt` and GitHub's
own checksum (both must agree; a release with neither is refused), that it is Klipzu, newer,
and signed with the same key.

**What it does (1.1):**
- A download queue that survives closing the app: pause, resume, retry, cancel, 1–6 at once,
  Wi-Fi only, with real size, speed and time left.
- Playlists and channels: preview the list, pick what you want, get it as video or audio.
- Profiles (Best, Data saver, Audio only, Compatible, Subtitles, Custom), file name templates
  (`{creator} - {title}`), and your own folders or SD card.
- Library, a video player (picture-in-picture, chapters, subtitles, gestures) and a music player
  that keeps playing in the background, with playlists.
- Trim a video or song into a new file, a home screen widget, English and Filipino.

**New in 1.2:**
- **Audio mixer** for Klipzu Music (Music › equalizer icon, or Settings › Tools): a 10-band
  equalizer, bass and treble boost, vocal clarity, preamp, balance and 14 presets, plus your
  own. It shapes what Klipzu plays as you listen; your files are never changed and other apps
  aren't affected. "Prevent clipping" lowers the overall level by the biggest boost, and a
  limiter always catches peaks. Presets are starting points, not a promise of the best sound
  for every pair of headphones.
- **Watermark Studio** (a file's menu in Library or Downloads, or Settings › Tools): blur,
  cover, put your own image over, smooth-fill (video) or crop an area of **your own** photo or
  video, with a before/after preview. It always saves a new file and keeps the original.
  Everything runs on the phone. It is for marks you own or may change: it doesn't detect or
  target other people's watermarks, platform logos or credits, and it can't remove invisible
  provenance such as SynthID or Content Credentials. What was under an opaque mark can't be
  recovered; smooth fill is a best guess.

**Known limits:** paid streaming with copy protection (Netflix, Disney+, iWant…) is not
supported and never will be. Sign-ins made in Klipzu's browser carry only cookie names and
values (Android doesn't expose the rest). Downloads waiting after a reboot continue when you
open Klipzu. Chapters are known only for files Klipzu downloaded.

**Translations:** strings live in `android/strings.tsv` (name, English, Filipino). After editing,
run `python3 scripts/genstrings.py strings.tsv app/src/main/res` in `android/`.

**Shipping a new version:** bump `appVersionName` in `android/app/build.gradle.kts` and merge to
`main`. The Android workflow builds signed APKs and publishes release `v<version>`.
Signing needs one repository secret, `KLIPZU_SIGNING_PASSWORD`; the encrypted key is in
`android/keystore/`. Without the secret, CI still builds (debug-signed) but doesn't release.

## Run it locally

Needs Python 3.12+ and ffmpeg.

```bash
pip install -r requirements-dev.txt
uvicorn app.main:app --reload
# open http://127.0.0.1:8000
python -m pytest -q
```

Or with Docker:

```bash
docker build -t klipzu .
docker run -p 8000:8000 klipzu
```

## Deploy for free

The repo includes a `Dockerfile` and a Render Blueprint (`render.yaml`).
On [Render](https://render.com): **New > Blueprint**, pick this repo, deploy. Any host
that runs a Docker container and sets `PORT` works too (Koyeb, Fly.io, Railway).

Serverless hosts like Vercel or Netlify won't work: downloads need ffmpeg and can take
longer than their request limits.

Free instances sleep when idle, so the first visit after a while can take ~30 seconds.

## Download website

`site/` is the page where people get the Android app. It is a plain static page plus two small
Vercel functions, and is separate from the web app above. Its Vercel project uses `site` as the
Root Directory. The version, sizes, checksums and download links come from the newest release in
`klipzu-releases` or this repository (`site/lib/release.js`), so a new release needs no change here.
Run its tests with `npm test` in `site/`.

## Settings

All optional, set as environment variables.

| Variable | Default | What it does |
|---|---|---|
| `KLIPZU_MAX_FILESIZE_MB` | 500 | Biggest file Klipzu will make |
| `KLIPZU_MAX_DURATION_S` | 10800 | Longest video accepted (3 hours) |
| `KLIPZU_MAX_CONCURRENT_JOBS` | 3 | Downloads running at once (more wait in line) |
| `KLIPZU_FILE_TTL_S` | 900 | How long finished files are kept |
| `KLIPZU_RATE_LIMIT_PER_MIN` | 20 | Lookups and downloads per minute per visitor |
| `KLIPZU_COOKIES_FILE` | | Netscape cookies file, for YouTube bot checks or login-only posts |
| `KLIPZU_PROXY` | | Outbound proxy for yt-dlp if the host's IP gets blocked |
| `KLIPZU_TRUST_PROXY` | true | Read the visitor IP from `X-Forwarded-For` (keep on behind Render/Koyeb) |

## Safety

- Any public website is accepted, but links to private or local addresses (the server
  itself, its network, cloud metadata) are refused after a DNS check, as are unusual ports.
- Strict Content Security Policy, no inline scripts, no third-party requests. Thumbnails
  and photos are proxied, so the platforms never see who's browsing.
- Rate limits per visitor, a queue for downloads, and size/duration/time limits.
- Errors are turned into plain messages. Server details are never shown.

## YouTube on a free server

YouTube often treats cloud servers as bots ("Sign in to confirm you're not a bot") or
refuses to give them video files. Apps like Snaptube don't hit this because they run on
your phone, from your home or mobile connection. Two fixes:

1. **Cookies (free).** Export `cookies.txt` from a browser that's logged in to YouTube,
   ideally with a spare Google account. On Render: your service > **Environment** >
   **Secret Files**, add `cookies.txt`, then set `KLIPZU_COOKIES_FILE=/etc/secrets/cookies.txt`.
   Klipzu works on a private copy because yt-dlp updates cookies as it goes.
2. **Residential proxy (paid).** Set `KLIPZU_PROXY` to a proxy URL.

## Keeping it working

Platforms change often. When a site stops working, update `yt-dlp` in
`requirements.txt` to the latest release and redeploy.

Only download content you own or have permission to use.

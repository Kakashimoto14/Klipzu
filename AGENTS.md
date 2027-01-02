# Klipzu Workspace Constitution (`AGENTS.md`)

This file is the permanent engineering and design constitution for **Klipzu** (Android Jetpack Compose app + PC Web Studio + backend extractor). Every PR, refactor, and feature MUST adhere to these standards.

---

## 1. Mandatory Workspace Skills (Progressive Disclosure)

Before designing, modifying, or reviewing code in any of the domains below, load and apply the corresponding workspace skill:

| Domain | Required Skill | Trigger |
| :--- | :--- | :--- |
| Android Compose & Web UI/UX | `.agents/skills/klipzu-ui-ux-craft/SKILL.md` | Any screen, composable, theme token, layout, modal sheet, or `site/public/studio/` change |
| Visual Quality & Clutter Audit | `.agents/skills/anti-ai-slop/SKILL.md` | Mandatory pre-commit gate on every UI redesign, new screen, or component |
| Speed, Downloads, Audio & Perf | `.agents/skills/dj-speed-and-app-perf/SKILL.md` | Any DJ online search/download, `DjAudioEngine`/DSP, ExoPlayer, Compose animation, or startup change |

---

## 2. Core Engineering & Design Invariants

### A. Material 3 Expressive & Surface Discipline
- **Light Shell vs. Dark Pro Studios:** Browsing surfaces (`Home`, `Downloads`, `Library`, `Music`, `Settings`, `Browser`) use crisp, airy Material 3 Expressive light surfaces (and harmonious dark mode when requested) built on tonal elevation (`surfaceContainerLowest` → `surfaceContainerHighest`), never muddy drop shadows or neon wireframes. Pro creation workspaces (`DJ Party Studio`, `Video Editor`, `Player`, `MediaViewer`) use focused obsidian hardware surfaces (`#0B0D12` / `#12151E`) with restrained accents (Deck A Cyan `#00E5FF`, Deck B Amber `#FFAB00`, primary brand accent).
- **8dp Spatial Grid & 48dp Touch Floor:** All layout spacing snaps to a `4dp` / `8dp` grid. Every interactive target is at least `48dp × 48dp` (or padded via minimum interactive size). All numeric readouts (BPM, timecodes, percentages, file sizes, bitrates) use `fontFeatureSettings = "tnum"` (`tabular-nums`).
- **Zero AI Slop:** Every UI commit MUST pass the Zero-Slop Rejection Checklist in `anti-ai-slop` (no pill soup, no filler marketing copy inside panels, no `< 35%` viewport peephole scroll boxes, no duplicate entry points, no fake/stuck states).

### B. Real-Time Audio & Android Performance Budgets
- **Zero Audio-Thread Heap Allocations:** Code inside `DjAudioEngine`, `DjStems`, `DjLiveRemix`, `DjRemix`, `MixerDsp`, `DjMicFx`, and `SoundReader` render callbacks MUST use pre-allocated primitive arrays/buffers. Never allocate `List`, `FloatArray`, `String`, or lambdas on the audio render thread.
- **Zero Main-Thread Blocking:** Never run Python/`yt-dlp` init, FFmpeg probing, Room queries, `MediaStore` scans, or synchronous disk/network I/O on the UI thread or inside `Application.onCreate()`.
- **60/120fps Compose Frame Stability:** High-frequency visual state (waveforms, vinyl platter rotation, VU meters, beat phase, seek progress) MUST be read inside `Canvas`, `drawBehind`, `drawWithContent`, or `graphicsLayer` lambdas—never causing parent composable recomposition at 30–60Hz. UI state models MUST be annotated `@Immutable` or `@Stable`, and every `LazyColumn`/`LazyRow`/`LazyVerticalGrid` MUST provide stable `key` and `contentType`.
- **Bounded Memory & Lifecycle Hygiene:** Always bound disk and memory caches (Coil downsampling with explicit target sizes, bounded LRU DJ audio cache, bounded waveform cache). Release ExoPlayer, AudioTrack, and `AudioEffect` handles cleanly on lifecycle stop/destroy.

### C. Localization, Database & Build Parity (Hard CI Gates)
- **`en` / `fil` / `tl` String Parity:** Never edit `android/app/src/main/res/values*/strings.xml` directly! Always edit `android/strings.tsv` and regenerate all three locales (`values`, `values-fil`, `values-tl`) via:
  ```bash
  python3 android/scripts/genstrings.py android/strings.tsv android/app/src/main/res
  ```
- **Room Schema Parity:** Any change to `@Entity` or `KlipzuDb` requires bumping the DB version, writing and unit-testing a `Migration`, and committing the updated JSON under `android/app/schemas/com.klipzu.app.db.KlipzuDb/`. Verify with `python3 android/scripts/check_schema.py`.
- **Preserving Existing Comments & Clean Commits:** Keep unrelated comments/docstrings intact. Structure changes in small, logical commits.

---

## 3. Standard Verification Checklist Before Shipping

Run all applicable checks for the touched surfaces before marking work complete:
1. **Strings:** `python3 android/scripts/genstrings.py android/strings.tsv android/app/src/main/res` (verify zero hand-edited XML drift).
2. **Android Unit Tests & Schema:** `./gradlew testDebugUnitTest` (from `android/`) and `python3 android/scripts/check_schema.py`.
3. **Android Lint:** `./gradlew lintDebug` (from `android/`) — zero lint errors.
4. **FFmpeg & DJ Verification:** `STUDIO_ARGS_DIR` test + `android/scripts/studio_ffmpeg_check.py`, plus `android/scripts/dj_check.py` where applicable.
5. **Release APK Build:** `./gradlew assembleRelease` (verify R8 shrinking/obfuscation passes cleanly with `proguard-rules.pro`).
6. **Web Studio & Site Tests:** `npm test` in `site/`.
7. **Backend Tests (if `app/` touched):** `python3 -m pytest -q`.

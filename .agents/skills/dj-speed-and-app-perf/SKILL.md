---
name: dj-speed-and-app-perf
description: Optimizes Android app cold start, Compose rendering frame rate, memory usage, and ultra-fast audio/DJ downloading and streaming. Use whenever working on DJ downloads, audio DSP, ExoPlayer, Compose animations, or app startup performance.
---

# DJ Speed & Whole-App Performance Engineering Standards

Apply this skill whenever touching DJ search/download (`DjOnline.kt`, `SongQuick.kt`, `YouTubeQuick.kt`, `DirectDownloader.kt`, `Engine.kt`), audio DSP (`DjAudioEngine.kt`, `DjStems.kt`, `DjLiveRemix.kt`, `MixerDsp.kt`), ExoPlayer playback, Compose animations/lists, or app startup (`KlipzuApp.kt`, `MainActivity.kt`).

---

## 1. Zero Main-Thread Blocking & Cold-Start Budget

- **Cold-Start Target:** First interactive frame `< 400ms` on mid-range Android devices.
- **`Application.onCreate()` Discipline:**
  - NEVER initialize Python (`YoutubeDL.getInstance().init()`), FFmpeg, Room queries, `SiteCookies` WebView/disk reads, or `MediaStore` scans synchronously on the main thread.
  - Defer heavy initialization to `Dispatchers.IO` or lazy on-demand triggers (initialize `yt-dlp` ONLY when the native fast path actually falls back to Python, or warm it lazily after first frame via `IdleHandler` / delayed IO coroutine).
- **Strict Thread Separation:**
  - UI/Main thread: Compose layout/drawing and lightweight state reads ONLY.
  - `Dispatchers.IO`: Network, OkHttp, Room, File I/O, MediaStore queries.
  - `Dispatchers.Default`: Beat/BPM analysis, waveform downsampling, JSON parsing, DSP offline pre-processing.
  - Dedicated real-time audio thread (`THREAD_PRIORITY_URGENT_AUDIO`): `AudioTrack` / DSP render loop ONLY.

---

## 2. Ultra-Fast DJ Stream Resolution & Download Architecture

DJ song loading MUST target **< 2 seconds to first audio** (never 15–30s stuck at `0%`):

1. **Tier 1 — Native Kotlin/JVM Fast Stream Resolver (Zero Python Cold Start):**
   - Resolve YouTube / SoundCloud audio stream URLs directly in Kotlin (lightweight InnerTube / SoundCloud v2 API or `NewPipeExtractor` JVM path over OkHttp with IPv4 preference and connection pooling) in **< 1 second**.
   - Keep `yt-dlp` strictly as **Tier 2 resilient fallback** when signatures rotate or non-standard extractors are needed.
2. **Play-While-Caching (`ExoPlayer` `CacheDataSource` + Local LRU Cache):**
   - Stream Deck A audio immediately via Media3 `CacheDataSource` backed by a size-bounded `SimpleCache` (`LeastRecentlyUsedCacheEvictor`, default `500 MB`, configurable in Settings).
   - Audio playback begins as soon as the initial buffer (~1–2s) arrives while full track caching and progressive beat-grid/waveform analysis run asynchronously in the background.
   - Re-loading any cached track hits disk in **0 ms**.
3. **Parallel Multi-Connection Byte-Range Downloads:**
   - For full file downloads (`DirectDownloader.kt`) and Deck B background prefetch, probe `Accept-Ranges: bytes` and download across **4 parallel OkHttp byte-range streams** (using IPv4-first DNS + shared `OkHttpClient` connection pool), cutting transfer time 2×–4× on throttled CDNs/mobile networks.
4. **Strict Match Accuracy & Fast Failover:**
   - Reject amateur/preview mismatches strictly (e.g., SoundCloud `_preview` `< 75s`, duration mismatch, or artist/title mismatch when an exact official/topic match exists).
   - Separate **stream resolution timeout** (e.g., `6s` fast path) from **first-byte timeout** (`8s`) and **post-first-byte stall timeout** (`10s` with zero progress). Never hang indefinitely at `0%`.
   - Prefer clean direct M4A/Opus/WebM audio streams; fall back cleanly to format `18` or HLS AAC when DASH audio is throttled.

---

## 3. Zero-Recomposition 60/120fps Compose Audio & List UI

- **Defer High-Frequency Reads to Draw/Layout Phase:**
  - Waveforms, spinning vinyl platters, VU peak meters, crossfader positions, beat-phase pulses, and playback seek bars MUST pass state lambdas (`() -> Float` / `State<Float>`) and read `.value` ONLY inside `Canvas { }`, `Modifier.drawBehind { }`, `Modifier.drawWithContent { }`, or `Modifier.graphicsLayer { }`.
  - **NEVER** pass raw 30–60Hz `positionMs`, `vuLevel`, or `platterAngle` floats as direct parameters into large parent `@Composable` functions—that triggers full subtree recomposition every frame and drops frames.
- **Compose Compiler Stability:**
  - Annotate UI state classes and list item models with `@Immutable` or `@Stable`.
  - Pass `kotlinx.collections.immutable` or wrap standard `List` fields inside `@Immutable` snapshots rather than unstable mutable lists.
  - Every `LazyColumn`, `LazyRow`, and `LazyVerticalGrid` MUST specify stable `key = { it.id }` and `contentType = { ... }`.
  - Avoid allocating lambdas, `Brush`, `Path`, or `Paint` objects inside `Canvas` draw scopes—cache them via `remember` or `drawWithCache`.

---

## 4. Zero Audio-Thread Allocations & Memory/APK Hygiene

- **Audio Render Loop Rules (`DjAudioEngine`, `DjStems`, `DjLiveRemix`, `MixerDsp`, `DjMicFx`):**
  - Pre-allocate all scratch `FloatArray`, `ShortArray`, `ByteBuffer`, and FFT buffers once on engine init or sample-rate change.
  - Use lock-free atomics (`AtomicReference`, `@Volatile` floats/booleans, single-producer/single-consumer ring buffers) to pass UI parameter changes (EQ, filter, crossfader, stem gains) to the audio thread—never hold `synchronized` locks that block on UI/IO threads.
- **Memory & Battery Hygiene:**
  - Bound Coil image requests to explicit pixel sizes (`Size(widthPx, heightPx)`) and use `crossfade(150)` sparingly in dense lists.
  - Cap in-memory PCM / waveform peak caches with `LruCache` and clear non-active caches in `onTrimMemory`.
  - Release unused ExoPlayer instances, `AudioTrack`s, `AudioEffect`s, and `WakeLock`s cleanly in `onStop`/`onDestroy` when background playback is inactive.
- **APK & R8 Hygiene:**
  - Keep `isMinifyEnabled = true` and `isShrinkResources = true` in release builds.
  - Scope ProGuard `-keep` rules narrowly (avoid broad `-keep class androidx.media3.** { *; }` if Media3 consumer rules suffice) and verify release APK startup/runtime after rule tightening.
  - Prepare critical user journeys (cold launch, Home scroll, DJ booth launch) for Baseline Profiles.

---
name: klipzu-ui-ux-craft
description: Enforces high-craft mobile (Jetpack Compose Material 3 Expressive) and responsive web UI/UX standards for media, DJ studio, and video editing interfaces. Use whenever designing, refactoring, reviewing, or polishing any Android screen, Compose component, or web view.
---

# Klipzu UI/UX Craft Standards

Apply this skill on every Android Compose screen (`android/app/src/main/java/com/klipzu/app/`) and Web Studio view (`site/public/studio/`). Every decision must prioritize clarity in under 1 second, tactile responsiveness, and visual restraint.

---

## 1. Visual Hierarchy, Color Roles & 8dp Rhythm

### Spatial Grid & Density
- Snap all padding, gaps, and corner radii to a strict **4dp / 8dp grid** (`4, 8, 12, 16, 20, 24, 32dp`).
- Outer screen horizontal margins: `16dp` on compact phones, `24dp` on tablets/desktop.
- Card internal padding: `16dp` standard (`12dp` only for compact hardware deck tiles).
- Maintain generous negative space—never pack controls wall-to-wall or stack dense containers with `< 8dp` breathing room.

### Material 3 Expressive Typography & Numeric Stability
- Follow a clear 4-tier hierarchy per screen:
  - **Display / Headline:** Screen titles and hero numbers (BPM readout, active timecode).
  - **Title:** Card headers, track titles, modal sheet titles.
  - **Body:** Primary metadata (artist, resolution, duration).
  - **Label:** Action buttons, tabs, compact hardware markings.
- **Mandatory Tabular Numerals:** Every dynamic numeric value (BPM, pitch %, time elapsed/remaining, download %, MB/s, file size, timeline position) MUST use `fontFeatureSettings = "tnum"` (Compose) or `font-variant-numeric: tabular-nums` (CSS) so digits never jitter horizontally.
- Enforce explicit `maxLines` and `TextOverflow.Ellipsis` on every user-generated string (song titles, video titles, filenames, URLs, artists).

### Surface Architecture: Light App Shell vs. Dark Pro Studios
- **App Shell (`Home`, `Downloads`, `Library`, `Music`, `Settings`, `Browser`):**
  - Use crisp Material 3 Expressive tonal layering (`surface`, `surfaceContainerLowest`, `surfaceContainerLow`, `surfaceContainer`, `surfaceContainerHigh`).
  - Differentiate elevation via **tonal contrast and crisp 1dp hairline borders** (`outlineVariant`), NOT heavy drop shadows or glowing gradients.
  - **Maximum 1 primary CTA** (`FilledButton` / `ExtendedFloatingActionButton`) per viewport region. Secondary actions use `FilledTonalButton`, `OutlinedButton`, or icon buttons.
- **Pro Creation Studios (`DJ Party Studio`, `Video Editor`, `Player`, `MediaViewer`):**
  - Use calibrated obsidian hardware surfaces (`#0B0D12` canvas, `#131722` deck module, `#1C2230` elevated controls, `#2A3244` 1dp hardware hairline).
  - Use color strictly for semantic meaning:
    - **Deck A:** Cyan (`#00E5FF`)
    - **Deck B:** Amber (`#FFAB00`)
    - **Active Live / Record / Peak Clip:** Crimson (`#FF3B5C`)
    - **Sync / Lock / Beat Match:** Emerald (`#22C55E`)
  - Contrast ratio for all readable text and labels MUST be `>= 4.5:1` (`>= 3:1` for large bold numerals and active hardware icons).

### Expressive Motion & Shapes
- Use spring-based physics (`spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)` for sheets/drawers; snappy spring for tactile buttons/toggles) rather than linear/robotic tweens.
- Use consistent shape tokens: `12dp` for compact chips/tiles, `16dp`–`20dp` for cards and deck modules, `28dp` top corners for modal bottom sheets, `CircleShape` for vinyl platters and primary transport controls.

---

## 2. Touch Ergonomics & Edge-to-Edge Hygiene

- **48dp Minimum Touch Target:** Every tappable button, icon, cue pad, and toggle MUST expose at least a `48dp × 48dp` hit target (`Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)` or Compose `minimumInteractiveComponentSize()`). Visual glyphs may be `20dp–24dp` inside a `48dp` hit zone.
- **Thumb-Zone Priority:** Place primary playback, download, crossfader, and sheet-trigger actions in the lower half of portrait phone screens; keep destructive or infrequent controls (settings, clear, export) in the top app bar or overflow menu.
- **Clean Edge-to-Edge Insets:** Respect `statusBarsPadding()`, `navigationBarsPadding()`, and `imePadding()` cleanly. Never let floating controls, bottom sheets, or crossfaders collide with the gesture bar or camera cutout.

---

## 3. Touch-First Mobile DJ UX (djay / Rekordbox Mobile Standard)

When designing or refactoring `DjConsole.kt`, `DjControls.kt`, `DjSongPicker.kt`, or Web `dj-ui.js`:

1. **Sub-1-Second Discoverability:** Without a tutorial, a user MUST immediately see how to:
   - Load a track onto Deck A or Deck B
   - Play / Pause and return to Cue
   - Sync BPM / Beat-match
   - Crossfade or trigger Auto-Mix
2. **High-Contrast RGB Waveforms:**
   - Render frequency-colored transients (bass = warm red/orange, mids = amber/green, highs = cyan/blue) with crisp beat-grid downbeat markers and a high-visibility center playhead.
   - Dual stacked waveforms live at the top of the booth so phase alignment between Deck A and Deck B is legible at a glance.
3. **3-Tier Breathable Mobile Booth Layout:**
   - **Tier 1 (Top):** Compact studio bar (`Back`, Output route badge, `REC`, `Mic`) + dual stacked RGB waveforms.
   - **Tier 2 (Center):** Proportioned Deck A & Deck B cards (jog platter / artwork, vertical level meter & pitch, tabular BPM/Key/Time, compact EQ/Stems quick strip, large Play/Cue/Sync transport) + dedicated Crossfader & `Auto-Mix` bar.
   - **Tier 3 (Bottom Action Dock):** Clean icon+label segmented dock (`Queue`, `Auto DJ`, `Remix`, `FX`, `Pads`, `Loops`) that opens a **spacious, expandable bottom sheet (`50%` half / `90%` full)** or collapsible deck drawer.
   - NEVER cram settings toggles, queue rows, vibe chips, and FX controls into a cramped `< 35%` bottom strip.
4. **Zero Ghost State:**
   - An unloaded deck MUST display ONLY a clean, centered `+ Pick Song` target (with subtle deck letter badge `A` or `B`). Never render leftover `0.0 BPM`, `--:--`, stale keys, or empty placeholder waveform grids on an empty deck.
5. **Grouped Hardware Controls:**
   - Keep transport (`Play`, `Cue`, `Sync`) grouped together; mix controls (`Crossfader`, `Channel Volume`, `EQ/Stems`) grouped together; creative performance (`FX`, `Remix`, `Pads`, `Loops`) in dedicated clean tool surfaces.

---

## 4. Responsive Web Studio Standards (`site/public/studio/`)

- **Adaptive Navigation:**
  - Desktop (`>= 1024px`): Persistent sleek left sidebar (`220px–240px`) with crisp active indicator.
  - Tablet (`768px–1023px`): Compact icon navigation rail (`72px`).
  - Mobile (`< 768px`): 5-slot bottom navigation bar with safe-area padding (`env(safe-area-inset-bottom)`).
  - Never render two competing active navigation indicators simultaneously.
- **Custom Hardware Controls:** Never ship raw unstyled browser `<input type="range">` sliders or default `<select>` dropdowns in DJ/Editor views. Use custom-styled faders, rotary knobs/arcs, and tactile buttons matching Android's obsidian studio tokens.
- **Design Parity:** Shared color tokens, typography scale, tabular numbers, and progressive disclosure modals so Android and Web Studio feel unmistakably like one flagship product.

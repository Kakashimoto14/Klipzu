---
name: anti-ai-slop
description: Audits and eliminates AI-slop UI/UX patterns, visual clutter, fake placeholders, and over-engineered widgets across Android Compose and Web screens. Use before finalizing any UI redesign, new screen, or component.
---

# Anti-AI-Slop Visual & UX Gate

Run this audit before finalizing **any** Android Compose screen, modal sheet, card component, or Web Studio view. If any rule below is violated, fix it before committing—do not rationalize clutter as "helpful."

---

## 1. The Zero-Slop Rejection Checklist

Every UI change MUST pass all 7 hard rules:

### Rule 1: NO Pill Soup & Badge Spam
- **Fail:** Stacking 5–8 tiny competing pills, chips, status badges, or outlined capsules with glowing borders inside a single card or header row.
- **Fix:** Cap inline badges to **at most 2 meaningful metadata items** per card (e.g., `128.0 BPM · 8A` as clean tabular typography rather than two bordered pills). Move filter/mode switches into a single `SingleChoiceSegmentedButtonRow` or a clean bottom sheet.

### Rule 2: NO Decorative Sparkles, Emoji Clutter, or Marketing Fluff Inside App UI
- **Fail:** Filler explanatory sentences inside tool panels ("Mixes one song into the next automatically with smart beat matching!", "AI-powered magic stem separation ✨"), emoji icons (`🔥`, `✨`, `🎧`, `⚡`) standing in for vector icons, or promo banners inside functional workflows.
- **Fix:** Use crisp Material / custom vector icons and 1–3 word hardware labels (`Auto-Mix`, `Vocals`, `Beat Sync`). Let interactive affordances explain themselves; reserve helper text strictly for true empty states or destructive confirmations (max 1 concise line).

### Rule 3: NO Cramped Peephole Containers
- **Fail:** Trapping scrollable lists (`Up Next`, `Auto DJ`, `Remix`, `Search Results`, `EQ Presets`) inside a tiny `< 35%` viewport sliver where rows clip vertically or require awkward micro-scrolling.
- **Fix:** Use full-height screens or expandable `ModalBottomSheet` / bottom drawers (`50%`–`90%` viewport height) with comfortable row heights (`>= 56dp`) and clear drag handles.

### Rule 4: NO Duplicate Entry Points
- **Fail:** Putting two or three buttons on the same screen that open the same destination (e.g., a top-bar Search button, a hero Search bar, and a bottom-panel Search chip all doing the same thing; or multiple "Open DJ" cards on Home).
- **Fix:** Every major workflow has **one unmistakable entry point** per screen. Consolidate duplicate actions and remove redundant quick-chips.

### Rule 5: NO Fake States, Dead Controls, or Stuck Indicators
- **Fail:** Progress bars frozen at `0%` with no indeterminate animation or stage detail; status pills stuck on `"Checking..."` or `"Ready"` when idle; non-functional knobs/toggles; hardcoded mock waveforms or ghost BPM (`120.0`) on an unloaded deck.
- **Fix:** Every indicator MUST bind to real, live state:
  - Unknown progress → indeterminate shimmer/wavy progress + real phase label (`Resolving stream…`, `Buffering…`).
  - Empty state → crisp, intentional empty view (e.g., `+ Pick Song`), zero fake metrics.
  - Unavailable feature → hide or clearly disable with concrete reason; never wire a dead click handler.

### Rule 6: NO Generic Neon-Card Wireframes
- **Fail:** Purple-to-cyan gradient borders around every card, heavy `shadowElevation` on dark backgrounds, translucent glass blur stacked 3 layers deep, or rainbow accent colors competing for attention.
- **Fix:** Build depth through clean tonal surface steps (`surfaceContainerLow` vs `surfaceContainerHigh`, or `#0B0D12` vs `#131722`), `1dp` subtle hairlines, crisp alignment, and restrained accent discipline (1 primary accent per light screen; Deck A Cyan / Deck B Amber only for deck identity in DJ Studio).

### Rule 7: NO Unbounded Text or Broken Edge Cases
- **Fail:** Song titles pushing buttons off-screen, multi-line chip labels wrapping unevenly, missing error recovery actions, or clipped labels in Filipino (`fil`/`tl`) translations (which are often 15–30% longer than English).
- **Fix:** Every text slot defines `maxLines`, `overflow = TextOverflow.Ellipsis`, and `Modifier.weight(1f)` where paired with trailing controls. Test layout tolerance for longer `fil`/`tl` strings.

---

## 2. Mandatory Pre-Commit Self-Audit Procedure

Before finishing any UI task, explicitly verify all 6 states for every touched screen/component:

1. **Hierarchy Scan (3-Second Squint Test):** Does the eye immediately land on the single primary action? Are secondary controls visually quieter?
2. **Spacing & Alignment Check:** Are all horizontal edges aligned on the `16dp` grid? Are touch targets `>= 48dp`?
3. **Truncation & Localization Check:** Do long track titles, URLs, and `fil`/`tl` strings truncate cleanly without clipping or overlapping sibling controls?
4. **Empty State Check:** Does the screen/deck look intentional and minimal when empty (zero ghost numbers, zero leftover waveform)?
5. **Loading & Progress Check:** Does loading transition smoothly from instant feedback (`< 100ms`) → live progress → content with zero stuck `0%` states?
6. **Error & Contrast Check:** Does every error state offer a clear 1-tap recovery (`Retry`, `Switch Source`), and does text contrast meet `>= 4.5:1` in both light and dark surfaces?

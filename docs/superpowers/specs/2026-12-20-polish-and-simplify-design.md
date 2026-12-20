# Radijas TV — Polish & Simplify Design (First Pass: Approach A)

**Date:** 2026-12-20
**Status:** Ready for user approval (builder check completed)
**Workspace:** `/home/paulius/.gemini/antigravity/scratch/radijas` (branch `main`, building on top of existing uncommitted WIP)

---

## 1. Intent & Why

Radijas is a single-screen Android TV radio app for 11 Lithuanian stations built for living-room simplicity ("one screen, no menus"). The visual foundation is already clean and calm, but the app still feels slightly unfinished in daily TV use:
- The dimmed screen-off overlay puts a giant centered 116sp clock in the middle of the TV — too bright and "in your face" for a dark room.
- Typography has a flat hierarchy (64sp station name vs 60sp clock compete) with scattered `.copy()` font sizes outside `RadijasTypography`.
- Several core TV UI pieces (`StationTile` focus/click/scale/border, track/status crossfades, focus return) are hand-rolled instead of using `androidx.tv:tv-material:1.1.0` and Compose Foundation `1.12.1` APIs already on the classpath.
- Pressing `↑` from the right side of the shelf to reach `"Patamsinti ekraną"` relies on geometric focus search, and the 11-station shelf gives no position cue.
- Several real playback/lifecycle bugs exist, and the uncommitted audio-visualizer WIP runs unthrottled 512-pt FFTs directly on ExoPlayer's audio thread with unsynchronized queue access.

This first pass makes what already exists feel **native, calm, and rock-solid** before deciding whether to add new capabilities (remote `CH±` zapping, sleep timer, favorites).

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- **Quiet ambient screen-off:** Move `ScreenOffOverlay` from a centered 116sp clock to a low-profile **bottom-right corner cluster** with smooth OLED drift, showing station identity + track + dim clock/date.
- **Clear typography hierarchy & Plus Jakarta Sans:** Switch the app font from Outfit to **Plus Jakarta Sans** (Light 300, Regular 400, Medium 500, SemiBold 600 — full Latin-ext with Lithuanian diacritics `ą č ę ė į š ų ū ž` and `tnum` tabular digits), tokenise all text sizes in `RadijasTheme.kt`, and demote the hero clock so the station name leads.
- **Use Compose for TV properly:** Replace hand-rolled tile focus/press/scale/border with `androidx.tv.material3.Surface`, replace manual alpha-snap loops with `AnimatedContent`, make `↑` to `"Patamsinti ekraną"` deterministic from every tile, and add a slim shelf position indicator.
- **Fix playback, lifecycle & WIP audio-thread risks:** Guard `restartStream()` against stale `playWhenReady`, stop `MainActivity.onCreate` from restarting an already-playing stream on recreation, stop clearing/staling track titles on transient errors/outages, and bound/synchronize the WIP PCM FFT pipeline so it cannot glitch low-end TV boxes.

### Non-Goals (deferred to Approach B/C after evaluating this pass)
- No new screens, menus, settings, or navigation.
- No `CH+ / CH-` zapping, remote `PLAY/PAUSE` policy changes, sleep timer, or favorites pinning in this pass.
- No new Gradle dependencies.
- No changes to the 11-station catalog or stream URLs.

### Anti-Goals
- Adding visual clutter, bright/high-contrast chrome in screen-off mode, or phone-style Material ripples.
- Discarding or reverting the user's existing uncommitted WIP (auto screen-off after 3 min idle + synchronized audio-band visualizer); we preserve and harden it.
- Breaking WCAG contrast invariants or regressing any of the 144 existing unit tests.

---

## 3. Constraints

- **Zero new dependencies:** Only use `androidx.tv:tv-material:1.1.0` and Compose BOM `2026.09.00` (Foundation `1.12.1`) already in `gradle/libs.versions.toml`.
- **Min SDK 24 / Target SDK 36:** No API-33-only `RuntimeShader` requirements without fallback; keep existing `drawWithCache` radial glows.
- **Uncommitted WIP preserved:** All edits build on the current dirty working tree (`MainActivity.kt`, `ScreenOffPolicy.kt`, `AudioLevelState.kt`, `PcmSpectrumAnalyzer.kt`, `AudioBandDynamics.kt`, `RadijasPlaybackService.kt`, `AudioWaveVisualizer.kt`, and their tests).
- **Verification:** `./gradlew testDebugUnitTest` (run with JDK 21, since host default JDK 25 is JRE-only) must pass 100%, including existing contrast/typography/UI tests and new unit tests for every bug fix and policy change.

---

## 4. Approaches Considered

1. **Approach A — Polish & Simplify (Picked):** Keep exact one-screen scope; refine screen-off into a quiet bottom-right corner, fix typography hierarchy & tokens, adopt `tv-material` `Surface` / `AnimatedContent` / deterministic `↑` / slim shelf bar, and fix playback + WIP FFT bugs. *Trade-off:* Fastest and cleanest way to evaluate whether polish alone solves the "missing something" feeling before adding features.
2. **Approach B — TV Appliance Upgrade:** Approach A + `CH±`/`MEDIA_NEXT/PREV` zapping, remote `PLAY/PAUSE`, and a one-pill Sleep Timer (`Off/15/30/60 min`). *Trade-off:* More policy/service scope and adds a second hero pill before validating the base polish.
3. **Approach C — Full Personalization:** Approach B + long-press OK favorite pinning/reordering. *Trade-off:* Persisted custom ordering + hidden gesture.

**Decision:** Proceed with **Approach A** first, then inspect on TV and decide if B/C are still needed.

---

## 5. Detailed Design

### 5.1 Quiet Bottom-Right `ScreenOffOverlay`
*Files:* `ui/ScreenOffOverlay.kt`, `ui/AudioWaveVisualizer.kt`, `ui/theme/RadijasTheme.kt`

- **Single corner cluster (`Alignment.BottomEnd`):** Replace the centered 116sp clock + bottom-centered track block with one `Column` aligned `BottomEnd` inside the existing `48.dp` horizontal / `27.dp` vertical overscan padding (`widthIn(max = 560.dp)`, `horizontalAlignment = Alignment.End`), leaving ~80% of the screen pure `#000000` black.
- **Cluster content (top to bottom, all elements `≤ 0.40` alpha to preserve the existing night dimness ceiling):**
  1. `AmbientAudioWave` (`160×18dp`, station `primary` at subtle night alpha; increase loop delay from `25ms` → `40ms` to reduce idle GPU load, and decay smoothly to zero when samples go stale instead of snapping).
  2. Station name (when both station and track are present): `18sp` Medium, station `primary` at `38%` alpha, right-aligned — preserves station identity when a song title is shown while respecting the `≤ 0.40` night ceiling.
  3. Track title (or station name fallback when no track): `24sp` Regular, `onSurface` at `34%` alpha, max 2 lines with ellipsis, right-aligned, using `AnimatedContent` for smooth 200ms crossfade.
  4. Clock: `54sp` Light (`tnum`, `-1.5sp` tracking), `onSurface` at `38%` alpha.
  5. Date: `18sp` Regular, `onSurface` at `28%` alpha, right-aligned.
- **Clock stability & tests:** Because the cluster is anchored `Alignment.BottomEnd` with clock + date at the bottom of the column, conditionally showing/hiding the station or track lines above them never moves the clock vertically. Preserve the stability, `fontScale 1.3` fit, and `≤ 0.40` dimness-ceiling invariants in `ScreenOffOverlayTest`; update the old-layout assertions (centered 116sp clock, date-above-track order) to verify the new `BottomEnd` corner layout and `BottomStart` wake hint.
- **Smooth OLED drift:** Keep the existing minute-based `±6dp / ±4dp` orbit (`pixelShift`), applied to the single corner `Column` via `animateDpAsState(animationSpec = tween(600))` so the minute shift glides imperceptibly instead of snapping.
- **Wake hint:** Anchor the existing transient wake hint at `Alignment.BottomStart` (`18sp`, `45%` alpha) so it never collides with the bottom-right cluster.

### 5.2 Typography: Plus Jakarta Sans + Tokenised Hierarchy *(User choice)*
*Files:* `res/font/plus_jakarta_sans_*.ttf` (replacing `outfit_*.ttf`), `assets/licenses/` (add Plus Jakarta Sans OFL license, remove `Outfit-OFL.txt`, update `NOTICE`), `ui/theme/RadijasTheme.kt`, `ui/HeroClock.kt`, `ui/HeroPanel.kt`, `ui/ScreenOffOverlay.kt`, `app/src/test/java/lt/radijas/tv/TypographyTest.kt`

- **Switch to Plus Jakarta Sans (static Latin-ext TTFs):** Bundle Light (300), Regular (400), Medium (500), and SemiBold (600) — verify with `fontTools` or test that Lithuanian diacritics (`ą č ę ė į š ų ū ž`) and `tnum` tabular digits are present in the shipped TTFs. Remove the 4 `outfit_*.ttf` files (including unused Bold).
- **Demote hero clock & tokenise all styles in `RadijasTheme.kt`:**
  - `displayLarge`: `64sp` SemiBold, `-1.2sp` tracking, `includeFontPadding = false` (station name — undisputed #1).
  - `displayMedium`: `44sp` Light (or Regular if Light looks too thin on TV — builder may verify visually), `-1.2sp` tracking, `tnum`, `includeFontPadding = false` (hero clock, rendered at `80%` `onSurface` alpha — **contrast gate:** `StationPaletteTest` `≥ 4.5:1` over every station's peak top-right glow is a hard gate; if `80%` fails on any station, raise to the minimum passing alpha up to `90%` and pin that alpha in `StationPaletteTest`).
  - `headlineSmall`: `32sp` Regular (track title).
  - `titleMedium`: `28sp` SemiBold (status line).
  - `labelLarge`: `18sp` Medium (tile labels, pill, date, hints).
  - Named night tokens (e.g., `RadijasNightTypography` or helper vals in `RadijasTheme.kt` — builder's choice): `nightClock` (`54sp` Light, `-1.5sp`, `tnum`, `includeFontPadding = false`) and `nightTrack` (`24sp` Regular). Eliminate scattered `.copy()` size literals in `HeroClock.kt` and `ScreenOffOverlay.kt`.
- **Hero date:** Right-aligned under the `44sp` clock at `18sp` Regular, `74%` alpha (single line if it fits cleanly, or keep clean 2-line format without brittle string splitting if needed — builder's choice).

### 5.3 Native Compose for TV Simplification & Hero/Shelf Polish
*Files:* `ui/StationTile.kt`, `ui/StationShelf.kt`, `ui/HeroPanel.kt`, `ui/NowPlayingScreen.kt`, `ui/theme/RadijasTheme.kt`

- **`StationTile` → `androidx.tv.material3.Surface`:**
  - Replace the manual `focusable` + `onKeyEvent` + `semantics` + `graphicsLayer` + `border` chain with `androidx.tv.material3.Surface(onClick = ...)` using per-tile `stationScheme(station.id)` overrides in `remember(stationColors, isPlaying)` for `ClickableSurfaceDefaults.colors(...)`, `ClickableSurfaceDefaults.border(...)` (`3.dp` focused / `1.dp` resting), `ClickableSurfaceDefaults.scale(focusedScale = 1.06f)` (animated by `tv-material` for smooth TV feel), `ClickableSurfaceDefaults.glow(glow = Glow.None, focusedGlow = Glow.None, pressedGlow = Glow.None)` (no shadow bleed), and `shape = MaterialTheme.shapes.extraLarge`.
  - **Hard requirement:** Preserve the 3-tier visual states (resting 22% lerp, playing-unfocused 65% lerp + 8dp accent dot + Medium label, focused 100% `primaryContainer` + 3dp `border` ring) and all `StationPaletteTest` contrast invariants; slightly raise resting border alpha (`0.09f → 0.16f`).
  - Keep external `FocusRequester` + `onFocused` callback for shelf focus management, and preserve existing tile semantics/test tags (`station-tile-${station.id}`, TalkBack "Groja" stateDescription). `tv-material` `Surface`'s built-in D-pad click handling is accepted.
- **Deterministic `↑` from any tile to `"Patamsinti ekraną"`:**
  - Pass a `FocusRequester` for the screen-off pill into `StationShelf` (or wire `focusProperties { up = screenOffFocusRequester }` on tiles) so pressing `↑` from *any* tile reliably moves focus to `"Patamsinti ekraną"`, eliminating geometric-search misses from rightmost tiles.
  - Slightly raise rest border alpha on `"Patamsinti ekraną"` (`0.10f → 0.18f`) so it reads as an interactive chip at rest.
  - Evaluate `Modifier.focusRestorer()` on the shelf `LazyRow`; keep `ShelfFocusState` if `focusRestorer()` does not deterministically return from the pill to scrolled tiles in Robolectric/UI tests.
- **Slim shelf position indicator:**
  - Add a subtle `3.dp` rounded progress track below the shelf `LazyRow` (inset `48.dp` horizontally, matching hero margins) whose thumb reflects visible/total items from `LazyListState.layoutInfo` (`onSurface` at ~18% track / ~40% thumb). Zero focus stops, instant spatial orientation across the 11 stations.
- **Hero polish & `AnimatedContent`:**
  - Replace duplicated `Animatable`+`LaunchedEffect` track fades in `HeroPanel.kt` and `ScreenOffOverlay.kt` with `AnimatedContent` (200ms fade).
  - Replace the infinite track marquee in `HeroPanel.kt` with `TextOverflow.Ellipsis` + the existing subtle right-edge fade (calmer in a living room, no perpetual scrolling).
  - In `HeroPanel.kt` status line: when `PLAYING`, show `HeroAudioWave(160.dp)` flush-left (preserving flush-left alignment with the track title and `≥ 160dp` width invariant) followed by `12.dp` spacer and `"Gyvai"` (`status_playing`, `labelLarge` `18sp` Medium at `onSurface` `74%` alpha — no `liveRegion` on `"Gyvai"` so TalkBack doesn't announce it on every buffer recovery; keep `liveRegion = Polite` on non-playing status messages).
  - Add a fixed M3 dark error tone (`error = Color(0xFFFFB4AB)`) to `stationScheme` in `RadijasTheme.kt` (no Node palette generator changes needed), tint `NO_CONNECTION` with `MaterialTheme.colorScheme.error`, and add a `StationPaletteTest` assertion verifying `≥ 4.5:1` contrast against every station's hero surface + peak glow.
  - Tighten hero vertical rhythm so there is no awkward dead void between status/wave and `"Patamsinti ekraną"` (e.g., center the top info block vertically in the space above the bottom pill row).
  - Optionally replace the manual `StationName` step-down loop with `BasicText(autoSize = TextAutoSize.StepBased(min = 40.sp, max = 64.sp, step = 4.sp))` only if it passes existing `HeroPanel` / `TypographyTest` checks cleanly; otherwise keep the proven measurer.

### 5.4 Playback, Lifecycle & Uncommitted WIP FFT Hardening
*Files:* `player/RadijasPlaybackService.kt`, `player/RadioPlayerManager.kt`, `player/PowerMetadataClient.kt`, `MainActivity.kt`, `player/AudioLevelState.kt`, `player/PcmSpectrumAnalyzer.kt`, `player/AudioBandDynamics.kt`, `ui/AudioWaveVisualizer.kt`

1. **WIP Audio-Thread FFT Safety (High):**
   - **Throttle by audio presentation time (`playAtUs`):** `writtenFrames` always advances for every incoming buffer so playback-clock sync stays exact. Skip FFT analysis (and do not enqueue into `AudioLevelTimeline` or feed `AdaptiveBandNormalizer`) if `playAtUs - lastAnalyzedPlayAtUs < 33_000L` (~30 Hz cap).
   - **Bounded O(1) windowing:** When analysis is due, analyze at most **2 windows** of 512 frames (single window if ≤1024 frames; max of first + last 512-frame windows if >1024 frames, preserving the `transient later in a large buffer is not dropped` invariant in `PcmSpectrumAnalyzerTest`). Zero-pad partial chunks into the precomputed 512-sample Hann window instead of recomputing `cos()` per sample.
   - **Lock granularity:** Guard `AudioLevelTimeline`, `writtenFrames`, and `lastAnalyzedPlayAtUs` with a lightweight internal `lock = Any()`, keeping the FFT computation itself outside the lock so `getCurrentPositionUs()` polling never blocks on an FFT.
   - **Float PCM guard:** Handle non-16-bit formats (e.g. `C.ENCODING_PCM_FLOAT`) cleanly without crashing or corrupting state.
   - **Smooth stale decay:** In `AudioWaveVisualizer.kt`, decay displayed band levels smoothly toward `0f` when `fresh` flips false instead of snapping to zero in one frame.
2. **`restartStream()` guard (`RadijasPlaybackService.kt`):**
   - Check `if (!player.playWhenReady) return` inside `restartStream()` so a pause arriving before the posted long-pause resume coroutine executes is never overridden.
3. **Activity-recreation guard (`MainActivity.kt`, `RadioPlayerManager.kt`):**
   - Add `ensurePlaying(station)` on `RadioPlayerManager`: wait for `MediaController` connection; if `player.playWhenReady` is already `true` and `currentMediaItem?.mediaId != null`, do not restart the stream (even if mid-reconnect/buffering); if the service is already playing a different station, adopt `currentMediaId` in `MainActivity` UI instead of audibly cutting over. Only call `playStation(startup)` on true cold start / stopped state.
4. **Track title lifecycle (`RadijasPlaybackService.kt`, `PowerMetadataClient.kt`):**
   - **Clear rule (no contradiction):** Keep the current track title during brief `RECONNECTING` hiccups; clear `TrackTitleState` on explicit stop, station switch, `STATE_ENDED`, or when playback stays silent past the `NO_CONNECTION` (30s) threshold.
   - **Power Hit polling:** Change `PowerMetadataClient` to return a small sealed result (`Track(title)` / `EmptyOrStale` / `NetworkError`). On `NetworkError`, retain the previous valid title for up to 2 consecutive failed polls (40s) before clearing; on `EmptyOrStale` (>10 min old), clear immediately. Deduplicate `triggerNotificationUpdate()` so it only fires when the title actually changes.

---

## 6. Left to the Builder

- Exact spacing/padding tweaks inside the bottom-right `ScreenOffOverlay` cluster and hero vertical spacer weights, provided 48dp/27dp overscan margins and contrast tests pass.
- Exact `TextStyle` holder structure for night typography tokens in `RadijasTheme.kt`.
- Whether `focusRestorer()` or `ShelfFocusState` is kept for pill→shelf return (keep whichever passes deterministic return-to-scrolled-tile tests).
- Whether `BasicText(autoSize=...)` replaces the manual `StationName` measurer (only if tests stay green).
- Exact unit-test structure for the new playback, lifecycle, and FFT throttling/thread-safety tests.

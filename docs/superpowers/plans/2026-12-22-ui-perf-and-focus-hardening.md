# UI Lag Elimination & Wake-From-Screen-Off Focus Hardening Plan

Execute sequentially on `main` with clean per-task commits and persistent JDK 21 (`JAVA_HOME=/home/paulius/.cache/radijas-jdk21`).

## Non-Negotiable Product Constraints
- Alphabetical 11 stations (`ehr`..`zip`), Plus Jakarta Sans, full Lithuanian date, NO channel numbers, NO `"Gyvai"` text when playing.
- Carousel always visible, OK-only switching (`focusToTune = false`), `Back` and `Home` stop playback cleanly.
- `ScreenOffOverlay`: pure `#000000` OLED black (NO wave, NO corner glow), 5-min auto-dim while playing, wakes on `NO_CONNECTION`/`onResume`/`onNewIntent`.
- Hard test gates (`StationPaletteTest`, `ScreenOffOverlayTest`, `HeroPanelTest`, `StationShelfTest`, `NowPlayingScreenTest`) intact and passing; zero new Gradle dependencies.

## Task 1 — Eliminate Root & Theme Recomposition Storms + Clean Dead Wiring
- `RadijasTheme.kt`: Cache `ColorScheme` per `stationId` (`cachedStationSchemes` + `defaultStationScheme`).
- `MainActivity.kt`: Add `wakeGeneration`, `externalTuneGeneration`, `setScreenOff(off)`, leaf `AutoScreenOffEffect(...)`, stably `remember` callbacks, remove dead `channelBanner`/`dialVisible`/`previousHistory`/`bannerHandler`/`dialHandler` clutter.
- `NowPlayingScreen.kt`: Remove duplicate `getValue` import, add `wakeGeneration`/`externalTuneGeneration` params, stably `remember` `HeroPanel` callbacks, pass `active = !screenOff`.
- `HeroPanel.kt`: Add `active: Boolean = true`, pass `onFocusChanged = onScreenOffFocusChanged` directly.
- `ScreenOffOverlay.kt`: Clean up unused imports and stale corner-glow comment.
- `AudioWaveVisualizer.kt`: Remove dead `AmbientAudioWave`.
- `StationPaletteTest.kt`: Add `assertSame(stationScheme(id), stationScheme(id))` test.

## Task 2 — Zero-Jank Carousel Scroll, Tile Rendering & Visualizer Performance
- `StationShelf.kt`: Pure draw-phase `Canvas` for `shelf-position-bar`, `drawWithCache` for edge fades, memoized per-tile `onFocused` + `rememberUpdatedState(playingId)`.
- `StationTile.kt`: `focusedGlow = Glow.None`, memoize non-composable derived values.
- `AudioWaveVisualizer.kt`: Static `EnvelopeTable`, remove `collectAsStateWithLifecycle()`, 30fps loop paused when `!active` or silent, `drawWithCache` for brushes/strokes.
- `HeroPanel.kt`: Collect `AudioLevelState.levels` inside `LaunchedEffect(active)` in `BreathingGlow`, fold `TrackFadeProbe` into `HeroHeadline`'s single `BoxWithConstraints`.

## Task 3 — Deterministic Focus Restoration & Wake-From-Screen-Off Hardening
- `StationShelf.kt`: Add `requestTileFocus(...)` suspend helper retrying up to 12 frames on `Boolean` return value; gate `hasRevealed = true` on success; deterministic wake restoration on `screenOff` + `wakeGeneration`; `externalTuneGeneration` for external lit tunes; `lastFocusedId ?: playingId` fallback for `ScreenOffControl` `DirectionDown`.
- `MainActivity.kt`: Wire `wakeGeneration` and `externalTuneGeneration`; increment `externalTuneGeneration++` on service adoption, voice search, and hardware remote keys (`CH±`, `MEDIA_NEXT/PREV`, digits).
- `ScreenOffPolicy.kt`: Update stale `/ MENU` KDoc comments.
- Tests: Add 3 regression tests in `StationShelfTest.kt` and 1 in `HeroPanelTest.kt`.

## Final Gate
- Full clean `testDebugUnitTest --rerun-tasks assembleDebug`.
- Deploy `app-debug.apk` to Telia DV8919X-LT (`192.168.31.21:5555`), verify D-pad scroll + screen-off/wake, capture `dumpsys gfxinfo` before/after comparison.

# Radijas TV — Polish & Simplify (Approach A) Implementation Plan

> **For agentic workers:** Execute via `/lead-worker` (Neon Lead orchestrates and reviews; Muse Ember 1.1 High workers implement and run tests). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Polish Radijas TV's ambient screen-off, typography (Plus Jakarta Sans), Compose-for-TV components, and playback/FFT reliability while strictly preserving the one-screen, zero-menu design and existing uncommitted WIP.

**Architecture:** Five bounded tasks split cleanly along UI (Tasks 1–3: typography/theme → bottom-right screen-off → TV Surface/shelf/hero polish) and audio/playback core (Task 4: FFT throttling & locking; Task 5: stream restart, activity recreation, and track-title resilience). Tasks 4 and 5 touch zero UI files and can run independently of Tasks 1–3.

**Tech Stack:** Kotlin 2.4.20, AGP 9.2.0, Jetpack Compose BOM `2026.09.00` (Foundation `1.12.1`), `androidx.tv:tv-material:1.1.0`, Media3 `1.11.0`, Robolectric + JUnit4 unit tests (`JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest`).

**Spec:** [docs/superpowers/specs/2026-12-20-polish-and-simplify-design.md](../specs/2026-12-20-polish-and-simplify-design.md)

## Global Constraints

- **Zero new Gradle dependencies** — use only `tv-material:1.1.0` and Compose Foundation `1.12.1` already in `gradle/libs.versions.toml`.
- **Min SDK 24 / Target SDK 36** — no API-33-only `RuntimeShader` requirements without fallback.
- **Preserve uncommitted WIP** — never revert or overwrite existing working-tree changes; **hold commits** until the full pass is reviewed so the user decides how to commit alongside their WIP.
- **Contrast & dimness gates are hard invariants** — `StationPaletteTest` (`≥ 4.5:1` text, `≥ 6:1` focus ring) and `ScreenOffOverlayTest` (`≤ 0.40` night alpha, `fontScale 1.3` fit) must pass without weakening thresholds.
- **Test runner:** Host default JDK 25 is JRE-only (no `javac`). Run all Gradle test commands with JDK 21 (`JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest`).

## Review Focus

1. **Lithuanian diacritics + tabular digits in Plus Jakarta Sans TTFs:** Subsetted Google Fonts builds can silently omit `ą č ę ė į š ų ū ž` or `tnum` — pinned in Task 1 via `fontTools` verification and `TypographyTest`.
2. **Hero clock alpha over peak top-right glow across all 11 stations:** Demoting the clock to `80%` alpha could dip below `4.5:1` on a brighter station glow — pinned in Task 1 (`StationPaletteTest`) with automatic fallback up to `90%`.
3. **Large PCM buffers with late transients under 33ms FFT throttle:** Naive first-window throttling drops a transient at the tail of a 4096-frame buffer — pinned in Task 4 (`PcmSpectrumAnalyzerTest` + `AudioBandDynamicsTest`).
4. **Screen-off clock vertical stability when station/track lines appear or disappear:** Conditional lines in a top-aligned column would shift the clock — pinned in Task 2 (`ScreenOffOverlayTest`) by bottom-anchoring clock+date at `Alignment.BottomEnd`.
5. **Activity recreation while service is mid-reconnect or on another station:** `onCreate` calling `playStation(startup)` would audibly interrupt playback or reset backoff — pinned in Task 5 (`RadioPlayerManager` + `MainActivity` tests).

---

### Task 1: Plus Jakarta Sans, Typography Tokens & Error Color Role

**Files:**
- Create: `app/src/main/res/font/plus_jakarta_sans_light.ttf`, `plus_jakarta_sans_regular.ttf`, `plus_jakarta_sans_medium.ttf`, `plus_jakarta_sans_semibold.ttf`
- Create: `app/src/main/assets/licenses/PlusJakartaSans-OFL.txt`
- Delete: `app/src/main/res/font/outfit_regular.ttf`, `outfit_medium.ttf`, `outfit_semibold.ttf`, `outfit_bold.ttf`, `app/src/main/assets/licenses/Outfit-OFL.txt`
- Modify: `NOTICE`, `app/src/main/java/lt/radijas/tv/ui/theme/RadijasTheme.kt`
- Test: `app/src/test/java/lt/radijas/tv/TypographyTest.kt`, `app/src/test/java/lt/radijas/tv/StationPaletteTest.kt`

**Interfaces:**
- Consumes: `StationColors` from `ui/theme/StationPalette.kt`
- Produces:
  - `PlusJakartaSansFontFamily` (Light 300, Regular 400, Medium 500, SemiBold 600) in `ui/theme/RadijasTheme.kt`
  - `RadijasTypography`: `displayLarge` (`64.sp` SemiBold, `-1.2.sp`, `includeFontPadding = false`), `displayMedium` (`44.sp` Light, `-1.2.sp`, `tnum`, `includeFontPadding = false`), `headlineSmall` (`32.sp` Regular), `titleMedium` (`28.sp` SemiBold), `labelLarge` (`18.sp` Medium)
  - `RadijasNightTypography` (object in `RadijasTheme.kt`): `clock` (`54.sp` Light, `-1.5.sp`, `tnum`, `includeFontPadding = false`), `track` (`24.sp` Regular)
  - `HeroClockAlpha` constant (`0.80f`, or minimum passing value up to `0.90f` that satisfies `StationPaletteTest`)
  - `stationScheme(...)` with `error = Color(0xFFFFB4AB)`

- [ ] **Step 1: Fetch official static Latin-ext Plus Jakarta Sans TTFs + OFL license and verify glyphs**
  Download static TTFs (Light 300, Regular 400, Medium 500, SemiBold 600) and `OFL.txt` from the official `tokotype/PlusJakartaSans` GitHub release (or Google Fonts `google/fonts/ofl/plusjakartasans`), verify with `python3` (`fontTools`) that every file contains all Lithuanian diacritics (`ą č ę ė į š ų ū ž Ą Č Ę Ė Į Š Ų Ū Ž`) and `tnum` with uniform digit advance widths. Remove `outfit_*.ttf` and `Outfit-OFL.txt`; update `NOTICE`.

- [ ] **Step 2: Write failing tests in `TypographyTest.kt` and `StationPaletteTest.kt`**
  - In `TypographyTest.kt`: assert `RadijasTypography.displayMedium` (`44.sp`, `tnum`), `RadijasNightTypography.clock` (`54.sp`, `tnum`), `RadijasNightTypography.track` (`24.sp`), and that all 4 Plus Jakarta Sans font resources resolve.
  - In `StationPaletteTest.kt`: add contrast assertion `contrastRatio(scheme.error, surface) >= 4.5` and `contrastRatio(scheme.error, heroGlowPeak) >= 4.5` across all 11 stations, plus verify `HeroClockAlpha` over peak top-right glow `>= 4.5` across all 11 stations.

- [ ] **Step 3: Run tests to verify they fail**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.TypographyTest" --tests "lt.radijas.tv.StationPaletteTest"`
  Expected: FAIL (missing `RadijasNightTypography`, `HeroClockAlpha`, `error` role).

- [ ] **Step 4: Implement `RadijasTheme.kt` updates**
  Wire `PlusJakartaSansFontFamily`, tokenised `RadijasTypography`, `RadijasNightTypography`, `HeroClockAlpha` (starting at `0.80f`; bump only if `StationPaletteTest` fails on any station), and `error = Color(0xFFFFB4AB)` in `stationScheme()`.

- [ ] **Step 5: Run tests to verify they pass**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.TypographyTest" --tests "lt.radijas.tv.StationPaletteTest"`
  Expected: PASS.

---

### Task 2: Quiet Bottom-Right `ScreenOffOverlay` & Smooth Ambient Wave

**Files:**
- Modify: `app/src/main/java/lt/radijas/tv/ui/ScreenOffOverlay.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/AudioWaveVisualizer.kt`
- Test: `app/src/test/java/lt/radijas/tv/ScreenOffOverlayTest.kt`

**Interfaces:**
- Consumes: `RadijasNightTypography.clock`, `RadijasNightTypography.track`, `RadijasTypography.labelLarge` from Task 1.
- Produces: Updated `ScreenOffOverlay(...)` (same public signature) with bottom-right ambient cluster, 600ms animated OLED pixel-shift, smooth stale-sample decay in `AudioWaveVisualizer`, and `40ms` ambient wave loop interval.

- [ ] **Step 1: Update/add tests in `ScreenOffOverlayTest.kt`**
  - Update old centered-116sp / date-above-track assertions to assert:
    - Clock uses `54.sp` (`RadijasNightTypography.clock`) and sits in the bottom-right quadrant (`BottomEnd`).
    - When both `stationName` and `trackTitle` are non-null, both render (station above track, both above clock); when `trackTitle == null`, station name renders in the track slot.
    - Clock Y coordinate does **not** shift when `trackTitle` appears/disappears or when the wake hint fades.
    - Wake hint sits at `BottomStart` and does not overlap the bottom-right cluster.
    - All night text/accent alphas stay `<= 0.40f` (station `0.38f`, track `0.34f`, clock `0.38f`, date `0.28f`) and `fontScale = 1.3f` fits cleanly inside `48.dp`/`27.dp` overscan margins.

- [ ] **Step 2: Run `ScreenOffOverlayTest` to verify it fails**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.ScreenOffOverlayTest"`
  Expected: FAIL.

- [ ] **Step 3: Implement bottom-right `ScreenOffOverlay.kt` and smooth wave decay in `AudioWaveVisualizer.kt`**
  - Replace the two centered `Column`s in `ScreenOffOverlay.kt` with a single `Column` (`Alignment.BottomEnd`, `widthIn(max = 560.dp)`, `horizontalAlignment = Alignment.End`) shifted by `animateDpAsState(targetValue = shiftX/Y, animationSpec = tween(600))`.
  - Stack top-to-bottom: `AmbientAudioWave` → optional station name (`18.sp` Medium, `primary.copy(alpha = 0.38f)`) → `AnimatedContent` track/fallback (`RadijasNightTypography.track`, `onSurface.copy(alpha = 0.34f)`, `maxLines = 2`, `Ellipsis`) → clock (`RadijasNightTypography.clock`, `onSurface.copy(alpha = 0.38f)`) → date (`18.sp` Regular, `onSurface.copy(alpha = 0.28f)`).
  - Anchor wake hint at `Alignment.BottomStart`.
  - In `AudioWaveVisualizer.kt`: when `fresh` becomes false, decay displayed band levels smoothly toward `0f` using the existing release smoothing instead of snapping to `0f` in one frame; increase `AmbientAudioWave` frame delay from `25L` to `40L`.

- [ ] **Step 4: Run tests to verify they pass**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.ScreenOffOverlayTest"`
  Expected: PASS.

---

### Task 3: Native Compose for TV (`StationTile` Surface, Deterministic `↑`, Shelf Bar & Hero Polish)

**Files:**
- Modify: `app/src/main/java/lt/radijas/tv/ui/StationTile.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/StationShelf.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/HeroPanel.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/HeroClock.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/NowPlayingScreen.kt`
- Test: `app/src/test/java/lt/radijas/tv/HeroPanelTest.kt`, `app/src/test/java/lt/radijas/tv/HeroClockTest.kt`, `app/src/test/java/lt/radijas/tv/StationShelfTest.kt` (or existing shelf/tile UI test files)

**Interfaces:**
- Consumes: `RadijasTypography.displayMedium`, `HeroClockAlpha`, `MaterialTheme.colorScheme.error` from Task 1.
- Produces:
  - `StationTile` built on `androidx.tv.material3.Surface(onClick = ...)` with `upFocusRequester: FocusRequester? = null`
  - `StationShelf` accepting `screenOffFocusRequester: FocusRequester` and rendering a slim `3.dp` non-focusable position bar (`testTag = "shelf-position-bar"`)
  - `HeroPanel` accepting `screenOffFocusRequester: FocusRequester` for the screen-off pill, rendering `HeroAudioWave(160.dp)` + `"Gyvai"` when `PLAYING`, tinting `NO_CONNECTION` with `colorScheme.error`, using `AnimatedContent` for track/status transitions and `Ellipsis` + right-edge fade (no infinite marquee).

- [ ] **Step 1: Write/update UI tests for Hero, Clock, Shelf, and Tile**
  - `HeroClockTest`: verify `HeroClock` uses `displayMedium` (`44.sp`) and `HeroClockAlpha`.
  - `HeroPanelTest`: verify `PLAYING` shows both `HeroAudioWave` (flush-left, `>= 160.dp`) and `"Gyvai"` text to its right without `liveRegion`; verify `NO_CONNECTION` uses `colorScheme.error`; verify track title uses `Ellipsis` (no infinite marquee).
  - Shelf/Tile test: verify pressing `DPAD_UP` from the rightmost tile moves focus directly to `"Patamsinti ekraną"` (`screenOffFocusRequester`); verify `shelf-position-bar` exists and is not focusable; verify tile `station-tile-<id>` test tag and `"Groja"` TalkBack `stateDescription` still pass on `tv.material3.Surface`.

- [ ] **Step 2: Run UI tests to verify they fail**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.HeroPanelTest" --tests "lt.radijas.tv.HeroClockTest" --tests "lt.radijas.tv.*Shelf*" --tests "lt.radijas.tv.*Tile*"`
  Expected: FAIL.

- [ ] **Step 3: Implement `StationTile.kt`, `StationShelf.kt`, `HeroClock.kt`, `HeroPanel.kt`, `NowPlayingScreen.kt`**
  - `StationTile`: migrate to `androidx.tv.material3.Surface(onClick = onSelect, ...)` with per-tile `remember(stationColors, isPlaying)` `ClickableSurfaceDefaults.colors(...)`, `ClickableSurfaceDefaults.border(...)` (`3.dp` focused / `1.dp` resting at `0.16f` alpha), `ClickableSurfaceDefaults.scale(focusedScale = 1.06f)`, `ClickableSurfaceDefaults.glow(Glow.None, Glow.None, Glow.None)`, `8.dp` playing dot, `focusProperties { if (upFocusRequester != null) up = upFocusRequester }`. Preserve `station-tile-${station.id}` tag and `"Groja"` `stateDescription`.
  - `StationShelf`: wire `screenOffFocusRequester` to every tile; add slim `3.dp` rounded position bar below `LazyRow` (`48.dp` horizontal padding, thumb fraction/offset from `listState.layoutInfo`, `onSurface` 18% track / 40% thumb). Evaluate `Modifier.focusRestorer()`; keep `ShelfFocusState` if `focusRestorer()` does not pass deterministic pill→scrolled-tile return tests.
  - `HeroClock`: switch to `MaterialTheme.typography.displayMedium` at `onSurface.copy(alpha = HeroClockAlpha)`.
  - `HeroPanel`: attach `screenOffFocusRequester` to `ScreenOffControl` (raise rest border alpha `0.10f → 0.18f`); replace manual `Animatable` track fade with `AnimatedContent` (200ms); replace `basicMarquee` with `TextOverflow.Ellipsis` + right-edge fade; show `HeroAudioWave(160.dp)` + `12.dp` + `"Gyvai"` (`labelLarge`, `onSurface` 74%, no `liveRegion`) when `PLAYING`; tint `NO_CONNECTION` with `colorScheme.error`; tighten hero vertical rhythm so the top info block sits balanced above the bottom pill.
  - `NowPlayingScreen`: create `screenOffFocusRequester = remember { FocusRequester() }` and pass to both `HeroPanel` and `StationShelf`.

- [ ] **Step 4: Run all UI tests to verify they pass**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.*"`
  Expected: PASS.

---

### Task 4: WIP Audio-Thread FFT Throttling & Thread Safety

**Files:**
- Modify: `app/src/main/java/lt/radijas/tv/player/PcmSpectrumAnalyzer.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/AudioLevelState.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/AudioBandDynamics.kt`
- Test: `app/src/test/java/lt/radijas/tv/PcmSpectrumAnalyzerTest.kt`, `app/src/test/java/lt/radijas/tv/AudioBandDynamicsTest.kt`

**Interfaces:**
- Consumes: Existing `AudioBandLevels`, `AdaptiveBandNormalizer`, `AudioLevelTimeline` in `AudioBandDynamics.kt`.
- Produces:
  - Bounded `PcmSpectrumAnalyzer.analyze(...)` (max 2 windows of 512 frames: single window if `<= 1024` frames, max of first + last 512-frame windows if `> 1024` frames; zero-padded precomputed 512-sample Hann window for partial chunks — zero `cos()` calls inside `analyze()`).
  - Presentation-time throttled (`MIN_ANALYSIS_INTERVAL_US = 33_000L`) and synchronized `SynchronizedAudioLevelTracker` (advances `writtenFrames` on every buffer; skips FFT when `< 33_000L` since `lastAnalyzedPlayAtUs`; locks timeline + counters with internal `lock = Any()` while running FFT outside the lock; gracefully ignores non-PCM16 encodings like `C.ENCODING_PCM_FLOAT`).

- [ ] **Step 1: Write failing tests in `PcmSpectrumAnalyzerTest.kt` and `AudioBandDynamicsTest.kt`**
  - Verify `PcmSpectrumAnalyzer` still catches a transient at the end of a large (e.g. 4096-frame) buffer AND handles partial buffers (`< 512` frames) cleanly without NaN/crash.
  - Verify `SynchronizedAudioLevelTracker`:
    1. Throttles analysis to `>= 33_000L` `playAtUs` intervals while still advancing `writtenFrames` accurately across skipped buffers.
    2. Handles concurrent `handleBuffer` + `pollForPosition` + `flush` calls across two threads without throwing `ConcurrentModificationException` or corrupting state.
    3. Ignores `C.ENCODING_PCM_FLOAT` in `flush(...)` cleanly (clears state, does not crash or emit garbage).

- [ ] **Step 2: Run audio tests to verify they fail**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.PcmSpectrumAnalyzerTest" --tests "lt.radijas.tv.AudioBandDynamicsTest"`
  Expected: FAIL.

- [ ] **Step 3: Implement bounded windowing, 33ms `playAtUs` throttling, and fine-grained locking**
  Update `PcmSpectrumAnalyzer.kt` (precomputed 512-sample Hann table, zero-pad partial chunks, max 2 windows for large buffers) and `AudioLevelState.kt` / `AudioBandDynamics.kt` (internal `lock = Any()` around timeline & frame counters; FFT outside lock; `MIN_ANALYSIS_INTERVAL_US = 33_000L` check; `C.ENCODING_PCM_FLOAT` guard).

- [ ] **Step 4: Run audio tests to verify they pass**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.PcmSpectrumAnalyzerTest" --tests "lt.radijas.tv.AudioBandDynamicsTest"`
  Expected: PASS.

---

### Task 5: Playback, Lifecycle & Track-Title Resilience

**Files:**
- Modify: `app/src/main/java/lt/radijas/tv/player/PowerMetadataClient.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/RadijasPlaybackService.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/RadioPlayerManager.kt`
- Modify: `app/src/main/java/lt/radijas/tv/MainActivity.kt`
- Test: `app/src/test/java/lt/radijas/tv/PowerMetadataTest.kt`, `app/src/test/java/lt/radijas/tv/RelaunchPolicyTest.kt`, `app/src/test/java/lt/radijas/tv/TrackTitlePolicyTest.kt` (create if needed)

**Interfaces:**
- Consumes: `TrackTitleState`, `RelaunchPolicy`, `StartupStation`, `PlayerStatus`.
- Produces:
  - `PowerMetadataClient.FetchResult` sealed interface: `Track(val title: String)`, `EmptyOrStale`, `NetworkError`, plus `fetchPowerTitle(stationId: String): FetchResult`
  - `PowerTitleRetryPolicy` (or pure helper): retains previous title for up to `2` consecutive `NetworkError` results, clears on `3rd` consecutive `NetworkError` or any `EmptyOrStale`
  - `RadioPlayerManager.ensurePlaying(station: RadioStation)` — waits for controller connection; skips `playStation` if `player.playWhenReady && player.currentMediaItem?.mediaId != null`
  - `RadijasPlaybackService.restartStream()` guarded by `if (!player.playWhenReady) return`; clears `TrackTitleState` on `STATE_ENDED` / stop / switch / `NO_CONNECTION` (30s silence), preserves during brief `RECONNECTING`; deduplicates `triggerNotificationUpdate()` in `syncPowerMetadata()`.

- [ ] **Step 1: Write failing unit tests**
  - `PowerMetadataTest`: test `FetchResult` retention policy — `NetworkError` #1 and #2 keep previous title; `NetworkError` #3 clears; `EmptyOrStale` clears immediately; `Track(same)` does not trigger redundant notification update.
  - `TrackTitlePolicyTest` / service policy test: verify `restartStream` guard skips when `playWhenReady == false`; verify `TrackTitleState` clears on `STATE_ENDED` and after 30s `NO_CONNECTION` silence, but stays intact during brief `RECONNECTING`.
  - `RelaunchPolicyTest` (or `StartupAdoptTest`): verify `ensurePlaying(startup)` skips restart when controller already has `playWhenReady == true` on the same station (including mid-reconnect) and adopts `currentMediaId` when service is already playing a different station.

- [ ] **Step 2: Run playback/lifecycle tests to verify they fail**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --tests "lt.radijas.tv.PowerMetadataTest" --tests "lt.radijas.tv.RelaunchPolicyTest" --tests "lt.radijas.tv.TrackTitlePolicyTest"`
  Expected: FAIL.

- [ ] **Step 3: Implement `PowerMetadataClient.kt`, `RadijasPlaybackService.kt`, `RadioPlayerManager.kt`, `MainActivity.kt`**
  - Update `PowerMetadataClient` with `FetchResult` sealed interface (`Track`, `EmptyOrStale`, `NetworkError`).
  - Update `RadijasPlaybackService`: guard `restartStream()` with `if (!player.playWhenReady) return`; wire `FetchResult` retention + notification dedup in `syncPowerMetadata()`; clear `TrackTitleState` on `STATE_ENDED` and on 30s `NO_CONNECTION` timer while keeping it across brief `RECONNECTING`.
  - Update `RadioPlayerManager`: add `ensurePlaying(station)` so async connect checks live `player.playWhenReady` and `player.currentMediaItem?.mediaId` before deciding whether to start `station`.
  - Update `MainActivity.onCreate`: call `playerManager.ensurePlaying(startup)` instead of unconditional `playStation(startup)`, and collect `playerManager.currentMediaId` to adopt an already-playing station in UI state if the service is on a different station.

- [ ] **Step 4: Run full test suite**
  Run: `JAVA_HOME=/tmp/jdk21-audit ./gradlew testDebugUnitTest --rerun-tasks`
  Expected: BUILD SUCCESSFUL, all existing 144 + new tests PASS, 0 failures/errors/skipped.

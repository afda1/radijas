# Radijas 2.0 ("The Tuner Light") Implementation Plan

> **For agentic workers:** Execute via `/lead-worker` — Worker 1 (`2f1cb178-9287-4672-b60a-680d87b3b4ac`) builds Track A (Data, Audio Engine & Platform Citizenship), Worker 2 (`a1d6d211-787e-4cba-b4d1-b15bb4ecff66`) builds Track B (Palettes, Remote Ergonomics & "The Tuner Light" UI). Use `flock /tmp/radijas-gradle.lock` around every `./gradlew` call with `JAVA_HOME=/tmp/jdk21-audit`.

**Spec:** [docs/superpowers/specs/2026-12-20-tuner-light-design.md](../specs/2026-12-20-tuner-light-design.md)

## Global Constraints
- Zero new Gradle dependencies.
- Preserve all 11 existing station `id`s and HTTPS stream URLs.
- Keep `StationPaletteTest` (`≥ 4.5:1` text, `≥ 6:1` focus ring) and `ScreenOffOverlayTest` (`≤ 0.40` night alpha, `fontScale 1.3` fit) strictly green without weakening thresholds.
- Run Gradle under `flock /tmp/radijas-gradle.lock bash -c 'JAVA_HOME=/tmp/jdk21-audit ./gradlew ...'`.
- Hold commits until Lead runs full verification & captures fresh 1920×1080 screenshots.

---

### Track A (Worker 1): Curated Data, Tuner Acoustics & Platform Citizenship

**Files:**
- Modify: `app/src/main/java/lt/radijas/tv/data/model/RadioStation.kt`
- Modify: `app/src/main/java/lt/radijas/tv/data/repository/RadioRepository.kt`
- Create: `app/src/main/java/lt/radijas/tv/player/GainLimiterAudioProcessor.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/RadijasPlaybackService.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/SessionCommandPolicy.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/RadijasNotificationProvider.kt`
- Modify: `app/src/main/java/lt/radijas/tv/player/RadioPlayerManager.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/res/xml/shortcuts.xml`
- Create/Update Tests: `GainLimiterAudioProcessorTest.kt`, `RadioRepositoryTest.kt` (or existing catalog test), `SessionCommandPolicyTest.kt`, `RadijasNotificationProviderTest.kt` (or existing notification test)

- [ ] **A1: Curated station catalog (`1..11`) + `gainDb` + search/neighbor helpers**
  Add `channelNumber: Int` and `gainDb: Float = 0f` to `RadioStation`. Reorder `RadioRepository.stations` to curated 1–11 order (keeping all 11 `id`s and HTTPS URLs intact). Add `stationByChannel`, `nextStation`, `previousStation`, `searchStations`. Update catalog tests (replacing alphabetical assertion with curated `1..11` unique sequential channel assertion).
- [ ] **A2: `GainLimiterAudioProcessor` + Dual A/B Crossfade & Neighbor Pre-warm**
  Implement PCM16 `GainLimiterAudioProcessor` (smooth gain ramp from `gainDb`, soft peak limiter above `0.85` FS) with unit tests verifying gain scaling, soft limiting (no hard clipping/NaN), and zero-dB passthrough. Wire it into `DefaultAudioSink` in `RadijasPlaybackService`. Add dual-player A/B equal-power 650ms crossfade (with safe fallback fade-out/fade-in), neighbor pre-warm (`prewarm`), and 300ms reconnect fade-in.
- [ ] **A3: Platform Citizenship (Session unlock, Voice Search, Shortcuts, Notification PREV/NEXT/STOP)**
  Update `SessionCommandPolicy` to grant external/system/Assistant/notification controllers `COMMAND_PLAY_PAUSE`, `COMMAND_STOP`, `COMMAND_SET_MEDIA_ITEM`, `COMMAND_SEEK_TO_NEXT`, `COMMAND_SEEK_TO_PREVIOUS`, `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM`, `COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM` + `COMMAND_GET_*`. Wire `onSearch`/`onGetSearchResults` + `MEDIA_PLAY_FROM_SEARCH` + `shortcuts.xml`. Add `ACTION_PREV` and `ACTION_NEXT` alongside `ACTION_STOP` in `RadijasNotificationProvider` & `RadijasPlaybackService.onStartCommand`. Expose `tuneNext()`, `tunePrevious()`, `tuneByChannel(Int)`, `prewarm(RadioStation)` on `RadioPlayerManager`.
- [ ] **A4: Run Track A tests under flock**

---

### Track B (Worker 2): Distinct Palettes, Blind-Operation Remote & "The Tuner Light" UI

**Files:**
- Modify: `app/src/main/java/lt/radijas/tv/ui/theme/StationPalette.kt` (and `tools/palette/generate.mjs` if applicable)
- Modify: `app/src/main/java/lt/radijas/tv/MainActivity.kt`
- Modify: `app/src/main/java/lt/radijas/tv/LeavePlaybackGuard.kt` (or remove Home-stop call in `MainActivity`)
- Modify: `app/src/main/java/lt/radijas/tv/ScreenOffPolicy.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/NowPlayingScreen.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/HeroPanel.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/HeroClock.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/StationShelf.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/StationTile.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/AudioWaveVisualizer.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/ScreenOffOverlay.kt`
- Modify: `app/src/main/java/lt/radijas/tv/ui/NowPlayingUiState.kt`
- Create/Update Tests: `StationPaletteTest.kt`, `ScreenOffPolicyTest.kt`, `HeroPanelTest.kt`, `HeroClockTest.kt`, `StationShelfTest.kt`, `ScreenOffOverlayTest.kt`, `NowPlayingScreenTest.kt`

- [ ] **B1: 11 genuinely distinct brand palettes**
  Differentiate duplicate palettes (`powerhit`, `rockfm`, `ehr`, `goldfm`, `powerhitgold`, `zipfm`, `m1`, `m1plius`, `lietus`, `relax`, `radiocentras`) so every station casts a unique room light while passing `StationPaletteTest` (`≥ 4.5:1` text, `≥ 6:1` focus ring, `error ≥ 4.5:1`).
- [ ] **B2: Blind-operation remote, background playback on Home & real brightness dimming (`MainActivity.kt`, `ScreenOffPolicy.kt`)**
  Remove stop-on-`onUserLeaveHint` so radio plays in background on Home. Wire `KEYCODE_CHANNEL_UP/DOWN`, `MEDIA_NEXT/PREVIOUS`, `KEYCODE_1..9` & `KEYCODE_0` (= 10) — working in screen-off mode **without waking the screen**! Wire 1-deep `previousStationId` on `BACK` (first press returns to previous station, second exits). Wire `KEYCODE_PROG_RED` / `KEYCODE_MENU` to toggle screen-off. Set `window.attributes.screenBrightness = 0.01f` when `screenOff` is active and restore previous brightness on wake. Track transient `channelBanner` (`2.5s`) and `dialVisible` (`4.5s` auto-hide while playing).
- [ ] **B3: "The Tuner Light" full-bleed UI (`NowPlayingScreen`, `HeroPanel`, `HeroClock`, `AudioWaveVisualizer`, `StationShelf`, `StationTile`)**
  Abolish the nested hero card box & border; render a full-bleed edge-to-edge brand-color light field (`0.42f → 0.16f → 0f`) breathing ±8% with `AudioLevelState` bass energy. Show station logo + channel badge (`1..11`), make **live song title #1 hero** (falling back to station name when absent), add full-width low-alpha reactive wave ribbon, quiet single-line top-right clock (`14:38 · Šeštadienis`), transient `2.5s` channel banner (`6 · Lietus`), and transient bottom dial strip with channel badges, focused brand glow, and `180ms`-debounced **focus-to-tune**. Keep quiet bottom-right `ScreenOffOverlay` + subtle bass-breathing thread.
- [ ] **B4: Run Track B UI tests under flock**

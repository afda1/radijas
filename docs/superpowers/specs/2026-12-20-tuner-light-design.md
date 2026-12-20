# Radijas 2.0 — "The Tuner Light" Design Spec

**Date:** 2026-12-20
**Status:** Approved ("Proceed with all")
**Base Commit:** `dc3e3d1` (Approach A checkpoint on `main`)

---

## 1. Vision

Transform Radijas from a clean card-grid TV app into a **living-room radio appliance**:
- **Sound like a physical tuner:** dual-player A/B equal-power crossfade, neighbor pre-warming, and per-station loudness normalization + soft peak limiter.
- **Operate blind by feel:** curated channel order `1–11`, `CH±` / `MEDIA_NEXT/PREV` / `0–9` direct tuning (even in screen-off mode), focus-to-tune on the dial, 1-deep previous station on `BACK`, and a transient `2.5s` TV channel banner (`6 · Lietus`).
- **Be a first-class Android TV citizen:** unlock `SessionCommandPolicy` for Google TV Now Playing, HDMI-CEC media buttons, and Google Assistant voice search (`MEDIA_PLAY_FROM_SEARCH` + `shortcuts.xml`), keep playing in the background on Home, and add PREV/NEXT/STOP to the notification.
- **Look like light in a room ("The Tuner Light"):** abolish the nested hero card box in favor of a full-bleed brand-color light field that breathes subtly with live bass energy, distinct palettes for all 11 stations, prominent station logo + song-first hero hierarchy, quiet single-line top-right clock, a transient bottom dial strip that melts away after `4.5s` of idle, and real `screenBrightness = 0.01f` dimming on the user's quiet bottom-right screen-off overlay.

---

## 2. Locked Interfaces & Contracts

### 2.1 Curated Station Model (`RadioStation.kt`, `RadioRepository.kt`)
- `RadioStation` adds:
  - `val channelNumber: Int` (`1..11`)
  - `val gainDb: Float = 0f` (per-station loudness offset in dB — e.g. gentle attenuation `-2.5f..-3.5f` on heavily compressed pop/CHR feeds like Power Hit / EHR / ZIP FM, `+1.0f..+1.5f` on quieter mellow feeds like Relax FM / Lietus)
- Curated order (`1..11`, no longer alphabetical):
  1. `lietus` (Lietus) — `+1.0f` dB
  2. `m1` (M-1) — `-1.5f` dB
  3. `radiocentras` (Radiocentras) — `-1.0f` dB
  4. `relax` (Relax FM) — `+1.5f` dB
  5. `goldfm` (Gold FM) — `0.0f` dB
  6. `m1plius` (M-1 Plius) — `-1.0f` dB
  7. `zipfm` (ZIP FM) — `-2.5f` dB
  8. `powerhit` (Power Hit Radio) — `-3.0f` dB
  9. `ehr` (European Hit Radio) — `-2.5f` dB
  10. `rockfm` (Rock FM) — `-1.5f` dB
  11. `powerhitgold` (Power Hit Radio Gold) — `-2.5f` dB
  *(Preserve exact existing station `id`s and HTTPS stream URLs!)*
- `RadioRepository` helpers:
  - `stationByChannel(channelNumber: Int): RadioStation?`
  - `nextStation(currentId: String): RadioStation` (wraps 11 → 1)
  - `previousStation(currentId: String): RadioStation` (wraps 1 → 11)
  - `searchStations(query: String): List<RadioStation>` (case-insensitive, diacritic-tolerant match on name/id/channel number for voice search)

### 2.2 Audio Engine (`GainLimiterAudioProcessor.kt`, `RadijasPlaybackService.kt`, `RadioPlayerManager.kt`)
- **`GainLimiterAudioProcessor`:** PCM16 `AudioProcessor` inserted in `DefaultAudioSink` before `TeeAudioProcessor` (or alongside it): applies linear gain from `gainDb` + smooth soft-clipping limiter (`tanh`-like knee above `0.85` full scale) so no station clips or blasts. Supports runtime `setGainDb(db: Float)` with smooth per-sample ramp (no clicks).
- **Dual A/B Crossfade + Neighbor Pre-warm (`RadijasPlaybackService.kt`):**
  - Maintain primary active ExoPlayer + standby ExoPlayer for smooth **650ms equal-power crossfade** (`cos(t * π/2)` / `sin(t * π/2)`) on station switch (falling back cleanly to 250ms fade-out → switch → 400ms fade-in if standby isn't ready).
  - Pre-warm standby player when `prewarm(stationId)` is requested (or automatically pre-warm next station once active stream is `STATE_READY`) with volume `0f`, `playWhenReady = false`, fast `4s` connect timeout on pre-warm.
  - On reconnect recovery (`STATE_READY` after error), fade volume up smoothly over `300ms`.
- **`RadioPlayerManager` additions:**
  - `tuneNext()` / `tunePrevious()` / `tuneByChannel(channel: Int)` / `prewarm(station: RadioStation)` (via custom `SessionCommand`s or `seekToNext`/`seekToPrevious`/`setMediaItem`).

### 2.3 Platform Citizenship (`SessionCommandPolicy.kt`, `RadijasNotificationProvider.kt`, `AndroidManifest.xml`, `shortcuts.xml`)
- **Unlock `SessionCommandPolicy`:** External/system/Assistant/notification controllers receive `COMMAND_PLAY_PAUSE`, `COMMAND_STOP`, `COMMAND_SET_MEDIA_ITEM`, `COMMAND_SEEK_TO_NEXT`, `COMMAND_SEEK_TO_PREVIOUS`, `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM`, `COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`, plus all `COMMAND_GET_*` commands (keeping dangerous/seek-within-live-stream commands like `COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM` off).
- **Voice search:** Implement `onSearch` + `onGetSearchResults` in `RadijasPlaybackService` (`MediaLibraryService`), add `android.media.action.MEDIA_PLAY_FROM_SEARCH` intent-filter in `AndroidManifest.xml`, and add `app/src/main/res/xml/shortcuts.xml` with voice capability shortcuts for the stations.
- **Background playback on Home:** Remove stop-on-`onUserLeaveHint` (audio keeps playing under Google TV launcher via FGS + Now Playing card; returning to the app re-adopts via `ensurePlaying()`; notification `"Stabdyti"` or explicit `STOP` stops playback).
- **Notification actions:** Previous station (`ACTION_PREV`), Next station (`ACTION_NEXT`), Stop (`ACTION_STOP`) in `RadijasNotificationProvider`.

### 2.4 Blind-Operation Remote & "The Tuner Light" UI (`MainActivity.kt`, `ui/**`)
- **11 distinct brand palettes (`StationPalette.kt`):** Give every station a genuinely distinct brand hue (differentiate Power Hit vivid magenta-red, Rock FM crimson-ember, EHR electric violet-indigo, Gold FM warm gold, Power Hit Gold copper-amber, ZIP FM cobalt blue, M-1 royal blue, M-1 Plius coral-orange, Lietus forest emerald, Relax FM calm teal, Radiocentras bright cyan-blue) while keeping `StationPaletteTest` `≥ 4.5:1` text and `≥ 6:1` focus ring gates strictly green.
- **Full-bleed "Tuner Light" stage (`NowPlayingScreen.kt`, `HeroPanel.kt`):**
  - Remove the nested 28dp hero card box & border. Full-bleed edge-to-edge station-colored radial light field (`0.42f → 0.16f → 0f`) that **breathes ±8% in brightness with live bass energy** (`AudioLevelState.bands.bass`).
  - Hero content (within `48.dp` / `27.dp` overscan padding):
    - Top-left: Station identity (brand logo mark `~44dp` tall + station name or clean lockup) with channel number badge (`01` / `1`).
    - Main headline (#1): **Live song title** (`displayLarge` / `52–56sp` SemiBold, 100% `onSurface`, up to 2 lines) when metadata is available, falling back cleanly to the station name (`64sp` SemiBold) when no song title is present.
    - Full-width subtle reactive wave ribbon (`AudioWaveVisualizer`, low-alpha bass/mid/treble waves) + honest status line (`Gyvai` / `Jungiamasi…` / `Bandau vėl…` / error-tinted `Nepavyksta prisijungti. Paspausk OK`).
    - Top-right: Quiet single-line clock (`14:38 · Šeštadienis`, `tnum`, muted alpha meeting contrast gate).
  - **Transient TV channel banner (`ChannelBanner`):** On any tune (`CH±`, digits, focus-to-tune, previous-station), flashes a crisp `2.5s` pill/banner (`6 · Lietus`) top-left/bottom-left, then fades out.
  - **Transient bottom dial strip (`StationShelf` + `StationTile`):**
    - Materializes smoothly (`AnimatedVisibility` fade + subtle slide) when the user presses D-pad, `CH±`, or digits, and melts away after `4.5s` of idle so the living room sees pure light + music (stays visible if `status` is `NO_CONNECTION` or `PAUSED` so recovery is obvious).
    - Tiles show channel number (`1..11`) top-left, brand-tinted container, crisp logo, station name, focused brand glow (`ClickableSurfaceDefaults.glow`), and **focus-to-tune** (moving D-pad focus settles and tunes after `180ms` debounce — no OK required; `OK` locks and hides the dial).
    - Quiet `"Patamsinti ekraną"` action remains reachable via `↑` from the dial (plus instant shortcut via `KEYCODE_PROG_RED` / `KEYCODE_MENU` / long-press `OK`).
- **Remote keys (`MainActivity.kt`):**
  - `KEYCODE_CHANNEL_UP` / `KEYCODE_MEDIA_NEXT` → `tuneNext()` (works in screen-off mode without waking!).
  - `KEYCODE_CHANNEL_DOWN` / `KEYCODE_MEDIA_PREVIOUS` → `tunePrevious()` (works in screen-off mode without waking!).
  - `KEYCODE_1..9` → channels `1..9`, `KEYCODE_0` → channel `10` (works in screen-off mode without waking!).
  - `BACK` (when lit): if 1-deep `previousStationId` exists, jump back to previous station and clear history; second `BACK` finishes activity (audio continues in background unless stopped).
  - `KEYCODE_PROG_RED` / `KEYCODE_MENU` → toggle screen-off immediately.
- **Screen-off (`ScreenOffOverlay.kt`, `MainActivity.kt`):**
  - Keep the user's preferred **quiet bottom-right corner cluster** (`≤ 0.40` alpha, smooth 600ms OLED drift) AND apply real hardware window dimming (`window.attributes.screenBrightness = 0.01f`, restoring previous brightness on wake).

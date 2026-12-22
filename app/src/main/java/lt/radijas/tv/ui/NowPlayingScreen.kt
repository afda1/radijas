package lt.radijas.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import kotlin.math.roundToInt
import lt.radijas.tv.data.model.RadioStation

/**
 * "The Tuner Light" stage: full-bleed breathing brand field (in [HeroPanel]),
 * transient channel banner, and the permanent bottom dial strip.
 */
@Composable
fun NowPlayingScreen(
    uiState: NowPlayingUiState,
    stations: List<RadioStation>,
    onSelect: (RadioStation) -> Unit,
    onScreenOff: () -> Unit = {},
    onDialFocused: (RadioStation) -> Unit = {},
    onPrewarm: (RadioStation) -> Unit = {},
    focusToTune: Boolean = false,
    screenOff: Boolean = false,
    wakeGeneration: Int = 0,
    externalTuneGeneration: Int = 0,
    nowMs: () -> Long = System::currentTimeMillis
) {
    val shelfFocus = remember { ShelfFocusState() }
    var isScreenOffControlFocused by remember { mutableStateOf(false) }
    val screenOffFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val onNavigateDown = remember(shelfFocus) { shelfFocus::focusLastFocusedStation }
    val onScreenOffFocusChanged = remember { { focused: Boolean -> isScreenOffControlFocused = focused } }
    val pageBg = MaterialTheme.colorScheme.background
    val backdropTint by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.primaryContainer,
        animationSpec = tween(durationMillis = 450),
        label = "backdrop-tint"
    )
    // Dial stays put when recovery must be obvious.
    val dialVisible = uiState.dialVisible ||
        uiState.status == PlayerStatus.NO_CONNECTION ||
        uiState.status == PlayerStatus.PAUSED

    Box(modifier = Modifier.fillMaxSize()) {
        // Isolated backdrop RenderNode using a cached 128×128 tinted radial mask (no per-pixel shader).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { }
                .drawWithCache {
                    val cx = 0.76f * size.width
                    val cy = 0.12f * size.height
                    val rx = 0.72f * size.width
                    val ry = 0.56f * size.height
                    val dstOffset = IntOffset((cx - rx).roundToInt(), (cy - ry).roundToInt())
                    val dstSize = IntSize((rx * 2f).roundToInt(), (ry * 2f).roundToInt())
                    val filter = ColorFilter.tint(backdropTint)
                    val mask = CachedGlowBitmaps.backdropWash
                    onDrawBehind {
                        drawRect(pageBg)
                        drawImage(
                            image = mask,
                            dstOffset = dstOffset,
                            dstSize = dstSize,
                            colorFilter = filter,
                            filterQuality = FilterQuality.Medium
                        )
                    }
                }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 27.dp)
        ) {
            HeroPanel(
                station = uiState.station,
                status = uiState.status,
                trackTitle = uiState.trackTitle,
                onScreenOff = onScreenOff,
                onNavigateDown = onNavigateDown,
                screenOffFocusRequester = screenOffFocusRequester,
                onScreenOffFocusChanged = onScreenOffFocusChanged,
                stations = stations,
                active = !screenOff,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                nowMs = nowMs
            )
            Spacer(Modifier.height(20.dp))
            StationShelf(
                stations = stations,
                playingId = uiState.station.id,
                onSelect = onSelect,
                focusState = shelfFocus,
                screenOffFocusRequester = screenOffFocusRequester,
                visible = dialVisible,
                focusToTune = focusToTune,
                screenOff = screenOff,
                wakeGeneration = wakeGeneration,
                externalTuneGeneration = externalTuneGeneration,
                onFocusedStation = onDialFocused,
                onPrewarm = onPrewarm,
                isScreenOffControlFocused = isScreenOffControlFocused,
                modifier = Modifier.fillMaxWidth()
            )
        }
        ChannelBanner(
            text = if (dialVisible) null else uiState.channelBanner,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 27.dp)
        )
    }
}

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import lt.radijas.tv.data.model.RadioStation
import androidx.tv.material3.MaterialTheme

/**
 * "The Tuner Light" stage: full-bleed breathing brand field (in [HeroPanel]),
 * transient channel banner, and the transient bottom dial strip.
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val center = Offset(0.76f * size.width, 0.12f * size.height)
                    val radiusX = 0.72f * size.width
                    val radiusY = 0.56f * size.height
                    val wash = Brush.radialGradient(
                        colors = listOf(
                            backdropTint.copy(alpha = 0.14f),
                            backdropTint.copy(alpha = 0.05f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = radiusX
                    )
                    onDrawBehind {
                        drawRect(pageBg)
                        scale(scaleX = 1f, scaleY = radiusY / radiusX, pivot = center) {
                            drawCircle(brush = wash, radius = radiusX, center = center)
                        }
                    }
                }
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

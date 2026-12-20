package lt.radijas.tv.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import kotlin.math.min
import lt.radijas.tv.player.AudioLevelState
import kotlinx.coroutines.delay
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import lt.radijas.tv.R
import lt.radijas.tv.ui.theme.PlusJakartaSansFontFamily
import lt.radijas.tv.ui.theme.RadijasDateTextStyle
import lt.radijas.tv.ui.theme.RadijasNightTypography
import lt.radijas.tv.ui.theme.RadijasTypography
import lt.radijas.tv.ui.theme.ScreenOffBlack

private val PixelShiftOrbit: List<Pair<Int, Int>> = listOf(
    0 to 0,
    2 to 1,
    4 to 2,
    6 to 1,
    6 to -1,
    4 to -2,
    2 to -3,
    0 to -4,
    -2 to -3,
    -4 to -2,
    -6 to -1,
    -6 to 1,
    -4 to 2,
    -2 to 3,
    0 to 4,
    2 to 3
)

internal fun screenOffPixelShiftDp(epochMs: Long): Pair<Int, Int> {
    val minuteIndex = Math.floorDiv(epochMs, 60_000L)
    val orbitIndex = Math.floorMod(minuteIndex, PixelShiftOrbit.size)
    return PixelShiftOrbit[orbitIndex]
}

/**
 * The black frame that stands in for "screen off". Any remote key brings the UI back; see
 * `MainActivity.dispatchKeyEvent`. A brief wake hint appears top-center, while station/track
 * sit bottom-left and clock/date bottom-right on black (top ~80% pure OLED black), both
 * corners drifting gently every minute with the same 600ms OLED pixel-shift.
 */
@Composable
fun ScreenOffOverlay(
    hintVisible: Boolean,
    trackTitle: String? = null,
    stationName: String? = null,
    nowMs: () -> Long = System::currentTimeMillis
) {
    val clockDate = rememberClockDate(nowMs)
    val colors = MaterialTheme.colorScheme
    val onSurface = colors.onSurface
    val (shiftX, shiftY) = remember(clockDate, nowMs) { screenOffPixelShiftDp(nowMs()) }
    val animShiftX by animateDpAsState(
        targetValue = shiftX.dp,
        animationSpec = tween(durationMillis = 600),
        label = "screen-off-shift-x",
    )
    val animShiftY by animateDpAsState(
        targetValue = shiftY.dp,
        animationSpec = tween(durationMillis = 600),
        label = "screen-off-shift-y",
    )
    val track = trackTitle?.takeIf { it.isNotBlank() }
    val station = stationName?.takeIf { it.isNotBlank() }
    // Station identity always shows (above the track when both exist); the track slot
    // falls back to the station name when there is no metadata.
    val trackSlot = track ?: station

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ScreenOffBlack)
            .padding(horizontal = 48.dp, vertical = 27.dp)
            .testTag("screen-off-overlay")
    ) {
        ScreenOffCornerGlow(color = colors.primary)
        // Bottom-left: station + track (2 lines max), clear of the clock corner.
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = animShiftX, y = animShiftY)
                .widthIn(max = 460.dp),
            horizontalAlignment = Alignment.Start
        ) {
            if (track != null && station != null) {
                Text(
                    text = station,
                    modifier = Modifier.testTag("screen-off-station"),
                    style = RadijasTypography.labelLarge,
                    color = colors.primary.copy(alpha = 0.38f),
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
            }
            if (trackSlot != null) {
                AnimatedContent(
                    targetState = trackSlot,
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
                    label = "screen-off-track",
                ) { slot ->
                    Text(
                        text = slot,
                        modifier = Modifier.testTag("screen-off-track"),
                        style = RadijasNightTypography.track,
                        color = onSurface.copy(alpha = 0.32f),
                        textAlign = TextAlign.Start,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // Bottom-right: clock + date (2 lines), backed by the corner glow.
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = animShiftX, y = animShiftY),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = clockDate.time,
                modifier = Modifier.testTag("screen-off-clock"),
                style = RadijasNightTypography.clock,
                color = onSurface.copy(alpha = 0.38f),
                textAlign = TextAlign.End,
                maxLines = 1,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = clockDate.date,
                modifier = Modifier.testTag("screen-off-date"),
                style = RadijasDateTextStyle,
                color = onSurface.copy(alpha = 0.26f),
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hintVisible) {
            Text(
                text = stringResource(R.string.screen_off_hint),
                style = RadijasTypography.labelLarge,
                fontFamily = PlusJakartaSansFontFamily,
                color = onSurface.copy(alpha = 0.38f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(x = animShiftX, y = animShiftY)
                    .padding(top = 4.dp)
                    .testTag("screen-off-hint"),
            )
        }
    }
}


/**
 * Whisper-soft bass-breathing corner glow (Option 3): a radial brand wash anchored
 * bottom-right behind the night cluster, fading to transparent so ~80%+ of the OLED
 * stays pure black. Bass is collected into an isolated FloatState read only inside
 * onDrawBehind (0 Hz recomposition); stale samples decay smoothly to base.
 */
@Composable
private fun ScreenOffCornerGlow(color: Color) {
    val levels by AudioLevelState.levels.collectAsStateWithLifecycle()
    val bassState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        // Collect continuously; decay toward 0 when samples go stale.
        AudioLevelState.levels.collect { sample ->
            val target = sample.bass.coerceIn(0f, 1f)
            // Smooth release when stale (no fresh timestamp recently).
            val now = android.os.SystemClock.elapsedRealtime()
            val fresh = sample.updatedAt > 0L && now - sample.updatedAt < 400L
            bassState.floatValue = if (fresh) {
                bassState.floatValue + (target - bassState.floatValue) * 0.35f
            } else {
                bassState.floatValue * 0.90f
            }
            delay(40L)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val center = Offset(size.width * 0.96f, size.height * 0.96f)
                val radius = min(size.width, size.height) * 0.65f
                // Cached once per size/color; breathing only scales draw alpha per frame.
                val glow = Brush.radialGradient(
                    colors = listOf(
                        color.copy(alpha = 0.14f),
                        color.copy(alpha = 0.07f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius
                )
                onDrawBehind {
                    val bass = bassState.floatValue.coerceIn(0f, 1f)
                    // Breathing via draw-phase scale of radial falloff (alpha stays cached):
                    // effective peak = 0.14 * scale^2 approx, whisper range 0.07..0.14.
                    val breathScale = 0.92f + 0.16f * bass
                    withTransform({
                        scale(scaleX = breathScale, scaleY = breathScale, pivot = center)
                    }) {
                        drawCircle(brush = glow, radius = radius, center = center)
                    }
                }
            }
            .testTag("screen-off-corner-glow")
    )
}

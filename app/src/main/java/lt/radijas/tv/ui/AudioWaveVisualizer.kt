package lt.radijas.tv.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay
import lt.radijas.tv.player.AudioLevelState

private const val WAVE_STEPS = 48
private const val FRESH_TIMEOUT_MS = 400L

private fun stepAsymmetric(current: Float, target: Float, attack: Float, release: Float): Float {
    val alpha = if (target > current) attack else release
    return (current + (target - current) * alpha).coerceIn(0f, 1f)
}

private fun buildWavePath(
    linePath: Path,
    ribbonPath: Path?,
    width: Float,
    height: Float,
    cycles: Float,
    phase: Float,
    amplitude: Float,
    envelopePower: Double
) {
    linePath.reset()
    ribbonPath?.reset()
    if (width <= 0f || height <= 0f) return

    val midY = height * 0.5f
    var prevX = 0f
    var prevY = midY
    linePath.moveTo(0f, midY)
    ribbonPath?.moveTo(0f, midY)

    for (step in 1..WAVE_STEPS) {
        val u = step.toFloat() / WAVE_STEPS
        val x = width * u
        val envelope = sin(PI * u).pow(envelopePower).toFloat()
        val y = midY - sin(u * cycles * 2f * PI.toFloat() + phase) * amplitude * envelope
        val cx = (prevX + x) * 0.5f
        val cy = (prevY + y) * 0.5f
        linePath.quadraticTo(prevX, prevY, cx, cy)
        ribbonPath?.quadraticTo(prevX, prevY, cx, cy)
        prevX = x
        prevY = y
    }
    linePath.lineTo(width, midY)

    if (ribbonPath != null) {
        ribbonPath.lineTo(width, midY)
        prevX = width
        prevY = midY
        for (step in WAVE_STEPS - 1 downTo 0) {
            val u = step.toFloat() / WAVE_STEPS
            val x = width * u
            val envelope = sin(PI * u).pow(envelopePower).toFloat()
            val y = midY + sin(u * cycles * 2f * PI.toFloat() + phase) * amplitude * envelope
            val cx = (prevX + x) * 0.5f
            val cy = (prevY + y) * 0.5f
            ribbonPath.quadraticTo(prevX, prevY, cx, cy)
            prevX = x
            prevY = y
        }
        ribbonPath.close()
    }
}

/**
 * Google Nest-inspired three-layer fluid audio ribbon driven by hardware-synchronized 512-point
 * PCM FFT bands (bass, mid, treble) with adaptive beat dynamics.
 */
@Composable
internal fun HeroAudioWave(
    active: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) { HeroAudioWaveImpl(active, color, modifier = modifier.width(160.dp)) }

@Composable
internal fun FullWidthHeroWave(
    active: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) { HeroAudioWaveImpl(active, color, modifier = modifier.fillMaxWidth()) }

@Composable
private fun HeroAudioWaveImpl(
    active: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val sample by AudioLevelState.levels.collectAsStateWithLifecycle()
    val latestSample by rememberUpdatedState(sample)
    var fresh by remember { mutableStateOf(false) }
    LaunchedEffect(sample, active) {
        val age = SystemClock.elapsedRealtime() - sample.updatedAt
        val isRecent = active && sample.updatedAt > 0L && age < FRESH_TIMEOUT_MS
        fresh = isRecent
        if (isRecent) {
            delay(FRESH_TIMEOUT_MS)
            fresh = false
        }
    }

    var displayBass by remember { mutableFloatStateOf(0f) }
    var displayMid by remember { mutableFloatStateOf(0f) }
    var displayTreble by remember { mutableFloatStateOf(0f) }
    var phase by remember { mutableFloatStateOf(0.7f) }

    LaunchedEffect(active, fresh) {
        if (!active || !fresh) {
            displayBass = 0f
            displayMid = 0f
            displayTreble = 0f
            return@LaunchedEffect
        }
        while (active && fresh) {
            val s = latestSample
            displayBass = stepAsymmetric(displayBass, s.bass, attack = 0.55f, release = 0.18f)
            displayMid = stepAsymmetric(displayMid, s.mid, attack = 0.55f, release = 0.18f)
            displayTreble = stepAsymmetric(displayTreble, s.treble, attack = 0.55f, release = 0.18f)
            val energy = displayBass * 0.50f + displayMid * 0.35f + displayTreble * 0.15f
            phase = (phase + 0.03f + 0.17f * energy) % (2f * PI.toFloat() * 12f)
            delay(20L)
        }
    }

    val strokePath = remember { Path() }
    val fillPath = remember { Path() }

    Canvas(
        modifier = modifier
            .height(28.dp)
            .alpha(if (active) 1f else 0f)
            .testTag("hero-equalizer")
    ) {
        val maxAmp = size.height * 0.46f

        buildWavePath(
            linePath = strokePath,
            ribbonPath = fillPath,
            width = size.width,
            height = size.height,
            cycles = 1.5f,
            phase = phase * 0.85f,
            amplitude = maxAmp * (0.04f + 0.96f * displayBass),
            envelopePower = 0.65
        )
        drawPath(
            path = fillPath,
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, color.copy(alpha = 0.24f), Color.Transparent)
            )
        )
        drawPath(
            path = strokePath,
            color = color.copy(alpha = 0.38f),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        buildWavePath(
            linePath = strokePath,
            ribbonPath = fillPath,
            width = size.width,
            height = size.height,
            cycles = 2.4f,
            phase = -phase * 1.15f + 1.9f,
            amplitude = maxAmp * (0.03f + 0.85f * displayMid),
            envelopePower = 0.65
        )
        drawPath(
            path = fillPath,
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, color.copy(alpha = 0.14f), Color.Transparent)
            )
        )
        drawPath(
            path = strokePath,
            color = color.copy(alpha = 0.70f),
            style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        buildWavePath(
            linePath = strokePath,
            ribbonPath = null,
            width = size.width,
            height = size.height,
            cycles = 3.5f,
            phase = phase * 1.55f + 3.6f,
            amplitude = maxAmp * (0.02f + 0.72f * displayTreble),
            envelopePower = 0.65
        )
        drawPath(
            path = strokePath,
            color = color.copy(alpha = 0.94f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Quiet night whisper thread for [ScreenOffOverlay], breathing in sync with musical dynamics
 * while staying dim enough not to distract in a dark room.
 */
@Composable
internal fun AmbientAudioWave(
    color: Color,
    modifier: Modifier = Modifier
) {
    val sample by AudioLevelState.levels.collectAsStateWithLifecycle()
    val latestSample by rememberUpdatedState(sample)
    var fresh by remember { mutableStateOf(false) }
    LaunchedEffect(sample) {
        val age = SystemClock.elapsedRealtime() - sample.updatedAt
        val isRecent = sample.updatedAt > 0L && age < FRESH_TIMEOUT_MS
        fresh = isRecent
        if (isRecent) {
            delay(FRESH_TIMEOUT_MS)
            fresh = false
        }
    }

    var displayEnergy by remember { mutableFloatStateOf(0f) }
    var phase by remember { mutableFloatStateOf(0.5f) }

    LaunchedEffect(fresh) {
        while (true) {
            val s = latestSample
            val targetEnergy = if (fresh && s.updatedAt > 0L) {
                (s.bass * 0.60f + s.mid * 0.30f + s.treble * 0.10f).coerceIn(0f, 1f)
            } else {
                0f
            }
            displayEnergy = stepAsymmetric(displayEnergy, targetEnergy, attack = 0.35f, release = 0.11f)
            phase = (phase + 0.02f + 0.09f * displayEnergy) % (2f * PI.toFloat() * 12f)
            delay(40L)
            if (!fresh && displayEnergy < 0.001f) {
                displayEnergy = 0f
                break
            }
        }
    }

    val wavePath = remember { Path() }
    Canvas(
        modifier = modifier
            .size(width = 160.dp, height = 18.dp)
            .testTag("screen-off-wave")
    ) {
        buildWavePath(
            linePath = wavePath,
            ribbonPath = null,
            width = size.width,
            height = size.height,
            cycles = 1.8f,
            phase = phase,
            amplitude = (size.height * 0.46f) * (0.04f + 0.96f * displayEnergy),
            envelopePower = 1.8
        )
        val alpha = if (fresh) 0.24f + 0.22f * displayEnergy else 0.24f
        drawPath(
            path = wavePath,
            brush = Brush.horizontalGradient(
                listOf(
                    Color.Transparent,
                    color.copy(alpha = alpha),
                    Color.Transparent
                )
            ),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

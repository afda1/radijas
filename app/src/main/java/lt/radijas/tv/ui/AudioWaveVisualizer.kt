package lt.radijas.tv.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import lt.radijas.tv.player.AudioLevelState

private const val WAVE_STEPS = 48
private const val FRESH_TIMEOUT_MS = 400L
private const val FRAME_INTERVAL_MS = 33L

private val EnvelopeTable = FloatArray(WAVE_STEPS + 1) { step ->
    sin(PI * (step.toDouble() / WAVE_STEPS)).pow(0.65).toFloat()
}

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
    amplitude: Float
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
        val envelope = EnvelopeTable[step]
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
            val envelope = EnvelopeTable[step]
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
 *
 * Audio levels are sampled inside [LaunchedEffect] and stored in snapshot [MutableFloatState]s
 * read exclusively in the draw phase — zero recompositions per audio tick or animation frame.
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
    val displayBass = remember { mutableFloatStateOf(0f) }
    val displayMid = remember { mutableFloatStateOf(0f) }
    val displayTreble = remember { mutableFloatStateOf(0f) }
    val phase = remember { mutableFloatStateOf(0.7f) }

    LaunchedEffect(active) {
        if (!active) {
            displayBass.floatValue = 0f
            displayMid.floatValue = 0f
            displayTreble.floatValue = 0f
            return@LaunchedEffect
        }
        while (true) {
            val s = AudioLevelState.levels.value
            val isFresh = s.updatedAt > 0L && (SystemClock.elapsedRealtime() - s.updatedAt) < FRESH_TIMEOUT_MS
            val targetBass = if (isFresh) s.bass else 0f
            val targetMid = if (isFresh) s.mid else 0f
            val targetTreble = if (isFresh) s.treble else 0f

            val nextBass = stepAsymmetric(displayBass.floatValue, targetBass, attack = 0.55f, release = 0.18f)
            val nextMid = stepAsymmetric(displayMid.floatValue, targetMid, attack = 0.55f, release = 0.18f)
            val nextTreble = stepAsymmetric(displayTreble.floatValue, targetTreble, attack = 0.55f, release = 0.18f)

            displayBass.floatValue = nextBass
            displayMid.floatValue = nextMid
            displayTreble.floatValue = nextTreble

            if (!isFresh && nextBass < 0.001f && nextMid < 0.001f && nextTreble < 0.001f) {
                displayBass.floatValue = 0f
                displayMid.floatValue = 0f
                displayTreble.floatValue = 0f
                // Suspend with 0% CPU until fresh audio energy arrives.
                AudioLevelState.levels.first { next ->
                    next.updatedAt > 0L && (SystemClock.elapsedRealtime() - next.updatedAt) < FRESH_TIMEOUT_MS
                }
                continue
            }

            val energy = nextBass * 0.50f + nextMid * 0.35f + nextTreble * 0.15f
            phase.floatValue = (phase.floatValue + 0.045f + 0.25f * energy) % (2f * PI.toFloat() * 12f)
            delay(FRAME_INTERVAL_MS)
        }
    }

    val strokePath = remember { Path() }
    val fillPath = remember { Path() }

    Box(
        modifier = modifier
            .height(28.dp)
            .alpha(if (active) 1f else 0f)
            .testTag("hero-equalizer")
            .drawWithCache {
                val width = size.width
                val height = size.height
                val maxAmp = height * 0.46f
                val bassBrush = Brush.horizontalGradient(
                    listOf(Color.Transparent, color.copy(alpha = 0.24f), Color.Transparent)
                )
                val midBrush = Brush.horizontalGradient(
                    listOf(Color.Transparent, color.copy(alpha = 0.14f), Color.Transparent)
                )
                val bassStroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val midStroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val trebleStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val bassStrokeColor = color.copy(alpha = 0.38f)
                val midStrokeColor = color.copy(alpha = 0.70f)
                val trebleStrokeColor = color.copy(alpha = 0.94f)

                onDrawBehind {
                    val p = phase.floatValue
                    val bass = displayBass.floatValue
                    val mid = displayMid.floatValue
                    val treble = displayTreble.floatValue

                    buildWavePath(
                        linePath = strokePath,
                        ribbonPath = fillPath,
                        width = width,
                        height = height,
                        cycles = 1.5f,
                        phase = p * 0.85f,
                        amplitude = maxAmp * (0.04f + 0.96f * bass)
                    )
                    drawPath(path = fillPath, brush = bassBrush)
                    drawPath(path = strokePath, color = bassStrokeColor, style = bassStroke)

                    buildWavePath(
                        linePath = strokePath,
                        ribbonPath = fillPath,
                        width = width,
                        height = height,
                        cycles = 2.4f,
                        phase = -p * 1.15f + 1.9f,
                        amplitude = maxAmp * (0.03f + 0.85f * mid)
                    )
                    drawPath(path = fillPath, brush = midBrush)
                    drawPath(path = strokePath, color = midStrokeColor, style = midStroke)

                    buildWavePath(
                        linePath = strokePath,
                        ribbonPath = null,
                        width = width,
                        height = height,
                        cycles = 3.5f,
                        phase = p * 1.55f + 3.6f,
                        amplitude = maxAmp * (0.02f + 0.72f * treble)
                    )
                    drawPath(path = strokePath, color = trebleStrokeColor, style = trebleStroke)
                }
            }
    )
}

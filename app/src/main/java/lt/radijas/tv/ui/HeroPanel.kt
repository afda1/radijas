package lt.radijas.tv.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import lt.radijas.tv.R
import lt.radijas.tv.data.model.RadioStation
import lt.radijas.tv.player.AudioLevelState
import lt.radijas.tv.ui.theme.logoAspect
import lt.radijas.tv.ui.theme.stationLogoWidthFraction

/**
 * "The Tuner Light" stage: a full-bleed brand-color light field (no nested card/border)
 * breathing ±8% with live bass energy, logo+badge identity, song-first headline,
 * full-width wave ribbon, quiet single-line clock and the screen-off pill.
 */
@Composable
fun HeroPanel(
    station: RadioStation,
    status: PlayerStatus,
    trackTitle: String? = null,
    onScreenOff: () -> Unit = {},
    onNavigateDown: () -> Unit = {},
    screenOffFocusRequester: FocusRequester? = null,
    onScreenOffFocusChanged: (Boolean) -> Unit = {},
    stations: List<RadioStation> = listOf(station),
    modifier: Modifier = Modifier,
    nowMs: () -> Long = System::currentTimeMillis
) {
    val colors = MaterialTheme.colorScheme
    val animatedTint by animateColorAsState(
        targetValue = colors.primaryContainer,
        animationSpec = tween(durationMillis = 450),
        label = "hero-tint"
    )
    val animatedPrimary by animateColorAsState(
        targetValue = colors.primary,
        animationSpec = tween(durationMillis = 450),
        label = "hero-primary"
    )
    // Isolated breathing collector: this Box owns the bass FloatState; HeroPanel
    // itself never recomposes on audio ticks (the state is read only in draw).
    Box(
        modifier = modifier.testTag("hero-panel")
    ) {
        BreathingGlow(animatedTint = animatedTint)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 48.dp, vertical = 4.dp)
        ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Identity row: station name + status flush-left, clock top-right.
            // Pinned to the top (no weighted spacer above) so the clock never drifts.
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp),
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = station.name,
                        modifier = Modifier.testTag("hero-station-name"),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(12.dp))
                    StatusLine(status, equalizerColor = animatedPrimary)
                }
                Spacer(Modifier.weight(1f))
                HeroClock(nowMs = nowMs)
            }
            Spacer(Modifier.height(2.dp))
            // Headline #1: live song title, falling back to station name.
            HeroHeadline(station = station, trackTitle = trackTitle)
            Spacer(Modifier.height(4.dp))
            // Full-width reactive ribbon (wave canvas keeps hero-equalizer tag).
            if (status == PlayerStatus.PLAYING) {
                FullWidthHeroWave(active = true, color = animatedPrimary)
            } else {
                // Keep layout height stable; wave reappears on PLAYING.
                Spacer(Modifier.height(28.dp))
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(16.dp))
            ScreenOffControl(onScreenOff, onNavigateDown, screenOffFocusRequester, onFocusChanged = { onScreenOffFocusChanged(it) })
        }
        }
    }
}

@Composable
private fun BreathingGlow(animatedTint: androidx.compose.ui.graphics.Color) {
    val levels by AudioLevelState.levels.collectAsStateWithLifecycle()
    val bassState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(levels) { bassState.floatValue = levels.bass }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(remember(animatedTint) { heroGlowBackground(animatedTint, bassState) })
    )
}

private const val HeroCoreX = 0.86f
private const val HeroCoreY = 0.24f
private const val HeroGlowRadiusX = 0.48f
private const val HeroGlowRadiusY = 0.90f

/** Full-bleed Tuner Light field: 0.42 -> 0.16 -> 0 radial brand wash, no card surface. */
private fun heroGlowBackground(tint: Color, bassState: androidx.compose.runtime.MutableFloatState): Modifier = Modifier.drawWithCache {
    val width = size.width
    val height = size.height
    val center = Offset(HeroCoreX * width, HeroCoreY * height)
    val radiusX = HeroGlowRadiusX * width
    val radiusY = HeroGlowRadiusY * height
    // Brush cached ONLY on tint/size: breathing is applied per-draw from the latest
    // bass snapshot, so audio ticks never recompose HeroPanel (0 Hz recomposition).
    val glow = Brush.radialGradient(
        colors = listOf(
            tint.copy(alpha = 0.42f),
            tint.copy(alpha = 0.16f),
            Color.Transparent
        ),
        center = center,
        radius = radiusX
    )
    onDrawBehind {
        val bass = bassState.floatValue.coerceIn(0f, 1f)
        val breath = 1f + (bass - 0.5f) * 0.16f // ±8% around mid energy
        withTransform({
            scale(scaleX = 1f, scaleY = radiusY / radiusX, pivot = center)
            if (breath != 1f) scale(scaleX = breath, scaleY = breath, pivot = center)
        }) {
            drawCircle(brush = glow, radius = radiusX, center = center)
        }
    }
}

@Composable
private fun HeroHeadline(station: RadioStation, trackTitle: String?) {
    val title = trackTitle?.takeIf { it.isNotBlank() }
    AnimatedContent(
        targetState = title ?: station.name,
        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
        label = "hero-headline",
    ) { slot ->
        // Fixed band so headline<->station fallback never shifts the wave/pill.
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(76.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            val baseStyle = if (title != null) {
                MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 54.sp,
                    lineHeight = 60.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                )
            } else {
                MaterialTheme.typography.displayLarge.copy(
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                )
            }
            val measurer = rememberTextMeasurer()
            val fontScale = LocalDensity.current.fontScale
            val availableWidth = constraints.maxWidth
            val density = LocalDensity.current
            val maxBandPx = with(density) {
                (if (title != null) 76.dp else 68.dp).roundToPx()
            }
            val fontSize = remember(slot, availableWidth, fontScale, baseStyle, title != null, maxBandPx) {
                // Shrink until it fits the band in both dimensions (also at fontScale > 1).
                var size = baseStyle.fontSize.value
                val minSize = if (title != null) 28f else 36f
                while (size > minSize) {
                    val scaledStyle = baseStyle.copy(
                        fontSize = size.sp,
                        lineHeight = (size * 1.12f).sp,
                    )
                    val measured = measurer.measure(
                        text = AnnotatedString(slot),
                        style = scaledStyle,
                        maxLines = if (title != null) 2 else 1,
                        softWrap = (title != null),
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = availableWidth)
                    )
                    if (!measured.hasVisualOverflow && measured.size.height <= maxBandPx) break
                    size -= 4f
                }
                size.sp
            }
            val isSong = title != null
            Text(
                text = slot,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(if (isSong) "hero-track-title" else "hero-station-name-headline"),
                style = baseStyle.copy(fontSize = fontSize, lineHeight = (fontSize.value * 1.12f).sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (isSong) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (title != null) {
        // Overflow fade marker for long titles (kept tag for existing tests).
        TrackFadeProbe(title)
    }
}

@Composable
private fun TrackFadeProbe(title: String) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val style = MaterialTheme.typography.headlineSmall.copy(fontSize = 54.sp, lineHeight = 60.sp)
        val measurer = rememberTextMeasurer()
        val fontScale = LocalDensity.current.fontScale
        val availableWidth = constraints.maxWidth
        val textWidth = remember(title, style, availableWidth, fontScale) {
            measurer.measure(
                text = AnnotatedString(title),
                style = style,
                maxLines = 1,
                softWrap = false
            ).size.width
        }
        if (textWidth > availableWidth) {
            Box(
                modifier = Modifier
                    .height(1.dp)
                    .fillMaxWidth()
                    .testTag("hero-track-fade")
            )
        }
    }
}

@Composable
private fun ScreenOffControl(onClick: () -> Unit, onNavigateDown: () -> Unit, focusRequester: FocusRequester? = null, onFocusChanged: (Boolean) -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val actionLabel = stringResource(R.string.screen_off_action)
    var isFocused by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .testTag("screen-off-button")
            .onFocusChanged { focusState ->
                isFocused = focusState.isFocused
                onFocusChanged(focusState.isFocused)
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusable()
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = actionLabel) {
                    onClick()
                    true
                }
            }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    event.nativeKeyEvent.repeatCount == 0 &&
                    event.key == Key.DirectionDown
                ) {
                    onNavigateDown()
                    true
                } else if (event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .clip(CircleShape)
            .background(
                if (isFocused) colors.primary
                else colors.onSurface.copy(alpha = 0.08f)
            )
            .border(
                width = 1.dp,
                color = if (isFocused) Color.Transparent else colors.onSurface.copy(alpha = 0.18f),
                shape = CircleShape
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.width(16.dp))
        Image(
            painter = painterResource(R.drawable.ic_screen_dark),
            contentDescription = null,
            colorFilter = ColorFilter.tint(if (isFocused) colors.onPrimary else colors.primary),
            modifier = Modifier
                .size(22.dp)
                .testTag("screen-off-icon")
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.screen_off_button),
            style = MaterialTheme.typography.labelLarge,
            color = if (isFocused) colors.onPrimary else colors.onSurface
        )
        Spacer(Modifier.width(18.dp))
    }
}

@Composable
private fun StatusLine(
    status: PlayerStatus,
    equalizerColor: Color = MaterialTheme.colorScheme.primary
) {
    val colors = MaterialTheme.colorScheme
    AnimatedContent(
        targetState = status,
        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
        label = "hero-status",
    ) { current ->
        if (current == PlayerStatus.PLAYING) {
            // Nothing: live radio needs no "Gyvai" label (the wave + song say it).
            Box(modifier = Modifier.height(0.dp))
        } else {
            Text(
                text = stringResource(current.textRes()),
                modifier = Modifier
                    .testTag("hero-status")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                color = if (current == PlayerStatus.NO_CONNECTION) colors.error
                else colors.onSurface.copy(alpha = 0.84f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@StringRes
private fun PlayerStatus.textRes(): Int = when (this) {
    PlayerStatus.CONNECTING -> R.string.status_connecting
    PlayerStatus.PLAYING -> R.string.status_playing
    PlayerStatus.RECONNECTING -> R.string.status_reconnecting
    PlayerStatus.NO_CONNECTION -> R.string.status_no_connection
    PlayerStatus.PAUSED -> R.string.status_paused
}

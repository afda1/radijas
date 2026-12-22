package lt.radijas.tv.ui

import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import java.util.concurrent.ConcurrentHashMap
import lt.radijas.tv.R
import lt.radijas.tv.data.model.RadioStation
import lt.radijas.tv.ui.theme.logoAspect
import lt.radijas.tv.ui.theme.stationLogoWidthFraction
import lt.radijas.tv.ui.theme.stationScheme

private val LogoTintActive = ColorFilter.tint(Color.White)
private val LogoTintResting = ColorFilter.tint(Color.White.copy(alpha = 0.88f))

private data class StationLogoKey(val resId: Int, val densityDpi: Int)

private object StationLogoCache {
    private val painters = ConcurrentHashMap<StationLogoKey, BitmapPainter>()

    fun getOrNull(resources: Resources, resId: Int): BitmapPainter? {
        val key = StationLogoKey(resId, resources.displayMetrics.densityDpi)
        painters[key]?.let { return it }
        val imageBitmap = BitmapFactory.decodeResource(resources, resId)?.asImageBitmap() ?: return null
        val painter = BitmapPainter(imageBitmap)
        return painters.putIfAbsent(key, painter) ?: painter
    }
}

/**
 * One station in the shelf, built on `androidx.tv.material3.Surface` so focus/press/scale/
 * border come from tv-material. The playing tile says „Groja" (stateDescription) and carries
 * an accent dot; the outer ring belongs exclusively to the focused item.
 */
@Composable
fun StationTile(
    station: RadioStation,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onSelect: () -> Unit = {},
    isPlaying: Boolean = false,
    onFocused: () -> Unit = {},
    onFocusLost: () -> Unit = {},
    upFocusRequester: FocusRequester? = null,
    isFirst: Boolean = false,
    isLast: Boolean = false,
) {
    var isFocused by remember { mutableStateOf(false) }
    val colors = remember(station.id) { stationScheme(station.id) }
    val restingBackground = remember(colors) { lerp(colors.surface, colors.primaryContainer, 0.22f) }
    val playingBackground = remember(colors) { lerp(colors.surface, colors.primaryContainer, 0.65f) }
    val accent = colors.border
    val restingBorder = colors.onSurface.copy(alpha = 0.16f)
    val playingBorder = colors.primary.copy(alpha = 0.35f)
    val surfaceColors = ClickableSurfaceDefaults.colors(
            containerColor = if (isPlaying) playingBackground else restingBackground,
            contentColor = if (isPlaying) colors.onPrimaryContainer else colors.onSurface.copy(alpha = 0.80f),
            focusedContainerColor = colors.primaryContainer,
            focusedContentColor = colors.onPrimaryContainer,
            pressedContainerColor = colors.primaryContainer,
            pressedContentColor = colors.onPrimaryContainer,
        )
    val shape = MaterialTheme.shapes.extraLarge
    val surfaceBorder = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isPlaying) playingBorder else restingBorder,
                ),
                shape = shape,
            ),
            focusedBorder = Border(
                border = BorderStroke(width = 3.dp, color = accent),
                shape = shape,
            ),
            pressedBorder = Border(
                border = BorderStroke(width = 3.dp, color = accent),
                shape = shape,
            ),
        )
    val logoColorFilter = if (isFocused || isPlaying) LogoTintActive else LogoTintResting
    val playingLabel = stringResource(R.string.station_playing)

    Surface(
        onClick = onSelect,
        modifier = modifier
            .width(208.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { focusState ->
                isFocused = focusState.isFocused
                if (focusState.isFocused) onFocused() else onFocusLost()
            }
            .focusProperties {
                if (upFocusRequester != null) up = upFocusRequester
                down = FocusRequester.Cancel
                if (isFirst) left = FocusRequester.Cancel
                if (isLast) right = FocusRequester.Cancel
            }
            .onKeyEvent { event ->
                when (event.key) {
                    Key.DirectionDown -> true
                    Key.DirectionLeft -> isFirst
                    Key.DirectionRight -> isLast
                    else -> false
                }
            }
            .testTag("station-tile-${station.id}")
            .semanticsTile(isPlaying, playingLabel),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = surfaceColors,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        border = surfaceBorder,
        glow = ClickableSurfaceDefaults.glow(
            glow = Glow.None,
            focusedGlow = Glow.None,
            pressedGlow = Glow.None,
        ),
    ) {
        // Surface content is BoxScope; centre the tile column.
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val resources = LocalContext.current.resources
            val densityDpi = resources.displayMetrics.densityDpi
            val painter = remember(station.iconResId, densityDpi) {
                StationLogoCache.getOrNull(resources, station.iconResId)
            } ?: painterResource(station.iconResId)
            val aspect = remember(painter) { logoAspect(painter) }
            val logoWidth = 156.dp * (stationLogoWidthFraction[station.id] ?: 1f)
            Box(
                modifier = Modifier
                    .size(width = 164.dp, height = 106.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    colorFilter = logoColorFilter,
                    modifier = Modifier.size(width = logoWidth, height = logoWidth / aspect)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(accent, CircleShape)
                            .testTag("station-tile-playing-dot-${station.id}")
                    )
                }
                Text(
                    text = station.name,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = when {
                        isFocused -> FontWeight.SemiBold
                        isPlaying -> FontWeight.Medium
                        else -> FontWeight.Normal
                    },
                    color = if (isFocused || isPlaying) colors.onPrimaryContainer else colors.onSurface.copy(alpha = 0.80f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun Modifier.semanticsTile(isPlaying: Boolean, playingLabel: String): Modifier =
    semantics(mergeDescendants = true) {
        role = Role.Button
        if (isPlaying) stateDescription = playingLabel
    }

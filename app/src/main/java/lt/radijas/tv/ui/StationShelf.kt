package lt.radijas.tv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import lt.radijas.tv.data.model.RadioStation

/**
 * Transient bottom dial strip: channel-badged tiles with brand glow and
 * 180ms-debounced focus-to-tune. Melts away (AnimatedVisibility) when hidden;
 * when visible it is the screen's single focus zone.
 */
@Composable
fun StationShelf(
    stations: List<RadioStation>,
    playingId: String?,
    onSelect: (RadioStation) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    focusState: ShelfFocusState? = null,
    screenOffFocusRequester: FocusRequester? = null,
    visible: Boolean = true,
    focusToTune: Boolean = false,
    screenOff: Boolean = false,
    onFocusedStation: (RadioStation) -> Unit = {},
    onPrewarm: (RadioStation) -> Unit = {},
    isScreenOffControlFocused: Boolean = false,
) {
    val focusRequesters = remember(stations) {
        stations.associate { station -> station.id to FocusRequester() }
    }
    var lastFocusedId by remember(stations) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    SideEffect {
        focusState?.requestFocusOnLastStation = {
            val id = lastFocusedId
            val index = id?.let { target -> stations.indexOfFirst { it.id == target } } ?: -1
            if (id != null && index >= 0) {
                scope.launch {
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                        listState.scrollToItem(index)
                        withFrameNanos { }
                    }
                    try { focusRequesters[id]?.requestFocus() } catch (e: IllegalStateException) { /* not yet attached */ }
                }
            }
        }
    }

    var hasRevealed by remember(stations) { mutableStateOf(false) }

    // External tunes (CH±, digits, BACK, voice, notification, blind screen-off)
    // change playingId without tile focus: keep lastFocusedId synced AND when the
    // dial is already visible (and focus isn't on the screen-off pill), scroll &
    // move focus to the newly playing tile so D-pad doesn't stay stranded.
    LaunchedEffect(playingId) {
        val id = playingId ?: return@LaunchedEffect
        val changed = lastFocusedId != id
        lastFocusedId = id
        if (changed && focusToTune && hasRevealed && visible && !isScreenOffControlFocused) {
            val idx = stations.indexOfFirst { it.id == id }
            if (idx >= 0) {
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
                    listState.scrollToItem(idx)
                    withFrameNanos { }
                }
                try { focusRequesters[id]?.requestFocus() } catch (e: IllegalStateException) { }
            }
        }
    }

    LaunchedEffect(stations, playingId) {
        if (hasRevealed) return@LaunchedEffect
        val revealId = playingId ?: return@LaunchedEffect
        val revealIndex = stations.indexOfFirst { it.id == revealId }
        if (revealIndex < 0) return@LaunchedEffect
        listState.scrollToItem(revealIndex)
        withFrameNanos { }
        try { focusRequesters[revealId]?.requestFocus() } catch (e: IllegalStateException) { /* not yet attached */ }
        hasRevealed = true
    }

    // Focus-to-tune: settle 350ms before pre-warming and 1000ms before switching so fast
    // browsing across the carousel causes zero lag. OK still tunes immediately via onClick.
    var debounceJob by remember { mutableStateOf<Job?>(null) }
    val onTileFocused: (RadioStation) -> Unit = remember(focusToTune, onFocusedStation, onSelect, playingId, onPrewarm) {
        { station ->
            lastFocusedId = station.id
            onFocusedStation(station)
            debounceJob?.cancel()
            if (focusToTune && station.id != playingId) {
                debounceJob = scope.launch {
                    delay(FOCUS_PREWARM_DEBOUNCE_MS)
                    onPrewarm(station)
                    delay((FOCUS_TUNE_DEBOUNCE_MS - FOCUS_PREWARM_DEBOUNCE_MS).coerceAtLeast(0L))
                    onSelect(station)
                }
            }
        }
    }
    val onTileFocusLost: () -> Unit = remember {
        {
            debounceJob?.cancel()
            debounceJob = null
        }
    }
    // Cancel pending tune on screen-off; when waking from screen-off (screenOff true -> false),
    // wait one frame for parent canFocus=true to commit and restore focus squarely onto playingId
    // so Compose never jumps focus onto another tile.
    var previousVisible by remember { mutableStateOf(visible) }
    var previousScreenOff by remember { mutableStateOf(screenOff) }
    LaunchedEffect(screenOff) {
        val wasScreenOff = previousScreenOff
        previousScreenOff = screenOff
        if (screenOff) {
            debounceJob?.cancel()
            debounceJob = null
        } else if (wasScreenOff) {
            val targetId = playingId ?: lastFocusedId
            val idx = targetId?.let { id -> stations.indexOfFirst { it.id == id } } ?: -1
            if (targetId != null && idx >= 0) {
                lastFocusedId = targetId
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
                    listState.scrollToItem(idx)
                }
                withFrameNanos { }
                try { focusRequesters[targetId]?.requestFocus() } catch (e: IllegalStateException) { }
            }
        }
    }
    LaunchedEffect(visible, isScreenOffControlFocused) {
        val wasVisible = previousVisible
        previousVisible = visible
        if (!visible) {
            debounceJob?.cancel()
            debounceJob = null
        } else if (!isScreenOffControlFocused && !wasVisible) {
            val targetId = playingId ?: lastFocusedId
            val idx = targetId?.let { id -> stations.indexOfFirst { it.id == id } } ?: -1
            if (targetId != null && idx >= 0) {
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
                    listState.scrollToItem(idx)
                    withFrameNanos { }
                }
                try { focusRequesters[targetId]?.requestFocus() } catch (e: IllegalStateException) { }
            }
        }
    }

    val pageBackground = MaterialTheme.colorScheme.background
    // Kept composed when hidden (alpha/translation only) so FocusRequesters never
    // detach: Down from the screen-off pill can never crash. canFocus=false while
    // hidden keeps the invisible dial out of D-pad traversal.
    Box(
        modifier = modifier
            .alpha(if (visible) 1f else 0f)
            .graphicsLayer { translationY = if (visible) 0f else 60f }
    ) {
        Column {
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxWidth().drawWithContent {
                    drawContent()
                    val edge = 28.dp.toPx()
                    if (listState.canScrollBackward) drawRect(
                        brush = Brush.horizontalGradient(listOf(pageBackground, Color.Transparent), endX = edge),
                        size = Size(edge, size.height)
                    )
                    if (listState.canScrollForward) drawRect(
                        brush = Brush.horizontalGradient(listOf(Color.Transparent, pageBackground), startX = size.width - edge, endX = size.width),
                        topLeft = Offset(size.width - edge, 0f), size = Size(edge, size.height)
                    )
                },
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(stations, key = { station -> station.id }) { station ->
                    val select = remember(station, onSelect) { { onSelect(station) } }
                    StationTile(
                        station = station,
                        focusRequester = focusRequesters.getValue(station.id),
                        onSelect = select,
                        isPlaying = station.id == playingId,
                        onFocused = { onTileFocused(station) },
                        onFocusLost = onTileFocusLost,
                        upFocusRequester = screenOffFocusRequester)
                }
            }
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 48.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f))
                    .testTag("shelf-position-bar")
            ) {
                val info = listState.layoutInfo
                val total = info.totalItemsCount.coerceAtLeast(1)
                val vis = info.visibleItemsInfo
                val thumbFraction = (4f / total.toFloat()).coerceIn(0.04f, 1f)
                val itemStepPx = vis.firstOrNull()?.size?.toFloat() ?: 0f
                val scrollFraction = if (vis.isEmpty() || itemStepPx <= 0) {
                    if (vis.isEmpty()) 0f else vis.first().index.toFloat() / total.toFloat()
                } else {
                    val first = vis.first()
                    ((first.index + (-first.offset.toFloat() / itemStepPx).coerceIn(0f, 1f)) / total.toFloat())
                }
                val firstIndexFraction = scrollFraction.coerceIn(0f, 1f - thumbFraction)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 0.dp)
                        .offset(x = maxWidth * firstIndexFraction)
                        .fillMaxWidth(thumbFraction)
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f))
                )
            }
        }
    }
}

/** Transient TV channel banner: "6 · Lietus" pill, shown for [CHANNEL_BANNER_MS]. */
@Composable
internal fun ChannelBanner(
    text: String?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { -it / 3 },
        exit = fadeOut(tween(200)),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .testTag("channel-banner")
        ) {
            Text(
                text = text.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1
            )
        }
    }
}

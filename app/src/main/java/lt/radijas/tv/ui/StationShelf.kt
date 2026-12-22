package lt.radijas.tv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import lt.radijas.tv.data.model.RadioStation

/**
 * Scrolls [targetId] into view if needed and retries [FocusRequester.requestFocus] across frames
 * until it actually returns `true`. In Compose UI 1.12+, `requestFocus()` returns `Boolean`
 * (`false` when unattached or while a parent `canFocus = false` is still settling) instead of
 * throwing `IllegalStateException`.
 */
private suspend fun requestTileFocus(
    stations: List<RadioStation>,
    listState: LazyListState,
    focusRequesters: Map<String, FocusRequester>,
    targetId: String?,
    maxFrames: Int = 12,
): Boolean {
    if (targetId == null) return false
    val index = stations.indexOfFirst { it.id == targetId }
    if (index < 0) return false
    val requester = focusRequesters[targetId] ?: return false
    if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
        listState.scrollToItem(index)
    }
    repeat(maxFrames) { attempt ->
        withFrameNanos { }
        val focused = try {
            requester.requestFocus()
        } catch (_: IllegalStateException) {
            false
        }
        if (focused) return true
        if (attempt == 0 || listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(index)
        }
    }
    return false
}

/**
 * Permanent bottom station strip: brand-tinted tiles with crisp focus ring and optional
 * focus-to-tune. Uses draw-phase edge fades and scrollbar so scrolling triggers zero
 * recompositions of the shelf or its tiles.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StationShelf(
    stations: List<RadioStation>,
    playingId: String?,
    onSelect: (RadioStation) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(
        cacheWindow = remember { LazyLayoutCacheWindow(ahead = 1600.dp, behind = 1600.dp) }
    ),
    focusState: ShelfFocusState? = null,
    screenOffFocusRequester: FocusRequester? = null,
    visible: Boolean = true,
    focusToTune: Boolean = false,
    screenOff: Boolean = false,
    wakeGeneration: Int = 0,
    externalTuneGeneration: Int = 0,
    onFocusedStation: (RadioStation) -> Unit = {},
    onPrewarm: (RadioStation) -> Unit = {},
    isScreenOffControlFocused: Boolean = false,
) {
    val focusRequesters = remember(stations) {
        stations.associate { station -> station.id to FocusRequester() }
    }
    var lastFocusedId by remember(stations) { mutableStateOf<String?>(null) }
    val latestPlayingId = rememberUpdatedState(playingId)
    val scope = rememberCoroutineScope()
    SideEffect {
        focusState?.requestFocusOnLastStation = {
            val id = lastFocusedId ?: latestPlayingId.value
            if (id != null) {
                scope.launch {
                    requestTileFocus(stations, listState, focusRequesters, id)
                }
            }
        }
    }

    var hasRevealed by remember(stations) { mutableStateOf(false) }

    // External tunes (CH±, digits, voice, service adoption) update playingId without tile focus:
    // keep lastFocusedId synced AND when focusToTune is enabled move focus immediately.
    LaunchedEffect(playingId) {
        val id = playingId ?: return@LaunchedEffect
        val changed = lastFocusedId != id
        lastFocusedId = id
        if (changed && focusToTune && hasRevealed && visible && !screenOff && !isScreenOffControlFocused) {
            requestTileFocus(stations, listState, focusRequesters, id)
        }
    }

    // Explicit external lit tunes (CH±, MEDIA_NEXT/PREV, voice search, service adoption) move
    // focus to the newly playing station even when focusToTune is false.
    LaunchedEffect(externalTuneGeneration) {
        if (externalTuneGeneration <= 0) return@LaunchedEffect
        if (screenOff || !visible || isScreenOffControlFocused) return@LaunchedEffect
        val targetId = latestPlayingId.value ?: return@LaunchedEffect
        lastFocusedId = targetId
        if (requestTileFocus(stations, listState, focusRequesters, targetId)) {
            hasRevealed = true
        }
    }

    // Initial reveal runs once per station list while lit; only marks revealed when focus succeeds.
    LaunchedEffect(stations, playingId, screenOff) {
        if (hasRevealed || screenOff) return@LaunchedEffect
        val revealId = playingId ?: return@LaunchedEffect
        if (requestTileFocus(stations, listState, focusRequesters, revealId)) {
            hasRevealed = true
        }
    }

    // Focus-to-tune: settle 350ms before pre-warming and 1000ms before switching so fast
    // browsing across the carousel causes zero lag. OK still tunes immediately via onClick.
    var debounceJob by remember { mutableStateOf<Job?>(null) }
    val onTileFocused: (RadioStation) -> Unit = remember(focusToTune, onFocusedStation, onSelect, onPrewarm) {
        { station ->
            lastFocusedId = station.id
            onFocusedStation(station)
            debounceJob?.cancel()
            if (focusToTune && station.id != latestPlayingId.value) {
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

    // Cancel pending tune on screen-off; when waking from screen-off (screenOff true -> false OR
    // wakeGeneration bumped), retry focus until it attaches squarely onto the playing station.
    var wasScreenOff by remember { mutableStateOf(screenOff) }
    var handledWakeGen by remember { mutableIntStateOf(wakeGeneration) }
    LaunchedEffect(screenOff, wakeGeneration) {
        if (screenOff) {
            wasScreenOff = true
            debounceJob?.cancel()
            debounceJob = null
        } else if (wasScreenOff || wakeGeneration != handledWakeGen) {
            wasScreenOff = false
            handledWakeGen = wakeGeneration
            val targetId = latestPlayingId.value ?: lastFocusedId
            lastFocusedId = targetId
            if (requestTileFocus(stations, listState, focusRequesters, targetId)) {
                hasRevealed = true
            }
        }
    }

    var previousVisible by remember { mutableStateOf(visible) }
    LaunchedEffect(visible, isScreenOffControlFocused) {
        val wasVisible = previousVisible
        previousVisible = visible
        if (!visible) {
            debounceJob?.cancel()
            debounceJob = null
        } else if (!isScreenOffControlFocused && !wasVisible && !screenOff) {
            val targetId = latestPlayingId.value ?: lastFocusedId
            requestTileFocus(stations, listState, focusRequesters, targetId)
        }
    }

    val pageBackground = MaterialTheme.colorScheme.background
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val thumbColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f)

    // Kept composed when hidden (alpha/translation only) so FocusRequesters never detach.
    Box(
        modifier = modifier
            .alpha(if (visible) 1f else 0f)
            .graphicsLayer { translationY = if (visible) 0f else 60f }
    ) {
        Column {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithCache {
                        val edge = 28.dp.toPx()
                        val leftFade = Brush.horizontalGradient(
                            listOf(pageBackground, Color.Transparent),
                            endX = edge
                        )
                        val rightFade = Brush.horizontalGradient(
                            listOf(Color.Transparent, pageBackground),
                            startX = size.width - edge,
                            endX = size.width
                        )
                        onDrawWithContent {
                            drawContent()
                            if (listState.canScrollBackward) {
                                drawRect(brush = leftFade, size = Size(edge, size.height))
                            }
                            if (listState.canScrollForward) {
                                drawRect(
                                    brush = rightFade,
                                    topLeft = Offset(size.width - edge, 0f),
                                    size = Size(edge, size.height)
                                )
                            }
                        }
                    },
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(stations, key = { _, station -> station.id }, contentType = { _, _ -> "station-tile" }) { index, station ->
                    val select = remember(station, onSelect) { { onSelect(station) } }
                    val focused = remember(station, onTileFocused) { { onTileFocused(station) } }
                    StationTile(
                        station = station,
                        focusRequester = focusRequesters.getValue(station.id),
                        onSelect = select,
                        isPlaying = station.id == playingId,
                        onFocused = focused,
                        onFocusLost = onTileFocusLost,
                        upFocusRequester = screenOffFocusRequester,
                        isFirst = index == 0,
                        isLast = index == stations.lastIndex
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 48.dp)
                    .height(3.dp)
                    .graphicsLayer { }
                    .testTag("shelf-position-bar")
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = trackColor, cornerRadius = radius)
                val info = listState.layoutInfo
                val total = info.totalItemsCount.coerceAtLeast(1)
                val vis = info.visibleItemsInfo
                val thumbFraction = (4f / total.toFloat()).coerceIn(0.04f, 1f)
                val itemStepPx = vis.firstOrNull()?.size?.toFloat() ?: 0f
                val scrollFraction = if (vis.isEmpty() || itemStepPx <= 0f) {
                    if (vis.isEmpty()) 0f else vis.first().index.toFloat() / total.toFloat()
                } else {
                    val first = vis.first()
                    ((first.index + (-first.offset.toFloat() / itemStepPx).coerceIn(0f, 1f)) / total.toFloat())
                }
                val startFraction = scrollFraction.coerceIn(0f, 1f - thumbFraction)
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(x = size.width * startFraction, y = 0f),
                    size = Size(width = size.width * thumbFraction, height = size.height),
                    cornerRadius = radius
                )
            }
        }
    }
}

/** Transient TV channel banner pill, shown for [CHANNEL_BANNER_MS]. */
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

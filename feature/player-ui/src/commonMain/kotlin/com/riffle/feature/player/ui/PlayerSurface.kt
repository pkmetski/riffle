package com.riffle.feature.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.riffle.feature.designsystem.DefaultCoverPlaceholder
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.asAuthHeader
import com.riffle.feature.player.PlaybackSpeed
import com.riffle.feature.player.SleepTimerMode
import com.riffle.feature.player.formatHms
import com.riffle.feature.player.skipBackwardLabel
import com.riffle.feature.player.skipForwardLabel
import kotlin.math.min

/**
 * How far down (as a fraction of the icon size) to nudge the "15"/"30" interval number so it lands in
 * the open centre of the [PlayerGlyphs.Replay] loop rather than over the arrowhead at the top. Shared
 * by both this surface and the Readaloud mini-player so the two affordances stay visually identical.
 */
const val SKIP_NUMBER_DOWN_FRACTION = 0.09f

/**
 * Everything [PlayerSurface] renders. Both the standalone Audiobook player and the in-reader
 * Readaloud expanded player map their own state into this. [positionSec], [durationSec] and
 * [chapterStartsSec] are all on ONE concatenated timeline (seconds).
 */
data class PlayerSurfaceState(
    val title: String = "",
    val author: String = "",
    val publishedYear: String? = null,
    val coverUrl: String? = null,
    val authToken: String = "",
    val isPlaying: Boolean = false,
    val speed: Float = 1f,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    // Book-absolute buffered-ahead position. Rendered as a lighter band between the played fill and
    // the base track; a value ≤ [positionSec] draws nothing extra (so the default 0 is inert).
    val bufferedPositionSec: Double = 0.0,
    val currentChapterTitle: String? = null,
    val chapterStartsSec: List<Double> = emptyList(),
    // Absolute positions (seconds, global timeline) of the user's bookmarks, drawn as thin ticks on
    // the scrubber for passive awareness of nearby bookmarks (variant B).
    val bookmarkPositionsSec: List<Double> = emptyList(),
    val canPreviousChapter: Boolean = false,
    val canNextChapter: Boolean = false,
    // Book details shown in the landscape two-column layout. [facts] is a one-line summary
    // ("Audiobook · 10h 53m · Science Fiction"); [description] is the blurb. Both null = nothing shown.
    val facts: String? = null,
    val description: String? = null,
    val sleepTimer: SleepTimerMode = SleepTimerMode.None,
    val skipIntervalSeconds: Int = 30,
    val rewindIntervalSeconds: Int = 15,
) {
    val hasMultipleChapters: Boolean get() = chapterStartsSec.size > 1
}

/** Callbacks the surface invokes. [onSeek] takes an absolute global position in seconds. */
data class PlayerSurfaceActions(
    val onSeek: (Double) -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onRewind: () -> Unit,
    val onForward: () -> Unit,
    val onPreviousChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onSpeedChange: (Float) -> Unit,
    val onSleepTimerSet: (SleepTimerMode) -> Unit,
    val onSleepTimerCancel: () -> Unit,
)

/**
 * The height below which the player switches to its two-column layout — Material's
 * `WindowHeightSizeClass.Compact` boundary, i.e. a phone in landscape. Below this the square cover
 * pushes the transport off-screen in the vertical layout.
 *
 * `:app` reads the real `WindowSizeClass` (it already computes one for the whole activity) and
 * passes the result in; `:shared` has no such API on iOS and calls [isCompactPlayerHeight] over
 * `LocalWindowInfo`. Keeping the number here means the two hosts cannot disagree about where the
 * breakpoint is.
 */
const val COMPACT_PLAYER_HEIGHT_DP = 480

/** Whether a window this tall (in dp) is short enough to need the two-column player. */
fun isCompactPlayerHeight(heightDp: Float): Boolean = heightDp < COMPACT_PLAYER_HEIGHT_DP

/**
 * Width below which the two-column layout cannot fit: the 300dp cover column plus the controls
 * would overflow the screen. A compact-height + compact-width screen (e.g. a foldable cover
 * screen) falls back to the vertical layout instead. Mirrors Material's Compact width boundary.
 */
const val COMPACT_PLAYER_WIDTH_DP = 600

/** Whether a window this wide (in dp) is too narrow for the side-by-side cover+controls layout. */
fun isCompactPlayerWidth(widthDp: Float): Boolean = widthDp < COMPACT_PLAYER_WIDTH_DP

/**
 * The full-screen player body (ADR 0035): square cover, title/author, current-chapter label, a
 * seekable chapter-map scrubber (vertical playhead + chapter ticks) with dual chapter/book time, and
 * a centered transport cluster — rewind 15s · prev chapter · play/pause · next chapter · forward 30s
 * — with the shared speed control in a separate utility row. Stateless: the standalone Audiobook
 * player and the in-reader Readaloud expanded player both render it from their own state.
 */
@Composable
fun PlayerSurface(
    state: PlayerSurfaceState,
    actions: PlayerSurfaceActions,
    labels: PlayerChromeLabels,
    modifier: Modifier = Modifier,
    // A phone in landscape (Compact height): split into cover+details on the left and the controls on
    // the right so the transport never gets pushed off the short screen. Otherwise the vertical layout.
    twoColumn: Boolean = false,
) {
    if (twoColumn) {
        PlayerSurfaceTwoColumn(state, actions, labels, modifier)
    } else {
        PlayerSurfaceVertical(state, actions, labels, modifier)
    }
}

@Composable
private fun PlayerSurfaceVertical(
    state: PlayerSurfaceState,
    actions: PlayerSurfaceActions,
    labels: PlayerChromeLabels,
    modifier: Modifier,
) {
    // BoxWithConstraints gives the ACTUAL measured height of this composable (after the body's top
    // spacer, nav-bar padding, and PlayerListPills have all been subtracted). LocalWindowInfo would
    // report the full window size (e.g. 524dp on the Samsung Flip8 cover screen) while the real
    // available height is only ~376dp — causing the cover-size cap to be far too generous and
    // letting the cover push the controls off-screen even after being "capped".
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val heightDp = maxHeight.value
        val widthDp = maxWidth.value
        // Portrait gets a larger cover; a (tall) landscape window stays smaller so the square
        // cover doesn't overflow the shorter vertical space.
        val isPortrait = heightDp >= widthDp
        val coverWidthFraction = if (isPortrait) 0.90f else 0.72f

        // Cap the cover so controls always have room. Reserve ~320dp for the title block
        // (~96dp), fixed spacers (38dp), and the controls row (~186dp). Anything beyond that
        // (up to 80%) becomes cover height.
        val widthBasedCoverDp = widthDp * coverWidthFraction
        val nonCoverHeightDp = 320f
        val heightBasedCoverDp = (heightDp - nonCoverHeightDp).coerceAtLeast(0f) * 0.80f
        val coverSizeDp = min(widthBasedCoverDp, heightBasedCoverDp)
        // When the cover would be too small to show above the title (e.g. foldable cover screen),
        // put a compact thumbnail beside the title in a row — same height as the title block,
        // saves ~80dp of vertical space so the transport fits comfortably.
        val showFullCover = coverSizeDp >= 80f
        val showCompactRow = !showFullCover
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            if (showCompactRow) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    PlayerCover(
                        state = state,
                        modifier = Modifier.size(72.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    PlayerTitleBlock(state, horizontalAlignment = Alignment.Start)
                }
            } else {
                PlayerCover(
                    state = state,
                    modifier = Modifier.size(coverSizeDp.dp),
                )
                Spacer(Modifier.height(20.dp))
                PlayerTitleBlock(state, horizontalAlignment = Alignment.CenterHorizontally)
            }

            Spacer(Modifier.height(18.dp))
            PlayerControls(state, actions, labels)
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun PlayerSurfaceTwoColumn(
    state: PlayerSurfaceState,
    actions: PlayerSurfaceActions,
    labels: PlayerChromeLabels,
    modifier: Modifier,
) {
    Row(
        modifier = modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PlayerCover(state = state, modifier = Modifier.size(150.dp))
            Spacer(Modifier.height(14.dp))
            PlayerTitleBlock(state, horizontalAlignment = Alignment.CenterHorizontally)
            PlayerDetails(state)
        }
        Spacer(Modifier.width(28.dp))
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PlayerControls(state, actions, labels)
        }
    }
}

/** Square audiobook cover (ADR 0035). [modifier] supplies the size (fraction of width, or fixed). */
@Composable
private fun PlayerCover(state: PlayerSurfaceState, modifier: Modifier) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .shadow(16.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp)),
    ) {
        DefaultCoverPlaceholder(isAudiobook = true, modifier = Modifier.fillMaxSize())
        AsyncImage(
            model = ImageRequest.Builder(LocalPlatformContext.current)
                .data(state.coverUrl)
                .httpHeaders(
                    NetworkHeaders.Builder()
                        .add("Authorization", state.authToken.asAuthHeader())
                        .build(),
                )
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().testTag(TestTags.PLAYER_COVER),
        )
    }
}

@Composable
private fun PlayerTitleBlock(
    state: PlayerSurfaceState,
    horizontalAlignment: Alignment.Horizontal,
) {
    Column(horizontalAlignment = horizontalAlignment) {
        Text(state.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(state.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.publishedYear?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.currentChapterTitle != null) {
            Spacer(Modifier.height(10.dp))
            Text(state.currentChapterTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Facts line + a clamped blurb, shown beneath the cover in the landscape two-column layout. */
@Composable
private fun PlayerDetails(state: PlayerSurfaceState) {
    val blurb = state.description?.takeIf { it.isNotBlank() }
    // Nothing to show → render nothing (no stray Spacer). A blank-but-non-null description counts as
    // nothing, hence the isNotBlank filter above rather than a bare null check.
    if (state.facts == null && blurb == null) return
    // The player recomposes on every position tick; parse the HTML once per description, not per frame.
    val formattedBlurb = remember(blurb) { blurb?.let { htmlBlurb(it) } }
    Spacer(Modifier.height(12.dp))
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        state.facts?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(TestTags.PLAYER_FACTS),
            )
        }
        formattedBlurb?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PlayerControls(
    state: PlayerSurfaceState,
    actions: PlayerSurfaceActions,
    labels: PlayerChromeLabels,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ChapterSeekBar(
            positionSec = state.positionSec,
            durationSec = state.durationSec,
            bufferedPositionSec = state.bufferedPositionSec,
            chapterStartsSec = state.chapterStartsSec,
            bookmarkPositionsSec = state.bookmarkPositionsSec,
            onSeek = actions.onSeek,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        DualTime(state)

        Spacer(Modifier.height(18.dp))
        TransportRow(state, actions, labels)

        Spacer(Modifier.height(20.dp))
        // Speed + sleep pills sit side-by-side, keeping play centered in the transport row above.
        var sleepSheetOpen by remember { mutableStateOf(false) }

        Row(
            modifier = Modifier.wrapContentWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaybackSpeedControl(
                speed = state.speed,
                onSpeedChange = actions.onSpeedChange,
                tagPrefix = "audiobook",
                title = labels.playbackSpeed,
            ) { onClick ->
                FilledTonalButton(
                    onClick = onClick,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag(TestTags.AUDIOBOOK_SPEED_PILL),
                ) {
                    Icon(PlayerGlyphs.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(PlaybackSpeed.label(state.speed), style = MaterialTheme.typography.titleSmall)
                }
            }

            val timerActive = state.sleepTimer !is SleepTimerMode.None
            FilledTonalButton(
                onClick = { sleepSheetOpen = true },
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag(TestTags.AUDIOBOOK_SLEEP_PILL),
                colors = if (timerActive) {
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    ButtonDefaults.filledTonalButtonColors()
                },
            ) {
                Icon(PlayerGlyphs.Bedtime, contentDescription = labels.sleepTimer, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(sleepPillLabel(state.sleepTimer, labels), style = MaterialTheme.typography.titleSmall)
            }
        }

        if (sleepSheetOpen) {
            SleepTimerControl(
                timerMode = state.sleepTimer,
                onSetTimer = actions.onSleepTimerSet,
                onCancel = actions.onSleepTimerCancel,
                onDismiss = { sleepSheetOpen = false },
                labels = labels,
            )
        }
    }
}

@Composable
private fun TransportRow(
    state: PlayerSurfaceState,
    actions: PlayerSurfaceActions,
    labels: PlayerChromeLabels,
) {
    // Comfortable sizing: secondary controls at a 56dp touch target with 30dp glyphs (up from the
    // 48dp/24dp default) and a 60dp primary play circle with a 32dp glyph, separated by 10dp gaps.
    val secondaryButton = 56.dp
    val secondaryIcon = 30.dp
    // The rewind/forward circular-arrow glyphs are enlarged so the overlaid "15"/"30" interval
    // numbers sit comfortably inside the arc rather than spilling past it.
    val skipIcon = 38.dp
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.onRewind, modifier = Modifier.size(secondaryButton).testTag(TestTags.AUDIOBOOK_REWIND)) {
            SkipIcon(
                seconds = state.rewindIntervalSeconds,
                forward = false,
                iconSize = skipIcon,
            )
        }
        Spacer(Modifier.size(10.dp))
        if (state.hasMultipleChapters) {
            IconButton(
                onClick = actions.onPreviousChapter,
                enabled = state.canPreviousChapter,
                modifier = Modifier.size(secondaryButton).testTag(TestTags.PLAYER_PREV_CHAPTER),
            ) {
                Icon(PlayerGlyphs.SkipPrevious, contentDescription = labels.previousChapter, modifier = Modifier.size(secondaryIcon))
            }
            Spacer(Modifier.size(10.dp))
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(60.dp),
        ) {
            IconButton(onClick = actions.onTogglePlayPause, modifier = Modifier.testTag(TestTags.PLAYER_PLAY_PAUSE)) {
                Icon(
                    if (state.isPlaying) PlayerGlyphs.Pause else PlayerGlyphs.PlayArrow,
                    contentDescription = if (state.isPlaying) labels.pause else labels.play,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        if (state.hasMultipleChapters) {
            Spacer(Modifier.size(10.dp))
            IconButton(
                onClick = actions.onNextChapter,
                enabled = state.canNextChapter,
                modifier = Modifier.size(secondaryButton).testTag(TestTags.PLAYER_NEXT_CHAPTER),
            ) {
                Icon(PlayerGlyphs.SkipNext, contentDescription = labels.nextChapter, modifier = Modifier.size(secondaryIcon))
            }
        }
        Spacer(Modifier.size(10.dp))
        IconButton(onClick = actions.onForward, modifier = Modifier.size(secondaryButton).testTag(TestTags.AUDIOBOOK_FORWARD)) {
            SkipIcon(
                seconds = state.skipIntervalSeconds,
                forward = true,
                iconSize = skipIcon,
            )
        }
    }
}

/**
 * The ⟲ / ⟳ transport glyph with the configured interval drawn inside the loop. The content
 * description comes from [skipForwardLabel] / [skipBackwardLabel] — the same two functions the
 * lock-screen transport uses — so the in-app button and the OS button describe the jump identically.
 */
@Composable
private fun SkipIcon(seconds: Int, forward: Boolean, iconSize: Dp) {
    Box(contentAlignment = Alignment.Center) {
        Icon(
            imageVector = PlayerGlyphs.Replay,
            contentDescription = if (forward) skipForwardLabel(seconds) else skipBackwardLabel(seconds),
            modifier = if (forward) {
                Modifier.size(iconSize).scale(scaleX = -1f, scaleY = 1f)
            } else {
                Modifier.size(iconSize)
            },
        )
        Text(
            text = "$seconds",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            // The Replay glyph's arrowhead sits at the top, so the loop's open centre is below the
            // icon's geometric centre. Nudge the interval number down (proportional to the glyph) so
            // it reads as centred inside the loop. Mirror-safe: the offset is vertical only.
            modifier = Modifier.offset(y = iconSize * SKIP_NUMBER_DOWN_FRACTION),
        )
    }
}

/**
 * Elapsed on the left, remaining (negative) on the right — the standard player convention, and
 * what both platforms now show. iOS used to print the total duration on the right, which reads as
 * a static number that never moves.
 */
@Composable
private fun DualTime(state: PlayerSurfaceState) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            formatHms(state.positionSec),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            modifier = Modifier.testTag(TestTags.PLAYER_ELAPSED),
        )
        Text(
            remainingTimeLabel(state.positionSec, state.durationSec),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            modifier = Modifier.testTag(TestTags.PLAYER_REMAINING),
        )
    }
}

/** `"-1:23:45"` — the time left in the book, never negative-of-negative past the end. */
fun remainingTimeLabel(positionSec: Double, durationSec: Double): String =
    "-${formatHms((durationSec - positionSec).coerceAtLeast(0.0))}"

/** Continuous draggable seek track with chapter-boundary ticks and a vertical playhead (prototype 1b). */
@Composable
private fun ChapterSeekBar(
    positionSec: Double,
    durationSec: Double,
    bufferedPositionSec: Double,
    chapterStartsSec: List<Double>,
    bookmarkPositionsSec: List<Double>,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    // Buffered-ahead band: same hue as the played fill, muted so it reads as "loaded, not played yet"
    // against the accent-filled portion below the playhead and the base track above it.
    val buffered = accent.copy(alpha = 0.35f)
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val tickColor = MaterialTheme.colorScheme.background
    // Bookmark ticks read over both the filled and unfilled track; onSurfaceVariant contrasts with
    // the accent fill and the muted base track alike.
    val bookmarkTickColor = MaterialTheme.colorScheme.onSurfaceVariant
    val cursorHaloColor = MaterialTheme.colorScheme.surface
    // While the user is actively dragging, render the bar from the finger position instead of the
    // polled `positionSec`. Seeks round-trip through the platform player on a ~250–500 ms poll, so
    // mid-drag the polled value lags multiple seeks behind the finger and the bar visibly snaps back
    // to stale positions. Seeks still fire on every drag delta so audio scrubs along; we just stop
    // letting their echoes drive the visual until the user lifts.
    var dragSec by remember { mutableStateOf<Double?>(null) }
    Box(
        modifier = modifier
            .height(24.dp)
            .testTag(TestTags.PLAYER_SCRUBBER)
            .pointerInput(durationSec) {
                detectTapGestures { offset -> if (durationSec > 0) onSeek(durationSec * (offset.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(durationSec) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (durationSec > 0) {
                            val target = durationSec * (offset.x / size.width).coerceIn(0f, 1f)
                            dragSec = target
                            onSeek(target)
                        }
                    },
                    onDragEnd = { dragSec = null },
                    onDragCancel = { dragSec = null },
                ) { change, _ ->
                    if (durationSec > 0) {
                        val target = durationSec * (change.position.x / size.width).coerceIn(0f, 1f)
                        dragSec = target
                        onSeek(target)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val totalH = size.height
            val trackH = 5.dp.toPx()
            val trackTop = (totalH - trackH) / 2f
            val gapW = 3.dp.toPx()
            val cursorRadius = 7.dp.toPx()
            val displayedSec = dragSec ?: positionSec
            val frac = if (durationSec > 0) (displayedSec / durationSec).coerceIn(0.0, 1.0).toFloat() else 0f
            val trackSize = Size(w, trackH)
            val cr = CornerRadius(trackH / 2, trackH / 2)
            // base track
            drawRoundRect(color = track, topLeft = Offset(0f, trackTop), size = trackSize, cornerRadius = cr)
            // buffered-ahead band
            if (durationSec > 0 && bufferedPositionSec > displayedSec) {
                val bufFrac = (bufferedPositionSec / durationSec).coerceIn(0.0, 1.0).toFloat()
                drawRoundRect(
                    color = buffered,
                    topLeft = Offset(0f, trackTop),
                    size = Size(w * bufFrac, trackH),
                    cornerRadius = cr,
                )
            }
            // filled portion
            drawRoundRect(
                color = accent,
                topLeft = Offset(0f, trackTop),
                size = Size(w * frac, trackH),
                cornerRadius = cr,
            )
            // chapter boundary gaps — wider than the old tick, drawn in background color to punch
            // through the track fill (same technique as ChapterNavigationRail segment gaps).
            if (durationSec > 0) {
                chapterStartsSec.forEach { start ->
                    val x = (start / durationSec).toFloat().coerceIn(0f, 1f) * w
                    drawRect(color = tickColor, topLeft = Offset(x - gapW / 2f, trackTop), size = Size(gapW, trackH))
                }
                val bmTickWidth = 2.5.dp.toPx()
                val bmOvershoot = trackH * 0.6f
                bookmarkPositionsSec.forEach { pos ->
                    val x = (pos / durationSec).toFloat().coerceIn(0f, 1f) * w
                    drawRoundRect(
                        color = bookmarkTickColor,
                        topLeft = Offset(x - bmTickWidth / 2f, trackTop - bmOvershoot),
                        size = Size(bmTickWidth, trackH + bmOvershoot * 2f),
                        cornerRadius = CornerRadius(bmTickWidth / 2f, bmTickWidth / 2f),
                    )
                }
            }
            // dot cursor centered on the track — halo punches it out from the track fill
            val px = (w * frac).coerceIn(0f, w)
            val cy = totalH / 2f
            drawCircle(color = cursorHaloColor, radius = cursorRadius + 1.5.dp.toPx(), center = Offset(px, cy))
            drawCircle(color = accent, radius = cursorRadius, center = Offset(px, cy))
        }
    }
}

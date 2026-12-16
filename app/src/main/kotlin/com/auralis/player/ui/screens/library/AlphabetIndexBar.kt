package com.auralis.player.ui.screens.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auralis.player.R

/** Width of the index strip; lists reserve this much space at their end so rows never sit under it. */
val AlphabetIndexWidth = 28.dp

/** Wider than the drawn strip so a tap does not have to land on the glyph. */
private val IndexTouchWidth = 40.dp
private val IndexReservedWidth = 32.dp
private val IndexTouchSlop = 12.dp

private val MaxLetterHeight = 22.dp

/**
 * A list with the A-Z index along its end edge (the right edge in left-to-right layouts).
 * [content] receives the end padding to give the list so its rows stay clear of the strip, which
 * is 0 when [index] is null (the current sort is not alphabetical, or the list is empty).
 *
 * [firstVisibleItem] is read to highlight the letter of the item at the top of the list;
 * [onJump] scrolls the list to a position (animated for a plain tap, instant while dragging).
 *
 * The list may run behind the floating bottom panels: [bottomInset] (their height) keeps the strip
 * itself above them, centred in the visible area, while the list pads its own end with the same value.
 */
@Composable
fun IndexedListBox(
    index: AlphabetIndex?,
    firstVisibleItem: () -> Int,
    onJump: (position: Int, animate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    canScrollForward: () -> Boolean = { true },
    itemsPerRow: () -> Int = { 1 },
    content: @Composable (endPadding: Dp) -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        content(if (index != null) IndexReservedWidth else 0.dp)
        if (index != null) {
            val latestFirstVisible by rememberUpdatedState(firstVisibleItem)
            var jumped by remember(index) { mutableStateOf<Int?>(null) }
            val activeLetter by remember(index) {
                derivedStateOf { index.activeLetter(latestFirstVisible(), jumped, itemsPerRow(), !canScrollForward()) }
            }
            AlphabetIndexBar(
                index = index,
                activeLetter = activeLetter,
                onJump = { position, animate ->
                    jumped = position
                    onJump(position, animate)
                },
                modifier = Modifier.align(Alignment.CenterEnd).padding(bottom = bottomInset),
            )
        }
    }
}

/**
 * The vertical A-Z strip. Tap or drag along it to jump; letters with no entries are dimmed and do
 * nothing, the letter of the item at the top of the list is highlighted, and while a finger is down
 * the current letter is shown in a bubble beside the strip. On short screens neighbouring letters
 * share a row (see [indexGroups]). TalkBack gets one "Jump to X" action per available letter.
 */
@Composable
fun AlphabetIndexBar(
    index: AlphabetIndex,
    activeLetter: Char?,
    onJump: (position: Int, animate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxHeight().width(IndexTouchWidth), contentAlignment = Alignment.CenterEnd) {
        // Always one row per letter: merged rows made some letters impossible to choose on short screens.
        val groups = remember { IndexLetters.map { listOf(it) } }
        val rowHeight = minOf(maxHeight / groups.size, MaxLetterHeight)
        val labelSize = with(LocalDensity.current) { minOf(rowHeight * 0.85f, 12.dp).toSp() }
        val labelStep = if (rowHeight < 9.dp) 2 else 1
        val barHeight = rowHeight * groups.size
        val latestJump by rememberUpdatedState(onJump)

        var touching by remember { mutableStateOf(false) }
        var bubbleLetter by remember { mutableStateOf(' ') }

        val description = stringResource(R.string.lib_index_description)
        val jumpActions = groups.mapNotNull { group ->
            val letter = index.firstAvailableIn(group) ?: return@mapNotNull null
            val position = index.firstPositionOf(letter) ?: return@mapNotNull null
            CustomAccessibilityAction(stringResource(R.string.lib_index_jump_to, letter.toString())) {
                latestJump(position, false)
                true
            }
        }

        Box(
            Modifier
                .height(minOf(barHeight + IndexTouchSlop * 2, maxHeight))
                .fillMaxWidth()
                .semantics {
                    contentDescription = description
                    customActions = jumpActions
                }
                .pointerInput(index, barHeight) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var lastPosition = -1

                        // Resolves a touch height to a letter and jumps to it (once per distinct target).
                        fun select(y: Float, animate: Boolean) {
                            val barPx = barHeight.toPx()
                            val top = (size.height - barPx) / 2f
                            val row = ((y - top) / (barPx / groups.size)).toInt().coerceIn(0, groups.lastIndex)
                            val letter = groups[row].first()
                            bubbleLetter = letter
                            // A letter with no entries is shown in the bubble but does not move the list.
                            val position = index.firstPositionOf(letter) ?: return
                            if (position != lastPosition) {
                                lastPosition = position
                                latestJump(position, animate)
                            }
                        }

                        touching = true
                        try {
                            select(down.position.y, animate = false)
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                select(change.position.y, animate = false)
                                change.consume()
                            }
                        } finally {
                            // Also runs when the gesture is cancelled (the list changed under the finger).
                            touching = false
                        }
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
        Column(
            Modifier
                .height(barHeight)
                .width(AlphabetIndexWidth)
                .clip(RoundedCornerShape(AlphabetIndexWidth / 2))
                .background(
                    if (touching) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                    else androidx.compose.ui.graphics.Color.Transparent,
                ),
        ) {
            groups.forEachIndexed { row, group ->
                val letter = group.first()
                val available = index.firstAvailableIn(group) != null
                val active = activeLetter != null && activeLetter in group
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (row % labelStep == 0 || active) Text(
                        letter.toString(),
                        fontSize = labelSize,
                        lineHeight = labelSize,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        color = when {
                            active -> MaterialTheme.colorScheme.primary
                            available -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                        },
                    )
                }
            }
        }

        }

        // The bubble sits beside the strip, over the list; offset() mirrors in right-to-left layouts.
        AnimatedVisibility(
            visible = touching,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.offset(x = -(AlphabetIndexWidth + 40.dp)),
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    bubbleLetter.toString(),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

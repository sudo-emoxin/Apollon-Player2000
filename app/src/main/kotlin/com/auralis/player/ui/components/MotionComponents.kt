package com.auralis.player.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.auralis.player.ui.theme.LocalAnimationsEnabled
import com.auralis.player.ui.theme.Motion

/*
 * Small animated building blocks shared by several screens, so a heart or a play/pause icon behaves the
 * same wherever it appears.
 */

/**
 * The favorite heart. Switching it on pops the heart (a quick shrink then a gentle spring back to full
 * size) while its colour and shape cross-fade; switching it off just dips and settles. Nothing plays on the
 * first composition, so scrolling a list of rows never makes hearts jump. The state stays the single source
 * of truth: the icon, the colour and the screen-reader description always reflect [isFavorite].
 */
@Composable
fun AnimatedHeart(
    isFavorite: Boolean,
    contentDescription: String?,
    activeTint: Color,
    inactiveTint: Color,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val scale = remember { Animatable(1f) }
    val firstComposition = remember { booleanArrayOf(true) }
    // The icon cross-fade only matters once the heart has been toggled; until then a plain icon is drawn, so the
    // many hearts of a scrolling list do not each set up a Crossfade.
    var hasToggled by remember { mutableStateOf(false) }
    LaunchedEffect(isFavorite) {
        if (firstComposition[0]) {
            firstComposition[0] = false
            return@LaunchedEffect
        }
        hasToggled = true
        if (!animationsEnabled) return@LaunchedEffect
        if (isFavorite) {
            scale.snapTo(0.72f)
            scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium))
        } else {
            scale.animateTo(0.86f, Motion.standard(80))
            scale.animateTo(1f, Motion.standard(Motion.Short))
        }
    }
    val tint by animateColorAsState(
        targetValue = if (isFavorite) activeTint else inactiveTint,
        animationSpec = Motion.standard(Motion.Short),
        label = "heartTint",
    )
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier),
    ) {
        if (!hasToggled) {
            Icon(
                imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = null,
                modifier = iconModifier,
                tint = tint,
            )
        } else Crossfade(targetState = isFavorite, animationSpec = Motion.standard(Motion.Quick), label = "heartIcon") { favorite ->
            Icon(
                imageVector = if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = null,
                modifier = iconModifier,
                tint = tint,
            )
        }
    }
}

/**
 * Play / pause glyph that swaps with a short fade and scale instead of cutting. [isPlaying] must come from
 * the real player state, so the icon never runs ahead of or behind playback.
 */
@Composable
fun AnimatedPlayPauseIcon(
    isPlaying: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    AnimatedContent(
        targetState = isPlaying,
        transitionSpec = {
            (fadeIn(Motion.enter(Motion.Short, delayMillis = 40)) +
                scaleIn(Motion.enter(Motion.Short, delayMillis = 40), initialScale = 0.78f)) togetherWith
                (fadeOut(Motion.exit(90)) + scaleOut(Motion.exit(90), targetScale = 0.78f))
        },
        label = "playPauseIcon",
    ) { playing ->
        Icon(
            imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = contentDescription,
            modifier = modifier,
            tint = tint,
        )
    }
}

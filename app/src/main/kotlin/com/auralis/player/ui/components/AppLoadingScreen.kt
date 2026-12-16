package com.auralis.player.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.auralis.player.R

// Colors are fixed by the design: pure black, a dark-gray track, a white indicator.
private val LoadingBackground = Color(0xFF000000)
private val TrackColor = Color(0xFF252525)
private val IndicatorColor = Color(0xFFFFFFFF)

// Proportions measured from the reference screen (852 x 1846 px), so the layout scales with any screen:
// the logo is 30.5% of the width, the bar 41% of it, the bar's thickness 1.65% of the width, and the gap
// between them 27% of the logo's height.
private const val LogoWidthFraction = 0.305f
private const val BarWidthFraction = 0.41f
private const val BarHeightFraction = 0.0165f
private const val GapFraction = 0.27f

// Safety limits for unusually short or very wide (tablet-sized) portrait screens.
private const val LogoMaxHeightFraction = 0.22f
private val LogoMaxWidth = 180.dp
private val BarMaxWidth = 320.dp
private val BarMinHeight = 4.dp
private val BarMaxHeight = 7.dp

/** The moving part of the indeterminate bar is this share of the track, like the reference. */
private const val SegmentFraction = 0.35f

private const val FadeInMillis = 350
private const val BarCycleMillis = 1500

/**
 * The startup loading screen: pure black, the app's own logo in the centre and a thin bar under it.
 *
 * The bar is indeterminate on purpose. Startup is a handful of unrelated steps (opening the database,
 * reading the saved settings, restoring the last queue) that have no meaningful percentage, so showing
 * one would be invented; the bar just says "working" until the caller stops showing this screen.
 *
 * It is opaque from its very first frame (so nothing behind it can flash through), and only the logo group
 * fades in. It also swallows touches, so nothing underneath can be tapped while it is up. The caller owns
 * when it appears and disappears (see MainActivity), including the fade out.
 */
@Composable
fun AppLoadingScreen(modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(LoadingBackground)
            .pointerInput(Unit) {},
        contentAlignment = Alignment.Center,
    ) {
        val logo = painterResource(R.drawable.ic_loading_logo)
        // The drawable is cropped to the symbol, so its own aspect ratio is the symbol's: sizing by it
        // keeps the logo undistorted at any size.
        val logoAspect = logo.intrinsicSize.let { it.width / it.height }
        val logoWidth = minOf(maxWidth * LogoWidthFraction, maxHeight * LogoMaxHeightFraction * logoAspect, LogoMaxWidth)
        val logoHeight = logoWidth / logoAspect
        val barWidth = minOf(maxWidth * BarWidthFraction, BarMaxWidth)
        val barHeight = (maxWidth * BarHeightFraction).coerceIn(BarMinHeight, BarMaxHeight)

        val fadeIn = remember { Animatable(0f) }
        LaunchedEffect(Unit) { fadeIn.animateTo(1f, tween(FadeInMillis, easing = LinearOutSlowInEasing)) }

        // Logo and bar are one centred group; the alpha is read while drawing, so the fade costs no recomposition.
        Column(
            modifier = Modifier.graphicsLayer { alpha = fadeIn.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(logoWidth, logoHeight),
            )
            Spacer(Modifier.height(logoHeight * GapFraction))
            IndeterminateBar(
                modifier = Modifier
                    .size(barWidth, barHeight)
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
            )
        }
    }
}

/** A pill-shaped track with a white pill that glides across it, easing in and out, then starts over. */
@Composable
private fun IndeterminateBar(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "loading-bar")
    val progress = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(BarCycleMillis, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "loading-bar-progress",
    )
    Canvas(modifier = modifier.clip(RoundedCornerShape(percent = 50)).background(TrackColor)) {
        val segmentWidth = size.width * SegmentFraction
        // From fully off the left end to fully off the right end. The track clips it to its rounded ends,
        // and because both ends are off-screen the restart is invisible. The state is read here, in the
        // draw phase, so each frame only redraws this bar.
        val x = -segmentWidth + (size.width + segmentWidth) * progress.value
        drawRoundRect(
            color = IndicatorColor,
            topLeft = Offset(x, 0f),
            size = Size(segmentWidth, size.height),
            cornerRadius = CornerRadius(size.height / 2f),
        )
    }
}

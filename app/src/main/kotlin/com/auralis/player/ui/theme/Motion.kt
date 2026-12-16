package com.auralis.player.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

/**
 * The app's motion language, in one place so every screen moves the same way.
 *
 * - Durations: [Quick] for press feedback and tiny state changes, [Short] for fades and exits,
 *   [Medium] for content appearing, [Long] only for whole-screen transitions.
 * - Easing: things that appear decelerate ([Enter]), things that leave accelerate ([Exit]), things that
 *   move between two resting places ease both ways ([Standard]).
 * - Springs are used only where physical overshoot is wanted (the favorite heart), never for layout.
 *
 * Nothing here loops: every animation ends, so nothing keeps the CPU/GPU busy while idle.
 */
object Motion {
    const val Quick = 120
    const val Short = 180
    const val Medium = 260
    const val Long = 340

    /** Delay between neighbouring items of a staggered entrance. */
    const val StaggerStepMs = 35

    /** Only the first few items of a list take part in a stagger; everything after appears normally. */
    const val MaxStaggered = 8

    const val RowPressedScale = 0.985f
    const val CardPressedScale = 0.97f
    const val ButtonPressedScale = 0.94f

    val Enter: Easing = LinearOutSlowInEasing
    val Exit: Easing = FastOutLinearInEasing
    val Standard: Easing = FastOutSlowInEasing

    fun <T> enter(durationMillis: Int = Medium, delayMillis: Int = 0): TweenSpec<T> =
        tween(durationMillis, delayMillis, Enter)

    fun <T> exit(durationMillis: Int = Short, delayMillis: Int = 0): TweenSpec<T> =
        tween(durationMillis, delayMillis, Exit)

    fun <T> standard(durationMillis: Int = Medium, delayMillis: Int = 0): TweenSpec<T> =
        tween(durationMillis, delayMillis, Standard)
}

/**
 * False while the system "Animator duration scale" is 0 (Remove animations / Reduce motion). Compose's own
 * animations already snap to their end value in that case; this flag lets the app also skip the extra
 * decorative motion (staggers, press scales, pops) so nothing waits on a delay that would never play.
 */
val LocalAnimationsEnabled = staticCompositionLocalOf { true }

/** Reads the system animation setting and follows it live. Provided once, by [AuralisTheme]. */
@Composable
internal fun rememberAnimationsEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var enabled by remember(resolver) { mutableStateOf(readAnimationsEnabled(resolver)) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = readAnimationsEnabled(resolver)
            }
        }
        runCatching {
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer,
            )
        }
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}

private fun readAnimationsEnabled(resolver: android.content.ContentResolver): Boolean =
    runCatching { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
        .getOrDefault(true)

/**
 * Remembers which items already played their entrance, so an item that scrolls out of a lazy list and back
 * in (its composition is recreated) does not animate a second time. Keep one per screen via
 * [rememberEntranceTracker].
 */
@Stable
class EntranceTracker {
    private val played = HashSet<Any>()

    /** True the first time [key] is asked about, false every time after. */
    fun consume(key: Any): Boolean = played.add(key)
}

@Composable
fun rememberEntranceTracker(): EntranceTracker = remember { EntranceTracker() }

/**
 * Fade + a small upward slide, once, the first time an item with this [key] appears. [order] is the item's
 * position in its list (or section): later items start a little later, and items beyond
 * [Motion.MaxStaggered] skip the animation completely, so long lists never feel slow and scrolling never
 * replays anything. The animation only touches a graphics layer (alpha / translation), so it costs no layout
 * or recomposition while it runs.
 */
fun Modifier.staggeredEntrance(
    tracker: EntranceTracker,
    key: Any,
    order: Int,
    travel: Dp = 14.dp,
): Modifier = composed {
    val enabled = LocalAnimationsEnabled.current
    val animate = remember(key) { enabled && order < Motion.MaxStaggered && tracker.consume(key) }
    // Most rows of a list never animate (only the first few take part): they get no Animatable and no effect at all.
    if (!animate) return@composed Modifier
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        progress.animateTo(1f, Motion.enter(Motion.Medium, delayMillis = order.coerceAtLeast(0) * Motion.StaggerStepMs))
    }
    val travelPx = with(LocalDensity.current) { travel.toPx() }
    Modifier.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * travelPx
    }
}

/**
 * The same fade + slide for a single piece of content that should ease in when it first appears (empty
 * states, a page header). It plays once per composition.
 */
fun Modifier.appearOnEnter(delayMillis: Int = 0, travel: Dp = 10.dp): Modifier = composed {
    val enabled = LocalAnimationsEnabled.current
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) progress.animateTo(1f, Motion.enter(Motion.Medium, delayMillis))
    }
    val travelPx = with(LocalDensity.current) { travel.toPx() }
    Modifier.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * travelPx
    }
}

/** Fade + scale-up from [from] to full size, once, when the content first appears (album covers). */
fun Modifier.popInOnEnter(from: Float = 0.94f, delayMillis: Int = 0): Modifier = composed {
    val enabled = LocalAnimationsEnabled.current
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) progress.animateTo(1f, Motion.enter(Motion.Long, delayMillis))
    }
    Modifier.graphicsLayer {
        val p = progress.value
        alpha = p
        val s = from + (1f - from) * p
        scaleX = s
        scaleY = s
    }
}

/**
 * Scales the content down slightly while [interactionSource] is pressed and eases it back on release.
 * Driven by the press interactions themselves and applied in the graphics layer, so a press never
 * recomposes anything.
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = Motion.CardPressedScale,
): Modifier = composed {
    val enabled = LocalAnimationsEnabled.current
    val scale = remember { Animatable(1f) }
    LaunchedEffect(interactionSource, enabled) {
        interactionSource.interactions.collectLatest { interaction ->
            if (!enabled) return@collectLatest
            when (interaction) {
                is PressInteraction.Press -> scale.animateTo(pressedScale, Motion.standard(Motion.Quick))
                is PressInteraction.Release, is PressInteraction.Cancel -> scale.animateTo(1f, Motion.standard(Motion.Short))
                else -> Unit
            }
        }
    }
    Modifier.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/**
 * `clickable` with the standard ripple plus the press scale. For a clip or shape between the two, create a
 * [MutableInteractionSource] and use [pressScale] and `clickable` separately.
 */
fun Modifier.pressClickable(
    onClick: () -> Unit,
    pressedScale: Float = Motion.CardPressedScale,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    Modifier
        .pressScale(source, pressedScale)
        .clickable(
            interactionSource = source,
            indication = LocalIndication.current,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onClick = onClick,
        )
}

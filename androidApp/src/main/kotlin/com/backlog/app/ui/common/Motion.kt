package com.backlog.app.ui.common

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.VectorConverter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.withContext

/**
 * The animated moments' timings (spec, Visual design: short, 150 to 350 ms,
 * spring-based). Android sets them first (5.4) and the Mac follows (5.3).
 */
object Motion {
    /** A row closed from a list stays where it was, shown done, before it moves to the Completed group. */
    const val LINGER_MILLIS = 600L

    /** What each moment becomes while "Remove animations" is on. */
    const val CROSSFADE_MILLIS = 150

    /** The checkbox: the fill, then the tick drawing itself, as one timeline. */
    const val CHECK_MILLIS = 340

    /** Unticking runs the same timeline back, faster. */
    const val UNCHECK_MILLIS = 200

    /** The strike-through's sweep, which starts as the tick does. */
    const val STRIKE_MILLIS = 300
    const val STRIKE_DELAY_MILLIS = 120

    /** Quick-add opening: scale 0.96 to 1 and a fade. */
    const val PANEL_MILLIS = 120
    const val PANEL_SCALE = 0.96f

    /** A count rolling to its new value. */
    const val COUNT_MILLIS = 220

    /** The sync dot's pulse, each way. Longer than a moment: it's a state, not an event. */
    const val PULSE_MILLIS = 700

    /** The "all clear" drawing, start to finish. */
    const val ALL_CLEAR_MILLIS = 900

    /** A row moving to its new place, and the corners of a group reshaping around it. */
    fun <T> placement(): AnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

    /** A small thing popping in: a quick-add chip, the checkbox's bump. */
    fun <T> pop(): AnimationSpec<T> = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)

    /** The crossfade that stands in for motion. Run it with [motionSpeed], or the system makes it instant. */
    fun <T> crossfade(): AnimationSpec<T> = tween(CROSSFADE_MILLIS, easing = LinearEasing)

    fun <T> fade(millis: Int, delay: Int = 0): AnimationSpec<T> = tween(millis, delay, FastOutSlowInEasing)
}

/**
 * True while the system's "Remove animations" (animator duration scale 0) is
 * on. Then every moment becomes a crossfade (spec, Visual design), which
 * [motionSpeed] plays at full speed: the system's scale of 0 would make it
 * instant, like everything else. [com.backlog.app.ui.theme.BackLogTheme] provides it.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

/** Follows the system's animator duration scale while composed. */
@Composable
fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var reduced by remember { mutableStateOf(animationsRemoved(resolver)) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = animationsRemoved(resolver)
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        reduced = animationsRemoved(resolver)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

private fun animationsRemoved(resolver: android.content.ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** The full speed that a crossfade keeps while the system's scale is 0. */
private object FullSpeed : MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

/**
 * Runs [block], an animation, at the system's speed, or at full speed while
 * [reduced]: what plays then is a crossfade, which the user still sees.
 */
suspend fun <T> motionSpeed(reduced: Boolean, block: suspend () -> T): T =
    if (reduced) withContext(FullSpeed) { block() } else block()

/**
 * 0 to 1 as [on] turns true, and back. It starts where [on] is, so only a
 * change animates. With "Remove animations" on it's a [Motion.crossfade] at
 * full speed, which a caller draws as an alpha.
 */
@Composable
fun animateSwitch(on: Boolean, enter: AnimationSpec<Float>, exit: AnimationSpec<Float> = enter): State<Float> {
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(if (on) 1f else 0f) }
    LaunchedEffect(on, reduced) {
        motionSpeed(reduced) { progress.animateTo(if (on) 1f else 0f, if (reduced) Motion.crossfade() else if (on) enter else exit) }
    }
    return progress.asState()
}

/** A colour that changes by [spec], or by a crossfade at full speed with "Remove animations" on. */
@Composable
fun animateMotionColor(target: Color, spec: AnimationSpec<Color> = Motion.fade(Motion.CROSSFADE_MILLIS)): Color {
    val reduced = LocalReducedMotion.current
    val value = remember { Animatable(target, Color.VectorConverter(target.colorSpace)) }
    LaunchedEffect(target, reduced) {
        motionSpeed(reduced) { value.animateTo(target, if (reduced) Motion.crossfade() else spec) }
    }
    return value.value
}

/**
 * A size that changes on [spring]: a lift's shadow, a corner. With "Remove
 * animations" on it changes at once, as a shape can't crossfade.
 */
@Composable
fun animateMotionDp(target: Dp, spec: AnimationSpec<Dp> = Motion.placement()): Dp {
    val reduced = LocalReducedMotion.current
    val value = remember { Animatable(target, Dp.VectorConverter) }
    LaunchedEffect(target, reduced) {
        if (reduced) value.snapTo(target) else value.animateTo(target, spec)
    }
    return value.value
}

/**
 * Quick-add opening (spec, Animated moments): 0 to 1 over [Motion.PANEL_MILLIS]
 * once, from the first frame. Draw it with [panelEntrance].
 */
@Composable
fun animatePanelEntrance(): State<Float> {
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        motionSpeed(reduced) { shown.animateTo(1f, if (reduced) Motion.crossfade() else Motion.fade(Motion.PANEL_MILLIS)) }
    }
    return shown.asState()
}

/** Scale 0.96 to 1 from the bottom edge, and a fade; a fade alone with "Remove animations" on ([reduced]). */
fun Modifier.panelEntrance(progress: () -> Float, reduced: Boolean): Modifier = graphicsLayer {
    val p = progress()
    alpha = p
    if (!reduced) {
        val scale = Motion.PANEL_SCALE + (1f - Motion.PANEL_SCALE) * p
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin(0.5f, 1f)
    }
}

/**
 * 0 to 1 on a bouncy spring once, from the first frame: something small
 * arriving, such as a quick-add chip as its token is recognised. Above 1
 * while it overshoots. A crossfade with "Remove animations" on.
 */
@Composable
fun animatePopIn(): State<Float> {
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        motionSpeed(reduced) { shown.animateTo(1f, if (reduced) Motion.crossfade() else Motion.pop()) }
    }
    return shown.asState()
}

/** Grows from 70 % with [animatePopIn]'s overshoot, and fades in; only the fade with "Remove animations" on. */
fun Modifier.popIn(progress: () -> Float, reduced: Boolean): Modifier = graphicsLayer {
    val p = progress()
    alpha = p.coerceIn(0f, 1f)
    if (!reduced) {
        val scale = 0.7f + 0.3f * p
        scaleX = scale
        scaleY = scale
    }
}

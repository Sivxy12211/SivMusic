package com.sivmusic.android.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.IntOffset

/** Shared motion tokens — the same names desktop uses in layout.css. */
object SivMotion {
    const val MICRO = 120
    const val STANDARD = 200
    const val PANEL = 260
    const val MAJOR = 360

    val EaseOut: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val EaseStandard: Easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    val EaseIn: Easing = CubicBezierEasing(0.7f, 0f, 0.84f, 0f)
    val EaseSpring: Easing = CubicBezierEasing(0.34f, 1.4f, 0.64f, 1f)
}

@Immutable
data class SivMotionTokens(
    val reduced: Boolean = false,
) {
    val micro: Int = if (reduced) 0 else SivMotion.MICRO
    val standard: Int = if (reduced) 0 else SivMotion.STANDARD
    val panel: Int = if (reduced) 0 else SivMotion.PANEL
    val major: Int = if (reduced) 0 else SivMotion.MAJOR
}

val LocalReducedMotion = compositionLocalOf { false }
val LocalSivMotion = compositionLocalOf { SivMotionTokens() }

/** Horizontal forward/back navigation transition: slides + fades, collapses to a crossfade with reduced motion. */
fun sivNavTransition(forward: Boolean, tokens: SivMotionTokens): ContentTransform {
    if (tokens.reduced) {
        return fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    }
    val direction = if (forward) 1 else -1
    return (slideInHorizontally(tween(tokens.panel, easing = SivMotion.EaseOut)) { it / 6 * direction } +
        fadeIn(tween(tokens.standard, easing = LinearOutSlowInEasing)))
        .togetherWith(
            slideOutHorizontally(tween(tokens.panel, easing = SivMotion.EaseStandard)) { -it / 8 * direction } +
                fadeOut(tween(tokens.micro)),
        )
}

/** Full-screen Now Playing entrance: rises from the bottom with a soft scale. */
fun sivNowPlayingEnter(tokens: SivMotionTokens): ContentTransform {
    if (tokens.reduced) return fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    return (slideInVertically(tween(tokens.major, easing = SivMotion.EaseOut)) { it / 3 } +
        fadeIn(tween(tokens.standard)) +
        scaleIn(tween(tokens.major, easing = SivMotion.EaseOut), initialScale = 0.96f))
        .togetherWith(fadeOut(tween(tokens.micro)))
}

fun sivNowPlayingExit(tokens: SivMotionTokens): ContentTransform {
    if (tokens.reduced) return fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    return fadeIn(tween(tokens.micro))
        .togetherWith(
            slideOutVertically(tween(tokens.panel, easing = SivMotion.EaseIn)) { it / 3 } +
                fadeOut(tween(tokens.standard, easing = SivMotion.EaseIn)) +
                scaleOut(tween(tokens.panel, easing = SivMotion.EaseIn), targetScale = 0.97f),
        )
}

/** Small shared-axis entrance for lists and chips. */
fun sivItemEnter(tokens: SivMotionTokens, index: Int, offset: IntOffset = IntOffset(0, 16)): ContentTransform {
    if (tokens.reduced) return fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    val delay = (index.coerceAtMost(8)) * 28
    return (fadeIn(tween(tokens.standard, delayMillis = delay, easing = FastOutSlowInEasing)) +
        slideInVertically(tween(tokens.panel, delayMillis = delay, easing = SivMotion.EaseOut)) { offset.y })
        .togetherWith(fadeOut(tween(tokens.micro)))
}

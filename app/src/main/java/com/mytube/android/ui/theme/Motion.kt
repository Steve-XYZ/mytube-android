package com.mytube.android.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

// One set of timings for the whole app. Things leave faster than they arrive.
// Compose already honours the system "Remove animations" setting for all of these.
internal object Motion {
    const val Quick = 120
    const val Exit = 180
    const val Standard = 220
    const val Enter = 300

    val Arrive = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val Leave = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Tabs move a short distance towards the side of the tapped tab. Never a full page slide. */
    fun tabChange(towardsEnd: Boolean, rtl: Boolean): ContentTransform {
        val side = if (towardsEnd != rtl) 1 else -1
        return (fadeIn(tween(Standard, delayMillis = 40)) +
            slideInHorizontally(tween(Enter, easing = Arrive)) { side * it / 14 }) togetherWith
            (fadeOut(tween(Quick)) + slideOutHorizontally(tween(Exit, easing = Leave)) { -side * it / 28 })
    }
}

/** Large tappable tiles give slightly under the finger. */
@Composable
internal fun Modifier.pressScale(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

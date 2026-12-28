package com.bitchord.app.ui.kit

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI

/** SwiftUI's animations by their names and numbers. */
object Motion {
    /** `.spring(response:dampingFraction:)` */
    fun <T> spring(response: Double, damping: Double, threshold: T? = null): SpringSpec<T> =
        spring(damping.toFloat(), (2 * PI / response).let { it * it }.toFloat(), threshold)

    fun <T> smooth(duration: Double = 0.5, threshold: T? = null) = spring(duration, 1.0, threshold)
    fun <T> snappy(duration: Double = 0.5, threshold: T? = null) = spring(duration, 0.85, threshold)
    fun <T> bouncy(duration: Double = 0.5, threshold: T? = null) = spring(duration, 0.7, threshold)

    val easeInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
    val easeOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    val easeIn = CubicBezierEasing(0.42f, 0f, 1f, 1f)

    fun <T> easeInOut(seconds: Double, delay: Double = 0.0): TweenSpec<T> = tween((seconds * 1000).toInt(), (delay * 1000).toInt(), easeInOut)
    fun <T> easeOut(seconds: Double, delay: Double = 0.0): TweenSpec<T> = tween((seconds * 1000).toInt(), (delay * 1000).toInt(), easeOut)
}

/** The phone's own "remove animations". */
val LocalReduceMotion = staticCompositionLocalOf { false }

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

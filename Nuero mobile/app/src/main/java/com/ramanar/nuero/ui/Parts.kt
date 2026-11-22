package com.ramanar.nuero.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.UiState

/** The colours of the confirmed design: black Talk and Scan (B1, B2), dark blue Result (A3). */
object Look {
    val Glow = Color(0xFF8AE6FF)
    val Grey = Color(0xFFA9AFC2)
    val Soft = Color(0xFFC3C8D6)
    val Line = Color(0xFF3A3F4D)
    val ScanLine = Color(0xFF596070)
    val Navy = Color(0xFF0B1426)
    val Card = Color(0xFF182640)
    val Raised = Color(0xFF28395A)
    val BlueGrey = Color(0xFFB9C6DC)
    val Good = Color(0xFF7FD69B)
    val Warn = Color(0xFFFFC857)
    val Bad = Color(0xFFFF6B6B)
    val Problem = Color(0xFFFF8A80)
}

/** Line icons on a 24 x 24 grid, as drawn in the design. */
object Icons24 {
    const val SCAN = "M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M8.5 12a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0"
    const val SETTINGS = "M4 7h9M17 7h3M4 17h3M11 17h9" +
        "M13 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M7 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"
    const val STOP = "M6 3H18Q21 3 21 6V18Q21 21 18 21H6Q3 21 3 18V6Q3 3 6 3Z"
    const val MIC = "M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1 -6 0ZM5 11a7 7 0 0 0 14 0M12 18v3"
    const val CLOSE = "M5 5l14 14M19 5L5 19"
}

@Composable
fun LineIcon(data: String, colour: Color, size: Dp, filled: Boolean = false) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(size)) {
        val k = this.size.minDimension / 24f
        scale(k, k, Offset.Zero) {
            if (filled) drawPath(path, colour) else drawPath(path, colour, style = Stroke(1.6f))
        }
    }
}

/**
 * The same water drop as before, sized by the drop itself. [DropPainter] leaves room around the drop
 * (its radius is 0.26 of the square), so that square is drawn centred and larger than [diameter].
 */
@Composable
fun LiveOrb(diameter: Dp, modifier: Modifier = Modifier) {
    val state by Nuero.state.collectAsState()
    val loudness by Nuero.level.collectAsState()
    val active = state !is UiState.Idle && state !is UiState.Problem
    val breathe by rememberInfiniteTransition(label = "breathe").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val swell by animateFloatAsState(if (active) loudness else 0f, tween(120), label = "swell")
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var start = 0L
        while (true) withFrameNanos { now ->
            if (start == 0L) start = now
            seconds = (now - start) / 1e9f
        }
    }
    Canvas(modifier.size(diameter)) {
        val square = size.minDimension / 0.52f
        val level = if (active) 0.15f + 0.85f * swell else 0.05f * breathe
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            canvas.save()
            canvas.translate((size.width - square) / 2, (size.height - square) / 2 + square * 0.02f)
            DropPainter.draw(canvas, square, seconds, level, grey = state is UiState.Problem)
            canvas.restore()
        }
    }
}

/** A screen laid over Talk keeps its own taps, so they can't reach the orb or buttons underneath. */
fun Modifier.keepTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }

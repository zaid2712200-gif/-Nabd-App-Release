package com.nabd

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val red = Color(0xFFE5220F)
private val amber = Color(0xFFFFA53D)

/** The agent's orb: breathes when idle, ripples with the voice, orbits while working. */
@Composable
fun LiveOrb(modifier: Modifier) {
    val s by Hub.status.collectAsState()
    val mic by Hub.level.collectAsState()
    val level by animateFloatAsState(mic, spring(stiffness = 500f), label = "level")
    val loop = rememberInfiniteTransition(label = "orb")
    val wave by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave")
    val breath by loop.animateFloat(.95f, 1.05f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "breath")
    Canvas(modifier) {
        val half = size.minDimension / 2
        val listening = s.phase == Phase.LISTENING
        val r = half * .62f * if (listening) 1f + level * .2f else breath
        if (listening) repeat(3) { i ->
            val t = (wave + i / 3f) % 1f
            drawCircle(red.copy(alpha = (1 - t) * .7f), r + (half - r) * t, center, style = Stroke(half * .045f))
        }
        lens(center, r)
        if (s.phase == Phase.WORKING) {
            val o = half * .88f
            repeat(2) { i ->
                drawArc(amber, wave * 360f + i * 180f, 80f, false, center - Offset(o, o), Size(o * 2, o * 2),
                    style = Stroke(half * .07f, cap = StrokeCap.Round))
            }
        }
    }
}

/** Opening animation: the orb drops in, sends out a heartbeat and reveals the name. Tap to skip. */
@Composable
fun Intro(done: () -> Unit) {
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val drop = remember { Animatable(0f) }
    val beat = remember { Animatable(0f) }
    val title = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        drop.animateTo(1f, spring(dampingRatio = .48f, stiffness = 110f))
        launch { beat.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
        title.animateTo(1f, tween(550))
        delay(550)
        exit.animateTo(1f, tween(380, easing = FastOutLinearInEasing))
        done()
    }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { done() } }) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black, alpha = 1f - exit.value)
            val fade = 1f - exit.value
            val r = size.width * .2f * (1f + exit.value * 2.5f)
            val c = Offset(center.x, -r + (center.y - size.width * .1f + r) * drop.value)
            repeat(3) { i ->
                val t = (beat.value * 1.6f - i * .3f).coerceIn(0f, 1f)
                if (t > 0f && t < 1f)
                    drawCircle(red.copy(alpha = (1 - t) * fade), r + size.width * t, c, style = Stroke(8f * (1 - t) + 1f))
            }
            if (fade > .05f) lens(c, r)
            paint.textSize = size.width * .2f
            paint.color = Color.White.copy(alpha = (title.value * fade).coerceIn(0f, 1f)).toArgb()
            drawContext.canvas.nativeCanvas.drawText("نبض", center.x,
                center.y + size.width * (.42f - title.value * .08f), paint)
        }
    }
}

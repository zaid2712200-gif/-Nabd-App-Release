package com.nabd

import android.graphics.Paint
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun DrawScope.lens(c: Offset, r: Float, inside: DrawScope.() -> Unit = {}) {
    drawCircle(Brush.radialGradient(listOf(Color(0x55E5220F), Color.Transparent), c, r * 1.45f), r * 1.45f, c)
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFF5A2C), Color(0xFFD9140E), Color(0xFF5A0300)),
        c + Offset(-r * .25f, -r * .3f), r * 1.4f), r, c)
    clipPath(Path().apply { addOval(Rect(c, r)) }) {
        inside()
        drawOval(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99FFA53D)), c.y + r * .35f, c.y + r),
            c + Offset(-r * .65f, r * .4f), Size(r * 1.3f, r * .55f))
    }
    drawCircle(Color(0x66FFD2B0), r - 1f, c, style = Stroke(r * .025f))
    drawArc(Color(0xCCFFD9B8), 195f, 75f, false, c - Offset(r * .78f, r * .78f), Size(r * 1.56f, r * 1.56f),
        style = Stroke(r * .09f, cap = StrokeCap.Round))
}

private val words = listOf("فــعــل", "قــول", "حــوّل")

@Composable
fun HeroLens(modifier: Modifier) {
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
    }
    val x = remember { Animatable(.8f) }
    val alpha = remember { Animatable(1f) }
    var index by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun next() {
        alpha.animateTo(0f, tween(140))
        index = (index + 1) % words.size
        alpha.animateTo(1f, tween(220))
    }
    LaunchedEffect(dragging) {
        alpha.snapTo(1f)
        while (!dragging) {
            delay(2400)
            next()
            x.animateTo(if (x.value > .5f) .2f else .8f, spring(dampingRatio = .68f, stiffness = 45f))
        }
    }
    Canvas(modifier
        .pointerInput(Unit) { detectTapGestures { scope.launch { next() } } }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false },
            ) { change, _ -> scope.launch { x.snapTo((change.position.x / size.width).coerceIn(.15f, .85f)) } }
        }) {
        val word = words[index]
        paint.textSize = 100f
        paint.textSize = minOf(100f * size.width * .9f / paint.measureText(word), size.height * .62f)
        val base = center.y + paint.textSize * .25f
        fun DrawScope.text(color: Color) {
            paint.color = color.copy(alpha = alpha.value).toArgb()
            drawContext.canvas.nativeCanvas.drawText(word, center.x, base, paint)
        }
        text(Color(0xFFF4F1EC))
        val c = Offset(size.width * x.value, center.y)
        lens(c, size.height * .31f) { scale(1.14f, pivot = c) { text(Color(0xF0120000)) } }
    }
}

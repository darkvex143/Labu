package com.darkvex.labu.ai.gf.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.darkvex.labu.ai.gf.R

object LabuColors {
    val BgTop = Color(0xFFEEEAFF)
    val BgMid = Color(0xFFEAF2FF)
    val BgBottom = Color(0xFFF5F7FF)
    val InkDark = Color(0xFF151932)
    val InkMuted = Color(0xFF5D6687)
    val PurpleGlow = Color(0xFF6C47FF)
    val CyanGlow = Color(0xFF1FA2FF)
    val DeepOrbStart = Color(0xFF0A113C)
    val DeepOrbEnd = Color(0xFF1F2D7A)
    val PrimaryBlue = Color(0xFF1D3FFF)
    val GreenOnline = Color(0xFF22C55E)
    val CoralRed = Color(0xFFEF4444)
    val SolidCard = Color(0xFFFFFFFF)
    val SolidSurfaceAlt = Color(0xFFF1F4FD)
    val SolidBorder = Color(0xFFDDE3F5)
}

@Composable
fun LabuAvatarBadge(
    isOnline: Boolean,
    size: Dp = 46.dp,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFC272FF), Color(0xFF57C6FF))
                    )
                )
                .padding(2.dp)
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.labu_avatar_hd),
                contentDescription = "Labu AI Avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(12.dp)
                .clip(CircleShape)
                .background(Color.White)
                .padding(1.5.dp)
                .clip(CircleShape)
                .background(if (isOnline) LabuColors.GreenOnline else Color(0xFF9AA3BD))
        )
    }
}

@Composable
fun AiChipIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(22.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.085f
        val pad = w * 0.22f
        val bodyW = w - pad * 2f
        val bodyH = h - pad * 2f

        // Pins on 4 sides
        val pinOffsets = listOf(0.36f, 0.50f, 0.64f)
        for (p in pinOffsets) {
            val x = w * p
            val y = h * p
            drawLine(tint, Offset(x, w * 0.07f), Offset(x, pad), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(tint, Offset(x, h - pad), Offset(x, h * 0.93f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(tint, Offset(w * 0.07f, y), Offset(pad, y), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(tint, Offset(w - pad, y), Offset(w * 0.93f, y), strokeWidth = stroke, cap = StrokeCap.Round)
        }

        drawRoundRect(
            color = tint,
            topLeft = Offset(pad, pad),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = Stroke(width = stroke)
        )

        // Minimal crisp "A I" glyphs inside chip
        val path = Path().apply {
            moveTo(w * 0.36f, h * 0.62f)
            lineTo(w * 0.43f, h * 0.39f)
            lineTo(w * 0.50f, h * 0.62f)
            moveTo(w * 0.38f, h * 0.55f)
            lineTo(w * 0.48f, h * 0.55f)
            moveTo(w * 0.60f, h * 0.39f)
            lineTo(w * 0.60f, h * 0.62f)
        }
        drawPath(path, tint, style = Stroke(width = stroke * 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun VideoCamIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.1f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.25f),
            size = Size(w * 0.52f, h * 0.50f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = Stroke(width = s)
        )
        val tri = Path().apply {
            moveTo(w * 0.66f, h * 0.40f)
            lineTo(w * 0.88f, h * 0.28f)
            lineTo(w * 0.88f, h * 0.72f)
            lineTo(w * 0.66f, h * 0.60f)
            close()
        }
        drawPath(tri, tint, style = Stroke(width = s, join = StrokeJoin.Round))
    }
}

@Composable
fun BellIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            moveTo(w * 0.50f, h * 0.14f)
            cubicTo(w * 0.30f, h * 0.14f, w * 0.25f, h * 0.34f, w * 0.25f, h * 0.54f)
            lineTo(w * 0.16f, h * 0.72f)
            lineTo(w * 0.84f, h * 0.72f)
            lineTo(w * 0.75f, h * 0.54f)
            cubicTo(w * 0.75f, h * 0.34f, w * 0.70f, h * 0.14f, w * 0.50f, h * 0.14f)
            close()
        }
        drawPath(p, tint)
        drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.50f, h * 0.83f))
    }
}

@Composable
fun GearIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val rOuter = size.minDimension * 0.36f
        val rInner = size.minDimension * 0.15f
        val stroke = size.minDimension * 0.14f
        drawCircle(tint, radius = rOuter, center = c, style = Stroke(width = stroke))
        drawCircle(tint, radius = rInner, center = c, style = Stroke(width = stroke * 0.8f))
        for (i in 0 until 8) {
            val angle = i * (Math.PI / 4.0)
            val cos = kotlin.math.cos(angle).toFloat()
            val sin = kotlin.math.sin(angle).toFloat()
            drawLine(
                color = tint,
                start = Offset(c.x + cos * rOuter * 0.95f, c.y + sin * rOuter * 0.95f),
                end = Offset(c.x + cos * rOuter * 1.24f, c.y + sin * rOuter * 1.24f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun TelegramPlaneIcon(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val plane = Path().apply {
            moveTo(w * 0.90f, h * 0.15f)
            lineTo(w * 0.10f, h * 0.46f)
            lineTo(w * 0.42f, h * 0.58f)
            lineTo(w * 0.74f, h * 0.30f)
            lineTo(w * 0.50f, h * 0.63f)
            lineTo(w * 0.72f, h * 0.85f)
            close()
        }
        drawPath(plane, tint)
    }
}

@Composable
fun ChatBubbleIcon(modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val brush = Brush.linearGradient(listOf(Color(0xFF9366FF), Color(0xFF28C3FF)))
        drawOval(brush = brush, topLeft = Offset(w * 0.08f, h * 0.14f), size = Size(w * 0.84f, h * 0.66f))
        val tail = Path().apply {
            moveTo(w * 0.24f, h * 0.72f)
            lineTo(w * 0.16f, h * 0.90f)
            lineTo(w * 0.42f, h * 0.78f)
            close()
        }
        drawPath(tail, brush)
        for (i in -1..1) {
            drawCircle(Color.White, radius = w * 0.055f, center = Offset(w * (0.50f + i * 0.18f), h * 0.47f))
        }
    }
}

@Composable
fun DatabaseStackIcon(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawOval(tint, topLeft = Offset(w * 0.16f, h * 0.12f), size = Size(w * 0.68f, h * 0.24f))
        drawRoundRect(
            tint,
            topLeft = Offset(w * 0.16f, h * 0.42f),
            size = Size(w * 0.68f, h * 0.18f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f)
        )
        drawRoundRect(
            tint,
            topLeft = Offset(w * 0.16f, h * 0.66f),
            size = Size(w * 0.68f, h * 0.18f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f)
        )
    }
}

@Composable
fun MicIcon(tint: Color, muted: Boolean, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.10f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.36f, h * 0.12f),
            size = Size(w * 0.28f, h * 0.44f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(width = stroke)
        )
        drawArc(
            color = tint,
            startAngle = 10f,
            sweepAngle = 160f,
            useCenter = false,
            topLeft = Offset(w * 0.22f, h * 0.28f),
            size = Size(w * 0.56f, h * 0.42f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawLine(tint, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.88f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.34f, h * 0.88f), Offset(w * 0.66f, h * 0.88f), strokeWidth = stroke, cap = StrokeCap.Round)
        if (muted) {
            drawLine(tint, Offset(w * 0.20f, h * 0.20f), Offset(w * 0.82f, h * 0.82f), strokeWidth = stroke * 1.15f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun PowerSymbolIcon(tint: Color = Color.White, modifier: Modifier = Modifier.size(26.dp)) {
    Canvas(modifier = modifier) {
        val stroke = size.minDimension * 0.12f
        drawArc(
            color = tint,
            startAngle = -52f,
            sweepAngle = 284f,
            useCenter = false,
            topLeft = Offset(size.width * 0.18f, size.height * 0.20f),
            size = Size(size.width * 0.64f, size.height * 0.64f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.50f, size.height * 0.10f),
            end = Offset(size.width * 0.50f, size.height * 0.46f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun ShieldCheckIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val shield = Path().apply {
            moveTo(w * 0.50f, h * 0.08f)
            lineTo(w * 0.86f, h * 0.22f)
            lineTo(w * 0.82f, h * 0.56f)
            cubicTo(w * 0.78f, h * 0.76f, w * 0.58f, h * 0.88f, w * 0.50f, h * 0.92f)
            cubicTo(w * 0.42f, h * 0.88f, w * 0.22f, h * 0.76f, w * 0.18f, h * 0.56f)
            lineTo(w * 0.14f, h * 0.22f)
            close()
        }
        drawPath(shield, tint)
        val check = Path().apply {
            moveTo(w * 0.34f, h * 0.52f)
            lineTo(w * 0.46f, h * 0.64f)
            lineTo(w * 0.68f, h * 0.38f)
        }
        drawPath(check, Color.White, style = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

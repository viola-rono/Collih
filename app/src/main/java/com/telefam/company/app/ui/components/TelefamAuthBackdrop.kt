package com.telefam.company.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamLogoBadge3D
import com.telefam.company.app.ui.theme.LocalTelefamTokens

@Composable
fun TelefamAuthBackdrop(
    showFlightTrail: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = LocalTelefamTokens.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(tokens.authCanvasTop, tokens.authCanvasBottom)
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Top-left sweeping crimson ribbon wave
            val topWaveOuter = Path().apply {
                moveTo(0f, 0f)
                lineTo(w * 0.56f, 0f)
                cubicTo(w * 0.42f, h * 0.08f, w * 0.22f, h * 0.13f, 0f, h * 0.135f)
                close()
            }
            drawPath(
                path = topWaveOuter,
                brush = Brush.linearGradient(
                    colors = listOf(tokens.crimsonPrimary, tokens.crimsonDeep),
                    start = Offset(0f, 0f),
                    end = Offset(w * 0.5f, h * 0.14f)
                )
            )

            val topAccentBand = Path().apply {
                moveTo(0f, h * 0.085f)
                cubicTo(w * 0.20f, h * 0.08f, w * 0.34f, h * 0.035f, w * 0.46f, 0f)
                lineTo(w * 0.56f, 0f)
                cubicTo(w * 0.38f, h * 0.075f, w * 0.18f, h * 0.125f, 0f, h * 0.135f)
                close()
            }
            drawPath(topAccentBand, Color(0xFFFF3A49).copy(alpha = 0.28f))

            // Subtle circular bokeh accents matching reference
            drawCircle(
                color = tokens.watermarkPlane.copy(alpha = 0.35f),
                radius = w * 0.14f,
                center = Offset(w * 0.94f, h * 0.27f)
            )
            drawCircle(
                color = tokens.watermarkPlane.copy(alpha = 0.25f),
                radius = w * 0.11f,
                center = Offset(w * 0.04f, h * 0.80f)
            )

            // Faint watermark paper planes
            fun drawWatermarkPlane(cx: Float, cy: Float, planeSize: Float, angleDeg: Float, alpha: Float) {
                rotate(degrees = angleDeg, pivot = Offset(cx, cy)) {
                    val p = Path().apply {
                        moveTo(cx + planeSize, cy - planeSize * 0.4f)
                        lineTo(cx - planeSize * 0.7f, cy)
                        lineTo(cx + planeSize * 0.1f, cy + planeSize * 0.2f)
                        close()
                    }
                    val p2 = Path().apply {
                        moveTo(cx + planeSize, cy - planeSize * 0.4f)
                        lineTo(cx + planeSize * 0.1f, cy + planeSize * 0.2f)
                        lineTo(cx + planeSize * 0.45f, cy + planeSize * 0.65f)
                        close()
                    }
                    drawPath(p, tokens.watermarkPlane.copy(alpha = alpha))
                    drawPath(p2, tokens.watermarkPlane.copy(alpha = alpha * 0.7f))
                }
            }

            drawWatermarkPlane(w * 0.15f, h * 0.175f, w * 0.055f, -14f, 0.75f)
            drawWatermarkPlane(w * 0.85f, h * 0.135f, w * 0.078f, -10f, 0.70f)
            drawWatermarkPlane(w * 0.14f, h * 0.77f, w * 0.055f, 18f, 0.65f)
            drawWatermarkPlane(w * 0.72f, h * 0.88f, w * 0.06f, -16f, 0.50f)

            // Bottom layered crimson waves
            val bottomBackWave = Path().apply {
                moveTo(0f, h * 0.885f)
                cubicTo(w * 0.24f, h * 0.845f, w * 0.46f, h * 0.935f, w * 0.74f, h * 0.90f)
                cubicTo(w * 0.88f, h * 0.882f, w * 0.95f, h * 0.845f, w, h * 0.82f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = bottomBackWave,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFEB1C2E), tokens.crimsonPrimary),
                    startY = h * 0.82f,
                    endY = h
                )
            )

            val bottomFrontWave = Path().apply {
                moveTo(0f, h * 0.925f)
                cubicTo(w * 0.30f, h * 0.885f, w * 0.62f, h * 0.975f, w, h * 0.90f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = bottomFrontWave,
                brush = Brush.verticalGradient(
                    colors = listOf(tokens.crimsonPrimary, tokens.crimsonDeep),
                    startY = h * 0.88f,
                    endY = h
                )
            )

            // Decorative dashed trail & crimson paper plane at bottom-center
            if (showFlightTrail) {
                val trailPath = Path().apply {
                    moveTo(w * 0.36f, h * 0.865f)
                    cubicTo(w * 0.39f, h * 0.895f, w * 0.46f, h * 0.885f, w * 0.49f, h * 0.855f)
                }
                drawPath(
                    path = trailPath,
                    color = tokens.crimsonPrimary,
                    style = Stroke(
                        width = 4f,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                    )
                )
                val px = w * 0.51f
                val py = h * 0.842f
                val pSize = w * 0.042f
                val smallPlane = Path().apply {
                    moveTo(px + pSize, py - pSize * 0.45f)
                    lineTo(px - pSize * 0.8f, py)
                    lineTo(px + pSize * 0.05f, py + pSize * 0.25f)
                    close()
                }
                val smallPlaneBottom = Path().apply {
                    moveTo(px + pSize, py - pSize * 0.45f)
                    lineTo(px + pSize * 0.05f, py + pSize * 0.25f)
                    lineTo(px + pSize * 0.38f, py + pSize * 0.7f)
                    close()
                }
                drawPath(smallPlane, tokens.crimsonPrimary)
                drawPath(smallPlaneBottom, tokens.crimsonDeep)
            }
        }

        content()
    }
}

@Composable
fun TelefamBrandHeader(modifier: Modifier = Modifier) {
    val tokens = LocalTelefamTokens.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TelefamLogoBadge3D(size = 70.dp, cornerRadius = 18.dp)
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)) {
                    append(stringResource(R.string.brand_tele))
                }
                withStyle(SpanStyle(color = tokens.crimsonPrimary, fontWeight = FontWeight.Bold)) {
                    append(stringResource(R.string.brand_fam))
                }
            },
            style = MaterialTheme.typography.displaySmall,
            fontSize = 35.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(1.dp)
                    .background(tokens.crimsonPrimary.copy(alpha = 0.7f))
            )
            Text(
                text = stringResource(R.string.brand_tagline),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                modifier = Modifier.padding(horizontal = 10.dp)
            )
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(1.dp)
                    .background(tokens.crimsonPrimary.copy(alpha = 0.7f))
            )
        }
    }
}

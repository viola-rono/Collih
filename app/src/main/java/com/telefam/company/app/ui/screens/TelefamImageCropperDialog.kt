package com.telefam.company.app.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.telefam.company.android.media.ClientMediaSanitizer
import com.telefam.company.android.media.MediaKindSpec
import com.telefam.company.android.media.NormalizedCropRect
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.theme.LocalTelefamTokens

@Composable
fun TelefamImageCropperDialog(
    sourceUri: Uri,
    kind: MediaKindSpec,
    onDismiss: () -> Unit,
    onConfirmCrop: (NormalizedCropRect) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalTelefamTokens.current
    var previewBitmap by remember(sourceUri) { mutableStateOf<Bitmap?>(null) }
    var loadFailed by remember(sourceUri) { mutableStateOf(false) }

    var zoom by remember(sourceUri) { mutableFloatStateOf(1f) }
    var offsetX by remember(sourceUri) { mutableFloatStateOf(0f) }
    var offsetY by remember(sourceUri) { mutableFloatStateOf(0f) }

    LaunchedEffect(sourceUri) {
        val loaded = ClientMediaSanitizer.decodePreviewBitmap(context, sourceUri)
        if (loaded == null) {
            loadFailed = true
        } else {
            previewBitmap = loaded
        }
    }

    DisposableEffect(sourceUri) {
        onDispose {
            previewBitmap?.recycle()
            previewBitmap = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0D))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("crop_cancel_button")) {
                    Icon(
                        imageVector = TelefamIcons.X,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = Color.White
                    )
                }
                Text(
                    text = stringResource(R.string.crop_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
                contentAlignment = Alignment.Center
            ) {
                val density = LocalDensity.current
                val containerW = with(density) { maxWidth.toPx() }
                val containerH = with(density) { maxHeight.toPx() }
                val cropW = (containerW * 0.86f).coerceAtLeast(120f)
                val cropH = if (kind == MediaKindSpec.AVATAR) cropW else (cropW * 0.5f)
                val cropLeft = (containerW - cropW) / 2f
                val cropTop = (containerH - cropH) / 2f

                val bmp = previewBitmap
                if (bmp == null && !loadFailed) {
                    CircularProgressIndicator(color = tokens.crimsonPrimary)
                } else if (loadFailed || bmp == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = TelefamIcons.AlertCircle,
                            contentDescription = null,
                            tint = tokens.crimsonPrimary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.error_generic),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    // Fit bitmap so it fills at least the crop rectangle at zoom = 1
                    val baseScale = maxOf(
                        cropW / bmp.width.toFloat(),
                        cropH / bmp.height.toFloat()
                    )
                    val totalScale = baseScale * zoom
                    val displayedW = bmp.width * totalScale
                    val displayedH = bmp.height * totalScale
                    val maxOffsetX = ((displayedW - cropW) / 2f).coerceAtLeast(0f)
                    val maxOffsetY = ((displayedH - cropH) / 2f).coerceAtLeast(0f)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(bmp) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    val nextZoom = (zoom * gestureZoom).coerceIn(1f, 3.5f)
                                    val nextScale = baseScale * nextZoom
                                    val nMaxX = ((bmp.width * nextScale - cropW) / 2f).coerceAtLeast(0f)
                                    val nMaxY = ((bmp.height * nextScale - cropH) / 2f).coerceAtLeast(0f)
                                    zoom = nextZoom
                                    offsetX = (offsetX + pan.x).coerceIn(-nMaxX, nMaxX)
                                    offsetY = (offsetY + pan.y).coerceIn(-nMaxY, nMaxY)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = stringResource(R.string.crop_title),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    // Convert fit-to-container to exact totalScale inside container
                                    val fitFactor = minOf(containerW / bmp.width, containerH / bmp.height)
                                    val gScale = (totalScale / fitFactor).coerceAtLeast(0.1f)
                                    scaleX = gScale
                                    scaleY = gScale
                                    translationX = offsetX.coerceIn(-maxOffsetX, maxOffsetX)
                                    translationY = offsetY.coerceIn(-maxOffsetY, maxOffsetY)
                                }
                        )
                    }

                    // Overlay dimming outside the crop aperture
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val holePath = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(Rect(Offset.Zero, Size(size.width, size.height)))
                            if (kind == MediaKindSpec.AVATAR) {
                                addOval(Rect(cropLeft, cropTop, cropLeft + cropW, cropTop + cropH))
                            } else {
                                addRoundRect(
                                    RoundRect(
                                        left = cropLeft,
                                        top = cropTop,
                                        right = cropLeft + cropW,
                                        bottom = cropTop + cropH,
                                        cornerRadius = CornerRadius(24f, 24f)
                                    )
                                )
                            }
                        }
                        drawPath(holePath, color = Color.Black.copy(alpha = 0.62f))
                        if (kind == MediaKindSpec.AVATAR) {
                            drawCircle(
                                color = Color.White,
                                radius = cropW / 2f,
                                center = Offset(cropLeft + cropW / 2f, cropTop + cropH / 2f),
                                style = Stroke(width = 3f)
                            )
                        } else {
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(cropLeft, cropTop),
                                size = Size(cropW, cropH),
                                cornerRadius = CornerRadius(24f, 24f),
                                style = Stroke(width = 3f)
                            )
                        }
                    }

                    // Capture button calculation inside scope with current containerW / cropW
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xFF141418))
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.crop_zoom),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Slider(
                                    value = zoom,
                                    onValueChange = { nextZoom ->
                                        zoom = nextZoom
                                        val nextScale = baseScale * nextZoom
                                        val nMaxX = ((bmp.width * nextScale - cropW) / 2f).coerceAtLeast(0f)
                                        val nMaxY = ((bmp.height * nextScale - cropH) / 2f).coerceAtLeast(0f)
                                        offsetX = offsetX.coerceIn(-nMaxX, nMaxX)
                                        offsetY = offsetY.coerceIn(-nMaxY, nMaxY)
                                    },
                                    valueRange = 1f..3.5f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = tokens.crimsonPrimary,
                                        activeTrackColor = tokens.crimsonPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 12.dp)
                                )
                            }
                            Button(
                                onClick = {
                                    val clampedX = offsetX.coerceIn(-maxOffsetX, maxOffsetX)
                                    val clampedY = offsetY.coerceIn(-maxOffsetY, maxOffsetY)
                                    val imgLeftPx = containerW / 2f + clampedX - displayedW / 2f
                                    val imgTopPx = containerH / 2f + clampedY - displayedH / 2f
                                    val normLeft = ((cropLeft - imgLeftPx) / displayedW).coerceIn(0f, 0.92f)
                                    val normTop = ((cropTop - imgTopPx) / displayedH).coerceIn(0f, 0.92f)
                                    val normRight = ((cropLeft + cropW - imgLeftPx) / displayedW).coerceIn(normLeft + 0.08f, 1f)
                                    val normBottom = ((cropTop + cropH - imgTopPx) / displayedH).coerceIn(normTop + 0.08f, 1f)
                                    onConfirmCrop(NormalizedCropRect(normLeft, normTop, normRight, normBottom))
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = tokens.crimsonPrimary,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("crop_apply_button")
                            ) {
                                Icon(
                                    imageVector = TelefamIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(
                                    text = stringResource(R.string.crop_apply),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.processor.CutoutShape
import com.example.data.processor.StickerEditSpec
import com.example.data.processor.StickerImageProcessor
import com.example.ui.components.CheckerboardBackground

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropEditorScreen(
    sourceBitmap: Bitmap,
    onCancel: () -> Unit,
    onProceedToStickerEditor: (StickerEditSpec) -> Unit,
) {
    BackHandler {
        onCancel()
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetXFraction by remember { mutableFloatStateOf(0f) }
    var offsetYFraction by remember { mutableFloatStateOf(0f) }
    var rotationDegrees by remember { mutableIntStateOf(0) }
    var cutoutShape by remember { mutableStateOf(CutoutShape.SQUARE) }
    var viewportSizePx by remember { mutableFloatStateOf(512f) }

    val currentSpec = StickerEditSpec(
        scale = scale,
        offsetXFraction = offsetXFraction,
        offsetYFraction = offsetYFraction,
        rotationDegrees = rotationDegrees,
        cutoutShape = cutoutShape,
        addWhiteBorder = false,
        captionText = "",
    )

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.cropper_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.cropper_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("cropper_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = { onProceedToStickerEditor(currentSpec) },
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 24.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("proceed_to_sticker_editor_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.cropper_proceed_editor),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val isWide = maxWidth >= 700.dp
            val adaptiveCropSide = minOf(
                maxWidth - 40.dp,
                (maxHeight * 0.48f).coerceIn(200.dp, 350.dp),
            )
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .widthIn(max = if (isWide) 640.dp else 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.cropper_gesture_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                val primaryBorderColor = MaterialTheme.colorScheme.primary
                Box(
                    modifier = Modifier
                        .size(adaptiveCropSide)
                        .clip(RoundedCornerShape(20.dp))
                        .border(
                            width = 2.5.dp,
                            color = primaryBorderColor,
                            shape = RoundedCornerShape(20.dp),
                        )
                        .onSizeChanged { size ->
                            if (size.width > 0) {
                                viewportSizePx = size.width.toFloat()
                            }
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(0.55f, 4.5f)
                                val safeViewport = viewportSizePx.coerceAtLeast(1f)
                                val maxOffset = 0.85f
                                scale = newScale
                                offsetXFraction =
                                    (offsetXFraction + pan.x / safeViewport).coerceIn(-maxOffset, maxOffset)
                                offsetYFraction =
                                    (offsetYFraction + pan.y / safeViewport).coerceIn(-maxOffset, maxOffset)
                            }
                        }
                        .testTag("square_crop_canvas"),
                ) {
                    CheckerboardBackground(
                        modifier = Modifier.fillMaxSize(),
                        cellSize = 14.dp,
                    )

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawIntoCanvas { composeCanvas ->
                            StickerImageProcessor.drawStickerOnNativeCanvas(
                                canvas = composeCanvas.nativeCanvas,
                                targetSize = size.width,
                                source = sourceBitmap,
                                spec = currentSpec,
                            )
                        }

                        val gridColor = Color.White.copy(alpha = 0.28f)
                        val thirdW = size.width / 3f
                        val thirdH = size.height / 3f
                        for (i in 1..2) {
                            drawLine(
                                color = gridColor,
                                start = Offset(thirdW * i, 0f),
                                end = Offset(thirdW * i, size.height),
                                strokeWidth = 1.dp.toPx(),
                            )
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, thirdH * i),
                                end = Offset(size.width, thirdH * i),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }

                        drawRect(
                            color = Color.White.copy(alpha = 0.45f),
                            style = Stroke(width = 1.5.dp.toPx()),
                        )
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.82f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.cropper_zoom_badge, (scale * 100).toInt()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = { rotationDegrees = (rotationDegrees + 90) % 360 },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("rotate_90_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.cropper_rotate_90))
                    }

                    OutlinedButton(
                        onClick = {
                            scale = 1f
                            offsetXFraction = 0f
                            offsetYFraction = 0f
                            rotationDegrees = 0
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("reset_crop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.cropper_reset_view))
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = cutoutShape == CutoutShape.SQUARE,
                            onClick = { cutoutShape = CutoutShape.SQUARE },
                            label = { Text(stringResource(R.string.cropper_shape_square)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.CropSquare,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("shape_square_chip"),
                        )
                        FilterChip(
                            selected = cutoutShape == CutoutShape.ROUNDED,
                            onClick = { cutoutShape = CutoutShape.ROUNDED },
                            label = { Text(stringResource(R.string.cropper_shape_rounded)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.RoundedCorner,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("shape_rounded_chip"),
                        )
                        FilterChip(
                            selected = cutoutShape == CutoutShape.CIRCLE,
                            onClick = { cutoutShape = CutoutShape.CIRCLE },
                            label = { Text(stringResource(R.string.cropper_shape_circle)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Circle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("shape_circle_chip"),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.processor.AnimatedStickerFrame
import com.example.data.processor.AnimatedWebpProcessor
import com.example.data.processor.StickerCanvasRenderer
import com.example.data.processor.StickerTextLayer
import com.example.ui.components.CheckerboardBackground
import com.example.ui.components.EmojiTagToolPanel
import com.example.ui.components.MemeTextToolPanel
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID

private enum class AnimatedEditorTab {
    TRANSFORM,
    MEME_TEXT,
    EMOJI_TAGS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimatedStickerEditorScreen(
    frames: List<AnimatedStickerFrame>,
    isSavingSticker: Boolean,
    snackbarHostState: SnackbarHostState,
    onCancel: () -> Unit,
    onSaveAnimatedSticker: (
        rotationDegrees: Int,
        zoomScale: Float,
        offsetXFraction: Float,
        offsetYFraction: Float,
        textLayers: List<StickerTextLayer>,
        emojis: List<String>,
    ) -> Unit,
) {
    BackHandler(enabled = !isSavingSticker) {
        onCancel()
    }

    var currentFrameIndex by remember(frames) { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var activeTab by remember { mutableStateOf(AnimatedEditorTab.TRANSFORM) }

    var rotationDegrees by remember { mutableIntStateOf(0) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var offsetXFraction by remember { mutableFloatStateOf(0f) }
    var offsetYFraction by remember { mutableFloatStateOf(0f) }
    var viewportSizePx by remember { mutableFloatStateOf(512f) }

    val textLayers = remember { mutableStateListOf<StickerTextLayer>() }
    var selectedTextLayerId by remember { mutableStateOf<String?>(null) }
    val selectedEmojis = remember { mutableStateListOf("😀") }
    val defaultMemeText1 = stringResource(R.string.editor_default_meme_text_1)
    val defaultMemeText2 = stringResource(R.string.editor_default_meme_text_2)

    val totalDurationSec = remember(frames) {
        val totalMs = frames.sumOf { it.durationMs }
        String.format(Locale.US, "%.1f", totalMs / 1000.0)
    }

    LaunchedEffect(isPlaying, frames) {
        if (frames.size > 1 && isPlaying) {
            while (true) {
                val safeIdx = currentFrameIndex.mod(frames.size)
                val waitMs = frames[safeIdx].durationMs.toLong().coerceAtLeast(16L)
                delay(waitMs)
                currentFrameIndex = (safeIdx + 1) % frames.size
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.anim_editor_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.anim_editor_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = { if (!isSavingSticker) onCancel() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("anim_editor_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { isPlaying = !isPlaying },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("anim_play_pause_button"),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.anim_pause_preview else R.string.anim_play_preview,
                            ),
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
                        onClick = {
                            onSaveAnimatedSticker(
                                rotationDegrees,
                                zoomScale,
                                offsetXFraction,
                                offsetYFraction,
                                textLayers.toList(),
                                selectedEmojis.toList(),
                            )
                        },
                        enabled = !isSavingSticker && frames.isNotEmpty(),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 24.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("save_animated_sticker_button"),
                    ) {
                        if (isSavingSticker) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(
                                    R.string.anim_saving_progress,
                                    frames.size,
                                ),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.anim_save_sticker_btn),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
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
            val adaptiveCanvasSide = minOf(
                maxWidth - 40.dp,
                (maxHeight * 0.38f).coerceIn(156.dp, 320.dp),
            )

            Column(
                modifier = Modifier
                    .widthIn(max = if (isWide) 640.dp else 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Live Looping 512x512 Animated Sticker Preview Canvas
                Box(
                    modifier = Modifier
                        .size(adaptiveCanvasSide)
                        .clip(RoundedCornerShape(20.dp))
                        .border(
                            width = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(20.dp),
                        )
                        .onSizeChanged { sz ->
                            if (sz.width > 0) {
                                viewportSizePx = sz.width.toFloat()
                            }
                        }
                        .pointerInput(activeTab) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val safeView = viewportSizePx.coerceAtLeast(1f)
                                val hitText = if (textLayers.isNotEmpty()) {
                                    StickerCanvasRenderer.hitTestTextLayer(
                                        textLayers = textLayers,
                                        xFraction = (centroid.x / safeView).coerceIn(0f, 1f),
                                        yFraction = (centroid.y / safeView).coerceIn(0f, 1f),
                                    )
                                } else {
                                    null
                                }

                                if (activeTab == AnimatedEditorTab.MEME_TEXT && (hitText != null || textLayers.isNotEmpty())) {
                                    val targetId = hitText?.id
                                        ?: selectedTextLayerId
                                        ?: textLayers.lastOrNull()?.id
                                    if (targetId != null) {
                                        selectedTextLayerId = targetId
                                        val idx = textLayers.indexOfFirst { it.id == targetId }
                                        if (idx >= 0) {
                                            val cur = textLayers[idx]
                                            textLayers[idx] = cur.copy(
                                                centerXFraction = (cur.centerXFraction + (pan.x / safeView))
                                                    .coerceIn(0.08f, 0.92f),
                                                centerYFraction = (cur.centerYFraction + (pan.y / safeView))
                                                    .coerceIn(0.08f, 0.92f),
                                                fontSize512 = (cur.fontSize512 * zoom).coerceIn(26f, 110f),
                                            )
                                        }
                                    }
                                } else {
                                    zoomScale = (zoomScale * zoom).coerceIn(0.65f, 3.5f)
                                    offsetXFraction = (offsetXFraction + (pan.x / safeView)).coerceIn(-0.6f, 0.6f)
                                    offsetYFraction = (offsetYFraction + (pan.y / safeView)).coerceIn(-0.6f, 0.6f)
                                }
                            }
                        }
                        .testTag("animated_sticker_canvas"),
                ) {
                    CheckerboardBackground(
                        modifier = Modifier.fillMaxSize(),
                        cellSize = 14.dp,
                    )

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (frames.isNotEmpty()) {
                            val activeFrame = frames[currentFrameIndex.mod(frames.size)]
                            if (!activeFrame.bitmap512.isRecycled) {
                                drawIntoCanvas { composeCanvas ->
                                    AnimatedWebpProcessor.drawAnimatedFrameOnCanvas(
                                        canvas = composeCanvas.nativeCanvas,
                                        canvasSizePx = size.width,
                                        frameBitmap = activeFrame.bitmap512,
                                        rotationDegrees = rotationDegrees,
                                        zoomScale = zoomScale,
                                        offsetXFraction = offsetXFraction,
                                        offsetYFraction = offsetYFraction,
                                        textLayers = textLayers,
                                        selectedLayerId = if (activeTab == AnimatedEditorTab.MEME_TEXT) {
                                            selectedTextLayerId
                                        } else {
                                            null
                                        },
                                        drawSelectionHighlight = activeTab == AnimatedEditorTab.MEME_TEXT,
                                    )
                                }
                            }
                        }
                    }

                    // Frame count & loop stats badge
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.82f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.anim_frame_stats_badge,
                                frames.size,
                                totalDurationSec,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                // Tool Tabs
                TabRow(
                    selectedTabIndex = activeTab.ordinal,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp)),
                ) {
                    Tab(
                        selected = activeTab == AnimatedEditorTab.TRANSFORM,
                        onClick = { activeTab = AnimatedEditorTab.TRANSFORM },
                        text = { Text(stringResource(R.string.anim_tab_transform)) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("anim_tab_transform_tool"),
                    )
                    Tab(
                        selected = activeTab == AnimatedEditorTab.MEME_TEXT,
                        onClick = {
                            activeTab = AnimatedEditorTab.MEME_TEXT
                            if (textLayers.isEmpty()) {
                                val firstId = UUID.randomUUID().toString()
                                textLayers.add(
                                    StickerTextLayer(
                                        id = firstId,
                                        text = defaultMemeText1,
                                    ),
                                )
                                selectedTextLayerId = firstId
                            }
                        },
                        text = { Text(stringResource(R.string.editor_tab_text)) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("anim_tab_text_tool"),
                    )
                    Tab(
                        selected = activeTab == AnimatedEditorTab.EMOJI_TAGS,
                        onClick = { activeTab = AnimatedEditorTab.EMOJI_TAGS },
                        text = { Text(stringResource(R.string.editor_tab_emoji)) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("anim_tab_emoji_tool"),
                    )
                }

                when (activeTab) {
                    AnimatedEditorTab.MEME_TEXT -> {
                        MemeTextToolPanel(
                            textLayers = textLayers,
                            selectedLayerId = selectedTextLayerId,
                            onAddTextLayer = {
                                val newId = UUID.randomUUID().toString()
                                val yPos = if (textLayers.isEmpty()) 0.82f else 0.20f
                                textLayers.add(
                                    StickerTextLayer(
                                        id = newId,
                                        text = defaultMemeText2,
                                        centerYFraction = yPos,
                                    ),
                                )
                                selectedTextLayerId = newId
                            },
                            onSelectTextLayer = { layerId ->
                                selectedTextLayerId = layerId
                            },
                            onUpdateSelectedLayer = { updated ->
                                val idx = textLayers.indexOfFirst { it.id == updated.id }
                                if (idx >= 0) {
                                    textLayers[idx] = updated
                                }
                            },
                            onDeleteSelectedLayer = {
                                val targetId = selectedTextLayerId ?: textLayers.lastOrNull()?.id
                                if (targetId != null) {
                                    textLayers.removeAll { it.id == targetId }
                                    selectedTextLayerId = textLayers.lastOrNull()?.id
                                }
                            },
                        )
                    }
                    AnimatedEditorTab.TRANSFORM -> {
                        AnimatedFrameTransformPanel(
                            onRotate90 = { rotationDegrees = (rotationDegrees + 90) % 360 },
                            onResetTransform = {
                                rotationDegrees = 0
                                zoomScale = 1f
                                offsetXFraction = 0f
                                offsetYFraction = 0f
                            },
                        )
                    }
                    AnimatedEditorTab.EMOJI_TAGS -> {
                        EmojiTagToolPanel(
                            selectedEmojis = selectedEmojis,
                            onToggleEmoji = { emoji ->
                                if (emoji in selectedEmojis) {
                                    if (selectedEmojis.size > 1) {
                                        selectedEmojis.remove(emoji)
                                    }
                                } else if (selectedEmojis.size < 3) {
                                    selectedEmojis.add(emoji)
                                }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun AnimatedFrameTransformPanel(
    onRotate90: () -> Unit,
    onResetTransform: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.cropper_gesture_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onRotate90,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("anim_rotate_90_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.RotateRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.cropper_rotate_90))
                }

                OutlinedButton(
                    onClick = onResetTransform,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("anim_reset_transform_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.cropper_reset_view))
                }
            }
        }
    }
}

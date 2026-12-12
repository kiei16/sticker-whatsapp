package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.processor.StickerCanvasRenderer
import com.example.data.processor.StickerImageProcessor
import com.example.data.processor.StickerTextLayer
import com.example.ui.components.BackgroundEraserToolPanel
import com.example.ui.components.CheckerboardBackground
import com.example.ui.components.EmojiTagToolPanel
import com.example.ui.components.MemeTextToolPanel
import java.util.UUID

private enum class StudioEditorTab {
    BACKGROUND,
    MEME_TEXT,
    EMOJI_TAGS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerStudioEditorScreen(
    initialCropped512: Bitmap,
    isRemovingBackground: Boolean,
    isSavingSticker: Boolean,
    snackbarHostState: SnackbarHostState,
    onBackToCrop: () -> Unit,
    onRequestAutoRemoveBackground: (currentBitmap512: Bitmap, onResultBitmap: (Bitmap) -> Unit) -> Unit,
    onSaveFinalSticker: (
        transparentSubject512: Bitmap,
        textLayers: List<StickerTextLayer>,
        emojis: List<String>,
    ) -> Unit,
) {
    val isBusy = isRemovingBackground || isSavingSticker
    BackHandler(enabled = !isBusy) {
        onBackToCrop()
    }

    // Bitmap history stack for Undo & Reset (each 512x512 ARGB_8888 snapshot is 1 MB, capped at 10)
    val baseline512 = remember(initialCropped512) {
        StickerCanvasRenderer.cloneMutable512(initialCropped512)
    }
    val historyStack = remember(baseline512) {
        mutableStateListOf(baseline512)
    }
    var liveStrokeBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var brushPreviewPoint by remember { mutableStateOf<Offset?>(null) }
    var canvasRedrawTick by remember { mutableIntStateOf(0) }

    var activeTab by remember { mutableStateOf(StudioEditorTab.BACKGROUND) }
    var isManualEraserActive by remember { mutableStateOf(false) }
    var brushRadius512 by remember { mutableFloatStateOf(22f) }
    var viewportSizePx by remember { mutableFloatStateOf(512f) }

    val textLayers = remember { mutableStateListOf<StickerTextLayer>() }
    var selectedTextLayerId by remember { mutableStateOf<String?>(null) }
    val selectedEmojis = remember { mutableStateListOf("😀") }
    val defaultMemeText1 = stringResource(R.string.editor_default_meme_text_1)
    val defaultMemeText2 = stringResource(R.string.editor_default_meme_text_2)

    val committedBitmap512 = historyStack.last()
    val displayedSubject512 = liveStrokeBitmap ?: committedBitmap512
    val canUndo = historyStack.size > 1

    fun pushBitmapHistory(newBitmap512: Bitmap) {
        if (historyStack.size >= 10) {
            // Keep index 0 (original baseline for Reset) and drop oldest intermediate snapshot
            historyStack.removeAt(1)
        }
        historyStack.add(newBitmap512)
        canvasRedrawTick++
    }

    fun performUndo() {
        if (historyStack.size > 1) {
            historyStack.removeAt(historyStack.lastIndex)
            liveStrokeBitmap = null
            canvasRedrawTick++
        }
    }

    fun performReset() {
        while (historyStack.size > 1) {
            historyStack.removeAt(historyStack.lastIndex)
        }
        liveStrokeBitmap = null
        canvasRedrawTick++
    }

    val nativeBitmapPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.editor_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.editor_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = { if (!isBusy) onBackToCrop() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("editor_back_to_crop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = ::performUndo,
                        enabled = canUndo && !isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("editor_undo_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = stringResource(R.string.editor_undo_btn),
                        )
                    }
                    IconButton(
                        onClick = ::performReset,
                        enabled = canUndo && !isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("editor_reset_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RestartAlt,
                            contentDescription = stringResource(R.string.editor_reset_btn),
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
                            onSaveFinalSticker(
                                committedBitmap512,
                                textLayers.toList(),
                                selectedEmojis.toList(),
                            )
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 24.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("save_final_sticker_button"),
                    ) {
                        if (isSavingSticker) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(text = stringResource(R.string.cropper_saving))
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.editor_save_sticker_btn),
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
            val adaptiveCanvasMaxSide = minOf(
                maxWidth - 40.dp,
                (maxHeight * 0.42f).coerceIn(180.dp, 340.dp),
            )
            val scrollState = rememberScrollState()
            val eraserModeEnabled = activeTab == StudioEditorTab.BACKGROUND && isManualEraserActive

            Column(
                modifier = Modifier
                    .widthIn(max = if (isWide) 640.dp else 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Interactive 512x512 Transparent Sticker Canvas
                Box(
                    modifier = Modifier
                        .size(adaptiveCanvasMaxSide)
                        .clip(RoundedCornerShape(20.dp))
                        .border(
                            width = 2.5.dp,
                            color = if (eraserModeEnabled) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            shape = RoundedCornerShape(20.dp),
                        )
                        .onSizeChanged { sz ->
                            if (sz.width > 0) {
                                viewportSizePx = sz.width.toFloat()
                            }
                        }
                        .pointerInput(eraserModeEnabled) {
                            if (eraserModeEnabled) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    val safeView = viewportSizePx.coerceAtLeast(1f)
                                    val scaleTo512 = StickerImageProcessor.STICKER_DIMENSION_PX / safeView

                                    val workingCopy = StickerCanvasRenderer.cloneMutable512(historyStack.last())
                                    liveStrokeBitmap = workingCopy
                                    var prevX512 = (down.position.x * scaleTo512).coerceIn(0f, 512f)
                                    var prevY512 = (down.position.y * scaleTo512).coerceIn(0f, 512f)
                                    brushPreviewPoint = down.position

                                    StickerCanvasRenderer.eraseStrokeSegment512(
                                        mutableBitmap512 = workingCopy,
                                        fromX512 = prevX512,
                                        fromY512 = prevY512,
                                        toX512 = prevX512,
                                        toY512 = prevY512,
                                        brushRadius512 = brushRadius512,
                                    )
                                    canvasRedrawTick++

                                    var activePointerId = down.id
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == activePointerId }
                                            ?: event.changes.firstOrNull()
                                            ?: break
                                        activePointerId = change.id
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        val curX512 = (change.position.x * scaleTo512).coerceIn(0f, 512f)
                                        val curY512 = (change.position.y * scaleTo512).coerceIn(0f, 512f)
                                        brushPreviewPoint = change.position
                                        StickerCanvasRenderer.eraseStrokeSegment512(
                                            mutableBitmap512 = workingCopy,
                                            fromX512 = prevX512,
                                            fromY512 = prevY512,
                                            toX512 = curX512,
                                            toY512 = curY512,
                                            brushRadius512 = brushRadius512,
                                        )
                                        prevX512 = curX512
                                        prevY512 = curY512
                                        change.consume()
                                        canvasRedrawTick++
                                    }

                                    brushPreviewPoint = null
                                    liveStrokeBitmap = null
                                    pushBitmapHistory(workingCopy)
                                }
                            } else {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    if (textLayers.isEmpty()) return@detectTransformGestures
                                    val safeView = viewportSizePx.coerceAtLeast(1f)
                                    val hitLayer = StickerCanvasRenderer.hitTestTextLayer(
                                        textLayers = textLayers,
                                        xFraction = (centroid.x / safeView).coerceIn(0f, 1f),
                                        yFraction = (centroid.y / safeView).coerceIn(0f, 1f),
                                    )
                                    val targetId = hitLayer?.id
                                        ?: selectedTextLayerId
                                        ?: textLayers.lastOrNull()?.id
                                        ?: return@detectTransformGestures

                                    if (selectedTextLayerId != targetId) {
                                        selectedTextLayerId = targetId
                                    }
                                    val index = textLayers.indexOfFirst { it.id == targetId }
                                    if (index >= 0) {
                                        val current = textLayers[index]
                                        val nextX = (current.centerXFraction + (pan.x / safeView))
                                            .coerceIn(0.08f, 0.92f)
                                        val nextY = (current.centerYFraction + (pan.y / safeView))
                                            .coerceIn(0.08f, 0.92f)
                                        val nextSize = (current.fontSize512 * zoom)
                                            .coerceIn(26f, 110f)
                                        textLayers[index] = current.copy(
                                            centerXFraction = nextX,
                                            centerYFraction = nextY,
                                            fontSize512 = nextSize,
                                        )
                                    }
                                }
                            }
                        }
                        .testTag("sticker_studio_canvas"),
                ) {
                    CheckerboardBackground(
                        modifier = Modifier.fillMaxSize(),
                        cellSize = 14.dp,
                    )

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Read canvasRedrawTick so live eraser strokes trigger immediate recomposition
                        val tick = canvasRedrawTick
                        if (tick >= 0 && !displayedSubject512.isRecycled) {
                            drawIntoCanvas { composeCanvas ->
                                val nativeCanvas = composeCanvas.nativeCanvas
                                val destRect = android.graphics.RectF(0f, 0f, size.width, size.height)
                                nativeCanvas.drawBitmap(
                                    displayedSubject512,
                                    null,
                                    destRect,
                                    nativeBitmapPaint,
                                )

                                StickerCanvasRenderer.drawTextLayersOnNativeCanvas(
                                    canvas = nativeCanvas,
                                    canvasSizePx = size.width,
                                    textLayers = textLayers,
                                    selectedLayerId = if (activeTab == StudioEditorTab.MEME_TEXT) {
                                        selectedTextLayerId
                                    } else {
                                        null
                                    },
                                    drawSelectionHighlight = activeTab == StudioEditorTab.MEME_TEXT,
                                )
                            }
                        }

                        val cursor = brushPreviewPoint
                        if (eraserModeEnabled && cursor != null) {
                            val visualRadius =
                                (brushRadius512 / StickerImageProcessor.STICKER_DIMENSION_PX.toFloat()) * size.width
                            drawCircle(
                                color = Color.White,
                                radius = visualRadius,
                                center = cursor,
                                style = Stroke(width = 2.dp.toPx()),
                            )
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.55f),
                                radius = visualRadius + 1.5.dp.toPx(),
                                center = cursor,
                                style = Stroke(width = 1.dp.toPx()),
                            )
                        }
                    }
                }

                // Tool Category Tabs
                TabRow(
                    selectedTabIndex = activeTab.ordinal,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp)),
                ) {
                    Tab(
                        selected = activeTab == StudioEditorTab.BACKGROUND,
                        onClick = { activeTab = StudioEditorTab.BACKGROUND },
                        text = { Text(stringResource(R.string.editor_tab_bg)) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("tab_background_tool"),
                    )
                    Tab(
                        selected = activeTab == StudioEditorTab.MEME_TEXT,
                        onClick = {
                            isManualEraserActive = false
                            activeTab = StudioEditorTab.MEME_TEXT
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
                            .testTag("tab_text_tool"),
                    )
                    Tab(
                        selected = activeTab == StudioEditorTab.EMOJI_TAGS,
                        onClick = {
                            isManualEraserActive = false
                            activeTab = StudioEditorTab.EMOJI_TAGS
                        },
                        text = { Text(stringResource(R.string.editor_tab_emoji)) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("tab_emoji_tool"),
                    )
                }

                when (activeTab) {
                    StudioEditorTab.BACKGROUND -> {
                        BackgroundEraserToolPanel(
                            isRemovingBg = isRemovingBackground,
                            isManualEraserActive = isManualEraserActive,
                            brushRadius512 = brushRadius512,
                            canUndo = canUndo,
                            onRunAutoCutout = {
                                onRequestAutoRemoveBackground(committedBitmap512) { cutout512 ->
                                    pushBitmapHistory(cutout512)
                                }
                            },
                            onToggleManualEraser = { enabled ->
                                isManualEraserActive = enabled
                            },
                            onBrushRadiusChange = { radius ->
                                brushRadius512 = radius
                            },
                            onUndo = ::performUndo,
                            onReset = ::performReset,
                        )
                    }
                    StudioEditorTab.MEME_TEXT -> {
                        MemeTextToolPanel(
                            textLayers = textLayers,
                            selectedLayerId = selectedTextLayerId,
                            onAddTextLayer = {
                                val newId = UUID.randomUUID().toString()
                                val yPos = if (textLayers.isEmpty()) 0.82f else 0.22f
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
                    StudioEditorTab.EMOJI_TAGS -> {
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

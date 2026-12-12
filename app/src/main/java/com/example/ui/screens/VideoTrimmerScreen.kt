package com.example.ui.screens

import android.media.MediaPlayer
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.processor.VideoTrimmerProcessor
import com.example.data.processor.VideoTrimmerSessionData
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoTrimmerScreen(
    session: VideoTrimmerSessionData,
    isExtractingFrames: Boolean,
    snackbarHostState: SnackbarHostState,
    onCancel: () -> Unit,
    onConfirmTrimRange: (startMs: Long, endMs: Long) -> Unit,
) {
    BackHandler(enabled = !isExtractingFrames) {
        onCancel()
    }

    val safeTotalMs = session.totalDurationMs.coerceAtLeast(500L)
    var startMs by remember(session.videoUri, safeTotalMs) {
        mutableLongStateOf(session.initialStartMs.coerceIn(0L, safeTotalMs))
    }
    var endMs by remember(session.videoUri, safeTotalMs) {
        mutableLongStateOf(session.initialEndMs.coerceIn(startMs, safeTotalMs))
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(true) }
    var isPlayerPrepared by remember { mutableStateOf(false) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var activePreviewThumbIndex by remember { mutableStateOf(0) }

    DisposableEffect(session.videoUri) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            videoViewRef = null
            mediaPlayerRef = null
        }
    }

    // Apply mute/unmute state cleanly
    LaunchedEffect(isMuted, mediaPlayerRef) {
        val vol = if (isMuted) 0f else 1f
        runCatching { mediaPlayerRef?.setVolume(vol, vol) }
    }

    // Play/Pause synchronization
    LaunchedEffect(isPlaying, isPlayerPrepared) {
        val player = videoViewRef ?: return@LaunchedEffect
        if (!isPlayerPrepared) return@LaunchedEffect
        runCatching {
            if (isPlaying && !player.isPlaying) {
                player.start()
            } else if (!isPlaying && player.isPlaying) {
                player.pause()
            }
        }
    }

    // Keep lightweight VideoView looping strictly within [startMs, endMs]
    LaunchedEffect(isPlaying, startMs, endMs, isPlayerPrepared) {
        while (isPlaying) {
            val player = videoViewRef
            if (isPlayerPrepared && player != null) {
                runCatching {
                    val pos = player.currentPosition.toLong()
                    if (pos >= endMs || pos < (startMs - 200L)) {
                        player.seekTo(startMs.toInt())
                        if (!player.isPlaying) {
                            player.start()
                        }
                    }
                    if (session.thumbnails.isNotEmpty() && safeTotalMs > 0L) {
                        val ratio = (pos.toFloat() / safeTotalMs.toFloat()).coerceIn(0f, 1f)
                        activePreviewThumbIndex = (ratio * (session.thumbnails.size - 1))
                            .toInt()
                            .coerceIn(0, session.thumbnails.lastIndex)
                    }
                }
            } else if (session.thumbnails.size > 1) {
                // Fallback thumbnail preview cycle when VideoView surface is still preparing
                activePreviewThumbIndex = (activePreviewThumbIndex + 1) % session.thumbnails.size
            }
            delay(90L)
        }
    }

    val selectedSpanMs = (endMs - startMs).coerceAtLeast(0L)
    val formattedRangeBadge = stringResource(
        R.string.trimmer_range_badge,
        VideoTrimmerProcessor.formatMmSs(startMs),
        VideoTrimmerProcessor.formatMmSs(endMs),
        VideoTrimmerProcessor.formatDurationSeconds(selectedSpanMs),
    )

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.trimmer_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.trimmer_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = { if (!isExtractingFrames) onCancel() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("trimmer_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { isMuted = !isMuted },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("trimmer_mute_button"),
                    ) {
                        Icon(
                            imageVector = if (isMuted) {
                                Icons.AutoMirrored.Filled.VolumeOff
                            } else {
                                Icons.AutoMirrored.Filled.VolumeUp
                            },
                            contentDescription = stringResource(R.string.trimmer_mute_audio_cd),
                        )
                    }
                    IconButton(
                        onClick = { isPlaying = !isPlaying },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("trimmer_play_pause_button"),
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
                        onClick = { onConfirmTrimRange(startMs, endMs) },
                        enabled = !isExtractingFrames,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 24.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("confirm_video_trim_button"),
                    ) {
                        if (isExtractingFrames) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(text = stringResource(R.string.trimmer_extracting_progress))
                        } else {
                            Icon(
                                imageVector = Icons.Filled.ContentCut,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.trimmer_proceed_btn),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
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
            val previewSide = minOf(
                maxWidth - 40.dp,
                (maxHeight * 0.37f).coerceIn(120.dp, 280.dp),
            )

            Column(
                modifier = Modifier
                    .widthIn(max = if (isWide) 640.dp else 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 1:1 Lightweight Video Preview Card
                Box(
                    modifier = Modifier
                        .size(previewSide)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black)
                        .border(
                            width = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(22.dp),
                        )
                        .testTag("video_trimmer_preview_box"),
                    contentAlignment = Alignment.Center,
                ) {
                    // Backdrop thumbnail while VideoView prepares or on JVM test environments
                    val fallbackBmp = session.thumbnails.getOrNull(
                        activePreviewThumbIndex.coerceIn(0, (session.thumbnails.size - 1).coerceAtLeast(0)),
                    )
                    if (fallbackBmp != null && !fallbackBmp.isRecycled) {
                        Image(
                            bitmap = fallbackBmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                val vv = VideoView(ctx).apply {
                                    layoutParams = FrameLayout.LayoutParams(
                                        FrameLayout.LayoutParams.MATCH_PARENT,
                                        FrameLayout.LayoutParams.MATCH_PARENT,
                                        android.view.Gravity.CENTER,
                                    )
                                    setOnPreparedListener { mp ->
                                        mediaPlayerRef = mp
                                        isPlayerPrepared = true
                                        val vol = if (isMuted) 0f else 1f
                                        runCatching {
                                            mp.isLooping = false
                                            mp.setVolume(vol, vol)
                                        }
                                        seekTo(startMs.toInt())
                                        if (isPlaying) {
                                            start()
                                        }
                                    }
                                    setOnCompletionListener {
                                        runCatching {
                                            seekTo(startMs.toInt())
                                            if (isPlaying) start()
                                        }
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        // Suppress default Android framework error AlertDialog cleanly
                                        isPlayerPrepared = false
                                        true
                                    }
                                    runCatching {
                                        val localPath = session.videoUri.path
                                        if (session.videoUri.scheme.equals("file", ignoreCase = true) &&
                                            !localPath.isNullOrBlank()
                                        ) {
                                            setVideoPath(localPath)
                                        } else {
                                            setVideoURI(session.videoUri)
                                        }
                                    }
                                }
                                videoViewRef = vv
                                addView(vv)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Top-left live selected range badge (e.g. "00:12 - 00:16 (4.0s)")
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.86f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                    ) {
                        Text(
                            text = formattedRangeBadge,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                                .testTag("trimmer_time_indicator"),
                        )
                    }

                    // Top-right Max 5.0s pill
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.trimmer_max_limit_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                // Timeline Card with Filmstrip Thumbnails + Material 3 RangeSlider
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.trimmer_timeline_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.trimmer_total_video_duration,
                                    VideoTrimmerProcessor.formatMmSs(safeTotalMs),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        // Filmstrip Thumbnails Row with active trim window highlight
                        val primaryHighlightColor = MaterialTheme.colorScheme.primary
                        val startFraction = (startMs.toFloat() / safeTotalMs.toFloat()).coerceIn(0f, 1f)
                        val endFraction = (endMs.toFloat() / safeTotalMs.toFloat()).coerceIn(startFraction, 1f)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(60.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black)
                                .drawWithContent {
                                    drawContent()
                                    val leftX = size.width * startFraction
                                    val rightX = size.width * endFraction
                                    val dimColor = Color.Black.copy(alpha = 0.58f)

                                    // Dim trimmed-out left & right regions
                                    if (leftX > 0f) {
                                        drawRect(
                                            color = dimColor,
                                            topLeft = Offset.Zero,
                                            size = Size(leftX, size.height),
                                        )
                                    }
                                    if (rightX < size.width) {
                                        drawRect(
                                            color = dimColor,
                                            topLeft = Offset(rightX, 0f),
                                            size = Size(size.width - rightX, size.height),
                                        )
                                    }

                                    // Highlight selected active trim window
                                    val windowWidth = (rightX - leftX).coerceAtLeast(4.dp.toPx())
                                    drawRoundRect(
                                        color = primaryHighlightColor,
                                        topLeft = Offset(leftX, 1.5.dp.toPx()),
                                        size = Size(windowWidth, size.height - 3.dp.toPx()),
                                        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                                        style = Stroke(width = 3.dp.toPx()),
                                    )
                                }
                                .testTag("video_trimmer_filmstrip"),
                        ) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                session.thumbnails.forEach { bmp ->
                                    if (!bmp.isRecycled) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight(),
                                        )
                                    }
                                }
                            }
                        }

                        // Material 3 Two-Thumb RangeSlider (Start Time & End Time, max 5.0 seconds)
                        RangeSlider(
                            value = startMs.toFloat()..endMs.toFloat(),
                            onValueChange = { rawRange ->
                                val (clampedStart, clampedEnd) = VideoTrimmerProcessor.clampTrimRangeMs(
                                    previousStartMs = startMs,
                                    previousEndMs = endMs,
                                    candidateStartMs = rawRange.start.roundToLong(),
                                    candidateEndMs = rawRange.endInclusive.roundToLong(),
                                    totalDurationMs = safeTotalMs,
                                )
                                val movedStart = abs(clampedStart - startMs) >= abs(clampedEnd - endMs)
                                startMs = clampedStart
                                endMs = clampedEnd

                                val seekTargetMs = if (movedStart) clampedStart else clampedEnd
                                if (session.thumbnails.isNotEmpty() && safeTotalMs > 0L) {
                                    val ratio = (seekTargetMs.toFloat() / safeTotalMs.toFloat()).coerceIn(0f, 1f)
                                    activePreviewThumbIndex = (ratio * (session.thumbnails.size - 1))
                                        .toInt()
                                        .coerceIn(0, session.thumbnails.lastIndex)
                                }
                                if (isPlayerPrepared) {
                                    runCatching { videoViewRef?.seekTo(seekTargetMs.toInt()) }
                                }
                            },
                            valueRange = 0f..safeTotalMs.toFloat(),
                            enabled = !isExtractingFrames,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("video_trim_range_slider"),
                        )

                        // Bottom Summary Row under Slider
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = VideoTrimmerProcessor.formatMmSs(startMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = formattedRangeBadge,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                text = VideoTrimmerProcessor.formatMmSs(endMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

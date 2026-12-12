package com.example.data.processor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class VideoTrimmerSessionData(
    val packIdentifier: String,
    val videoUri: Uri,
    val totalDurationMs: Long,
    val initialStartMs: Long,
    val initialEndMs: Long,
    val thumbnails: List<Bitmap>,
)

/**
 * Handles MP4/video detection, filmstrip thumbnail generation via MediaMetadataRetriever,
 * 5.0-second max range clamping for Material 3 RangeSlider, MM:SS time formatting, and
 * range-scoped 512x512 frame extraction (10-12 FPS) for Animated WebP (<500 KB) creation.
 */
object VideoTrimmerProcessor {
    const val MAX_TRIM_DURATION_MS = 5_000L
    const val MIN_TRIM_DURATION_MS = 500L
    const val DEFAULT_INITIAL_TRIM_MS = 4_000L
    const val THUMBNAIL_SIZE_PX = 128
    const val DEFAULT_FILMSTRIP_COUNT = 8
    const val MAX_TRIMMED_FRAMES = 50

    /**
     * Detects whether [uri] points to a video (e.g. .mp4) rather than a .gif image so the app
     * routes video selections to VideoTrimmerScreen before Animated WebP conversion.
     */
    suspend fun isVideoUri(
        context: Context,
        uri: Uri,
    ): Boolean = withContext(Dispatchers.IO) {
        val mime = runCatching { context.contentResolver.getType(uri)?.lowercase() }.getOrNull().orEmpty()
        if (mime.contains("gif")) return@withContext false
        if (mime.startsWith("video/")) return@withContext true

        val header = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(16)
                val read = stream.read(buf)
                if (read > 0) buf.copyOf(read) else ByteArray(0)
            }
        }.getOrNull() ?: ByteArray(0)

        if (header.size >= 6 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte()
        ) {
            return@withContext false
        }

        // ISO Base Media File Format (MP4 / 3GP / MOV) 'ftyp' box at bytes 4..7
        if (header.size >= 8 &&
            header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        ) {
            return@withContext true
        }

        val pathLower = uri.toString().lowercase()
        pathLower.endsWith(".mp4") ||
            pathLower.endsWith(".webm") ||
            pathLower.endsWith(".3gp") ||
            pathLower.endsWith(".mkv") ||
            pathLower.endsWith(".mov")
    }

    private const val MAX_CACHED_VIDEO_BYTES = 80L * 1024L * 1024L // 80 MB safety cap
    private const val TRIMMER_CACHE_DIR = "video_trimmer_cache"
    private const val TRIMMER_CACHE_FILE = "active_trim_clip.mp4"

    /**
     * Copies a transient `content://` video URI into the app's private cache directory so
     * `MediaMetadataRetriever` and `VideoView` (`MediaPlayer`) always read a seekable local file
     * without `SecurityException` or expired temporary URI grants.
     */
    internal fun cacheVideoUriToLocalFile(
        context: Context,
        uri: Uri,
    ): java.io.File? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val direct = uri.path?.let { java.io.File(it) }
            if (direct != null && direct.exists() && direct.canRead()) {
                return direct
            }
        }
        return runCatching {
            val cacheDir = java.io.File(context.cacheDir, TRIMMER_CACHE_DIR).apply { mkdirs() }
            val outFile = java.io.File(cacheDir, TRIMMER_CACHE_FILE)
            context.contentResolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(outFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (copied + read > MAX_CACHED_VIDEO_BYTES) break
                        output.write(buffer, 0, read)
                        copied += read
                    }
                    output.flush()
                }
            } ?: return@runCatching null

            if (outFile.exists() && outFile.length() > 64L) outFile else null
        }.getOrNull()
    }

    /**
     * Reads total video duration and extracts a row of evenly spaced square filmstrip thumbnails
     * via MediaMetadataRetriever for VideoTrimmerScreen.
     */
    suspend fun inspectVideoForTrimmer(
        context: Context,
        packIdentifier: String,
        uri: Uri,
        thumbnailCount: Int = DEFAULT_FILMSTRIP_COUNT,
    ): VideoTrimmerSessionData? = withContext(Dispatchers.IO) {
        val localCachedVideo = cacheVideoUriToLocalFile(context, uri)
        val effectiveUri = if (localCachedVideo != null) Uri.fromFile(localCachedVideo) else uri
        val retriever = MediaMetadataRetriever()
        try {
            if (localCachedVideo != null) {
                retriever.setDataSource(localCachedVideo.absolutePath)
            } else {
                retriever.setDataSource(context, uri)
            }
            val durationRaw = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: 0L

            val totalDurationMs = if (durationRaw > 0L) durationRaw else 3_000L
            val count = thumbnailCount.coerceIn(4, 12)
            val thumbnails = ArrayList<Bitmap>(count)

            for (idx in 0 until count) {
                val ratio = if (count > 1) idx.toDouble() / (count - 1).toDouble() else 0.0
                val sampleMs = (totalDurationMs * ratio).toLong().coerceIn(0L, max(0L, totalDurationMs - 50L))
                val frame = fetchRetrieverBitmap(
                    retriever = retriever,
                    timeUs = sampleMs * 1_000L,
                    targetSizePx = THUMBNAIL_SIZE_PX,
                )
                if (frame != null) {
                    val squareThumb = centerCropSquare(frame, THUMBNAIL_SIZE_PX)
                    if (squareThumb !== frame) {
                        frame.recycle()
                    }
                    thumbnails.add(squareThumb)
                }
            }

            if (thumbnails.isEmpty()) {
                val fallbackFrame = fetchRetrieverBitmap(retriever, 0L, THUMBNAIL_SIZE_PX)
                    ?: return@withContext null
                val squareThumb = centerCropSquare(fallbackFrame, THUMBNAIL_SIZE_PX)
                if (squareThumb !== fallbackFrame) {
                    fallbackFrame.recycle()
                }
                thumbnails.add(squareThumb)
            }

            val initialEndMs = min(totalDurationMs, DEFAULT_INITIAL_TRIM_MS)
                .coerceAtLeast(min(totalDurationMs, MIN_TRIM_DURATION_MS))
            VideoTrimmerSessionData(
                packIdentifier = packIdentifier,
                videoUri = effectiveUri,
                totalDurationMs = totalDurationMs,
                initialStartMs = 0L,
                initialEndMs = initialEndMs,
                thumbnails = thumbnails,
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Enforces a strict maximum selection span of [maxSpanMs] (5,000 ms = 5.0 seconds) and
     * minimum span of [minSpanMs] (500 ms) for the two-thumb RangeSlider.
     * Dragging either thumb beyond 5 seconds smoothly slides the opposite thumb so any 5s window
     * across the entire video timeline can be selected effortlessly.
     */
    fun clampTrimRangeMs(
        previousStartMs: Long,
        previousEndMs: Long,
        candidateStartMs: Long,
        candidateEndMs: Long,
        totalDurationMs: Long,
        maxSpanMs: Long = MAX_TRIM_DURATION_MS,
        minSpanMs: Long = MIN_TRIM_DURATION_MS,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(100L)
        val effectiveMaxSpan = min(safeTotal, maxSpanMs.coerceAtLeast(100L))
        val effectiveMinSpan = min(effectiveMaxSpan, minSpanMs.coerceAtLeast(100L))

        val startDelta = abs(candidateStartMs - previousStartMs)
        val endDelta = abs(candidateEndMs - previousEndMs)
        val isMovingStartThumb = startDelta >= endDelta

        return if (isMovingStartThumb) {
            val s = candidateStartMs.coerceIn(0L, (safeTotal - effectiveMinSpan).coerceAtLeast(0L))
            var e = candidateEndMs.coerceIn(s + effectiveMinSpan, safeTotal)
            if (e - s > effectiveMaxSpan) {
                e = (s + effectiveMaxSpan).coerceAtMost(safeTotal)
            }
            s to e
        } else {
            val e = candidateEndMs.coerceIn(effectiveMinSpan, safeTotal)
            var s = candidateStartMs.coerceIn(0L, (e - effectiveMinSpan).coerceAtLeast(0L))
            if (e - s > effectiveMaxSpan) {
                s = (e - effectiveMaxSpan).coerceAtLeast(0L)
            }
            s to e
        }
    }

    /**
     * Formats milliseconds into MM:SS (e.g., 12_000L -> "00:12").
     */
    fun formatMmSs(ms: Long): String {
        val totalSeconds = ((ms.coerceAtLeast(0L) + 50L) / 1_000L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    /**
     * Formats duration span in milliseconds to 1 decimal second (e.g., 4_000L -> "4.0").
     */
    fun formatDurationSeconds(spanMs: Long): String {
        val clamped = spanMs.coerceAtLeast(0L)
        return String.format(Locale.US, "%.1f", clamped / 1_000.0)
    }

    /**
     * Extracts 512x512 frames ONLY within [startMs]..[endMs] (strictly capped to max 5.0 seconds
     * at 10-11 FPS, each frame >= 16 ms) using MediaMetadataRetriever.
     */
    suspend fun extractTrimmedVideoFrames(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
    ): List<AnimatedStickerFrame>? = withContext(Dispatchers.IO) {
        val localCached = cacheVideoUriToLocalFile(context, uri)
        val retriever = MediaMetadataRetriever()
        try {
            if (localCached != null) {
                retriever.setDataSource(localCached.absolutePath)
            } else {
                retriever.setDataSource(context, uri)
            }
            val frames = extractFramesInRangeWithProvider(
                startMs = startMs,
                endMs = endMs,
            ) { timeUs ->
                fetchRetrieverBitmap(
                    retriever = retriever,
                    timeUs = timeUs,
                    targetSizePx = AnimatedWebpProcessor.STICKER_SIZE_PX,
                )
            }
            frames.ifEmpty { null }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Deterministic range-scoped frame sampler that requests frames strictly inside
     * [startMs, startMs + min(endMs - startMs, 5_000)] at ~10-11 FPS and scales each frame to 512x512.
     */
    fun extractFramesInRangeWithProvider(
        startMs: Long,
        endMs: Long,
        fetchFrameAtTimeUs: (timeUs: Long) -> Bitmap?,
    ): List<AnimatedStickerFrame> {
        val safeStartMs = startMs.coerceAtLeast(0L)
        val clampedSpanMs = (endMs - safeStartMs).coerceIn(200L, MAX_TRIM_DURATION_MS)
        val safeEndMs = safeStartMs + clampedSpanMs

        // ~11.1 FPS (90 ms) for clips <= 4s, 10.0 FPS (100 ms) for 4s..5s clips (max 50 frames)
        val targetStepMs = if (clampedSpanMs <= 4_000L) {
            AnimatedWebpProcessor.DEFAULT_FRAME_STEP_MS
        } else {
            100
        }
        val stepMs = max(
            targetStepMs,
            (clampedSpanMs / MAX_TRIMMED_FRAMES.toFloat()).roundToInt()
                .coerceAtLeast(AnimatedWebpProcessor.MIN_FRAME_DURATION_MS),
        )

        val extracted = ArrayList<AnimatedStickerFrame>()
        var currentMs = safeStartMs
        while (currentMs < safeEndMs && extracted.size < MAX_TRIMMED_FRAMES) {
            val rawBitmap = fetchFrameAtTimeUs(currentMs * 1_000L)
            if (rawBitmap != null) {
                val square512 = AnimatedWebpProcessor.centerCropOrFitTo512(rawBitmap, centerCrop = true)
                if (rawBitmap !== square512) {
                    rawBitmap.recycle()
                }
                val frameDuration = min(stepMs.toLong(), safeEndMs - currentMs)
                    .toInt()
                    .coerceAtLeast(AnimatedWebpProcessor.MIN_FRAME_DURATION_MS)
                extracted.add(
                    AnimatedStickerFrame(
                        bitmap512 = square512,
                        durationMs = frameDuration,
                    ),
                )
            }
            currentMs += stepMs.toLong()
        }

        if (extracted.size == 1) {
            val first = extracted.first()
            val halfDur = max(AnimatedWebpProcessor.MIN_FRAME_DURATION_MS, first.durationMs / 2)
                .coerceAtLeast(100)
            return listOf(
                AnimatedStickerFrame(first.bitmap512, halfDur),
                AnimatedStickerFrame(StickerCanvasRenderer.cloneMutable512(first.bitmap512), halfDur),
            )
        }
        return extracted
    }

    private fun fetchRetrieverBitmap(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        targetSizePx: Int,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val scaledClosest = runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    targetSizePx,
                    targetSizePx,
                )
            }.getOrNull()
            if (scaledClosest != null) return scaledClosest

            val scaledSync = runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    targetSizePx,
                    targetSizePx,
                )
            }.getOrNull()
            if (scaledSync != null) return scaledSync
        }

        return runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull()
    }

    private fun centerCropSquare(
        source: Bitmap,
        targetSizePx: Int,
    ): Bitmap {
        val out = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)

        val safeSrc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            source.config == Bitmap.Config.HARDWARE
        ) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        } else {
            source
        }

        val scale = max(
            targetSizePx / safeSrc.width.toFloat(),
            targetSizePx / safeSrc.height.toFloat(),
        )
        val matrix = Matrix().apply {
            postTranslate(-safeSrc.width / 2f, -safeSrc.height / 2f)
            postScale(scale, scale)
            postTranslate(targetSizePx / 2f, targetSizePx / 2f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(safeSrc, matrix, paint)
        if (safeSrc !== source) {
            safeSrc.recycle()
        }
        return out
    }
}

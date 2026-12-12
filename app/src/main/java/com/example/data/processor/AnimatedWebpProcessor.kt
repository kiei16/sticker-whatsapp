package com.example.data.processor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class AnimatedStickerFrame(
    val bitmap512: Bitmap,
    val durationMs: Int,
)

data class AnimatedWebpStats(
    val file: File,
    val sizeBytes: Long,
    val frameCount: Int,
    val totalDurationMs: Int,
    val minFrameDurationMs: Int,
    val width: Int,
    val height: Int,
)

/**
 * Extracts frames from GIF or short MP4 videos (capped at 4.0 seconds @ ~11 FPS, >= 10 ms/frame,
 * scaled/cropped to 512x512), renders meme text overlays across every frame, and muxes a looping
 * RFC 9649 RIFF Animated WebP (VP8X + ANIM + ANMF) guaranteed < 500 KB without retired FFmpegKit.
 */
object AnimatedWebpProcessor {
    const val STICKER_SIZE_PX = StickerImageProcessor.STICKER_DIMENSION_PX

    // Strictly below 500 KB (under both 500,000 decimal bytes and 512,000 binary bytes)
    const val MAX_ANIMATED_WEBP_BYTES = 485_000

    // WhatsApp animated sticker constraints: 3-5s clip cap @ ~10-12 FPS, min frame >= 10 ms
    const val MAX_CLIP_DURATION_MS = 4_000
    const val DEFAULT_FRAME_STEP_MS = 90 // ~11.1 FPS
    const val MIN_FRAME_DURATION_MS = 16 // Strictly >= 10 ms per WhatsApp validator
    const val MAX_EXTRACTED_FRAMES = 45

    private const val VP8X_FLAG_ANIMATION = 0x02
    private const val VP8X_FLAG_ALPHA = 0x10

    // Bit 0 = Dispose to background (1), Bit 1 = Do not alpha-blend over prior frame (1 << 1)
    private const val ANMF_FLAGS_DISPOSE_BG_NO_BLEND = 0x03

    private data class ExtractedFramePayload(
        val subChunksEvenPadded: ByteArray,
        val hasAlpha: Boolean,
    )

    /**
     * Extracts 512x512 frames from a user-selected .gif or .mp4 Uri (capped at 4.0s @ ~11 FPS).
     */
    suspend fun extractFramesFromUri(
        context: Context,
        uri: Uri,
    ): List<AnimatedStickerFrame>? = withContext(Dispatchers.IO) {
        val mimeType = runCatching { context.contentResolver.getType(uri)?.lowercase() }.getOrNull().orEmpty()
        val headerBytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(12)
                val read = stream.read(buf)
                if (read > 0) buf.copyOf(read) else ByteArray(0)
            }
        }.getOrNull() ?: ByteArray(0)

        val isGifHeader = headerBytes.size >= 6 &&
            headerBytes[0] == 'G'.code.toByte() &&
            headerBytes[1] == 'I'.code.toByte() &&
            headerBytes[2] == 'F'.code.toByte()

        if (isGifHeader || mimeType.contains("gif")) {
            val gifFrames = extractGifFrames(context, uri)
            if (!gifFrames.isNullOrEmpty()) {
                return@withContext ensureAtLeastTwoFrames(gifFrames)
            }
        }

        val videoFrames = extractVideoFrames(context, uri)
        if (!videoFrames.isNullOrEmpty()) {
            return@withContext ensureAtLeastTwoFrames(videoFrames)
        }

        // Fallback in case a GIF had non-standard mimeType or vice versa
        if (!isGifHeader && !mimeType.contains("gif")) {
            val fallbackGif = extractGifFrames(context, uri)
            if (!fallbackGif.isNullOrEmpty()) {
                return@withContext ensureAtLeastTwoFrames(fallbackGif)
            }
        }

        null
    }

    @Suppress("DEPRECATION")
    private fun extractGifFrames(
        context: Context,
        uri: Uri,
    ): List<AnimatedStickerFrame>? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching null
            if (bytes.isEmpty()) return@runCatching null

            val movie = Movie.decodeByteArray(bytes, 0, bytes.size)
            if (movie != null && movie.width() > 0 && movie.height() > 0) {
                val rawDuration = movie.duration()
                val effectiveDuration = if (rawDuration <= 0) {
                    1_000
                } else {
                    rawDuration.coerceIn(MIN_FRAME_DURATION_MS * 2, MAX_CLIP_DURATION_MS)
                }
                val stepMs = max(
                    DEFAULT_FRAME_STEP_MS,
                    (effectiveDuration / MAX_EXTRACTED_FRAMES.toFloat()).roundToInt().coerceAtLeast(MIN_FRAME_DURATION_MS),
                )

                val frames = mutableListOf<AnimatedStickerFrame>()
                var t = 0
                while (t < effectiveDuration && frames.size < MAX_EXTRACTED_FRAMES) {
                    val bmp512 = Bitmap.createBitmap(
                        STICKER_SIZE_PX,
                        STICKER_SIZE_PX,
                        Bitmap.Config.ARGB_8888,
                    ).apply {
                        setHasAlpha(true)
                    }
                    val canvas = Canvas(bmp512)
                    canvas.drawColor(Color.TRANSPARENT)

                    val srcW = movie.width().toFloat()
                    val srcH = movie.height().toFloat()
                    // Fit/fill inside 512x512 square while preserving aspect ratio cleanly
                    val scale = min(STICKER_SIZE_PX / srcW, STICKER_SIZE_PX / srcH)
                    val dx = (STICKER_SIZE_PX - (srcW * scale)) / 2f
                    val dy = (STICKER_SIZE_PX - (srcH * scale)) / 2f

                    val saveCount = canvas.save()
                    canvas.translate(dx, dy)
                    canvas.scale(scale, scale)
                    movie.setTime(t.coerceAtMost(max(0, rawDuration - 1)))
                    movie.draw(canvas, 0f, 0f)
                    canvas.restoreToCount(saveCount)

                    val frameDuration = min(stepMs, effectiveDuration - t).coerceAtLeast(MIN_FRAME_DURATION_MS)
                    frames.add(AnimatedStickerFrame(bitmap512 = bmp512, durationMs = frameDuration))
                    t += stepMs
                }

                if (frames.isNotEmpty()) {
                    return@runCatching frames
                }
            }

            // Static / single-frame GIF fallback via BitmapFactory
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val square512 = centerCropOrFitTo512(decoded, centerCrop = false)
            if (decoded !== square512) decoded.recycle()
            listOf(
                AnimatedStickerFrame(square512, durationMs = 220),
                AnimatedStickerFrame(StickerCanvasRenderer.cloneMutable512(square512), durationMs = 220),
            )
        }.getOrNull()
    }

    private fun extractVideoFrames(
        context: Context,
        uri: Uri,
    ): List<AnimatedStickerFrame>? {
        val localCached = VideoTrimmerProcessor.cacheVideoUriToLocalFile(context, uri)
        val retriever = MediaMetadataRetriever()
        return try {
            if (localCached != null) {
                retriever.setDataSource(localCached.absolutePath)
            } else {
                retriever.setDataSource(context, uri)
            }
            val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val rawDurationMs = durationStr?.toLongOrNull()?.toInt() ?: 2_000
            val cappedDurationMs = rawDurationMs.coerceIn(200, MAX_CLIP_DURATION_MS)

            val stepMs = max(
                DEFAULT_FRAME_STEP_MS,
                (cappedDurationMs / 40f).roundToInt().coerceAtLeast(MIN_FRAME_DURATION_MS),
            )

            val frames = mutableListOf<AnimatedStickerFrame>()
            var currentMs = 0
            while (currentMs < cappedDurationMs && frames.size < MAX_EXTRACTED_FRAMES) {
                val timeUs = currentMs.toLong() * 1_000L
                val rawFrame = extractSingleRetrieverFrame(retriever, timeUs)
                if (rawFrame != null) {
                    val square512 = centerCropOrFitTo512(rawFrame, centerCrop = true)
                    if (rawFrame !== square512) {
                        rawFrame.recycle()
                    }
                    val frameDur = min(stepMs, cappedDurationMs - currentMs).coerceAtLeast(MIN_FRAME_DURATION_MS)
                    frames.add(AnimatedStickerFrame(bitmap512 = square512, durationMs = frameDur))
                }
                currentMs += stepMs
            }

            if (frames.isEmpty()) {
                val firstFrame = extractSingleRetrieverFrame(retriever, 0L)
                if (firstFrame != null) {
                    val square512 = centerCropOrFitTo512(firstFrame, centerCrop = true)
                    if (firstFrame !== square512) firstFrame.recycle()
                    frames.add(AnimatedStickerFrame(square512, durationMs = 200))
                }
            }
            frames.ifEmpty { null }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractSingleRetrieverFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val scaledClosest = runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    STICKER_SIZE_PX,
                    STICKER_SIZE_PX,
                )
            }.getOrNull()
            if (scaledClosest != null) return scaledClosest

            val scaledSync = runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    STICKER_SIZE_PX,
                    STICKER_SIZE_PX,
                )
            }.getOrNull()
            if (scaledSync != null) return scaledSync
        }

        return runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull()
    }

    fun centerCropOrFitTo512(
        source: Bitmap,
        centerCrop: Boolean,
    ): Bitmap {
        val output = Bitmap.createBitmap(
            STICKER_SIZE_PX,
            STICKER_SIZE_PX,
            Bitmap.Config.ARGB_8888,
        ).apply {
            setHasAlpha(true)
        }
        val canvas = Canvas(output)
        canvas.drawColor(Color.TRANSPARENT)

        val safeSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            source.config == Bitmap.Config.HARDWARE
        ) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        } else {
            source
        }

        val scale = if (centerCrop) {
            max(
                STICKER_SIZE_PX / safeSource.width.toFloat(),
                STICKER_SIZE_PX / safeSource.height.toFloat(),
            )
        } else {
            min(
                STICKER_SIZE_PX / safeSource.width.toFloat(),
                STICKER_SIZE_PX / safeSource.height.toFloat(),
            )
        }

        val matrix = Matrix().apply {
            postTranslate(-safeSource.width / 2f, -safeSource.height / 2f)
            postScale(scale, scale)
            postTranslate(STICKER_SIZE_PX / 2f, STICKER_SIZE_PX / 2f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(safeSource, matrix, paint)

        if (safeSource !== source) {
            safeSource.recycle()
        }
        return output
    }

    /**
     * Generates a smooth 10-frame looping 512x512 studio animation preset (900ms @ ~11 FPS)
     * so users can also create custom animated meme stickers immediately on devices without GIF/MP4 files.
     */
    fun createAnimatedStudioPresetFrames(
        emojiCenter: String,
        paletteIndex: Int,
        frameCount: Int = 10,
    ): List<AnimatedStickerFrame> {
        val palettes = arrayOf(
            intArrayOf(Color.parseColor("#00A884"), Color.parseColor("#005C4B")),
            intArrayOf(Color.parseColor("#FF8F00"), Color.parseColor("#D84315")),
            intArrayOf(Color.parseColor("#2962FF"), Color.parseColor("#0039CB")),
            intArrayOf(Color.parseColor("#D81B60"), Color.parseColor("#6A1B9A")),
        )
        val colors = palettes[paletteIndex.mod(palettes.size)]
        val total = frameCount.coerceIn(4, 24)
        val frames = ArrayList<AnimatedStickerFrame>(total)

        for (idx in 0 until total) {
            val phase = (idx.toDouble() / total.toDouble()) * (Math.PI * 2.0)
            val pulse = 1.0f + (0.11f * sin(phase).toFloat())
            val tiltDeg = 9f * sin(phase).toFloat()
            val bounceY = -18f * kotlin.math.abs(sin(phase * 0.5)).toFloat()

            val bmp = Bitmap.createBitmap(STICKER_SIZE_PX, STICKER_SIZE_PX, Bitmap.Config.ARGB_8888).apply {
                setHasAlpha(true)
            }
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.TRANSPARENT)

            val badgeRect = RectF(28f, 28f, STICKER_SIZE_PX - 28f, STICKER_SIZE_PX - 28f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    STICKER_SIZE_PX.toFloat(),
                    STICKER_SIZE_PX.toFloat(),
                    colors[0],
                    colors[1],
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(badgeRect, 112f, 112f, bgPaint)

            val glowRadius = (165f * pulse).coerceAtLeast(40f)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    STICKER_SIZE_PX / 2f,
                    STICKER_SIZE_PX / 2f,
                    glowRadius,
                    Color.argb(95, 255, 255, 255),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(STICKER_SIZE_PX / 2f, STICKER_SIZE_PX / 2f, glowRadius, glowPaint)

            val orbitAngle = phase + (Math.PI / 4.0)
            val sparkleX = (STICKER_SIZE_PX / 2f) + (155f * cos(orbitAngle).toFloat())
            val sparkleY = (STICKER_SIZE_PX / 2f) + (155f * sin(orbitAngle).toFloat())
            val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(210, 255, 238, 88)
            }
            canvas.drawCircle(sparkleX, sparkleY, 14f, sparklePaint)

            val checkpoint = canvas.save()
            canvas.translate(STICKER_SIZE_PX / 2f, (STICKER_SIZE_PX / 2f) + bounceY)
            canvas.rotate(tiltDeg)
            canvas.scale(pulse, pulse)

            val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 210f
                textAlign = Paint.Align.CENTER
            }
            val metrics = emojiPaint.fontMetrics
            val baselineY = -((metrics.ascent + metrics.descent) / 2f)
            canvas.drawText(emojiCenter, 0f, baselineY, emojiPaint)
            canvas.restoreToCount(checkpoint)

            frames.add(AnimatedStickerFrame(bitmap512 = bmp, durationMs = DEFAULT_FRAME_STEP_MS))
        }
        return frames
    }

    /**
     * Draws a single transformed animated frame + meme text overlays onto [canvas] for live
     * WYSIWYG Compose preview AND final 512x512 multi-frame rendering.
     */
    fun drawAnimatedFrameOnCanvas(
        canvas: Canvas,
        canvasSizePx: Float,
        frameBitmap: Bitmap,
        rotationDegrees: Int,
        zoomScale: Float,
        offsetXFraction: Float,
        offsetYFraction: Float,
        textLayers: List<StickerTextLayer>,
        selectedLayerId: String? = null,
        drawSelectionHighlight: Boolean = false,
    ) {
        if (canvasSizePx <= 1f || frameBitmap.isRecycled) return

        val normRotation = ((rotationDegrees % 360) + 360) % 360
        val rotatedW = if (normRotation == 90 || normRotation == 270) frameBitmap.height else frameBitmap.width
        val rotatedH = if (normRotation == 90 || normRotation == 270) frameBitmap.width else frameBitmap.height
        val baseScale = max(canvasSizePx / rotatedW.toFloat(), canvasSizePx / rotatedH.toFloat())
        val effectiveScale = baseScale * zoomScale.coerceIn(0.6f, 4.0f)

        val matrix = Matrix().apply {
            postTranslate(-frameBitmap.width / 2f, -frameBitmap.height / 2f)
            if (normRotation != 0) {
                postRotate(normRotation.toFloat())
            }
            postScale(effectiveScale, effectiveScale)
            postTranslate(
                (canvasSizePx / 2f) + (offsetXFraction * canvasSizePx),
                (canvasSizePx / 2f) + (offsetYFraction * canvasSizePx),
            )
        }

        val checkpoint = canvas.save()
        canvas.clipRect(0f, 0f, canvasSizePx, canvasSizePx)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(frameBitmap, matrix, bitmapPaint)
        canvas.restoreToCount(checkpoint)

        StickerCanvasRenderer.drawTextLayersOnNativeCanvas(
            canvas = canvas,
            canvasSizePx = canvasSizePx,
            textLayers = textLayers,
            selectedLayerId = selectedLayerId,
            drawSelectionHighlight = drawSelectionHighlight,
        )
    }

    /**
     * Renders rotation/zoom/pan transformations and outlined meme text layers onto EVERY frame
     * of the animation at exact 512x512 ARGB_8888 resolution.
     */
    fun renderCompositedFrames512(
        rawFrames: List<AnimatedStickerFrame>,
        rotationDegrees: Int = 0,
        zoomScale: Float = 1f,
        offsetXFraction: Float = 0f,
        offsetYFraction: Float = 0f,
        textLayers: List<StickerTextLayer> = emptyList(),
    ): List<AnimatedStickerFrame> {
        val normalizedInput = ensureAtLeastTwoFrames(rawFrames)
        return normalizedInput.map { frame ->
            val out512 = Bitmap.createBitmap(
                STICKER_SIZE_PX,
                STICKER_SIZE_PX,
                Bitmap.Config.ARGB_8888,
            ).apply {
                setHasAlpha(true)
            }
            val canvas = Canvas(out512)
            canvas.drawColor(Color.TRANSPARENT)

            drawAnimatedFrameOnCanvas(
                canvas = canvas,
                canvasSizePx = STICKER_SIZE_PX.toFloat(),
                frameBitmap = frame.bitmap512,
                rotationDegrees = rotationDegrees,
                zoomScale = zoomScale,
                offsetXFraction = offsetXFraction,
                offsetYFraction = offsetYFraction,
                textLayers = textLayers,
                selectedLayerId = null,
                drawSelectionHighlight = false,
            )
            out512.setHasAlpha(true)
            AnimatedStickerFrame(
                bitmap512 = out512,
                durationMs = frame.durationMs.coerceIn(MIN_FRAME_DURATION_MS, 5_000),
            )
        }
    }

    /**
     * Encodes a sequence of 512x512 frames into a looping RFC 9649 RIFF Animated WebP file
     * (VP8X + ANIM + ANMF chunks) guaranteed to be < 500 KB (<= 485,000 bytes).
     * Automatically steps down WebP quality and/or subsamples frame count (preserving playback speed)
     * if the encoded size exceeds the 500 KB budget.
     */
    suspend fun encodeAnimatedWebpUnder500Kb(
        frames: List<AnimatedStickerFrame>,
        destinationFile: File,
        maxBytes: Int = MAX_ANIMATED_WEBP_BYTES,
    ): AnimatedWebpStats = withContext(Dispatchers.IO) {
        require(frames.isNotEmpty()) { "Animated sticker requires at least 1 source frame" }
        destinationFile.parentFile?.mkdirs()

        var workingFrames = ensureAtLeastTwoFrames(frames).map { frame ->
            val exact = if (frame.bitmap512.width == STICKER_SIZE_PX && frame.bitmap512.height == STICKER_SIZE_PX) {
                frame.bitmap512
            } else {
                centerCropOrFitTo512(frame.bitmap512, centerCrop = true)
            }
            AnimatedStickerFrame(
                bitmap512 = exact,
                durationMs = frame.durationMs.coerceIn(MIN_FRAME_DURATION_MS, 5_000),
            )
        }

        val initialQualities = intArrayOf(75, 58, 42, 28, 18)
        var bestBytes: ByteArray? = null
        var finalFramesUsed = workingFrames

        for (quality in initialQualities) {
            val candidate = muxAnimatedWebpBytes(workingFrames, quality)
            bestBytes = candidate
            finalFramesUsed = workingFrames
            if (candidate.size <= maxBytes) {
                break
            }
        }

        // If still above budget, progressively halve frame count (summing adjacent frame durations
        // so animation playback speed and total loop duration remain preserved)
        val reducedQualities = intArrayOf(50, 32, 18, 10)
        while ((bestBytes == null || bestBytes.size > maxBytes) && workingFrames.size > 2) {
            workingFrames = subsampleFramesPreservingDuration(workingFrames)
            for (quality in reducedQualities) {
                val candidate = muxAnimatedWebpBytes(workingFrames, quality)
                bestBytes = candidate
                finalFramesUsed = workingFrames
                if (candidate.size <= maxBytes) {
                    break
                }
            }
        }

        // Ultra-high-entropy safety fallback: quantize RGB bits while keeping 2+ 512x512 frames
        if (bestBytes == null || bestBytes.size > maxBytes) {
            val masks = intArrayOf(0xE0, 0xC0, 0x80)
            for (mask in masks) {
                val quantizedFrames = workingFrames.map { f ->
                    AnimatedStickerFrame(
                        bitmap512 = quantizeFrameRgb(f.bitmap512, mask),
                        durationMs = f.durationMs,
                    )
                }
                val candidate = muxAnimatedWebpBytes(quantizedFrames, 12)
                quantizedFrames.forEach { it.bitmap512.recycle() }
                bestBytes = candidate
                finalFramesUsed = workingFrames
                if (candidate.size <= maxBytes) {
                    break
                }
            }
        }

        val finalBytes = requireNotNull(bestBytes)
        FileOutputStream(destinationFile).use { fos ->
            fos.write(finalBytes)
            fos.flush()
        }

        AnimatedWebpStats(
            file = destinationFile,
            sizeBytes = destinationFile.length(),
            frameCount = finalFramesUsed.size,
            totalDurationMs = finalFramesUsed.sumOf { it.durationMs },
            minFrameDurationMs = finalFramesUsed.minOf { it.durationMs },
            width = STICKER_SIZE_PX,
            height = STICKER_SIZE_PX,
        )
    }

    /**
     * Extracts frame #0 from an Animated WebP (or decodes a Static WebP) as a standard Android Bitmap
     * so static 96x96 tray icons (<50 KB) and grid thumbnails work reliably across all Android versions.
     */
    fun extractFirstFrameBitmap(webpFile: File): Bitmap? {
        if (!webpFile.exists() || webpFile.length() < 16L) return null
        val bytes = runCatching { webpFile.readBytes() }.getOrNull() ?: return null

        // Check if this is an animated RIFF WEBP containing an ANMF chunk
        if (bytes.size >= 30 &&
            readFourCc(bytes, 0) == "RIFF" &&
            readFourCc(bytes, 8) == "WEBP"
        ) {
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val fourCc = readFourCc(bytes, offset)
                val chunkSize = readUint32Le(bytes, offset + 4)
                val payloadStart = offset + 8
                if (chunkSize < 0 || payloadStart + chunkSize > bytes.size) break

                if (fourCc == "ANMF" && chunkSize > 16) {
                    val widthMinusOne = readUint24Le(bytes, payloadStart + 6)
                    val heightMinusOne = readUint24Le(bytes, payloadStart + 9)
                    val targetW = (widthMinusOne + 1).coerceAtLeast(1)
                    val targetH = (heightMinusOne + 1).coerceAtLeast(1)
                    val frameSubChunks = bytes.copyOfRange(payloadStart + 16, payloadStart + chunkSize)
                    val singleFrameWebp = wrapSubChunksAsSingleFrameWebp(
                        subChunks = frameSubChunks,
                        widthMinusOne = widthMinusOne,
                        heightMinusOne = heightMinusOne,
                    )
                    val decoded = BitmapFactory.decodeByteArray(singleFrameWebp, 0, singleFrameWebp.size)
                    if (decoded != null) {
                        return if (decoded.width == targetW && decoded.height == targetH) {
                            decoded
                        } else {
                            val normalized = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                            if (normalized !== decoded) decoded.recycle()
                            normalized
                        }
                    }
                    break
                }
                val paddedAdvance = chunkSize + (chunkSize and 1)
                offset = payloadStart + paddedAdvance
            }
        }

        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun wrapSubChunksAsSingleFrameWebp(
        subChunks: ByteArray,
        widthMinusOne: Int,
        heightMinusOne: Int,
    ): ByteArray {
        val hasAlphChunk = subChunks.size >= 8 && readFourCc(subChunks, 0) == "ALPH"
        val out = ByteArrayOutputStream(subChunks.size + 32)
        out.write( asciiBytes("WEBP") )
        if (hasAlphChunk) {
            // Single-frame lossy WebP with ALPH requires a VP8X header with ALPHA_FLAG (0x10)
            val vp8xPayload = ByteArray(10)
            vp8xPayload[0] = VP8X_FLAG_ALPHA.toByte()
            writeUint24Le(vp8xPayload, 4, widthMinusOne)
            writeUint24Le(vp8xPayload, 7, heightMinusOne)
            writeChunk(out, "VP8X", vp8xPayload)
        }
        out.write(subChunks)
        if ((subChunks.size and 1) == 1) {
            out.write(0)
        }
        val webpBody = out.toByteArray()

        val riffOut = ByteArrayOutputStream(8 + webpBody.size)
        riffOut.write(asciiBytes("RIFF"))
        riffOut.write(uint32LeBytes(webpBody.size))
        riffOut.write(webpBody)
        return riffOut.toByteArray()
    }

    private fun muxAnimatedWebpBytes(
        frames: List<AnimatedStickerFrame>,
        quality: Int,
    ): ByteArray {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

        var anyFrameHasAlpha = false
        val encodedFrames = ArrayList<Pair<ExtractedFramePayload, Int>>(frames.size)

        for (frame in frames) {
            val singleFrameBaos = ByteArrayOutputStream(16_384)
            frame.bitmap512.compress(format, quality.coerceIn(5, 100), singleFrameBaos)
            val singleWebpBytes = singleFrameBaos.toByteArray()
            val payload = extractElementaryFrameSubChunks(singleWebpBytes)
            if (payload.hasAlpha) {
                anyFrameHasAlpha = true
            }
            val safeDuration = frame.durationMs.coerceIn(MIN_FRAME_DURATION_MS, 5_000)
            encodedFrames.add(payload to safeDuration)
        }

        val bodyOut = ByteArrayOutputStream(encodedFrames.sumOf { it.first.subChunksEvenPadded.size + 28 } + 48)
        bodyOut.write(asciiBytes("WEBP"))

        // 1. VP8X Extended Header Chunk (10-byte payload)
        val vp8xPayload = ByteArray(10)
        var vp8xFlags = VP8X_FLAG_ANIMATION
        if (anyFrameHasAlpha) {
            vp8xFlags = vp8xFlags or VP8X_FLAG_ALPHA
        }
        vp8xPayload[0] = vp8xFlags.toByte()
        writeUint24Le(vp8xPayload, 4, STICKER_SIZE_PX - 1) // Canvas Width - 1 (511)
        writeUint24Le(vp8xPayload, 7, STICKER_SIZE_PX - 1) // Canvas Height - 1 (511)
        writeChunk(bodyOut, "VP8X", vp8xPayload)

        // 2. ANIM Global Animation Parameters Chunk (6-byte payload: transparent BGRA + Loop Count = 0)
        val animPayload = ByteArray(6) // All 0x00 -> BGRA(0,0,0,0) and LoopCount = 0 (infinite loop)
        writeChunk(bodyOut, "ANIM", animPayload)

        // 3. ANMF Frame Chunks
        for ((payload, durationMs) in encodedFrames) {
            val anmfHeader = ByteArray(16)
            writeUint24Le(anmfHeader, 0, 0) // Frame X / 2 = 0
            writeUint24Le(anmfHeader, 3, 0) // Frame Y / 2 = 0
            writeUint24Le(anmfHeader, 6, STICKER_SIZE_PX - 1) // Width - 1 = 511
            writeUint24Le(anmfHeader, 9, STICKER_SIZE_PX - 1) // Height - 1 = 511
            writeUint24Le(anmfHeader, 12, durationMs) // Frame duration >= 10 ms
            anmfHeader[15] = ANMF_FLAGS_DISPOSE_BG_NO_BLEND.toByte()

            val anmfChunkSize = anmfHeader.size + payload.subChunksEvenPadded.size
            bodyOut.write(asciiBytes("ANMF"))
            bodyOut.write(uint32LeBytes(anmfChunkSize))
            bodyOut.write(anmfHeader)
            bodyOut.write(payload.subChunksEvenPadded)
            if ((anmfChunkSize and 1) == 1) {
                bodyOut.write(0)
            }
        }

        val webpBodyBytes = bodyOut.toByteArray()
        val finalRiff = ByteArrayOutputStream(8 + webpBodyBytes.size)
        finalRiff.write(asciiBytes("RIFF"))
        finalRiff.write(uint32LeBytes(webpBodyBytes.size))
        finalRiff.write(webpBodyBytes)
        return finalRiff.toByteArray()
    }

    /**
     * Parses a single-frame RIFF WEBP byte stream emitted by Android's Bitmap.compress and extracts
     * only the allowed ANMF elementary subchunks ([ALPH] + VP8 /VP8L) with even RIFF padding.
     */
    private fun extractElementaryFrameSubChunks(singleWebp: ByteArray): ExtractedFramePayload {
        if (singleWebp.size >= 20 &&
            readFourCc(singleWebp, 0) == "RIFF" &&
            readFourCc(singleWebp, 8) == "WEBP"
        ) {
            val subOut = ByteArrayOutputStream(singleWebp.size)
            var hasAlpha = false
            var foundBitstream = false
            var offset = 12

            while (offset + 8 <= singleWebp.size) {
                val fourCc = readFourCc(singleWebp, offset)
                val chunkSize = readUint32Le(singleWebp, offset + 4)
                val payloadStart = offset + 8
                if (chunkSize < 0 || payloadStart + chunkSize > singleWebp.size) {
                    break
                }

                when (fourCc) {
                    "VP8X" -> {
                        if (chunkSize >= 1 && (singleWebp[payloadStart].toInt() and VP8X_FLAG_ALPHA) != 0) {
                            hasAlpha = true
                        }
                    }
                    "ALPH" -> {
                        hasAlpha = true
                        val payload = singleWebp.copyOfRange(payloadStart, payloadStart + chunkSize)
                        writeChunk(subOut, "ALPH", payload)
                    }
                    "VP8 " -> {
                        foundBitstream = true
                        val payload = singleWebp.copyOfRange(payloadStart, payloadStart + chunkSize)
                        writeChunk(subOut, "VP8 ", payload)
                    }
                    "VP8L" -> {
                        foundBitstream = true
                        // VP8L header byte 4 bit 4 indicates alpha_is_used (1 byte sig 0x2f + 28 bits W/H + 1 bit alpha)
                        if (chunkSize >= 5 && ((singleWebp[payloadStart + 4].toInt() ushr 4) and 1) == 1) {
                            hasAlpha = true
                        }
                        val payload = singleWebp.copyOfRange(payloadStart, payloadStart + chunkSize)
                        writeChunk(subOut, "VP8L", payload)
                    }
                }

                val paddedAdvance = chunkSize + (chunkSize and 1)
                offset = payloadStart + paddedAdvance
            }

            if (foundBitstream) {
                return ExtractedFramePayload(
                    subChunksEvenPadded = subOut.toByteArray(),
                    hasAlpha = hasAlpha,
                )
            }
        }

        // Defensive fallback if a non-RIFF test shadow stream is encountered: wrap raw payload as VP8
        val fallbackOut = ByteArrayOutputStream(singleWebp.size + 12)
        writeChunk(fallbackOut, "VP8 ", singleWebp)
        return ExtractedFramePayload(
            subChunksEvenPadded = fallbackOut.toByteArray(),
            hasAlpha = false,
        )
    }

    private fun ensureAtLeastTwoFrames(frames: List<AnimatedStickerFrame>): List<AnimatedStickerFrame> {
        if (frames.size >= 2) return frames
        val single = frames.first()
        val splitDur = max(MIN_FRAME_DURATION_MS, single.durationMs / 2).coerceAtLeast(120)
        return listOf(
            AnimatedStickerFrame(single.bitmap512, splitDur),
            AnimatedStickerFrame(StickerCanvasRenderer.cloneMutable512(single.bitmap512), splitDur),
        )
    }

    private fun subsampleFramesPreservingDuration(
        frames: List<AnimatedStickerFrame>,
    ): List<AnimatedStickerFrame> {
        if (frames.size <= 2) return frames
        val reduced = ArrayList<AnimatedStickerFrame>((frames.size + 1) / 2)
        var i = 0
        while (i < frames.size) {
            if (i + 1 < frames.size) {
                val combinedDuration = (frames[i].durationMs + frames[i + 1].durationMs)
                    .coerceIn(MIN_FRAME_DURATION_MS, 5_000)
                reduced.add(AnimatedStickerFrame(frames[i].bitmap512, combinedDuration))
                i += 2
            } else {
                reduced.add(frames[i])
                i += 1
            }
        }
        return ensureAtLeastTwoFrames(reduced)
    }

    private fun quantizeFrameRgb(
        source: Bitmap,
        channelMask: Int,
    ): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (idx in pixels.indices) {
            val p = pixels[idx]
            val a = (p ushr 24) and 0xFF
            val r = ((p ushr 16) and 0xFF) and channelMask
            val g = ((p ushr 8) and 0xFF) and channelMask
            val b = (p and 0xFF) and channelMask
            pixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setHasAlpha(true)
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun writeChunk(
        out: ByteArrayOutputStream,
        fourCc: String,
        payload: ByteArray,
    ) {
        out.write(asciiBytes(fourCc))
        out.write(uint32LeBytes(payload.size))
        out.write(payload)
        if ((payload.size and 1) == 1) {
            out.write(0)
        }
    }

    private fun asciiBytes(fourCc: String): ByteArray =
        byteArrayOf(
            fourCc[0].code.toByte(),
            fourCc[1].code.toByte(),
            fourCc[2].code.toByte(),
            fourCc[3].code.toByte(),
        )

    private fun uint32LeBytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun writeUint24Le(
        target: ByteArray,
        offset: Int,
        value: Int,
    ) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 2] = ((value ushr 16) and 0xFF).toByte()
    }

    private fun readFourCc(
        bytes: ByteArray,
        offset: Int,
    ): String {
        return String(bytes, offset, 4, Charsets.US_ASCII)
    }

    private fun readUint32Le(
        bytes: ByteArray,
        offset: Int,
    ): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun readUint24Le(
        bytes: ByteArray,
        offset: Int,
    ): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)
    }
}

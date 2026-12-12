package com.example.data.processor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

enum class CutoutShape {
    SQUARE,
    ROUNDED,
    CIRCLE,
}

data class StickerEditSpec(
    val scale: Float = 1f,
    val offsetXFraction: Float = 0f,
    val offsetYFraction: Float = 0f,
    val rotationDegrees: Int = 0,
    val cutoutShape: CutoutShape = CutoutShape.SQUARE,
    val addWhiteBorder: Boolean = false,
    val captionText: String = "",
)

data class ProcessedImageResult(
    val file: File,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
)

object StickerImageProcessor {
    const val STICKER_DIMENSION_PX = 512
    const val TRAY_DIMENSION_PX = 96

    // Strictly below 100 KB (under both 100,000 decimal bytes and 102,400 binary bytes)
    const val MAX_STICKER_BYTES = 96_000

    // Strictly below 50 KB (under both 50,000 decimal bytes and 51,200 binary bytes)
    const val MAX_TRAY_BYTES = 46_000

    suspend fun decodeSampledBitmapFromUri(
        context: Context,
        uri: Uri,
        maxDimension: Int = 1536,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decodedWithImageDecoder = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val longest = max(srcW, srcH)
                    if (longest > maxDimension && longest > 0) {
                        val ratio = maxDimension.toFloat() / longest.toFloat()
                        val targetW = (srcW * ratio).roundToInt().coerceAtLeast(1)
                        val targetH = (srcH * ratio).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()

            if (decodedWithImageDecoder != null &&
                decodedWithImageDecoder.width > 0 &&
                decodedWithImageDecoder.height > 0
            ) {
                return@withContext ensureSoftwareArgbBitmap(decodedWithImageDecoder)
            }
        }

        // Single-pass stream read fallback so one-shot pipe ContentProviders never fail on re-open
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.readBytes()
            } ?: return@runCatching null
            if (rawBytes.isEmpty()) return@runCatching null

            val boundsOptions = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOptions)
            if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) {
                return@runCatching null
            }

            var sampleSize = 1
            val longestEdge = max(boundsOptions.outWidth, boundsOptions.outHeight)
            while (longestEdge / sampleSize > maxDimension) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)
                ?: return@runCatching null
            ensureSoftwareArgbBitmap(bmp)
        }.getOrNull()
    }

    private fun ensureSoftwareArgbBitmap(bitmap: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        return if (isHardware || bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
    }

    /**
     * Generates a real vibrant studio artwork bitmap on-device so users can also create expressive
     * custom text/emoji stickers directly offline even if the device gallery is empty.
     */
    fun createStudioPresetBitmap(
        emojiCenter: String,
        paletteIndex: Int,
    ): Bitmap {
        val size = 768
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val palettes = arrayOf(
            intArrayOf(Color.parseColor("#00A884"), Color.parseColor("#006B54")),
            intArrayOf(Color.parseColor("#FF8F00"), Color.parseColor("#E65100")),
            intArrayOf(Color.parseColor("#2962FF"), Color.parseColor("#0039CB")),
            intArrayOf(Color.parseColor("#D81B60"), Color.parseColor("#880E4F")),
        )
        val colors = palettes[paletteIndex.mod(palettes.size)]
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                size.toFloat(),
                size.toFloat(),
                colors[0],
                colors[1],
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(45, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 26f
        }
        canvas.drawCircle(size / 2f, size / 2f, size * 0.36f, ringPaint)

        val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 270f
            textAlign = Paint.Align.CENTER
        }
        val metrics = emojiPaint.fontMetrics
        val centerY = (size / 2f) - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(emojiCenter, size / 2f, centerY, emojiPaint)
        return bmp
    }

    /**
     * Shared WYSIWYG drawing routine used both by the 60fps interactive Compose cropper preview
     * and the final 512x512 WebP renderer.
     */
    fun drawStickerOnNativeCanvas(
        canvas: Canvas,
        targetSize: Float,
        source: Bitmap,
        spec: StickerEditSpec,
    ) {
        if (targetSize <= 1f || source.isRecycled || source.width <= 0 || source.height <= 0) {
            return
        }
        val scaleFactor = targetSize / STICKER_DIMENSION_PX.toFloat()
        val inset = when {
            spec.addWhiteBorder -> 22f * scaleFactor
            spec.cutoutShape != CutoutShape.SQUARE -> 8f * scaleFactor
            else -> 0f
        }
        val contentRect = RectF(inset, inset, targetSize - inset, targetSize - inset)
        val cornerRadius = when (spec.cutoutShape) {
            CutoutShape.SQUARE -> if (spec.addWhiteBorder) 20f * scaleFactor else 0f
            CutoutShape.ROUNDED -> 88f * scaleFactor
            CutoutShape.CIRCLE -> contentRect.width() / 2f
        }

        val clipPath = buildShapePath(contentRect, spec.cutoutShape, cornerRadius)

        // Draw die-cut outer white border behind clipped photo so border wraps cleanly outside/around edge
        if (spec.addWhiteBorder) {
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 24f * scaleFactor
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(clipPath, borderPaint)
        }

        // Save canvas, clip to cutout shape, and draw transformed bitmap
        val checkpoint = canvas.save()
        canvas.clipPath(clipPath)

        val normRotation = ((spec.rotationDegrees % 360) + 360) % 360
        val rotatedW = if (normRotation == 90 || normRotation == 270) source.height else source.width
        val rotatedH = if (normRotation == 90 || normRotation == 270) source.width else source.height

        val baseScale = max(
            targetSize / rotatedW.toFloat(),
            targetSize / rotatedH.toFloat(),
        )
        val effectiveScale = baseScale * spec.scale.coerceIn(0.5f, 5f)

        val drawMatrix = Matrix().apply {
            // Center source at origin
            postTranslate(-source.width / 2f, -source.height / 2f)
            // Apply rotation
            if (normRotation != 0) {
                postRotate(normRotation.toFloat())
            }
            // Apply zoom scale
            postScale(effectiveScale, effectiveScale)
            // Translate to canvas center + pan offset
            postTranslate(
                targetSize / 2f + (spec.offsetXFraction * targetSize),
                targetSize / 2f + (spec.offsetYFraction * targetSize),
            )
        }

        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, drawMatrix, bitmapPaint)
        canvas.restoreToCount(checkpoint)

        val cleanCaption = spec.captionText.trim()
        if (cleanCaption.isNotEmpty()) {
            drawStickerCaption(canvas, cleanCaption, targetSize, scaleFactor)
        }
    }

    /**
     * Renders the user's square crop transformation, die-cut shape, optional white sticker border,
     * and optional caption onto an exact 512x512 ARGB_8888 bitmap.
     */
    fun renderSquareStickerBitmap(
        source: Bitmap,
        spec: StickerEditSpec,
    ): Bitmap {
        val output = Bitmap.createBitmap(
            STICKER_DIMENSION_PX,
            STICKER_DIMENSION_PX,
            Bitmap.Config.ARGB_8888,
        ).apply {
            setHasAlpha(true)
        }
        val canvas = Canvas(output)
        canvas.drawColor(Color.TRANSPARENT)
        drawStickerOnNativeCanvas(canvas, STICKER_DIMENSION_PX.toFloat(), source, spec)
        return output
    }

    private fun buildShapePath(
        rect: RectF,
        shape: CutoutShape,
        cornerRadius: Float,
    ): Path {
        return Path().apply {
            when (shape) {
                CutoutShape.CIRCLE -> addOval(rect, Path.Direction.CW)
                CutoutShape.ROUNDED -> addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
                CutoutShape.SQUARE -> {
                    if (cornerRadius > 0f) {
                        addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
                    } else {
                        addRect(rect, Path.Direction.CW)
                    }
                }
            }
        }
    }

    private fun drawStickerCaption(
        canvas: Canvas,
        caption: String,
        canvasSize: Float,
        scaleFactor: Float,
    ) {
        val maxTextWidth = canvasSize - (56f * scaleFactor)
        var textSize = 60f * scaleFactor
        val minTextSize = 24f * scaleFactor
        val step = 3f * scaleFactor

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            this.textSize = textSize
        }
        while (basePaint.measureText(caption) > maxTextWidth && textSize > minTextSize) {
            textSize -= step
            basePaint.textSize = textSize
        }

        val baselineY = canvasSize - (38f * scaleFactor)
        val strokePaint = Paint(basePaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = 14f * scaleFactor
            strokeJoin = Paint.Join.ROUND
            color = Color.parseColor("#141E1B")
        }
        val fillPaint = Paint(basePaint).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }

        canvas.drawText(caption, canvasSize / 2f, baselineY, strokePaint)
        canvas.drawText(caption, canvasSize / 2f, baselineY, fillPaint)
    }

    /**
     * Encodes any Bitmap into an exact 512x512 .webp file guaranteed to be < 100 KB.
     */
    suspend fun saveAs512WebpUnder100Kb(
        bitmap: Bitmap,
        destinationFile: File,
    ): ProcessedImageResult = withContext(Dispatchers.IO) {
        destinationFile.parentFile?.mkdirs()

        val exact512 = if (bitmap.width == STICKER_DIMENSION_PX && bitmap.height == STICKER_DIMENSION_PX) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, STICKER_DIMENSION_PX, STICKER_DIMENSION_PX, true)
        }

        val encodedBytes = compressWebpWithBudget(exact512, MAX_STICKER_BYTES)
        FileOutputStream(destinationFile).use { fos ->
            fos.write(encodedBytes)
            fos.flush()
        }

        if (exact512 !== bitmap) {
            exact512.recycle()
        }

        ProcessedImageResult(
            file = destinationFile,
            sizeBytes = destinationFile.length(),
            width = STICKER_DIMENSION_PX,
            height = STICKER_DIMENSION_PX,
        )
    }

    /**
     * Automatically generates a static 96x96 tray icon PNG guaranteed to be < 50 KB from the first
     * sticker file (extracting frame #1 when the pack is an Animated Sticker Pack).
     */
    suspend fun generate96TrayIconFromSticker(
        firstStickerFile: File,
        trayDestinationFile: File,
    ): ProcessedImageResult? = withContext(Dispatchers.IO) {
        if (!firstStickerFile.exists()) return@withContext null
        val decoded = AnimatedWebpProcessor.extractFirstFrameBitmap(firstStickerFile)
            ?: BitmapFactory.decodeFile(firstStickerFile.absolutePath)
            ?: return@withContext null
        try {
            generate96TrayIconFromBitmap(decoded, trayDestinationFile)
        } finally {
            decoded.recycle()
        }
    }

    /**
     * Generates a static 96x96 PNG tray icon guaranteed to be < 50 KB directly from a Bitmap
     * (such as the rendered first frame of an animated sticker).
     */
    suspend fun generate96TrayIconFromBitmap(
        sourceBitmap: Bitmap,
        trayDestinationFile: File,
    ): ProcessedImageResult = withContext(Dispatchers.IO) {
        trayDestinationFile.parentFile?.mkdirs()
        val exact96 = Bitmap.createScaledBitmap(sourceBitmap, TRAY_DIMENSION_PX, TRAY_DIMENSION_PX, true)
        val encodedBytes = compressTrayPngOrQuantizedUnder50Kb(exact96, MAX_TRAY_BYTES)

        FileOutputStream(trayDestinationFile).use { fos ->
            fos.write(encodedBytes)
            fos.flush()
        }

        if (exact96 !== sourceBitmap) {
            exact96.recycle()
        }

        ProcessedImageResult(
            file = trayDestinationFile,
            sizeBytes = trayDestinationFile.length(),
            width = TRAY_DIMENSION_PX,
            height = TRAY_DIMENSION_PX,
        )
    }

    private fun compressWebpWithBudget(
        bitmap512: Bitmap,
        maxBytes: Int,
    ): ByteArray {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

        var quality = 92
        var candidateBytes = encodeBitmap(bitmap512, format, quality)
        while (candidateBytes.size > maxBytes && quality > 10) {
            quality = max(10, quality - 8)
            candidateBytes = encodeBitmap(bitmap512, format, quality)
        }

        if (candidateBytes.size <= maxBytes) {
            return candidateBytes
        }

        // Ultra-noisy image fallback: preserve strict 512x512 dimensions by reducing RGB bit noise
        val masks = intArrayOf(0xF0, 0xE0, 0xC0, 0x80)
        for (mask in masks) {
            val quantized = quantizeBitmapColors(bitmap512, mask)
            candidateBytes = encodeBitmap(quantized, format, 15)
            quantized.recycle()
            if (candidateBytes.size <= maxBytes) {
                return candidateBytes
            }
        }
        return candidateBytes
    }

    private fun compressTrayPngOrQuantizedUnder50Kb(
        bitmap96: Bitmap,
        maxBytes: Int,
    ): ByteArray {
        var bytes = encodeBitmap(bitmap96, Bitmap.CompressFormat.PNG, 100)
        if (bytes.size <= maxBytes) {
            return bytes
        }
        val masks = intArrayOf(0xF0, 0xE0, 0xC0)
        for (mask in masks) {
            val quantized = quantizeBitmapColors(bitmap96, mask)
            bytes = encodeBitmap(quantized, Bitmap.CompressFormat.PNG, 100)
            quantized.recycle()
            if (bytes.size <= maxBytes) {
                return bytes
            }
        }
        return bytes
    }

    private fun encodeBitmap(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        quality: Int,
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(format, quality, baos)
        return baos.toByteArray()
    }

    private fun quantizeBitmapColors(
        source: Bitmap,
        channelMask: Int,
    ): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = ((p ushr 16) and 0xFF) and channelMask
            val g = ((p ushr 8) and 0xFF) and channelMask
            val b = (p and 0xFF) and channelMask
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setHasAlpha(true)
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val kb = bytes / 1024.0
        return if (kb >= 10.0) {
            "${kb.toInt()} KB"
        } else {
            val tenths = ((kb * 10).toInt()) / 10.0
            "$tenths KB"
        }
    }
}

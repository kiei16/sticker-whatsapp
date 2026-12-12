package com.example.data.processor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class TextOutlineMode {
    AUTO_CONTRAST,
    BLACK_THICK,
    WHITE_THICK,
}

data class StickerTextLayer(
    val id: String,
    val text: String,
    val centerXFraction: Float = 0.5f,
    val centerYFraction: Float = 0.82f,
    val fontSize512: Float = 56f,
    val fillColorArgb: Int = Color.WHITE,
    val outlineMode: TextOutlineMode = TextOutlineMode.AUTO_CONTRAST,
)

/**
 * Handles manual transparent pixel erasing with soft anti-aliased brush edges, multi-layer
 * outlined meme/sticker text rendering, and final 512x512 transparent composite Bitmap generation.
 */
object StickerCanvasRenderer {

    fun cloneMutable512(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(
            StickerImageProcessor.STICKER_DIMENSION_PX,
            StickerImageProcessor.STICKER_DIMENSION_PX,
            Bitmap.Config.ARGB_8888,
        ).apply {
            setHasAlpha(true)
        }
        val canvas = Canvas(out)
        canvas.drawColor(Color.TRANSPARENT)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (source.width == StickerImageProcessor.STICKER_DIMENSION_PX &&
            source.height == StickerImageProcessor.STICKER_DIMENSION_PX
        ) {
            canvas.drawBitmap(source, 0f, 0f, paint)
        } else {
            val scaled = Bitmap.createScaledBitmap(
                source,
                StickerImageProcessor.STICKER_DIMENSION_PX,
                StickerImageProcessor.STICKER_DIMENSION_PX,
                true,
            )
            canvas.drawBitmap(scaled, 0f, 0f, paint)
            if (scaled !== source) {
                scaled.recycle()
            }
        }
        return out
    }

    /**
     * Erases pixels along the finger stroke capsule directly in [mutableBitmap512] to transparent
     * (alpha = 0) with a smooth 1.5px anti-aliased feather rim.
     */
    fun eraseStrokeSegment512(
        mutableBitmap512: Bitmap,
        fromX512: Float,
        fromY512: Float,
        toX512: Float,
        toY512: Float,
        brushRadius512: Float,
    ) {
        if (mutableBitmap512.isRecycled || !mutableBitmap512.isMutable) return
        val width = mutableBitmap512.width
        val height = mutableBitmap512.height
        if (width <= 0 || height <= 0) return

        val radius = brushRadius512.coerceIn(4f, 120f)
        val featherOuter = radius + 0.75f
        val innerSolidClear = (radius - 0.75f).coerceAtLeast(0f)
        val featherSpan = (featherOuter - innerSolidClear).coerceAtLeast(0.01f)

        val minX = floor(min(fromX512, toX512) - featherOuter).toInt().coerceIn(0, width - 1)
        val maxX = ceil(max(fromX512, toX512) + featherOuter).toInt().coerceIn(0, width - 1)
        val minY = floor(min(fromY512, toY512) - featherOuter).toInt().coerceIn(0, height - 1)
        val maxY = ceil(max(fromY512, toY512) + featherOuter).toInt().coerceIn(0, height - 1)

        val rectW = (maxX - minX) + 1
        val rectH = (maxY - minY) + 1
        if (rectW <= 0 || rectH <= 0) return

        val subPixels = IntArray(rectW * rectH)
        mutableBitmap512.getPixels(subPixels, 0, rectW, minX, minY, rectW, rectH)

        val vx = toX512 - fromX512
        val vy = toY512 - fromY512
        val lenSq = (vx * vx) + (vy * vy)
        val featherOuterSq = featherOuter * featherOuter

        for (ry in 0 until rectH) {
            val py = (minY + ry) + 0.5f
            val rowOffset = ry * rectW
            for (rx in 0 until rectW) {
                val px = (minX + rx) + 0.5f
                val t = if (lenSq > 0.0001f) {
                    (((px - fromX512) * vx + (py - fromY512) * vy) / lenSq).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val cx = fromX512 + (t * vx)
                val cy = fromY512 + (t * vy)
                val dx = px - cx
                val dy = py - cy
                val distSq = (dx * dx) + (dy * dy)

                if (distSq <= featherOuterSq) {
                    val idx = rowOffset + rx
                    val existing = subPixels[idx]
                    val oldAlpha = (existing ushr 24) and 0xFF
                    if (oldAlpha != 0) {
                        val dist = sqrt(distSq)
                        if (dist <= innerSolidClear) {
                            subPixels[idx] = Color.TRANSPARENT
                        } else {
                            val keepRatio = ((dist - innerSolidClear) / featherSpan).coerceIn(0f, 1f)
                            val newAlpha = min(oldAlpha, (oldAlpha * keepRatio).toInt())
                            subPixels[idx] = if (newAlpha <= 0) {
                                Color.TRANSPARENT
                            } else {
                                (newAlpha shl 24) or (existing and 0x00FFFFFF)
                            }
                        }
                    }
                }
            }
        }

        mutableBitmap512.setPixels(subPixels, 0, rectW, minX, minY, rectW, rectH)
        mutableBitmap512.setHasAlpha(true)
    }

    fun resolveOutlineColor(
        fillColorArgb: Int,
        mode: TextOutlineMode,
    ): Int {
        return when (mode) {
            TextOutlineMode.BLACK_THICK -> Color.parseColor("#111615")
            TextOutlineMode.WHITE_THICK -> Color.WHITE
            TextOutlineMode.AUTO_CONTRAST -> {
                val r = Color.red(fillColorArgb)
                val g = Color.green(fillColorArgb)
                val b = Color.blue(fillColorArgb)
                val luminance = (0.299 * r) + (0.587 * g) + (0.114 * b)
                if (luminance < 115.0) {
                    Color.WHITE
                } else {
                    Color.parseColor("#111615")
                }
            }
        }
    }

    /**
     * Draws all sticker text layers onto [canvas] scaled proportionally to [canvasSizePx]
     * (where 512f is the 1:1 native export resolution).
     */
    fun drawTextLayersOnNativeCanvas(
        canvas: Canvas,
        canvasSizePx: Float,
        textLayers: List<StickerTextLayer>,
        selectedLayerId: String? = null,
        drawSelectionHighlight: Boolean = false,
    ) {
        if (canvasSizePx <= 1f || textLayers.isEmpty()) return
        val scaleFactor = canvasSizePx / StickerImageProcessor.STICKER_DIMENSION_PX.toFloat()

        for (layer in textLayers) {
            val cleanText = layer.text.trim()
            if (cleanText.isEmpty()) continue

            val lines = cleanText.split("\n").filter { it.isNotBlank() }
            if (lines.isEmpty()) continue

            val scaledFontSize = (layer.fontSize512.coerceIn(22f, 120f)) * scaleFactor
            val primaryOutlineColor = resolveOutlineColor(layer.fillColorArgb, layer.outlineMode)
            val secondaryHaloColor = if (primaryOutlineColor == Color.WHITE) {
                Color.argb(110, 0, 0, 0)
            } else {
                Color.argb(110, 255, 255, 255)
            }

            val baseTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = scaledFontSize
            }

            val primaryStrokeWidth = max(8f * scaleFactor, scaledFontSize * 0.24f)
            val outerHaloPaint = Paint(baseTextPaint).apply {
                style = Paint.Style.STROKE
                strokeWidth = primaryStrokeWidth + (4f * scaleFactor)
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = secondaryHaloColor
            }
            val strokePaint = Paint(baseTextPaint).apply {
                style = Paint.Style.STROKE
                strokeWidth = primaryStrokeWidth
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = primaryOutlineColor
            }
            val fillPaint = Paint(baseTextPaint).apply {
                style = Paint.Style.FILL
                color = layer.fillColorArgb
            }

            val centerX = (layer.centerXFraction.coerceIn(0.05f, 0.95f)) * canvasSizePx
            val centerY = (layer.centerYFraction.coerceIn(0.06f, 0.94f)) * canvasSizePx
            val lineHeight = scaledFontSize * 1.18f
            val totalBlockHeight = lineHeight * lines.size
            val metrics = baseTextPaint.fontMetrics
            val firstLineCenterY = centerY - (totalBlockHeight / 2f) + (lineHeight / 2f)

            var maxLineWidth = 0f
            lines.forEachIndexed { index, line ->
                val lineCenterY = firstLineCenterY + (index * lineHeight)
                val baselineY = lineCenterY - ((metrics.ascent + metrics.descent) / 2f)
                val measured = baseTextPaint.measureText(line)
                if (measured > maxLineWidth) maxLineWidth = measured

                canvas.drawText(line, centerX, baselineY, outerHaloPaint)
                canvas.drawText(line, centerX, baselineY, strokePaint)
                canvas.drawText(line, centerX, baselineY, fillPaint)
            }

            if (drawSelectionHighlight && layer.id == selectedLayerId) {
                val padX = 18f * scaleFactor
                val padY = 12f * scaleFactor
                val boxRect = RectF(
                    centerX - (maxLineWidth / 2f) - padX,
                    centerY - (totalBlockHeight / 2f) - padY,
                    centerX + (maxLineWidth / 2f) + padX,
                    centerY + (totalBlockHeight / 2f) + padY,
                )
                val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f * scaleFactor
                    color = Color.parseColor("#00E676")
                    pathEffect = DashPathEffect(floatArrayOf(10f * scaleFactor, 8f * scaleFactor), 0f)
                }
                canvas.drawRoundRect(boxRect, 12f * scaleFactor, 12f * scaleFactor, highlightPaint)
            }
        }
    }

    /**
     * Finds the topmost text layer under normalized canvas coordinates [xFraction], [yFraction].
     */
    fun hitTestTextLayer(
        textLayers: List<StickerTextLayer>,
        xFraction: Float,
        yFraction: Float,
    ): StickerTextLayer? {
        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        for (layer in textLayers.asReversed()) {
            val clean = layer.text.trim()
            if (clean.isEmpty()) continue
            val lines = clean.split("\n").filter { it.isNotBlank() }
            if (lines.isEmpty()) continue

            measurePaint.textSize = layer.fontSize512
            val maxW = lines.maxOf { measurePaint.measureText(it) }
            val halfWFraction = ((maxW / 2f) + 28f) / StickerImageProcessor.STICKER_DIMENSION_PX.toFloat()
            val halfHFraction = (((layer.fontSize512 * 1.2f * lines.size) / 2f) + 24f) /
                StickerImageProcessor.STICKER_DIMENSION_PX.toFloat()

            if (abs(xFraction - layer.centerXFraction) <= halfWFraction &&
                abs(yFraction - layer.centerYFraction) <= halfHFraction
            ) {
                return layer
            }
        }
        return null
    }

    /**
     * Merges the transparent foreground/erased bitmap and all text layers onto a single
     * 512x512 transparent ARGB_8888 Bitmap ready for WebP (<100 KB) encoding.
     */
    fun renderFinalComposite512(
        transparentSubject512: Bitmap,
        textLayers: List<StickerTextLayer>,
    ): Bitmap {
        val output = Bitmap.createBitmap(
            StickerImageProcessor.STICKER_DIMENSION_PX,
            StickerImageProcessor.STICKER_DIMENSION_PX,
            Bitmap.Config.ARGB_8888,
        ).apply {
            setHasAlpha(true)
        }
        val canvas = Canvas(output)
        canvas.drawColor(Color.TRANSPARENT)

        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (transparentSubject512.width == StickerImageProcessor.STICKER_DIMENSION_PX &&
            transparentSubject512.height == StickerImageProcessor.STICKER_DIMENSION_PX
        ) {
            canvas.drawBitmap(transparentSubject512, 0f, 0f, bitmapPaint)
        } else {
            val scaled = Bitmap.createScaledBitmap(
                transparentSubject512,
                StickerImageProcessor.STICKER_DIMENSION_PX,
                StickerImageProcessor.STICKER_DIMENSION_PX,
                true,
            )
            canvas.drawBitmap(scaled, 0f, 0f, bitmapPaint)
            if (scaled !== transparentSubject512) {
                scaled.recycle()
            }
        }

        drawTextLayersOnNativeCanvas(
            canvas = canvas,
            canvasSizePx = StickerImageProcessor.STICKER_DIMENSION_PX.toFloat(),
            textLayers = textLayers,
            selectedLayerId = null,
            drawSelectionHighlight = false,
        )
        output.setHasAlpha(true)
        return output
    }
}

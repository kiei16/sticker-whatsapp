package com.example.data.processor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface SegmentationOutcome {
    data class Success(val transparentBitmap512: Bitmap) : SegmentationOutcome
    data object ModelDownloading : SegmentationOutcome
    data class Failed(val message: String) : SegmentationOutcome
}

/**
 * On-device automatic background removal powered by Google ML Kit Subject Segmentation
 * (com.google.android.gms:play-services-mlkit-subject-segmentation).
 */
object BackgroundSegmentationEngine {

    suspend fun removeBackgroundAutomatically(
        context: Context,
        source512: Bitmap,
    ): SegmentationOutcome = withContext(Dispatchers.Default) {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundBitmap()
            .build()

        val segmenter = SubjectSegmentation.getClient(options)
        try {
            // Proactively trigger Play Services local module installation if not yet cached
            requestLocalModuleIfNeeded(context, segmenter)

            val safeInputBitmap = if (source512.config != Bitmap.Config.ARGB_8888) {
                source512.copy(Bitmap.Config.ARGB_8888, false) ?: source512
            } else {
                source512
            }

            val inputImage = InputImage.fromBitmap(safeInputBitmap, 0)
            val foreground = awaitForegroundBitmap(segmenter, inputImage)
                ?: return@withContext SegmentationOutcome.Failed("No foreground subject detected")

            // Normalize onto an exact 512x512 mutable transparent ARGB_8888 canvas
            val out512 = Bitmap.createBitmap(
                StickerImageProcessor.STICKER_DIMENSION_PX,
                StickerImageProcessor.STICKER_DIMENSION_PX,
                Bitmap.Config.ARGB_8888,
            ).apply {
                setHasAlpha(true)
            }
            val canvas = Canvas(out512)
            canvas.drawColor(Color.TRANSPARENT)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (foreground.width == StickerImageProcessor.STICKER_DIMENSION_PX &&
                foreground.height == StickerImageProcessor.STICKER_DIMENSION_PX
            ) {
                canvas.drawBitmap(foreground, 0f, 0f, paint)
            } else {
                val scaled = Bitmap.createScaledBitmap(
                    foreground,
                    StickerImageProcessor.STICKER_DIMENSION_PX,
                    StickerImageProcessor.STICKER_DIMENSION_PX,
                    true,
                )
                canvas.drawBitmap(scaled, 0f, 0f, paint)
                if (scaled !== foreground) {
                    scaled.recycle()
                }
            }

            SegmentationOutcome.Success(out512)
        } catch (mlError: MlKitException) {
            if (mlError.errorCode == MlKitException.UNAVAILABLE) {
                requestLocalModuleIfNeeded(context, segmenter)
                SegmentationOutcome.ModelDownloading
            } else {
                SegmentationOutcome.Failed(mlError.message ?: "ML Kit segmentation error")
            }
        } catch (t: Throwable) {
            val msg = t.message.orEmpty()
            if (msg.contains("module", ignoreCase = true) ||
                msg.contains("download", ignoreCase = true)
            ) {
                SegmentationOutcome.ModelDownloading
            } else {
                SegmentationOutcome.Failed(msg.ifBlank { "Segmentation unavailable" })
            }
        } finally {
            runCatching { segmenter.close() }
        }
    }

    private fun requestLocalModuleIfNeeded(
        context: Context,
        segmenter: SubjectSegmenter,
    ) {
        runCatching {
            val moduleInstallClient = ModuleInstall.getClient(context.applicationContext)
            val installRequest = ModuleInstallRequest.newBuilder()
                .addApi(segmenter)
                .build()
            moduleInstallClient.installModules(installRequest)
        }
    }

    private suspend fun awaitForegroundBitmap(
        segmenter: SubjectSegmenter,
        inputImage: InputImage,
    ): Bitmap? = suspendCancellableCoroutine { continuation ->
        segmenter.process(inputImage)
            .addOnSuccessListener { result ->
                if (continuation.isActive) {
                    continuation.resume(result?.foregroundBitmap)
                }
            }
            .addOnFailureListener { exception ->
                if (continuation.isActive) {
                    continuation.resumeWithException(exception)
                }
            }
            .addOnCanceledListener {
                if (continuation.isActive) {
                    continuation.cancel()
                }
            }
    }
}

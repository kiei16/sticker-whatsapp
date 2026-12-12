package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.example.data.local.StickerDao
import com.example.data.local.StickerItemEntity
import com.example.data.local.StickerPackEntity
import com.example.data.local.StickerPackWithStickers
import com.example.data.metadata.StickerStorageManager
import com.example.data.processor.AnimatedStickerFrame
import com.example.data.processor.AnimatedWebpProcessor
import com.example.data.processor.AnimatedWebpStats
import com.example.data.processor.ProcessedImageResult
import com.example.data.processor.StickerCanvasRenderer
import com.example.data.processor.StickerEditSpec
import com.example.data.processor.StickerImageProcessor
import com.example.data.processor.StickerTextLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class StickerRepository(
    private val appContext: Context,
    private val stickerDao: StickerDao,
) {
    companion object {
        const val MIN_STICKERS_PER_PACK = 3
        const val MAX_STICKERS_PER_PACK = 30
    }

    val allPacksFlow: Flow<List<StickerPackWithStickers>> =
        stickerDao.observeAllPacksWithStickers()

    fun observePack(identifier: String): Flow<StickerPackWithStickers?> =
        stickerDao.observePackWithStickers(identifier)

    suspend fun syncContentsJson() = withContext(Dispatchers.IO) {
        val allPacks = stickerDao.getAllPacksWithStickers()
        StickerStorageManager.writeContentsJson(appContext, allPacks)
    }

    suspend fun createPack(
        name: String,
        publisher: String,
        isAnimatedPack: Boolean = false,
    ): StickerPackEntity = withContext(Dispatchers.IO) {
        val shortUuid = UUID.randomUUID().toString().replace("-", "").take(10)
        val identifier = "pack_$shortUuid"
        StickerStorageManager.getPackDir(appContext, identifier)

        val entity = StickerPackEntity(
            identifier = identifier,
            name = name.trim().take(128),
            publisher = publisher.trim().take(128),
            trayImageFile = "",
            trayImageSizeBytes = 0L,
            imageDataVersion = 1,
            isAnimatedPack = isAnimatedPack,
        )
        stickerDao.insertPack(entity)
        syncContentsJson()
        entity
    }

    suspend fun updatePackMetadata(
        identifier: String,
        newName: String,
        newPublisher: String,
    ) = withContext(Dispatchers.IO) {
        val current = stickerDao.getPackWithStickers(identifier)?.pack ?: return@withContext
        val updated = current.copy(
            name = newName.trim().take(128),
            publisher = newPublisher.trim().take(128),
            imageDataVersion = current.imageDataVersion + 1,
        )
        stickerDao.updatePack(updated)
        syncContentsJson()
    }

    suspend fun deletePack(identifier: String) = withContext(Dispatchers.IO) {
        stickerDao.deletePackById(identifier)
        val packDir = StickerStorageManager.getPackDir(appContext, identifier)
        packDir.deleteRecursively()
        syncContentsJson()
    }

    /**
     * Renders and encodes a cropped 512x512 static WebP (<100 KB) sticker into a Static Pack.
     */
    suspend fun addCroppedStickerToPack(
        packIdentifier: String,
        sourceBitmap: Bitmap,
        editSpec: StickerEditSpec,
        emojis: List<String>,
    ): Result<ProcessedImageResult> = withContext(Dispatchers.IO) {
        val existingPack = stickerDao.getPackWithStickers(packIdentifier)
            ?: return@withContext Result.failure(IllegalArgumentException("Pack not found"))

        if (existingPack.pack.isAnimatedPack) {
            return@withContext Result.failure(
                IllegalArgumentException("WhatsApp forbids mixing static stickers into an Animated Pack"),
            )
        }

        val currentCount = existingPack.stickers.size
        if (currentCount >= MAX_STICKERS_PER_PACK) {
            return@withContext Result.failure(IllegalStateException("Max 30 stickers reached"))
        }

        val packDir = StickerStorageManager.getPackDir(appContext, packIdentifier)
        val fileToken = UUID.randomUUID().toString().replace("-", "").take(8)
        val stickerFileName = "sticker_${System.currentTimeMillis()}_$fileToken.webp"
        val destinationFile = File(packDir, stickerFileName)

        val rendered512 = StickerImageProcessor.renderSquareStickerBitmap(sourceBitmap, editSpec)
        val savedSticker = try {
            StickerImageProcessor.saveAs512WebpUnder100Kb(rendered512, destinationFile)
        } finally {
            rendered512.recycle()
        }

        val nextOrderIndex = stickerDao.getMaxOrderIndex(packIdentifier) + 1
        val normalizedEmojis = normalizeEmojiString(emojis)

        val itemEntity = StickerItemEntity(
            packIdentifier = packIdentifier,
            fileName = stickerFileName,
            emojis = normalizedEmojis,
            accessibilityText = editSpec.captionText.trim().take(125),
            sizeBytes = savedSticker.sizeBytes,
            orderIndex = nextOrderIndex,
        )
        stickerDao.insertSticker(itemEntity)

        refreshTrayIconFromFirstSticker(packIdentifier)
        syncContentsJson()

        Result.success(savedSticker)
    }

    /**
     * Merges the edited 512x512 transparent subject Bitmap and all meme/sticker text layers
     * into one transparent ARGB_8888 Bitmap, encodes to 512x512 .webp (<100 KB), saves to Static Pack,
     * and updates the 96x96 (<50 KB) static tray icon if this is the first sticker.
     */
    suspend fun saveEditedCompositeStickerToPack(
        packIdentifier: String,
        transparentSubject512: Bitmap,
        textLayers: List<StickerTextLayer>,
        emojis: List<String>,
    ): Result<ProcessedImageResult> = withContext(Dispatchers.IO) {
        val existingPack = stickerDao.getPackWithStickers(packIdentifier)
            ?: return@withContext Result.failure(IllegalArgumentException("Pack not found"))

        if (existingPack.pack.isAnimatedPack) {
            return@withContext Result.failure(
                IllegalArgumentException("WhatsApp forbids mixing static stickers into an Animated Pack"),
            )
        }

        if (existingPack.stickers.size >= MAX_STICKERS_PER_PACK) {
            return@withContext Result.failure(IllegalStateException("Max 30 stickers reached"))
        }

        val packDir = StickerStorageManager.getPackDir(appContext, packIdentifier)
        val fileToken = UUID.randomUUID().toString().replace("-", "").take(8)
        val stickerFileName = "sticker_${System.currentTimeMillis()}_$fileToken.webp"
        val destinationFile = File(packDir, stickerFileName)

        val composited512 = StickerCanvasRenderer.renderFinalComposite512(
            transparentSubject512 = transparentSubject512,
            textLayers = textLayers,
        )
        val savedSticker = try {
            StickerImageProcessor.saveAs512WebpUnder100Kb(composited512, destinationFile)
        } finally {
            composited512.recycle()
        }

        val nextOrderIndex = stickerDao.getMaxOrderIndex(packIdentifier) + 1
        val normalizedEmojis = normalizeEmojiString(emojis)
        val combinedAccessibilityText = buildAccessibilityText(textLayers)

        val itemEntity = StickerItemEntity(
            packIdentifier = packIdentifier,
            fileName = stickerFileName,
            emojis = normalizedEmojis,
            accessibilityText = combinedAccessibilityText,
            sizeBytes = savedSticker.sizeBytes,
            orderIndex = nextOrderIndex,
        )
        stickerDao.insertSticker(itemEntity)

        refreshTrayIconFromFirstSticker(packIdentifier)
        syncContentsJson()

        Result.success(savedSticker)
    }

    /**
     * Renders rotation/zoom/pan transformations and outlined meme text layers onto every animation
     * frame, muxes a looping 512x512 Animated WebP (<500 KB) into an Animated Pack, and generates
     * a static 96x96 PNG tray icon (<50 KB) from frame #1 when this is the first sticker.
     */
    suspend fun saveAnimatedStickerToPack(
        packIdentifier: String,
        rawFrames: List<AnimatedStickerFrame>,
        rotationDegrees: Int = 0,
        zoomScale: Float = 1f,
        offsetXFraction: Float = 0f,
        offsetYFraction: Float = 0f,
        textLayers: List<StickerTextLayer> = emptyList(),
        emojis: List<String> = emptyList(),
    ): Result<AnimatedWebpStats> = withContext(Dispatchers.IO) {
        val existingPack = stickerDao.getPackWithStickers(packIdentifier)
            ?: return@withContext Result.failure(IllegalArgumentException("Pack not found"))

        if (!existingPack.pack.isAnimatedPack) {
            return@withContext Result.failure(
                IllegalArgumentException("WhatsApp forbids mixing animated stickers into a Static Pack"),
            )
        }

        if (existingPack.stickers.size >= MAX_STICKERS_PER_PACK) {
            return@withContext Result.failure(IllegalStateException("Max 30 stickers reached"))
        }

        if (rawFrames.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No animation frames provided"))
        }

        val packDir = StickerStorageManager.getPackDir(appContext, packIdentifier)
        val fileToken = UUID.randomUUID().toString().replace("-", "").take(8)
        val stickerFileName = "anim_sticker_${System.currentTimeMillis()}_$fileToken.webp"
        val destinationFile = File(packDir, stickerFileName)

        val compositedFrames = AnimatedWebpProcessor.renderCompositedFrames512(
            rawFrames = rawFrames,
            rotationDegrees = rotationDegrees,
            zoomScale = zoomScale,
            offsetXFraction = offsetXFraction,
            offsetYFraction = offsetYFraction,
            textLayers = textLayers,
        )

        val wasFirstSticker = existingPack.stickers.isEmpty()
        val animatedStats = try {
            val stats = AnimatedWebpProcessor.encodeAnimatedWebpUnder500Kb(
                frames = compositedFrames,
                destinationFile = destinationFile,
            )

            // If this is sticker #1 in the pack, immediately write static 96x96 (<50 KB) tray_icon.png
            // directly from the rendered first frame!
            if (wasFirstSticker) {
                val trayFile = File(packDir, StickerStorageManager.TRAY_ICON_FILE_NAME)
                val trayResult = StickerImageProcessor.generate96TrayIconFromBitmap(
                    sourceBitmap = compositedFrames.first().bitmap512,
                    trayDestinationFile = trayFile,
                )
                val currentPack = existingPack.pack
                stickerDao.updatePack(
                    currentPack.copy(
                        trayImageFile = StickerStorageManager.TRAY_ICON_FILE_NAME,
                        trayImageSizeBytes = trayResult.sizeBytes,
                        imageDataVersion = currentPack.imageDataVersion + 1,
                    ),
                )
            }
            stats
        } finally {
            compositedFrames.forEach { it.bitmap512.recycle() }
        }

        val nextOrderIndex = stickerDao.getMaxOrderIndex(packIdentifier) + 1
        val itemEntity = StickerItemEntity(
            packIdentifier = packIdentifier,
            fileName = stickerFileName,
            emojis = normalizeEmojiString(emojis),
            accessibilityText = buildAccessibilityText(textLayers),
            sizeBytes = animatedStats.sizeBytes,
            orderIndex = nextOrderIndex,
        )
        stickerDao.insertSticker(itemEntity)

        if (!wasFirstSticker && existingPack.pack.trayImageFile.isBlank()) {
            refreshTrayIconFromFirstSticker(packIdentifier)
        }
        syncContentsJson()

        Result.success(animatedStats)
    }

    suspend fun deleteSticker(
        packIdentifier: String,
        sticker: StickerItemEntity,
    ) = withContext(Dispatchers.IO) {
        stickerDao.deleteStickerById(sticker.id)
        StickerStorageManager.getAssetFile(appContext, packIdentifier, sticker.fileName)?.delete()
        refreshTrayIconFromFirstSticker(packIdentifier)
        syncContentsJson()
    }

    private suspend fun refreshTrayIconFromFirstSticker(packIdentifier: String) {
        val packWithStickers = stickerDao.getPackWithStickers(packIdentifier) ?: return
        val pack = packWithStickers.pack
        val firstSticker = packWithStickers.sortedStickers.firstOrNull()
        val packDir = StickerStorageManager.getPackDir(appContext, packIdentifier)
        val trayFile = File(packDir, StickerStorageManager.TRAY_ICON_FILE_NAME)

        if (firstSticker == null) {
            if (trayFile.exists()) trayFile.delete()
            stickerDao.updatePack(
                pack.copy(
                    trayImageFile = "",
                    trayImageSizeBytes = 0L,
                    imageDataVersion = pack.imageDataVersion + 1,
                ),
            )
            return
        }

        val firstStickerFile = File(packDir, firstSticker.fileName)
        val trayResult = StickerImageProcessor.generate96TrayIconFromSticker(firstStickerFile, trayFile)
        if (trayResult != null) {
            stickerDao.updatePack(
                pack.copy(
                    trayImageFile = StickerStorageManager.TRAY_ICON_FILE_NAME,
                    trayImageSizeBytes = trayResult.sizeBytes,
                    imageDataVersion = pack.imageDataVersion + 1,
                ),
            )
        }
    }

    private fun normalizeEmojiString(emojis: List<String>): String =
        emojis
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(3)
            .ifEmpty { listOf("😀") }
            .joinToString(",")

    private fun buildAccessibilityText(textLayers: List<StickerTextLayer>): String =
        textLayers
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .take(125)
}

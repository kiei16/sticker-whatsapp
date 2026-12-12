package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.example.data.local.StickerDao
import com.example.data.local.StickerItemEntity
import com.example.data.local.StickerPackEntity
import com.example.data.local.StickerPackWithStickers
import com.example.data.metadata.StickerStorageManager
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
     * Renders and encodes a cropped 512x512 WebP (<100 KB) sticker, inserts it into the pack
     * (enforcing max 30 stickers), and automatically generates/updates the 96x96 (<50 KB)
     * tray icon whenever this sticker is the first sticker in the pack.
     */
    suspend fun addCroppedStickerToPack(
        packIdentifier: String,
        sourceBitmap: Bitmap,
        editSpec: StickerEditSpec,
        emojis: List<String>,
    ): Result<ProcessedImageResult> = withContext(Dispatchers.IO) {
        val existingPack = stickerDao.getPackWithStickers(packIdentifier)
            ?: return@withContext Result.failure(IllegalArgumentException("Pack not found"))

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
        val normalizedEmojis = emojis
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(3)
            .ifEmpty { listOf("😀") }
            .joinToString(",")

        val itemEntity = StickerItemEntity(
            packIdentifier = packIdentifier,
            fileName = stickerFileName,
            emojis = normalizedEmojis,
            accessibilityText = editSpec.captionText.trim().take(125),
            sizeBytes = savedSticker.sizeBytes,
            orderIndex = nextOrderIndex,
        )
        stickerDao.insertSticker(itemEntity)

        // Refresh tray icon from the first sticker if this is sticker #1 or tray file is missing
        refreshTrayIconFromFirstSticker(packIdentifier)
        syncContentsJson()

        Result.success(savedSticker)
    }

    /**
     * Merges the edited 512x512 transparent subject Bitmap and all meme/sticker text layers
     * into one transparent ARGB_8888 Bitmap, encodes to 512x512 .webp (<100 KB), saves to pack,
     * and updates the 96x96 (<50 KB) tray icon if this is the first sticker.
     */
    suspend fun saveEditedCompositeStickerToPack(
        packIdentifier: String,
        transparentSubject512: Bitmap,
        textLayers: List<StickerTextLayer>,
        emojis: List<String>,
    ): Result<ProcessedImageResult> = withContext(Dispatchers.IO) {
        val existingPack = stickerDao.getPackWithStickers(packIdentifier)
            ?: return@withContext Result.failure(IllegalArgumentException("Pack not found"))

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
        val normalizedEmojis = emojis
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(3)
            .ifEmpty { listOf("😀") }
            .joinToString(",")

        val combinedAccessibilityText = textLayers
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .take(125)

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
}

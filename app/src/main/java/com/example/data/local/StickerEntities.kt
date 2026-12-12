package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "sticker_packs")
data class StickerPackEntity(
    @PrimaryKey
    val identifier: String,
    val name: String,
    val publisher: String,
    val isAnimatedPack: Boolean = false,
    val trayImageFile: String = "",
    val trayImageSizeBytes: Long = 0L,
    val imageDataVersion: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "sticker_items",
    foreignKeys = [
        ForeignKey(
            entity = StickerPackEntity::class,
            parentColumns = ["identifier"],
            childColumns = ["packIdentifier"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["packIdentifier"])],
)
data class StickerItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val packIdentifier: String,
    val fileName: String,
    val emojis: String = "😀",
    val accessibilityText: String = "",
    val sizeBytes: Long = 0L,
    val orderIndex: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

data class StickerPackWithStickers(
    @Embedded
    val pack: StickerPackEntity,
    @Relation(
        parentColumn = "identifier",
        entityColumn = "packIdentifier",
    )
    val stickers: List<StickerItemEntity>,
) {
    val sortedStickers: List<StickerItemEntity>
        get() = stickers.sortedWith(compareBy<StickerItemEntity> { it.orderIndex }.thenBy { it.id })
}

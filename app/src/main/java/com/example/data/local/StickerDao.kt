package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface StickerDao {
    @Transaction
    @Query("SELECT * FROM sticker_packs ORDER BY createdAt DESC")
    fun observeAllPacksWithStickers(): Flow<List<StickerPackWithStickers>>

    @Transaction
    @Query("SELECT * FROM sticker_packs WHERE identifier = :identifier LIMIT 1")
    fun observePackWithStickers(identifier: String): Flow<StickerPackWithStickers?>

    @Transaction
    @Query("SELECT * FROM sticker_packs ORDER BY createdAt DESC")
    suspend fun getAllPacksWithStickers(): List<StickerPackWithStickers>

    @Transaction
    @Query("SELECT * FROM sticker_packs WHERE identifier = :identifier LIMIT 1")
    suspend fun getPackWithStickers(identifier: String): StickerPackWithStickers?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPack(pack: StickerPackEntity)

    @Update
    suspend fun updatePack(pack: StickerPackEntity)

    @Query("DELETE FROM sticker_packs WHERE identifier = :identifier")
    suspend fun deletePackById(identifier: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSticker(sticker: StickerItemEntity): Long

    @Query("DELETE FROM sticker_items WHERE id = :stickerId")
    suspend fun deleteStickerById(stickerId: Long)

    @Query("SELECT COUNT(*) FROM sticker_items WHERE packIdentifier = :packIdentifier")
    suspend fun getStickerCountForPack(packIdentifier: String): Int

    @Query("SELECT COALESCE(MAX(orderIndex), -1) FROM sticker_items WHERE packIdentifier = :packIdentifier")
    suspend fun getMaxOrderIndex(packIdentifier: String): Int
}

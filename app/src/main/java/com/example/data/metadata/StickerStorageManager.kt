package com.example.data.metadata

import android.content.Context
import com.example.data.local.StickerPackWithStickers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ProviderStickerEntry(
    val fileName: String,
    val emojis: String,
    val accessibilityText: String,
)

data class ProviderPackMetadata(
    val identifier: String,
    val name: String,
    val publisher: String,
    val trayImageFile: String,
    val imageDataVersion: String,
    val avoidCache: Boolean,
    val animatedStickerPack: Boolean,
    val androidPlayStoreLink: String,
    val iosAppDownloadLink: String,
    val publisherEmail: String,
    val publisherWebsite: String,
    val privacyPolicyWebsite: String,
    val licenseAgreementWebsite: String,
    val stickers: List<ProviderStickerEntry>,
)

/**
 * Manages the local WhatsApp-compliant `contents.json` file and sticker directory hierarchy
 * inside `context.filesDir/stickers/`.
 */
object StickerStorageManager {
    private const val ROOT_FOLDER = "stickers"
    const val CONTENTS_JSON_FILE = "contents.json"
    const val TRAY_ICON_FILE_NAME = "tray_icon.png"

    fun getStickersRootDir(context: Context): File {
        return File(context.filesDir, ROOT_FOLDER).apply {
            runCatching { if (!exists()) mkdirs() }
        }
    }

    fun getPackDir(context: Context, packIdentifier: String): File {
        val safeId = sanitizeSegment(packIdentifier)
        return File(getStickersRootDir(context), safeId).apply {
            runCatching { if (!exists()) mkdirs() }
        }
    }

    fun getAssetFile(context: Context, packIdentifier: String, fileName: String): File? {
        return try {
            val safeId = sanitizeSegment(packIdentifier)
            val safeName = sanitizeFileName(fileName)
            if (safeId.isEmpty() || safeName.isEmpty()) return null
            val packDir = File(getStickersRootDir(context), safeId)
            val target = File(packDir, safeName)
            // Guard against path traversal
            val canonicalPack = packDir.canonicalPath
            val canonicalTarget = target.canonicalPath
            if (!canonicalTarget.startsWith(canonicalPack)) return null
            target
        } catch (_: Throwable) {
            null
        }
    }

    fun getContentsJsonFile(context: Context): File {
        return File(getStickersRootDir(context), CONTENTS_JSON_FILE)
    }

    /**
     * Writes WhatsApp Third-Party Sticker standard `contents.json` atomically to disk.
     */
    @Synchronized
    fun writeContentsJson(
        context: Context,
        packs: List<StickerPackWithStickers>,
    ) {
        val rootJson = JSONObject()
        rootJson.put("android_play_store_link", "")
        rootJson.put("ios_app_download_link", "")

        val packsArray = JSONArray()
        for (packWithStickers in packs) {
            val pack = packWithStickers.pack
            val sorted = packWithStickers.sortedStickers
            val packJson = JSONObject().apply {
                put("identifier", pack.identifier)
                put("name", pack.name)
                put("publisher", pack.publisher)
                put("tray_image_file", pack.trayImageFile)
                put("image_data_version", pack.imageDataVersion.toString())
                put("avoid_cache", false)
                put("animated_sticker_pack", pack.isAnimatedPack)
                put("publisher_email", "")
                put("publisher_website", "")
                put("privacy_policy_website", "")
                put("license_agreement_website", "")

                val stickersArray = JSONArray()
                for (sticker in sorted) {
                    val emojisList = sticker.emojis
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .take(3)
                    val emojiJsonArray = JSONArray()
                    if (emojisList.isEmpty()) {
                        emojiJsonArray.put("😀")
                    } else {
                        emojisList.forEach { emojiJsonArray.put(it) }
                    }
                    val stickerObj = JSONObject().apply {
                        put("image_file", sticker.fileName)
                        put("emojis", emojiJsonArray)
                        put("accessibility_text", sticker.accessibilityText)
                    }
                    stickersArray.put(stickerObj)
                }
                put("stickers", stickersArray)
            }
            packsArray.put(packJson)
        }
        rootJson.put("sticker_packs", packsArray)

        try {
            val targetFile = getContentsJsonFile(context)
            val tempFile = File(getStickersRootDir(context), "$CONTENTS_JSON_FILE.tmp")
            tempFile.writeText(rootJson.toString(2), Charsets.UTF_8)
            if (!tempFile.renameTo(targetFile)) {
                targetFile.writeText(rootJson.toString(2), Charsets.UTF_8)
                tempFile.delete()
            }
        } catch (_: Throwable) {
            // Safely ignore disk write failure during locked Direct Boot state
        }
    }

    /**
     * Reads `contents.json` synchronously for `StickerContentProvider` queries.
     */
    @Synchronized
    fun readPackMetadataList(context: Context): List<ProviderPackMetadata> {
        val file = getContentsJsonFile(context)
        if (!file.exists()) return emptyList()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val root = JSONObject(raw)
            val playStoreLink = root.optString("android_play_store_link", "")
            val iosLink = root.optString("ios_app_download_link", "")
            val packsArray = root.optJSONArray("sticker_packs") ?: return emptyList()

            buildList {
                for (i in 0 until packsArray.length()) {
                    val obj = packsArray.getJSONObject(i)
                    val stickersArray = obj.optJSONArray("stickers") ?: JSONArray()
                    val stickerEntries = buildList {
                        for (j in 0 until stickersArray.length()) {
                            val sObj = stickersArray.getJSONObject(j)
                            val emojisArr = sObj.optJSONArray("emojis")
                            val joinedEmojis = if (emojisArr != null && emojisArr.length() > 0) {
                                (0 until emojisArr.length()).joinToString(",") { idx ->
                                    emojisArr.optString(idx, "")
                                }
                            } else {
                                "😀"
                            }
                            add(
                                ProviderStickerEntry(
                                    fileName = sObj.optString("image_file", ""),
                                    emojis = joinedEmojis,
                                    accessibilityText = sObj.optString("accessibility_text", ""),
                                ),
                            )
                        }
                    }

                    add(
                        ProviderPackMetadata(
                            identifier = obj.getString("identifier"),
                            name = obj.optString("name", ""),
                            publisher = obj.optString("publisher", ""),
                            trayImageFile = obj.optString("tray_image_file", ""),
                            imageDataVersion = obj.optString("image_data_version", "1"),
                            avoidCache = obj.optBoolean("avoid_cache", false),
                            animatedStickerPack = obj.optBoolean("animated_sticker_pack", false),
                            androidPlayStoreLink = playStoreLink,
                            iosAppDownloadLink = iosLink,
                            publisherEmail = obj.optString("publisher_email", ""),
                            publisherWebsite = obj.optString("publisher_website", ""),
                            privacyPolicyWebsite = obj.optString("privacy_policy_website", ""),
                            licenseAgreementWebsite = obj.optString("license_agreement_website", ""),
                            stickers = stickerEntries,
                        ),
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun sanitizeSegment(input: String): String {
        return input.replace(Regex("[^a-zA-Z0-9_-]"), "")
    }

    private fun sanitizeFileName(input: String): String {
        return input.replace(Regex("[^a-zA-Z0-9._-]"), "")
    }
}

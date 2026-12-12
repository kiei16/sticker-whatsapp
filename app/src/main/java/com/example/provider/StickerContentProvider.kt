package com.example.provider

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.example.BuildConfig
import com.example.data.local.StickerDatabase
import com.example.data.metadata.ProviderPackMetadata
import com.example.data.metadata.StickerStorageManager
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException

/**
 * Official WhatsApp Third-Party Sticker API ContentProvider implementation.
 * Exported in AndroidManifest.xml with android:readPermission="com.whatsapp.sticker.READ".
 */
class StickerContentProvider : ContentProvider() {

    companion object {
        const val STICKER_PACK_IDENTIFIER_IN_QUERY = "sticker_pack_identifier"
        const val STICKER_PACK_NAME_IN_QUERY = "sticker_pack_name"
        const val STICKER_PACK_PUBLISHER_IN_QUERY = "sticker_pack_publisher"
        const val STICKER_PACK_ICON_IN_QUERY = "sticker_pack_icon"
        const val ANDROID_APP_DOWNLOAD_LINK_IN_QUERY = "android_play_store_link"
        const val IOS_APP_DOWNLOAD_LINK_IN_QUERY = "ios_app_download_link"
        const val PUBLISHER_EMAIL = "publisher_email"
        const val PUBLISHER_WEBSITE = "publisher_website"
        const val PRIVACY_POLICY_WEBSITE = "privacy_policy_website"
        const val LICENSE_AGREEMENT_WEBSITE = "license_agreement_website"
        const val IMAGE_DATA_VERSION = "image_data_version"
        const val AVOID_CACHE = "whatsapp_will_not_cache_stickers"
        const val ANIMATED_STICKER_PACK = "animated_sticker_pack"

        const val STICKER_FILE_NAME_IN_QUERY = "sticker_file_name"
        const val STICKER_FILE_EMOJI_IN_QUERY = "sticker_emoji"
        const val STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY = "sticker_accessibility_text"

        const val METADATA = "metadata"
        const val STICKERS = "stickers"
        const val STICKERS_ASSET = "stickers_asset"
        const val CONTENTS_JSON = "contents.json"

        private const val METADATA_CODE = 1
        private const val METADATA_CODE_FOR_SINGLE_PACK = 2
        private const val STICKERS_CODE = 3
        private const val STICKERS_ASSET_CODE = 4
        private const val CONTENTS_JSON_CODE = 5

        val METADATA_COLUMNS = arrayOf(
            STICKER_PACK_IDENTIFIER_IN_QUERY,
            STICKER_PACK_NAME_IN_QUERY,
            STICKER_PACK_PUBLISHER_IN_QUERY,
            STICKER_PACK_ICON_IN_QUERY,
            ANDROID_APP_DOWNLOAD_LINK_IN_QUERY,
            IOS_APP_DOWNLOAD_LINK_IN_QUERY,
            PUBLISHER_EMAIL,
            PUBLISHER_WEBSITE,
            PRIVACY_POLICY_WEBSITE,
            LICENSE_AGREEMENT_WEBSITE,
            IMAGE_DATA_VERSION,
            AVOID_CACHE,
            ANIMATED_STICKER_PACK,
        )

        val STICKER_COLUMNS = arrayOf(
            STICKER_FILE_NAME_IN_QUERY,
            STICKER_FILE_EMOJI_IN_QUERY,
            STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY,
        )

        fun buildMetadataUri(authority: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY): Uri =
            Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(authority)
                .appendPath(METADATA)
                .build()

        fun buildSinglePackMetadataUri(
            packId: String,
            authority: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY,
        ): Uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority)
            .appendPath(METADATA)
            .appendPath(packId)
            .build()

        fun buildStickersUri(
            packId: String,
            authority: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY,
        ): Uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority)
            .appendPath(STICKERS)
            .appendPath(packId)
            .build()

        fun buildStickerAssetUri(
            packId: String,
            fileName: String,
            authority: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY,
        ): Uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority)
            .appendPath(STICKERS_ASSET)
            .appendPath(packId)
            .appendPath(fileName)
            .build()

        fun buildContentsJsonUri(
            authority: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY,
        ): Uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority)
            .appendPath(CONTENTS_JSON)
            .build()
    }

    private lateinit var matcher: UriMatcher
    private lateinit var authority: String

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        authority = BuildConfig.CONTENT_PROVIDER_AUTHORITY.ifBlank {
            "${ctx.packageName}.stickercontentprovider"
        }
        matcher = buildMatcher(authority)
        return true
    }

    private fun ensureMatcher(ctx: Context): UriMatcher {
        if (!::matcher.isInitialized) {
            authority = BuildConfig.CONTENT_PROVIDER_AUTHORITY.ifBlank {
                "${ctx.packageName}.stickercontentprovider"
            }
            matcher = buildMatcher(authority)
        }
        return matcher
    }

    private fun buildMatcher(auth: String): UriMatcher {
        return UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(auth, METADATA, METADATA_CODE)
            addURI(auth, "$METADATA/*", METADATA_CODE_FOR_SINGLE_PACK)
            addURI(auth, "$STICKERS/*", STICKERS_CODE)
            addURI(auth, "$STICKERS_ASSET/*/*", STICKERS_ASSET_CODE)
            addURI(auth, CONTENTS_JSON, CONTENTS_JSON_CODE)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val ctx = requireNotNull(context) { "Context unavailable in StickerContentProvider" }
        return when (ensureMatcher(ctx).match(uri)) {
            METADATA_CODE -> getPackForAllStickerPacks(ctx, uri)
            METADATA_CODE_FOR_SINGLE_PACK -> getCursorForSingleStickerPack(ctx, uri)
            STICKERS_CODE -> getStickersForAStickerPack(ctx, uri)
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    override fun getType(uri: Uri): String {
        val ctx = requireNotNull(context) { "Context unavailable in StickerContentProvider" }
        return when (ensureMatcher(ctx).match(uri)) {
            METADATA_CODE -> "vnd.android.cursor.dir/vnd.$authority.$METADATA"
            METADATA_CODE_FOR_SINGLE_PACK -> "vnd.android.cursor.item/vnd.$authority.$METADATA"
            STICKERS_CODE -> "vnd.android.cursor.dir/vnd.$authority.$STICKERS"
            STICKERS_ASSET_CODE -> {
                val fileName = uri.lastPathSegment.orEmpty().lowercase()
                when {
                    fileName.endsWith(".png") -> "image/png"
                    fileName.endsWith(".webp") -> "image/webp"
                    else -> "application/octet-stream"
                }
            }
            CONTENTS_JSON_CODE -> "application/json"
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = requireNotNull(context) { "Context unavailable in StickerContentProvider" }
        if (mode != "r") {
            throw SecurityException("StickerContentProvider is read-only")
        }
        return when (ensureMatcher(ctx).match(uri)) {
            STICKERS_ASSET_CODE -> {
                val segments = uri.pathSegments
                if (segments.size < 3) {
                    throw IllegalArgumentException("Malformed asset URI: $uri")
                }
                val identifier = segments[segments.size - 2]
                val fileName = segments[segments.size - 1]
                val assetFile = StickerStorageManager.getAssetFile(ctx, identifier, fileName)
                if (assetFile == null || !assetFile.exists()) {
                    throw FileNotFoundException("Sticker asset not found for URI: $uri")
                }
                ParcelFileDescriptor.open(assetFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            CONTENTS_JSON_CODE -> {
                val jsonFile = StickerStorageManager.getContentsJsonFile(ctx)
                if (!jsonFile.exists()) {
                    StickerStorageManager.writeContentsJson(ctx, emptyList())
                }
                ParcelFileDescriptor.open(jsonFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> throw FileNotFoundException("Unsupported file URI: $uri")
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        val pfd = openFile(uri, mode)
        val statSize = pfd.statSize
        val declaredLength = if (statSize >= 0L) statSize else AssetFileDescriptor.UNKNOWN_LENGTH
        return AssetFileDescriptor(pfd, 0, declaredLength)
    }

    private fun loadMetadataWithRoomFallback(ctx: Context): List<ProviderPackMetadata> {
        val fromJson = StickerStorageManager.readPackMetadataList(ctx)
        if (fromJson.isNotEmpty()) return fromJson
        // If queried on a background Binder thread when contents.json was missing, rebuild from Room
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runCatching {
                val packs = runBlocking {
                    StickerDatabase.getInstance(ctx).stickerDao().getAllPacksWithStickers()
                }
                if (packs.isNotEmpty()) {
                    StickerStorageManager.writeContentsJson(ctx, packs)
                    return StickerStorageManager.readPackMetadataList(ctx)
                }
            }
        }
        return fromJson
    }

    private fun getPackForAllStickerPacks(ctx: Context, uri: Uri): Cursor {
        val validPacks = loadMetadataWithRoomFallback(ctx).filter { pack ->
            pack.stickers.size in 3..30 && pack.trayImageFile.isNotBlank()
        }
        return buildStickerPackListCursor(ctx, uri, validPacks)
    }

    private fun getCursorForSingleStickerPack(ctx: Context, uri: Uri): Cursor {
        val identifier = uri.lastPathSegment.orEmpty()
        val matched = loadMetadataWithRoomFallback(ctx)
            .filter { it.identifier == identifier }
        return buildStickerPackListCursor(ctx, uri, matched)
    }

    private fun buildStickerPackListCursor(
        ctx: Context,
        uri: Uri,
        stickerPackList: List<ProviderPackMetadata>,
    ): Cursor {
        val cursor = MatrixCursor(METADATA_COLUMNS)
        for (stickerPack in stickerPackList) {
            cursor.newRow()
                .add(stickerPack.identifier)
                .add(stickerPack.name)
                .add(stickerPack.publisher)
                .add(stickerPack.trayImageFile)
                .add(stickerPack.androidPlayStoreLink)
                .add(stickerPack.iosAppDownloadLink)
                .add(stickerPack.publisherEmail)
                .add(stickerPack.publisherWebsite)
                .add(stickerPack.privacyPolicyWebsite)
                .add(stickerPack.licenseAgreementWebsite)
                .add(stickerPack.imageDataVersion)
                .add(if (stickerPack.avoidCache) 1 else 0)
                .add(if (stickerPack.animatedStickerPack) 1 else 0)
        }
        cursor.setNotificationUri(ctx.contentResolver, uri)
        return cursor
    }

    private fun getStickersForAStickerPack(ctx: Context, uri: Uri): Cursor {
        val identifier = uri.lastPathSegment.orEmpty()
        val cursor = MatrixCursor(STICKER_COLUMNS)
        val pack = loadMetadataWithRoomFallback(ctx)
            .firstOrNull { it.identifier == identifier }
        pack?.stickers?.forEach { sticker ->
            cursor.addRow(
                arrayOf<Any>(
                    sticker.fileName,
                    sticker.emojis,
                    sticker.accessibilityText,
                ),
            )
        }
        cursor.setNotificationUri(ctx.contentResolver, uri)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("StickerContentProvider is read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("StickerContentProvider is read-only")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        throw UnsupportedOperationException("StickerContentProvider is read-only")
    }
}

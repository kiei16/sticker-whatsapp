package com.example.provider

import android.content.Context
import android.content.Intent
import com.example.BuildConfig

enum class WhatsAppTargetApp(val packageName: String) {
    CONSUMER("com.whatsapp"),
    BUSINESS("com.whatsapp.w4b"),
}

data class WhatsAppIntentPayload(
    val action: String,
    val stickerPackId: String,
    val stickerPackAuthority: String,
    val stickerPackName: String,
)

object WhatsAppStickerIntents {
    const val ACTION_ENABLE_STICKER_PACK = "com.whatsapp.intent.action.ENABLE_STICKER_PACK"
    const val EXTRA_STICKER_PACK_ID = "sticker_pack_id"
    const val EXTRA_STICKER_PACK_AUTHORITY = "sticker_pack_authority"
    const val EXTRA_STICKER_PACK_NAME = "sticker_pack_name"
    const val EXTRA_VALIDATION_ERROR = "validation_error"

    fun createPayload(
        packId: String,
        packName: String,
        authority: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY,
    ): WhatsAppIntentPayload = WhatsAppIntentPayload(
        action = ACTION_ENABLE_STICKER_PACK,
        stickerPackId = packId,
        stickerPackAuthority = authority,
        stickerPackName = packName,
    )

    fun detectInstalledWhatsAppApps(
        context: Context,
        payload: WhatsAppIntentPayload,
    ): List<WhatsAppTargetApp> {
        val pm = context.packageManager
        return WhatsAppTargetApp.entries.filter { target ->
            val probe = createRawIntent(payload).setPackage(target.packageName)
            probe.resolveActivity(pm) != null
        }
    }

    /**
     * Always binds explicit packageName when WhatsApp or WhatsApp Business is available,
     * ensuring WhatsApp's AddThirdPartyStickerPackActivity receives a valid getCallingPackage()
     * instead of failing caller-authority verification behind Android's system ResolverActivity.
     */
    fun buildEnableStickerPackIntent(
        context: Context,
        payload: WhatsAppIntentPayload,
        explicitTarget: WhatsAppTargetApp? = null,
    ): Intent {
        val baseIntent = createRawIntent(payload)
        if (explicitTarget != null) {
            return baseIntent.setPackage(explicitTarget.packageName)
        }

        val installed = detectInstalledWhatsAppApps(context, payload)
        return when {
            installed.size == 1 -> baseIntent.setPackage(installed.first().packageName)
            WhatsAppTargetApp.CONSUMER in installed ->
                baseIntent.setPackage(WhatsAppTargetApp.CONSUMER.packageName)
            else -> baseIntent
        }
    }

    private fun createRawIntent(payload: WhatsAppIntentPayload): Intent {
        return Intent(payload.action).apply {
            putExtra(EXTRA_STICKER_PACK_ID, payload.stickerPackId)
            putExtra(EXTRA_STICKER_PACK_AUTHORITY, payload.stickerPackAuthority)
            putExtra(EXTRA_STICKER_PACK_NAME, payload.stickerPackName)
        }
    }
}

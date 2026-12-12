package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.StickerDatabase
import com.example.data.metadata.StickerStorageManager
import com.example.data.processor.AnimatedStickerFrame
import com.example.data.processor.AnimatedWebpProcessor
import com.example.data.processor.StickerCanvasRenderer
import com.example.data.processor.StickerTextLayer
import com.example.data.processor.TextOutlineMode
import com.example.data.processor.VideoTrimmerProcessor
import com.example.data.processor.VideoTrimmerSessionData
import com.example.data.repository.StickerRepository
import com.example.provider.StickerContentProvider
import com.example.provider.WhatsAppStickerIntents
import com.example.ui.viewmodel.StickerMakerViewModel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private lateinit var context: Context
    private lateinit var db: StickerDatabase
    private lateinit var repository: StickerRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, StickerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = StickerRepository(context, db.stickerDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun contextForLocale(locale: Locale): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config)
    }

    @Test
    fun `verify English fallback and Indonesian localization across legacy in and modern id locales`() {
        composeTestRule.waitForIdle()

        val enCtx = contextForLocale(Locale.US)
        assertEquals("StikerKu", enCtx.getString(R.string.app_name))
        assertEquals("Personal Sticker Studio", enCtx.getString(R.string.studio_subtitle))
        assertEquals("Trim Video Clip", enCtx.getString(R.string.trimmer_title))
        assertEquals("Create Sticker Pack", enCtx.getString(R.string.create_pack_cta))
        assertFalse(enCtx.getString(R.string.studio_subtitle).contains("Offline", ignoreCase = true))

        @Suppress("DEPRECATION")
        val legacyInCtx = contextForLocale(Locale("in", "ID"))
        assertEquals("StikerKu", legacyInCtx.getString(R.string.app_name))
        assertEquals("Studio Stiker Pribadi", legacyInCtx.getString(R.string.studio_subtitle))
        assertEquals("Potong Bagian Video", legacyInCtx.getString(R.string.trimmer_title))
        assertEquals("Buat Sticker Pack", legacyInCtx.getString(R.string.create_pack_cta))
        assertFalse(legacyInCtx.getString(R.string.studio_subtitle).contains("Offline", ignoreCase = true))

        val modernIdCtx = contextForLocale(Locale.forLanguageTag("id-ID"))
        assertEquals("Studio Stiker Pribadi", modernIdCtx.getString(R.string.studio_subtitle))
        assertEquals("Potong Bagian Video", modernIdCtx.getString(R.string.trimmer_title))
        assertEquals("Gunakan Potongan Video", modernIdCtx.getString(R.string.trimmer_proceed_btn))

        // Verify ML Kit manifest metadata and exported WhatsApp ContentProvider
        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA,
        )
        assertEquals(
            "subject_segment",
            appInfo.metaData?.getString("com.google.mlkit.vision.DEPENDENCIES"),
        )

        val providerInfo = context.packageManager.resolveContentProvider(
            BuildConfig.CONTENT_PROVIDER_AUTHORITY,
            PackageManager.GET_META_DATA,
        )
        assertNotNull("StickerContentProvider must be registered in AndroidManifest", providerInfo)
        assertTrue("StickerContentProvider must be exported", providerInfo!!.exported)
        assertEquals("com.whatsapp.sticker.READ", providerInfo.readPermission)
    }

    @Test
    fun `verify Video Trimmer UI with RangeSlider, filmstrip, 5s max clamping, 00_12 - 00_16 (4_0s) indicator, and range-only frame extraction`() = runBlocking {
        composeTestRule.waitForIdle()

        // 1. Verify max 5.0-second clamping logic across a 30-second video
        val totalDurationMs = 30_000L
        val (slidStart, slidEnd) = VideoTrimmerProcessor.clampTrimRangeMs(
            previousStartMs = 0L,
            previousEndMs = 4_000L,
            candidateStartMs = 0L,
            candidateEndMs = 16_000L,
            totalDurationMs = totalDurationMs,
        )
        assertEquals("End handle moves to 16.0s", 16_000L, slidEnd)
        assertEquals("Start handle automatically slides to enforce <= 5.0s span", 11_000L, slidStart)
        assertTrue("Trim span must never exceed 5000 ms", (slidEnd - slidStart) <= 5_000L)

        val (preciseStart, preciseEnd) = VideoTrimmerProcessor.clampTrimRangeMs(
            previousStartMs = slidStart,
            previousEndMs = slidEnd,
            candidateStartMs = 12_000L,
            candidateEndMs = 16_000L,
            totalDurationMs = totalDurationMs,
        )
        assertEquals(12_000L, preciseStart)
        assertEquals(16_000L, preciseEnd)

        val formattedBadge = context.getString(
            R.string.trimmer_range_badge,
            VideoTrimmerProcessor.formatMmSs(preciseStart),
            VideoTrimmerProcessor.formatMmSs(preciseEnd),
            VideoTrimmerProcessor.formatDurationSeconds(preciseEnd - preciseStart),
        )
        assertEquals("00:12 - 00:16 (4.0s)", formattedBadge)

        // 2. Verify range-scoped extraction ONLY extracts frames inside [12_000 ms, 16_000 ms)
        val requestedTimestampsUs = mutableListOf<Long>()
        val trimmedFrames = VideoTrimmerProcessor.extractFramesInRangeWithProvider(
            startMs = 12_000L,
            endMs = 16_000L,
        ) { timeUs ->
            requestedTimestampsUs.add(timeUs)
            Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(((timeUs / 100_000L) % 200).toInt() + 30, 150, 90))
            }
        }
        assertTrue("Must extract multiple frames in range", trimmedFrames.size in 10..50)
        assertTrue(
            "Every requested frame timestamp must be >= 12.0s and < 16.0s",
            requestedTimestampsUs.all { it in 12_000_000L until 16_000_000L },
        )
        assertTrue(
            "Every extracted frame must be scaled to 512x512 with duration >= 10 ms",
            trimmedFrames.all { it.bitmap512.width == 512 && it.bitmap512.height == 512 && it.durationMs >= 10 },
        )

        val tempTrimWebp = File(context.cacheDir, "trimmed_clip_test.webp")
        val encodedTrimStats = AnimatedWebpProcessor.encodeAnimatedWebpUnder500Kb(trimmedFrames, tempTrimWebp)
        assertTrue("Trimmed Animated WebP must be < 500 KB", encodedTrimStats.sizeBytes in 1..499_999)
        tempTrimWebp.delete()

        // 3. Render VideoTrimmerScreen in Compose UI and verify RangeSlider, filmstrip, and 00:12 - 00:16 (4.0s) badge
        val thumbnails = List(8) { idx ->
            Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(20 * idx, 120, 180))
            }
        }
        val viewModel = ViewModelProvider(
            composeTestRule.activity,
            StickerMakerViewModel.Factory(composeTestRule.activity),
        )[StickerMakerViewModel::class.java]

        composeTestRule.runOnUiThread {
            viewModel.openVideoTrimmerSession(
                VideoTrimmerSessionData(
                    packIdentifier = "pack_trim_demo",
                    videoUri = Uri.parse("file:///storage/emulated/0/Movies/sample_clip.mp4"),
                    totalDurationMs = 30_000L,
                    initialStartMs = 12_000L,
                    initialEndMs = 16_000L,
                    thumbnails = thumbnails,
                ),
            )
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("video_trim_range_slider").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("video_trimmer_preview_box").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_trimmer_filmstrip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_trim_range_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("trimmer_time_indicator").assertTextEquals("00:12 - 00:16 (4.0s)")
        composeTestRule.onNodeWithTag("confirm_video_trim_button").assertIsEnabled()

        composeTestRule.onNodeWithTag("trimmer_back_button").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `verify two-stage Static Pack Crop to Sticker Studio Editor UI journey and Add to WhatsApp unlock`() {
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("create_pack_fab").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("pack_type_static_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pack_type_animated_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pack_name_input").performTextInput("Stiker Meme Lucu")
        composeTestRule.onNodeWithTag("publisher_name_input").performTextInput("Rina")
        composeTestRule.onNodeWithTag("confirm_pack_dialog_button").performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("add_to_whatsapp_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsNotEnabled()

        repeat(3) { idx ->
            composeTestRule.onNodeWithTag("quick_preset_$idx").performClick()

            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodesWithTag("proceed_to_sticker_editor_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("rotate_90_button").performClick()
            composeTestRule.onNodeWithTag("proceed_to_sticker_editor_button").performClick()

            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodesWithTag("save_final_sticker_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("auto_remove_bg_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("manual_eraser_switch").performClick()

            composeTestRule.onNodeWithTag("tab_text_tool").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("meme_text_input").performTextClearance()
            composeTestRule.onNodeWithTag("meme_text_input").performTextInput("MEME #${idx + 1}")

            composeTestRule.onNodeWithTag("save_final_sticker_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodesWithTag("add_to_whatsapp_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsEnabled()
    }

    @Test
    fun `verify Animated Pack UI journey with multi-frame meme text overlay and Add to WhatsApp unlock`() {
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("create_pack_fab").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("pack_type_animated_chip").performClick()
        composeTestRule.onNodeWithTag("pack_name_input").performTextInput("Animasi Gokil")
        composeTestRule.onNodeWithTag("publisher_name_input").performTextInput("Budi")
        composeTestRule.onNodeWithTag("confirm_pack_dialog_button").performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("add_to_whatsapp_button").fetchSemanticsNodes().isNotEmpty()
        }
        val expectedBadge = context.getString(R.string.pack_type_animated_badge)
        composeTestRule.onNodeWithText(expectedBadge).assertIsDisplayed()
        composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsNotEnabled()

        repeat(3) { idx ->
            composeTestRule.onNodeWithTag("quick_preset_$idx").performClick()

            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodesWithTag("save_animated_sticker_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }

            composeTestRule.onNodeWithTag("anim_tab_text_tool").performScrollTo().performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("meme_text_input").performScrollTo().performTextClearance()
            composeTestRule.onNodeWithTag("meme_text_input").performTextInput("GERAK #${idx + 1}")

            composeTestRule.onNodeWithTag("save_animated_sticker_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                composeTestRule.onAllNodesWithTag("add_to_whatsapp_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsEnabled()
    }

    @Test
    fun `verify RIFF Animated WebP container under 500KB, static 96x96 first-frame tray icon, pack type separation, and ContentProvider`() = runBlocking {
        Robolectric.setupContentProvider(
            StickerContentProvider::class.java,
            BuildConfig.CONTENT_PROVIDER_AUTHORITY,
        )

        val staticPack = repository.createPack(
            name = "Static Pack Only",
            publisher = "Kreator",
            isAnimatedPack = false,
        )
        val animatedPack = repository.createPack(
            name = "Animated Pack Looping",
            publisher = "Kreator",
            isAnimatedPack = true,
        )

        val sampleBitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val mixStaticIntoAnim = repository.saveEditedCompositeStickerToPack(
            packIdentifier = animatedPack.identifier,
            transparentSubject512 = sampleBitmap,
            textLayers = emptyList(),
            emojis = listOf("😀"),
        )
        assertTrue("Static sticker must be rejected in Animated Pack", mixStaticIntoAnim.isFailure)

        val sampleFrames = AnimatedWebpProcessor.createAnimatedStudioPresetFrames("🔥", 0, frameCount = 8)
        val mixAnimIntoStatic = repository.saveAnimatedStickerToPack(
            packIdentifier = staticPack.identifier,
            rawFrames = sampleFrames,
        )
        assertTrue("Animated sticker must be rejected in Static Pack", mixAnimIntoStatic.isFailure)

        repeat(3) { idx ->
            val base512 = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
                setHasAlpha(true)
                eraseColor(Color.rgb(0, 168, 132))
            }
            StickerCanvasRenderer.eraseStrokeSegment512(base512, 10f, 10f, 60f, 60f, 30f)
            assertEquals(0, Color.alpha(base512.getPixel(20, 20)))

            val savedStatic = repository.saveEditedCompositeStickerToPack(
                packIdentifier = staticPack.identifier,
                transparentSubject512 = base512,
                textLayers = listOf(
                    StickerTextLayer(
                        id = "s_$idx",
                        text = "STATIC",
                        fillColorArgb = Color.YELLOW,
                        outlineMode = TextOutlineMode.AUTO_CONTRAST,
                    ),
                ),
                emojis = listOf("😂"),
            ).getOrThrow()
            assertTrue(savedStatic.sizeBytes in 1..99_999)
        }

        repeat(3) { idx ->
            val rawFrames = (0 until 10).map { fIdx ->
                val frameBmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
                    setHasAlpha(true)
                    eraseColor(Color.argb(0, 0, 0, 0))
                }
                val c = android.graphics.Canvas(frameBmp)
                val p = android.graphics.Paint().apply {
                    color = Color.rgb(30 + (fIdx * 18), 140, 210)
                }
                c.drawCircle(160f + (fIdx * 20f), 256f, 150f, p)
                AnimatedStickerFrame(bitmap512 = frameBmp, durationMs = 95)
            }

            val animStats = repository.saveAnimatedStickerToPack(
                packIdentifier = animatedPack.identifier,
                rawFrames = rawFrames,
                textLayers = listOf(
                    StickerTextLayer(
                        id = "anim_txt_$idx",
                        text = "DANCE #$idx",
                        centerXFraction = 0.5f,
                        centerYFraction = 0.82f,
                        fontSize512 = 64f,
                        fillColorArgb = Color.WHITE,
                        outlineMode = TextOutlineMode.BLACK_THICK,
                    ),
                ),
                emojis = listOf("🔥", "🎉"),
            ).getOrThrow()

            assertTrue(animStats.file.exists())
            assertTrue("Animated WebP must be < 500 KB, got ${animStats.sizeBytes}", animStats.sizeBytes in 1..499_999)
            assertTrue("Animated WebP must contain >= 2 frames", animStats.frameCount >= 2)
            assertTrue("Every frame must be >= 10 ms", animStats.minFrameDurationMs >= 10)

            val webpBytes = animStats.file.readBytes()
            assertEquals("RIFF", String(webpBytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WEBP", String(webpBytes, 8, 4, Charsets.US_ASCII))
            assertEquals("VP8X", String(webpBytes, 12, 4, Charsets.US_ASCII))

            val vp8xFlags = webpBytes[20].toInt() and 0xFF
            assertTrue("VP8X ANIMATION_FLAG (0x02) must be set", (vp8xFlags and 0x02) != 0)
            val canvasWidthMinusOne = (webpBytes[24].toInt() and 0xFF) or
                ((webpBytes[25].toInt() and 0xFF) shl 8) or
                ((webpBytes[26].toInt() and 0xFF) shl 16)
            val canvasHeightMinusOne = (webpBytes[27].toInt() and 0xFF) or
                ((webpBytes[28].toInt() and 0xFF) shl 8) or
                ((webpBytes[29].toInt() and 0xFF) shl 16)
            assertEquals(511, canvasWidthMinusOne)
            assertEquals(511, canvasHeightMinusOne)

            assertEquals("ANIM", String(webpBytes, 30, 4, Charsets.US_ASCII))
            val loopCount = (webpBytes[42].toInt() and 0xFF) or ((webpBytes[43].toInt() and 0xFF) shl 8)
            assertEquals("ANIM loop count must be 0 (infinite loop)", 0, loopCount)

            val extractedFirst = AnimatedWebpProcessor.extractFirstFrameBitmap(animStats.file)
            assertNotNull("First frame must decode cleanly as static Bitmap", extractedFirst)
            assertEquals(512, extractedFirst!!.width)
            assertEquals(512, extractedFirst.height)
        }

        val resolver = context.contentResolver
        resolver.query(
            StickerContentProvider.buildSinglePackMetadataUri(staticPack.identifier),
            null,
            null,
            null,
            null,
        ).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor!!.moveToFirst())
            val animFlag = cursor.getInt(
                cursor.getColumnIndexOrThrow(StickerContentProvider.ANIMATED_STICKER_PACK),
            )
            assertEquals(0, animFlag)
        }

        resolver.query(
            StickerContentProvider.buildSinglePackMetadataUri(animatedPack.identifier),
            null,
            null,
            null,
            null,
        ).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor!!.moveToFirst())
            val animFlag = cursor.getInt(
                cursor.getColumnIndexOrThrow(StickerContentProvider.ANIMATED_STICKER_PACK),
            )
            assertEquals(1, animFlag)

            val iconName = cursor.getString(
                cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_PACK_ICON_IN_QUERY),
            )
            assertEquals("tray_icon.png", iconName)
            val trayUri = StickerContentProvider.buildStickerAssetUri(animatedPack.identifier, iconName)
            val trayBytes = resolver.openInputStream(trayUri)!!.use { it.readBytes() }
            assertTrue(trayBytes.size in 1..49_999)
            val trayBmp = BitmapFactory.decodeByteArray(trayBytes, 0, trayBytes.size)
            assertNotNull(trayBmp)
            assertEquals(96, trayBmp.width)
            assertEquals(96, trayBmp.height)
        }

        val jsonRaw = resolver.openInputStream(StickerContentProvider.buildContentsJsonUri())!!
            .use { it.readBytes().toString(Charsets.UTF_8) }
        val jsonPacks = JSONObject(jsonRaw).getJSONArray("sticker_packs")
        assertTrue(jsonPacks.length() >= 2)

        val payload = WhatsAppStickerIntents.createPayload(animatedPack.identifier, "Animated Pack Looping")
        val intent = WhatsAppStickerIntents.buildEnableStickerPackIntent(context, payload)
        assertEquals("com.whatsapp.intent.action.ENABLE_STICKER_PACK", intent.action)
    }

    @Test
    fun `verify ContentProvider background crash protection against malformed URIs, corrupted JSON, and missing files`() {
        val providerController = Robolectric.buildContentProvider(StickerContentProvider::class.java)
            .create(BuildConfig.CONTENT_PROVIDER_AUTHORITY)
        val provider = providerController.get()

        val unknownUri = Uri.parse("content://${BuildConfig.CONTENT_PROVIDER_AUTHORITY}/unknown_endpoint/xyz")
        provider.query(unknownUri, null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertEquals(0, cursor.count)
        }

        assertNull(provider.getType(unknownUri))

        val contentsFile = StickerStorageManager.getContentsJsonFile(context)
        contentsFile.parentFile?.mkdirs()
        contentsFile.writeText("{corrupted_json_after_reboot")

        provider.query(StickerContentProvider.buildMetadataUri(), null, null, null, null).use { cursor ->
            assertNotNull(cursor)
        }

        var caughtFnf = false
        try {
            provider.openFile(
                StickerContentProvider.buildStickerAssetUri("..invalid..", "missing.webp"),
                "r",
            )
        } catch (_: FileNotFoundException) {
            caughtFnf = true
        }
        assertTrue(caughtFnf)
    }
}

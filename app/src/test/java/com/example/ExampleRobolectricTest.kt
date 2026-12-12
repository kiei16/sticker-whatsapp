package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.StickerDatabase
import com.example.data.processor.StickerCanvasRenderer
import com.example.data.processor.StickerTextLayer
import com.example.data.processor.TextOutlineMode
import com.example.data.repository.StickerRepository
import com.example.provider.StickerContentProvider
import com.example.provider.WhatsAppStickerIntents
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

    @Test
    fun `verify app name, ML Kit manifest metadata, and exported WhatsApp ContentProvider`() {
        composeTestRule.waitForIdle()
        val appName = context.getString(R.string.app_name)
        assertEquals("StikerKu", appName)
        val subtitle = context.getString(R.string.studio_subtitle)
        assertFalse(subtitle.contains("Offline", ignoreCase = true))

        composeTestRule.onNodeWithText("Studio Stiker Pribadi").assertIsDisplayed()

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
    fun `verify two-stage Crop to Sticker Studio Editor UI journey and Add to WhatsApp unlock`() {
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("create_pack_fab").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("pack_name_input").performTextInput("Stiker Meme Lucu")
        composeTestRule.onNodeWithTag("publisher_name_input").performTextInput("Rina")
        composeTestRule.onNodeWithTag("confirm_pack_dialog_button").performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("add_to_whatsapp_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("add_to_whatsapp_button").assertIsNotEnabled()

        // Create 3 stickers going through Step 1 (Crop) -> Step 2 (Sticker Studio Editor)
        repeat(3) { idx ->
            composeTestRule.onNodeWithTag("quick_preset_$idx").performClick()

            // Stage 1: CropEditorScreen
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodesWithTag("proceed_to_sticker_editor_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("rotate_90_button").performClick()
            composeTestRule.onNodeWithTag("proceed_to_sticker_editor_button").performClick()

            // Stage 2: StickerStudioEditorScreen
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodesWithTag("save_final_sticker_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("auto_remove_bg_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("manual_eraser_switch").performClick()

            // Switch to Meme Text tab and customize text + color + outline
            composeTestRule.onNodeWithTag("tab_text_tool").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("meme_text_input").performTextClearance()
            composeTestRule.onNodeWithTag("meme_text_input").performTextInput("MEME #${idx + 1}")

            // Save final composite transparent 512x512 WebP sticker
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
    fun `verify manual eraser transparency, outlined meme text composite, 512x512 WebP under 100KB, and ContentProvider`() = runBlocking {
        Robolectric.setupContentProvider(
            StickerContentProvider::class.java,
            BuildConfig.CONTENT_PROVIDER_AUTHORITY,
        )

        // Verify smart outline contrast for light vs dark text colors
        assertEquals(
            Color.WHITE,
            StickerCanvasRenderer.resolveOutlineColor(Color.BLACK, TextOutlineMode.AUTO_CONTRAST),
        )
        assertEquals(
            Color.parseColor("#111615"),
            StickerCanvasRenderer.resolveOutlineColor(Color.YELLOW, TextOutlineMode.AUTO_CONTRAST),
        )

        val pack = repository.createPack(
            name = "Pack Transparan Meme",
            publisher = "Kreator",
        )

        repeat(3) { idx ->
            val base512 = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
                setHasAlpha(true)
                eraseColor(Color.rgb(0, 168, 132))
            }

            // Erase top-left corner (0..80, 0..80) to transparent using manual eraser engine
            StickerCanvasRenderer.eraseStrokeSegment512(
                mutableBitmap512 = base512,
                fromX512 = 10f,
                fromY512 = 10f,
                toX512 = 60f,
                toY512 = 60f,
                brushRadius512 = 30f,
            )
            assertEquals("Erased pixel must have alpha 0", 0, Color.alpha(base512.getPixel(20, 20)))

            val textLayers = listOf(
                StickerTextLayer(
                    id = "layer_$idx",
                    text = "SIAP GRAK!",
                    centerXFraction = 0.5f,
                    centerYFraction = 0.8f,
                    fontSize512 = 60f,
                    fillColorArgb = Color.YELLOW,
                    outlineMode = TextOutlineMode.AUTO_CONTRAST,
                ),
            )

            val saved = repository.saveEditedCompositeStickerToPack(
                packIdentifier = pack.identifier,
                transparentSubject512 = base512,
                textLayers = textLayers,
                emojis = listOf("😂", "🔥"),
            ).getOrThrow()

            assertTrue(saved.file.exists())
            assertTrue(saved.file.name.endsWith(".webp"))
            assertTrue("WebP must be < 100 KB, got ${saved.sizeBytes}", saved.sizeBytes in 1..99_999)

            val decodedWebp = BitmapFactory.decodeFile(saved.file.absolutePath)
            assertNotNull(decodedWebp)
            assertEquals(512, decodedWebp.width)
            assertEquals(512, decodedWebp.height)
            assertEquals(
                "WebP must preserve transparent background alpha == 0",
                0,
                Color.alpha(decodedWebp.getPixel(20, 20)),
            )
        }

        // Verify ContentProvider serves metadata, 96x96 tray icon (<50KB), and .webp stickers
        val resolver = context.contentResolver
        resolver.query(StickerContentProvider.buildMetadataUri(), null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor!!.moveToFirst())
            val iconName = cursor.getString(
                cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_PACK_ICON_IN_QUERY),
            )
            val trayUri = StickerContentProvider.buildStickerAssetUri(pack.identifier, iconName)
            val trayBytes = resolver.openInputStream(trayUri)!!.use { it.readBytes() }
            assertTrue(trayBytes.size in 1..49_999)
            val trayBmp = BitmapFactory.decodeByteArray(trayBytes, 0, trayBytes.size)
            assertEquals(96, trayBmp.width)
            assertEquals(96, trayBmp.height)
        }

        val jsonRaw = resolver.openInputStream(StickerContentProvider.buildContentsJsonUri())!!
            .use { it.readBytes().toString(Charsets.UTF_8) }
        assertTrue(JSONObject(jsonRaw).getJSONArray("sticker_packs").length() >= 1)

        val payload = WhatsAppStickerIntents.createPayload(pack.identifier, "Pack Transparan Meme")
        val intent = WhatsAppStickerIntents.buildEnableStickerPackIntent(context, payload)
        assertEquals("com.whatsapp.intent.action.ENABLE_STICKER_PACK", intent.action)
    }
}

package com.example.ui.screens

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.StickerItemEntity
import com.example.data.local.StickerPackWithStickers
import com.example.data.metadata.StickerStorageManager
import com.example.data.processor.StickerImageProcessor
import com.example.data.repository.StickerRepository
import com.example.provider.WhatsAppIntentPayload
import com.example.provider.WhatsAppStickerIntents
import com.example.provider.WhatsAppTargetApp
import com.example.ui.components.CheckerboardBackground
import com.example.ui.components.ChooseWhatsAppAppDialog
import com.example.ui.components.CreateOrEditPackDialog
import com.example.ui.components.DeletePackConfirmDialog
import com.example.ui.components.WhatsAppContractBottomSheet
import com.example.ui.theme.WhatsAppBrandGreen
import kotlinx.coroutines.launch

private val QUICK_STUDIO_PRESETS = listOf(
    "🔥" to 0,
    "😂" to 1,
    "😎" to 2,
    "🎉" to 3,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PackDetailScreen(
    packWithStickers: StickerPackWithStickers,
    isDecodingMedia: Boolean = false,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onUpdatePackInfo: (name: String, publisher: String) -> Unit,
    onDeletePack: () -> Unit,
    onPickGalleryUri: (android.net.Uri) -> Unit,
    onPickAnimatedMediaUri: (android.net.Uri) -> Unit,
    onOpenQuickPreset: (emoji: String, paletteIndex: Int) -> Unit,
    onDeleteSticker: (StickerItemEntity) -> Unit,
) {
    BackHandler(enabled = !isDecodingMedia) {
        onNavigateBack()
    }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val pack = packWithStickers.pack
    val isAnimatedPack = pack.isAnimatedPack
    val sortedStickers = packWithStickers.sortedStickers
    val count = sortedStickers.size
    val canAddMore = count < StickerRepository.MAX_STICKERS_PER_PACK
    val canExportToWhatsApp = count in StickerRepository.MIN_STICKERS_PER_PACK..StickerRepository.MAX_STICKERS_PER_PACK

    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showContractSheet by remember { mutableStateOf(false) }
    var showWhatsAppChooser by remember { mutableStateOf(false) }
    var dispatchedFallbackPayload by remember { mutableStateOf<WhatsAppIntentPayload?>(null) }

    val fallbackStaticGetContentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            onPickGalleryUri(uri)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onPickGalleryUri(uri)
        }
    }

    val animatedPhotoVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onPickAnimatedMediaUri(uri)
        }
    }

    val animatedOpenDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onPickAnimatedMediaUri(uri)
        }
    }

    val fallbackAnimatedGetContentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            onPickAnimatedMediaUri(uri)
        }
    }

    val launchMediaPickerForPack: () -> Unit = {
        if (isAnimatedPack) {
            try {
                animatedPhotoVideoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                )
            } catch (_: ActivityNotFoundException) {
                try {
                    animatedOpenDocumentLauncher.launch(
                        arrayOf("image/gif", "video/mp4", "video/*"),
                    )
                } catch (_: ActivityNotFoundException) {
                    runCatching { fallbackAnimatedGetContentLauncher.launch("*/*") }
                }
            }
        } else {
            try {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            } catch (_: ActivityNotFoundException) {
                runCatching { fallbackStaticGetContentLauncher.launch("image/*") }
            }
        }
    }

    val msgWhatsAppAdded = stringResource(R.string.msg_whatsapp_added)
    val whatsAppLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(msgWhatsAppAdded)
            }
        } else {
            val validationError = result.data?.getStringExtra(WhatsAppStickerIntents.EXTRA_VALIDATION_ERROR)
            if (!validationError.isNullOrBlank()) {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.msg_whatsapp_error, validationError),
                    )
                }
            }
        }
    }

    val launchWhatsAppWithTarget: (WhatsAppTargetApp?) -> Unit = { target ->
        val payload = WhatsAppStickerIntents.createPayload(
            packId = pack.identifier,
            packName = pack.name,
        )
        val intent = WhatsAppStickerIntents.buildEnableStickerPackIntent(
            context = context,
            payload = payload,
            explicitTarget = target,
        )
        try {
            whatsAppLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            dispatchedFallbackPayload = payload
            showContractSheet = true
        }
    }

    if (showWhatsAppChooser) {
        ChooseWhatsAppAppDialog(
            onDismiss = { showWhatsAppChooser = false },
            onSelectApp = { targetApp ->
                showWhatsAppChooser = false
                launchWhatsAppWithTarget(targetApp)
            },
        )
    }

    if (showEditDialog) {
        CreateOrEditPackDialog(
            initialName = pack.name,
            initialPublisher = pack.publisher,
            initialIsAnimatedPack = pack.isAnimatedPack,
            isEditMode = true,
            onDismiss = { showEditDialog = false },
            onConfirm = { newName, newPublisher, _ ->
                showEditDialog = false
                onUpdatePackInfo(newName, newPublisher)
            },
        )
    }

    if (showDeleteConfirm) {
        DeletePackConfirmDialog(
            packName = pack.name,
            onDismiss = { showDeleteConfirm = false },
            onConfirmDelete = {
                showDeleteConfirm = false
                onDeletePack()
            },
        )
    }

    if (showContractSheet) {
        WhatsAppContractBottomSheet(
            packWithStickers = packWithStickers,
            dispatchedPayload = dispatchedFallbackPayload,
            onDismiss = {
                showContractSheet = false
                dispatchedFallbackPayload = null
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = pack.name,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Surface(
                                shape = CircleShape,
                                color = if (isAnimatedPack) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isAnimatedPack) {
                                            R.string.pack_type_animated_badge
                                        } else {
                                            R.string.pack_type_static_badge
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isAnimatedPack) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.by_author, pack.publisher),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = { if (!isDecodingMedia) onNavigateBack() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("back_from_pack_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            dispatchedFallbackPayload = null
                            showContractSheet = true
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("inspect_provider_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.whatsapp_diagnostics_btn),
                        )
                    }
                    IconButton(
                        onClick = { showEditDialog = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("edit_pack_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.cd_edit_pack),
                        )
                    }
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("delete_pack_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.cd_delete_pack),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                shadowElevation = 10.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = launchMediaPickerForPack,
                        enabled = canAddMore && !isDecodingMedia,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 20.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("pick_gallery_button"),
                    ) {
                        if (isDecodingMedia) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.anim_decoding_media),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        } else {
                            Icon(
                                imageVector = if (isAnimatedPack) {
                                    Icons.Filled.GifBox
                                } else {
                                    Icons.Filled.AddPhotoAlternate
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    !canAddMore -> stringResource(R.string.pack_full_btn)
                                    isAnimatedPack -> stringResource(R.string.add_animated_sticker_btn)
                                    else -> stringResource(R.string.add_sticker_btn)
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val payload = WhatsAppStickerIntents.createPayload(
                                packId = pack.identifier,
                                packName = pack.name,
                            )
                            val installedApps = WhatsAppStickerIntents.detectInstalledWhatsAppApps(
                                context = context,
                                payload = payload,
                            )
                            if (installedApps.size > 1) {
                                showWhatsAppChooser = true
                            } else {
                                launchWhatsAppWithTarget(installedApps.firstOrNull())
                            }
                        },
                        enabled = canExportToWhatsApp && !isDecodingMedia,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WhatsAppBrandGreen,
                            contentColor = Color.White,
                        ),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 24.dp),
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("add_to_whatsapp_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (canExportToWhatsApp) {
                                stringResource(R.string.add_to_whatsapp_btn)
                            } else {
                                stringResource(
                                    R.string.add_to_whatsapp_locked,
                                    (StickerRepository.MIN_STICKERS_PER_PACK - count).coerceAtLeast(1),
                                )
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 112.dp),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 12.dp,
                    bottom = 28.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .widthIn(max = 840.dp)
                    .fillMaxSize()
                    .testTag("pack_stickers_grid"),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PackStatusAndTrayCard(
                        packWithStickers = packWithStickers,
                        canAddMore = canAddMore && !isDecodingMedia,
                        onOpenQuickPreset = onOpenQuickPreset,
                    )
                }

                if (sortedStickers.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyStickersStateCard(
                            isAnimatedPack = isAnimatedPack,
                            isDecodingMedia = isDecodingMedia,
                            onPickMedia = launchMediaPickerForPack,
                        )
                    }
                } else {
                    itemsIndexed(
                        items = sortedStickers,
                        key = { _, item -> item.id },
                    ) { index, sticker ->
                        StickerGridTile(
                            packIdentifier = pack.identifier,
                            isAnimatedPack = isAnimatedPack,
                            sticker = sticker,
                            index = index,
                            isFirstTraySource = index == 0,
                            onDelete = { onDeleteSticker(sticker) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PackStatusAndTrayCard(
    packWithStickers: StickerPackWithStickers,
    canAddMore: Boolean,
    onOpenQuickPreset: (emoji: String, paletteIndex: Int) -> Unit,
) {
    val context = LocalContext.current
    val pack = packWithStickers.pack
    val count = packWithStickers.stickers.size
    val progress = (count.toFloat() / StickerRepository.MAX_STICKERS_PER_PACK.toFloat()).coerceIn(0f, 1f)

    val trayFile = remember(pack.identifier, pack.trayImageFile, pack.imageDataVersion) {
        if (pack.trayImageFile.isNotBlank()) {
            StickerStorageManager.getAssetFile(context, pack.identifier, pack.trayImageFile)
        } else {
            null
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    CheckerboardBackground(modifier = Modifier.fillMaxSize(), cellSize = 8.dp)
                    if (trayFile != null && trayFile.exists()) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(trayFile)
                                .memoryCacheKey("detail_tray_${pack.identifier}_${pack.imageDataVersion}")
                                .build(),
                            contentDescription = stringResource(R.string.cd_tray_icon),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.sticker_count_badge, count),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (count >= StickerRepository.MIN_STICKERS_PER_PACK) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Verified,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ready_for_whatsapp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape),
                    )

                    Text(
                        text = if (pack.trayImageFile.isNotBlank() && pack.trayImageSizeBytes > 0L) {
                            stringResource(
                                R.string.tray_icon_auto_badge,
                                StickerImageProcessor.formatFileSize(pack.trayImageSizeBytes),
                            )
                        } else {
                            stringResource(R.string.tray_icon_pending)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (canAddMore) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            if (pack.isAnimatedPack) {
                                R.string.quick_preset_anim_label
                            } else {
                                R.string.quick_preset_static_label
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QUICK_STUDIO_PRESETS.forEach { (emoji, paletteIdx) ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onOpenQuickPreset(emoji, paletteIdx) }
                                    .testTag("quick_preset_$paletteIdx"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = emoji,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStickersStateCard(
    isAnimatedPack: Boolean,
    isDecodingMedia: Boolean,
    onPickMedia: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.pack_empty_stickers_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(
                    if (isAnimatedPack) {
                        R.string.pack_empty_animated_body
                    } else {
                        R.string.pack_empty_stickers_body
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onPickMedia,
                enabled = !isDecodingMedia,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("empty_pick_gallery_button"),
            ) {
                Icon(
                    imageVector = if (isAnimatedPack) {
                        Icons.Filled.GifBox
                    } else {
                        Icons.Filled.AddPhotoAlternate
                    },
                    contentDescription = null,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    stringResource(
                        if (isAnimatedPack) {
                            R.string.add_animated_sticker_btn
                        } else {
                            R.string.add_sticker_btn
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun StickerGridTile(
    packIdentifier: String,
    isAnimatedPack: Boolean,
    sticker: StickerItemEntity,
    index: Int,
    isFirstTraySource: Boolean,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val stickerFile = remember(packIdentifier, sticker.fileName) {
        StickerStorageManager.getAssetFile(context, packIdentifier, sticker.fileName)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isFirstTraySource) 1.5.dp else 1.dp,
            color = if (isFirstTraySource) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.92f)
            .testTag("sticker_tile_${sticker.id}"),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            CheckerboardBackground(
                modifier = Modifier.fillMaxSize(),
                cellSize = 10.dp,
            )

            if (stickerFile != null) {
                StickerThumbnailImage(
                    stickerFile = stickerFile,
                    isAnimatedPack = isAnimatedPack,
                    contentDescription = stringResource(R.string.cd_sticker_item, index + 1),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                )
            }

            if (isFirstTraySource) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.tile_tray_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            } else if (isAnimatedPack) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.tile_loop_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .testTag("delete_sticker_${sticker.id}"),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_delete_sticker),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
                shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = sticker.emojis.replace(",", ""),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                    Text(
                        text = StickerImageProcessor.formatFileSize(sticker.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                    )
                }
            }
        }
    }
}

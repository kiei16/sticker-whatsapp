package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.AnimatedStickerEditorScreen
import com.example.ui.screens.CropEditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PackDetailScreen
import com.example.ui.screens.StickerStudioEditorScreen
import com.example.ui.screens.VideoTrimmerScreen
import com.example.ui.theme.StikerKuTheme
import com.example.ui.viewmodel.StickerMakerViewModel
import com.example.ui.viewmodel.UiToastEvent

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StikerKuTheme {
                StikerKuApp()
            }
        }
    }
}

private sealed interface ActiveScreenKey {
    data object Home : ActiveScreenKey
    data class PackDetail(val packId: String) : ActiveScreenKey
    data class CropEditor(val packId: String) : ActiveScreenKey
    data class StickerStudioEditor(val packId: String) : ActiveScreenKey
    data class VideoTrimmer(val packId: String) : ActiveScreenKey
    data class AnimatedStickerEditor(val packId: String) : ActiveScreenKey
}

@Composable
fun StikerKuApp(
    viewModel: StickerMakerViewModel = viewModel(
        factory = StickerMakerViewModel.Factory(LocalContext.current),
    ),
) {
    val context = LocalContext.current
    val packs by viewModel.packs.collectAsStateWithLifecycle()
    val selectedPackId by viewModel.selectedPackId.collectAsStateWithLifecycle()
    val cropSession by viewModel.cropSession.collectAsStateWithLifecycle()
    val studioEditorSession by viewModel.studioEditorSession.collectAsStateWithLifecycle()
    val videoTrimmerSession by viewModel.videoTrimmerSession.collectAsStateWithLifecycle()
    val animatedEditorSession by viewModel.animatedEditorSession.collectAsStateWithLifecycle()
    val isDecodingAnimatedMedia by viewModel.isDecodingAnimatedMedia.collectAsStateWithLifecycle()
    val isExtractingTrimmedFrames by viewModel.isExtractingTrimmedFrames.collectAsStateWithLifecycle()
    val isRemovingBackground by viewModel.isRemovingBackground.collectAsStateWithLifecycle()
    val isSavingSticker by viewModel.isSavingSticker.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is UiToastEvent.ResourceMessage -> {
                    val message = if (event.formatArgs.isEmpty()) {
                        context.getString(event.resId)
                    } else {
                        context.getString(event.resId, *event.formatArgs.toTypedArray())
                    }
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
    }

    val selectedPack = remember(packs, selectedPackId) {
        selectedPackId?.let { id -> packs.firstOrNull { it.pack.identifier == id } }
    }

    val screenKey: ActiveScreenKey = when {
        animatedEditorSession != null -> ActiveScreenKey.AnimatedStickerEditor(animatedEditorSession!!.packIdentifier)
        videoTrimmerSession != null -> ActiveScreenKey.VideoTrimmer(videoTrimmerSession!!.packIdentifier)
        studioEditorSession != null -> ActiveScreenKey.StickerStudioEditor(studioEditorSession!!.packIdentifier)
        cropSession != null -> ActiveScreenKey.CropEditor(cropSession!!.packIdentifier)
        selectedPack != null -> ActiveScreenKey.PackDetail(selectedPack.pack.identifier)
        else -> ActiveScreenKey.Home
    }

    AnimatedContent(
        targetState = screenKey,
        transitionSpec = {
            fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(180))
        },
        label = "screen_transition",
    ) { activeKey ->
        when (activeKey) {
            is ActiveScreenKey.AnimatedStickerEditor -> {
                val activeAnim = animatedEditorSession
                if (activeAnim != null) {
                    AnimatedStickerEditorScreen(
                        frames = activeAnim.frames,
                        isSavingSticker = isSavingSticker,
                        snackbarHostState = snackbarHostState,
                        onCancel = viewModel::cancelAnimatedSession,
                        onSaveAnimatedSticker = viewModel::saveAnimatedSticker,
                    )
                }
            }
            is ActiveScreenKey.VideoTrimmer -> {
                val activeTrimmer = videoTrimmerSession
                if (activeTrimmer != null) {
                    VideoTrimmerScreen(
                        session = activeTrimmer,
                        isExtractingFrames = isExtractingTrimmedFrames,
                        snackbarHostState = snackbarHostState,
                        onCancel = viewModel::cancelVideoTrimmerSession,
                        onConfirmTrimRange = viewModel::confirmVideoTrimRange,
                    )
                }
            }
            is ActiveScreenKey.StickerStudioEditor -> {
                val activeEditor = studioEditorSession
                if (activeEditor != null) {
                    StickerStudioEditorScreen(
                        initialCropped512 = activeEditor.croppedBitmap512,
                        isRemovingBackground = isRemovingBackground,
                        isSavingSticker = isSavingSticker,
                        snackbarHostState = snackbarHostState,
                        onBackToCrop = viewModel::returnToCropFromStudioEditor,
                        onRequestAutoRemoveBackground = viewModel::runAutomaticBackgroundRemoval,
                        onSaveFinalSticker = viewModel::saveFinalStudioSticker,
                    )
                }
            }
            is ActiveScreenKey.CropEditor -> {
                val activeSession = cropSession
                if (activeSession != null) {
                    CropEditorScreen(
                        sourceBitmap = activeSession.bitmap,
                        onCancel = viewModel::cancelCropSession,
                        onProceedToStickerEditor = viewModel::proceedFromCropToStudioEditor,
                    )
                }
            }
            is ActiveScreenKey.PackDetail -> {
                val packToDisplay = packs.firstOrNull { it.pack.identifier == activeKey.packId }
                if (packToDisplay != null) {
                    PackDetailScreen(
                        packWithStickers = packToDisplay,
                        isDecodingMedia = isDecodingAnimatedMedia,
                        snackbarHostState = snackbarHostState,
                        onNavigateBack = viewModel::closePackDetail,
                        onUpdatePackInfo = { newName, newPublisher ->
                            viewModel.updatePackInfo(packToDisplay.pack.identifier, newName, newPublisher)
                        },
                        onDeletePack = {
                            viewModel.deletePack(packToDisplay.pack.identifier)
                        },
                        onPickGalleryUri = { uri ->
                            viewModel.startCropFromGalleryUri(packToDisplay.pack.identifier, uri)
                        },
                        onPickAnimatedMediaUri = { uri ->
                            viewModel.startAnimatedEditorFromUri(packToDisplay.pack.identifier, uri)
                        },
                        onOpenQuickPreset = { emoji, paletteIdx ->
                            viewModel.startStudioPresetForPack(
                                packIdentifier = packToDisplay.pack.identifier,
                                emoji = emoji,
                                paletteIndex = paletteIdx,
                            )
                        },
                        onDeleteSticker = { sticker ->
                            viewModel.deleteSticker(packToDisplay.pack.identifier, sticker)
                        },
                    )
                }
            }
            ActiveScreenKey.Home -> {
                HomeScreen(
                    packs = packs,
                    snackbarHostState = snackbarHostState,
                    onCreatePack = viewModel::createNewPack,
                    onOpenPack = viewModel::selectPack,
                )
            }
        }
    }
}

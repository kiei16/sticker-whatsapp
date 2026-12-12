package com.example.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.local.StickerDatabase
import com.example.data.local.StickerItemEntity
import com.example.data.local.StickerPackWithStickers
import com.example.data.processor.AnimatedStickerFrame
import com.example.data.processor.AnimatedWebpProcessor
import com.example.data.processor.BackgroundSegmentationEngine
import com.example.data.processor.SegmentationOutcome
import com.example.data.processor.StickerEditSpec
import com.example.data.processor.StickerImageProcessor
import com.example.data.processor.StickerTextLayer
import com.example.data.processor.VideoTrimmerProcessor
import com.example.data.processor.VideoTrimmerSessionData
import com.example.data.repository.StickerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CropSessionState(
    val packIdentifier: String,
    val bitmap: Bitmap,
)

data class StudioEditorSessionState(
    val packIdentifier: String,
    val croppedBitmap512: Bitmap,
)

data class AnimatedEditorSessionState(
    val packIdentifier: String,
    val frames: List<AnimatedStickerFrame>,
    val fromVideoTrimmer: Boolean = false,
)

sealed interface UiToastEvent {
    data class ResourceMessage(
        val resId: Int,
        val formatArgs: List<Any> = emptyList(),
    ) : UiToastEvent
}

class StickerMakerViewModel(
    private val appContext: Context,
    private val repository: StickerRepository,
) : ViewModel() {

    val packs: StateFlow<List<StickerPackWithStickers>> = repository.allPacksFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _selectedPackId = MutableStateFlow<String?>(null)
    val selectedPackId: StateFlow<String?> = _selectedPackId.asStateFlow()

    private val _cropSession = MutableStateFlow<CropSessionState?>(null)
    val cropSession: StateFlow<CropSessionState?> = _cropSession.asStateFlow()

    private val _studioEditorSession = MutableStateFlow<StudioEditorSessionState?>(null)
    val studioEditorSession: StateFlow<StudioEditorSessionState?> = _studioEditorSession.asStateFlow()

    private val _videoTrimmerSession = MutableStateFlow<VideoTrimmerSessionData?>(null)
    val videoTrimmerSession: StateFlow<VideoTrimmerSessionData?> = _videoTrimmerSession.asStateFlow()

    private val _animatedEditorSession = MutableStateFlow<AnimatedEditorSessionState?>(null)
    val animatedEditorSession: StateFlow<AnimatedEditorSessionState?> = _animatedEditorSession.asStateFlow()

    private val _isDecodingAnimatedMedia = MutableStateFlow(false)
    val isDecodingAnimatedMedia: StateFlow<Boolean> = _isDecodingAnimatedMedia.asStateFlow()

    private val _isExtractingTrimmedFrames = MutableStateFlow(false)
    val isExtractingTrimmedFrames: StateFlow<Boolean> = _isExtractingTrimmedFrames.asStateFlow()

    private val _isRemovingBackground = MutableStateFlow(false)
    val isRemovingBackground: StateFlow<Boolean> = _isRemovingBackground.asStateFlow()

    private val _isSavingSticker = MutableStateFlow(false)
    val isSavingSticker: StateFlow<Boolean> = _isSavingSticker.asStateFlow()

    private val _events = MutableSharedFlow<UiToastEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<UiToastEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            runCatching { repository.syncContentsJson() }
        }
    }

    fun selectPack(packIdentifier: String) {
        _selectedPackId.value = packIdentifier
    }

    fun closePackDetail() {
        _selectedPackId.value = null
    }

    fun createNewPack(
        name: String,
        publisher: String,
        isAnimatedPack: Boolean = false,
    ) {
        val cleanName = name.trim()
        val cleanPublisher = publisher.trim()
        if (cleanName.isEmpty() || cleanPublisher.isEmpty()) return

        viewModelScope.launch {
            runCatching {
                repository.createPack(
                    name = cleanName,
                    publisher = cleanPublisher,
                    isAnimatedPack = isAnimatedPack,
                )
            }.onSuccess { created ->
                _selectedPackId.value = created.identifier
                _events.emit(
                    UiToastEvent.ResourceMessage(
                        resId = R.string.msg_pack_created,
                        formatArgs = listOf(created.name),
                    ),
                )
            }
        }
    }

    fun updatePackInfo(
        packIdentifier: String,
        newName: String,
        newPublisher: String,
    ) {
        val cleanName = newName.trim()
        val cleanPublisher = newPublisher.trim()
        if (cleanName.isEmpty() || cleanPublisher.isEmpty()) return

        viewModelScope.launch {
            runCatching {
                repository.updatePackMetadata(packIdentifier, cleanName, cleanPublisher)
            }
        }
    }

    fun deletePack(packIdentifier: String) {
        viewModelScope.launch {
            if (_selectedPackId.value == packIdentifier) {
                _selectedPackId.value = null
            }
            runCatching {
                repository.deletePack(packIdentifier)
            }.onSuccess {
                _events.emit(UiToastEvent.ResourceMessage(R.string.msg_pack_deleted))
            }
        }
    }

    fun startCropFromGalleryUri(
        packIdentifier: String,
        uri: Uri,
    ) {
        viewModelScope.launch {
            val currentPack = packs.value.firstOrNull { it.pack.identifier == packIdentifier }
            if (currentPack != null && currentPack.stickers.size >= StickerRepository.MAX_STICKERS_PER_PACK) {
                _events.emit(UiToastEvent.ResourceMessage(R.string.msg_max_stickers_reached))
                return@launch
            }
            if (currentPack?.pack?.isAnimatedPack == true) {
                startAnimatedEditorFromUri(packIdentifier, uri)
                return@launch
            }

            val decoded = runCatching {
                StickerImageProcessor.decodeSampledBitmapFromUri(appContext, uri)
            }.getOrNull()

            if (decoded == null) {
                _events.emit(UiToastEvent.ResourceMessage(R.string.msg_image_load_error))
            } else {
                _videoTrimmerSession.value = null
                _animatedEditorSession.value = null
                _studioEditorSession.value = null
                _cropSession.value = CropSessionState(
                    packIdentifier = packIdentifier,
                    bitmap = decoded,
                )
            }
        }
    }

    /**
     * Routes video (.mp4) files to VideoTrimmerScreen first so the user can trim a clip <= 5.0 seconds,
     * while routing .gif files directly to AnimatedStickerEditorScreen.
     */
    fun startAnimatedEditorFromUri(
        packIdentifier: String,
        uri: Uri,
    ) {
        if (_isDecodingAnimatedMedia.value) return
        viewModelScope.launch {
            val currentPack = packs.value.firstOrNull { it.pack.identifier == packIdentifier }
            if (currentPack != null && currentPack.stickers.size >= StickerRepository.MAX_STICKERS_PER_PACK) {
                _events.emit(UiToastEvent.ResourceMessage(R.string.msg_max_stickers_reached))
                return@launch
            }

            _isDecodingAnimatedMedia.value = true
            try {
                val isVideo = runCatching {
                    VideoTrimmerProcessor.isVideoUri(appContext, uri)
                }.getOrDefault(false)

                if (isVideo) {
                    val trimmerSession = runCatching {
                        VideoTrimmerProcessor.inspectVideoForTrimmer(
                            context = appContext,
                            packIdentifier = packIdentifier,
                            uri = uri,
                        )
                    }.getOrNull()

                    if (trimmerSession != null) {
                        _cropSession.value = null
                        _studioEditorSession.value = null
                        _animatedEditorSession.value = null
                        _videoTrimmerSession.value = trimmerSession
                        return@launch
                    }
                }

                // GIF (or non-seekable animated stream fallback)
                val extractedFrames = runCatching {
                    AnimatedWebpProcessor.extractFramesFromUri(appContext, uri)
                }.getOrNull()

                if (extractedFrames.isNullOrEmpty()) {
                    _events.emit(UiToastEvent.ResourceMessage(R.string.msg_anim_media_load_error))
                } else {
                    _cropSession.value = null
                    _studioEditorSession.value = null
                    _videoTrimmerSession.value = null
                    _animatedEditorSession.value = AnimatedEditorSessionState(
                        packIdentifier = packIdentifier,
                        frames = extractedFrames,
                        fromVideoTrimmer = false,
                    )
                }
            } finally {
                _isDecodingAnimatedMedia.value = false
            }
        }
    }

    fun openVideoTrimmerSession(sessionData: VideoTrimmerSessionData) {
        _cropSession.value = null
        _studioEditorSession.value = null
        _animatedEditorSession.value = null
        _videoTrimmerSession.value = sessionData
    }

    fun cancelVideoTrimmerSession() {
        _animatedEditorSession.value = null
        _videoTrimmerSession.value = null
    }

    fun confirmVideoTrimRange(
        startMs: Long,
        endMs: Long,
    ) {
        val trimmer = _videoTrimmerSession.value ?: return
        if (_isExtractingTrimmedFrames.value) return

        viewModelScope.launch {
            _isExtractingTrimmedFrames.value = true
            try {
                val extractedFrames = runCatching {
                    VideoTrimmerProcessor.extractTrimmedVideoFrames(
                        context = appContext,
                        uri = trimmer.videoUri,
                        startMs = startMs,
                        endMs = endMs,
                    )
                }.getOrNull()

                if (extractedFrames.isNullOrEmpty()) {
                    _events.emit(UiToastEvent.ResourceMessage(R.string.msg_anim_media_load_error))
                } else {
                    _animatedEditorSession.value = AnimatedEditorSessionState(
                        packIdentifier = trimmer.packIdentifier,
                        frames = extractedFrames,
                        fromVideoTrimmer = true,
                    )
                }
            } finally {
                _isExtractingTrimmedFrames.value = false
            }
        }
    }

    fun startStudioPresetForPack(
        packIdentifier: String,
        emoji: String,
        paletteIndex: Int,
    ) {
        val currentPack = packs.value.firstOrNull { it.pack.identifier == packIdentifier }
        if (currentPack != null && currentPack.stickers.size >= StickerRepository.MAX_STICKERS_PER_PACK) {
            viewModelScope.launch {
                _events.emit(UiToastEvent.ResourceMessage(R.string.msg_max_stickers_reached))
            }
            return
        }

        if (currentPack?.pack?.isAnimatedPack == true) {
            viewModelScope.launch {
                val frames = withContext(Dispatchers.Default) {
                    AnimatedWebpProcessor.createAnimatedStudioPresetFrames(
                        emojiCenter = emoji,
                        paletteIndex = paletteIndex,
                    )
                }
                _cropSession.value = null
                _studioEditorSession.value = null
                _videoTrimmerSession.value = null
                _animatedEditorSession.value = AnimatedEditorSessionState(
                    packIdentifier = packIdentifier,
                    frames = frames,
                    fromVideoTrimmer = false,
                )
            }
        } else {
            runCatching {
                StickerImageProcessor.createStudioPresetBitmap(emoji, paletteIndex)
            }.onSuccess { presetBitmap ->
                _videoTrimmerSession.value = null
                _animatedEditorSession.value = null
                _studioEditorSession.value = null
                _cropSession.value = CropSessionState(
                    packIdentifier = packIdentifier,
                    bitmap = presetBitmap,
                )
            }
        }
    }

    fun cancelCropSession() {
        _studioEditorSession.value = null
        _cropSession.value = null
    }

    fun cancelAnimatedSession() {
        val current = _animatedEditorSession.value
        _animatedEditorSession.value = null
        if (current?.fromVideoTrimmer != true) {
            _videoTrimmerSession.value = null
        }
    }

    fun proceedFromCropToStudioEditor(cropSpec: StickerEditSpec) {
        val activeCrop = _cropSession.value ?: return
        viewModelScope.launch {
            val cropped512 = withContext(Dispatchers.Default) {
                StickerImageProcessor.renderSquareStickerBitmap(
                    source = activeCrop.bitmap,
                    spec = cropSpec.copy(addWhiteBorder = false, captionText = ""),
                )
            }
            _studioEditorSession.value = StudioEditorSessionState(
                packIdentifier = activeCrop.packIdentifier,
                croppedBitmap512 = cropped512,
            )
        }
    }

    fun returnToCropFromStudioEditor() {
        _studioEditorSession.value = null
    }

    fun runAutomaticBackgroundRemoval(
        currentBitmap512: Bitmap,
        onCutoutReady: (Bitmap) -> Unit,
    ) {
        if (_isRemovingBackground.value) return
        viewModelScope.launch {
            _isRemovingBackground.value = true
            try {
                when (
                    val outcome = BackgroundSegmentationEngine.removeBackgroundAutomatically(
                        context = appContext,
                        source512 = currentBitmap512,
                    )
                ) {
                    is SegmentationOutcome.Success -> {
                        onCutoutReady(outcome.transparentBitmap512)
                        _events.emit(UiToastEvent.ResourceMessage(R.string.msg_bg_removed_success))
                    }
                    SegmentationOutcome.ModelDownloading -> {
                        _events.emit(UiToastEvent.ResourceMessage(R.string.msg_bg_model_downloading))
                    }
                    is SegmentationOutcome.Failed -> {
                        _events.emit(UiToastEvent.ResourceMessage(R.string.msg_bg_remove_failed))
                    }
                }
            } finally {
                _isRemovingBackground.value = false
            }
        }
    }

    fun saveFinalStudioSticker(
        transparentSubject512: Bitmap,
        textLayers: List<StickerTextLayer>,
        emojis: List<String>,
    ) {
        val editorSession = _studioEditorSession.value ?: return
        if (_isSavingSticker.value) return

        viewModelScope.launch {
            _isSavingSticker.value = true
            try {
                val result = runCatching {
                    repository.saveEditedCompositeStickerToPack(
                        packIdentifier = editorSession.packIdentifier,
                        transparentSubject512 = transparentSubject512,
                        textLayers = textLayers,
                        emojis = emojis,
                    ).getOrThrow()
                }
                result.onSuccess { processed ->
                    _studioEditorSession.value = null
                    _cropSession.value = null
                    _events.emit(
                        UiToastEvent.ResourceMessage(
                            resId = R.string.msg_sticker_saved,
                            formatArgs = listOf(StickerImageProcessor.formatFileSize(processed.sizeBytes)),
                        ),
                    )
                }.onFailure { error ->
                    val errRes = if (error is IllegalStateException) {
                        R.string.msg_max_stickers_reached
                    } else {
                        R.string.msg_sticker_save_error
                    }
                    _events.emit(UiToastEvent.ResourceMessage(errRes))
                }
            } finally {
                _isSavingSticker.value = false
            }
        }
    }

    fun saveAnimatedSticker(
        rotationDegrees: Int,
        zoomScale: Float,
        offsetXFraction: Float,
        offsetYFraction: Float,
        textLayers: List<StickerTextLayer>,
        emojis: List<String>,
    ) {
        val animSession = _animatedEditorSession.value ?: return
        if (_isSavingSticker.value) return

        viewModelScope.launch {
            _isSavingSticker.value = true
            try {
                val result = runCatching {
                    repository.saveAnimatedStickerToPack(
                        packIdentifier = animSession.packIdentifier,
                        rawFrames = animSession.frames,
                        rotationDegrees = rotationDegrees,
                        zoomScale = zoomScale,
                        offsetXFraction = offsetXFraction,
                        offsetYFraction = offsetYFraction,
                        textLayers = textLayers,
                        emojis = emojis,
                    ).getOrThrow()
                }
                result.onSuccess { stats ->
                    _animatedEditorSession.value = null
                    _videoTrimmerSession.value = null
                    _events.emit(
                        UiToastEvent.ResourceMessage(
                            resId = R.string.msg_anim_sticker_saved,
                            formatArgs = listOf(
                                StickerImageProcessor.formatFileSize(stats.sizeBytes),
                                stats.frameCount,
                            ),
                        ),
                    )
                }.onFailure { error ->
                    val errRes = if (error is IllegalStateException) {
                        R.string.msg_max_stickers_reached
                    } else {
                        R.string.msg_sticker_save_error
                    }
                    _events.emit(UiToastEvent.ResourceMessage(errRes))
                }
            } finally {
                _isSavingSticker.value = false
            }
        }
    }

    fun deleteSticker(
        packIdentifier: String,
        sticker: StickerItemEntity,
    ) {
        viewModelScope.launch {
            runCatching {
                repository.deleteSticker(packIdentifier, sticker)
            }.onSuccess {
                _events.emit(UiToastEvent.ResourceMessage(R.string.msg_sticker_deleted))
            }
        }
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val appCtx = context.applicationContext
            val db = StickerDatabase.getInstance(appCtx)
            val repository = StickerRepository(appCtx, db.stickerDao())
            return StickerMakerViewModel(appCtx, repository) as T
        }
    }
}

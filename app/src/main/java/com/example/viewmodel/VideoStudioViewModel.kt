package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.media.VideoFileExporter
import com.example.model.GeneratedVideoItem
import com.example.model.GenerationUiState
import com.example.model.ModelAvailability
import com.example.model.ModelAvailabilityStatus
import com.example.model.PromptDraft
import com.example.model.VideoGenerationError
import com.example.model.VideoGenerationSettings
import com.example.model.VideoModelId
import com.example.network.GeminiVideoRepository
import com.example.network.GenerationResult
import com.example.prompt.ExamplePromptPreset
import com.example.prompt.PromptEngineer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class VideoStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = GeminiVideoRepository(application.applicationContext)

    private val _promptDraft = MutableStateFlow(PromptDraft())
    val promptDraft: StateFlow<PromptDraft> = _promptDraft.asStateFlow()

    private val _settings = MutableStateFlow(VideoGenerationSettings())
    val settings: StateFlow<VideoGenerationSettings> = _settings.asStateFlow()

    private val _modelAvailability = MutableStateFlow(
        VideoModelId.entries.map {
            ModelAvailability(
                model = it,
                status = ModelAvailabilityStatus.CHECKING,
                statusDetail = "Checking environment availability…"
            )
        }
    )
    val modelAvailability: StateFlow<List<ModelAvailability>> = _modelAvailability.asStateFlow()

    private val _generationState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    val generationState: StateFlow<GenerationUiState> = _generationState.asStateFlow()

    private val _history = MutableStateFlow<List<GeneratedVideoItem>>(emptyList())
    val history: StateFlow<List<GeneratedVideoItem>> = _history.asStateFlow()

    private val _selectedVideo = MutableStateFlow<GeneratedVideoItem?>(null)
    val selectedVideo: StateFlow<GeneratedVideoItem?> = _selectedVideo.asStateFlow()

    private val _refiningFromVideo = MutableStateFlow<GeneratedVideoItem?>(null)
    val refiningFromVideo: StateFlow<GeneratedVideoItem?> = _refiningFromVideo.asStateFlow()

    private val _exportMessage = MutableStateFlow<String?>(null)
    val exportMessage: StateFlow<String?> = _exportMessage.asStateFlow()

    private val _isApiKeyMissing = MutableStateFlow(!repository.isApiKeyConfigured())
    val isApiKeyMissing: StateFlow<Boolean> = _isApiKeyMissing.asStateFlow()

    private var activeGenerationJob: Job? = null

    init {
        refreshModelAvailability()
    }

    fun refreshModelAvailability() {
        viewModelScope.launch {
            _isApiKeyMissing.value = !repository.isApiKeyConfigured()
            _modelAvailability.value = VideoModelId.entries.map {
                ModelAvailability(
                    model = it,
                    status = ModelAvailabilityStatus.CHECKING,
                    statusDetail = "Checking AI Studio environment…"
                )
            }
            _modelAvailability.value = repository.checkModelAvailability()
        }
    }

    fun updateMainScene(text: String) {
        _promptDraft.update { it.copy(mainScene = text) }
    }

    fun updateMotionAction(text: String) {
        _promptDraft.update { it.copy(motionAction = text) }
    }

    fun updateEnvironmentMood(text: String) {
        _promptDraft.update { it.copy(environmentMood = text) }
    }

    fun updateCameraStyle(text: String) {
        _promptDraft.update { it.copy(cameraStyle = text) }
    }

    fun updateAudioDescription(text: String) {
        _promptDraft.update { it.copy(audioDescription = text) }
    }

    fun applyPreset(preset: ExamplePromptPreset) {
        _promptDraft.value = preset.draft
        _refiningFromVideo.value = null
    }

    fun clearPrompt() {
        _promptDraft.value = PromptDraft()
        _refiningFromVideo.value = null
    }

    fun selectModel(model: VideoModelId) {
        _settings.update { current ->
            val clampedDuration = current.durationSeconds.coerceIn(
                model.minDurationSeconds,
                model.maxDurationSeconds
            )
            val validRes = if (current.resolution in model.supportedResolutions) {
                current.resolution
            } else {
                model.supportedResolutions.firstOrNull { it == "720p" }
                    ?: model.supportedResolutions.first()
            }
            val validRatio = if (current.aspectRatio in model.supportedAspectRatios) {
                current.aspectRatio
            } else {
                model.supportedAspectRatios.first()
            }
            current.copy(
                selectedModel = model,
                durationSeconds = clampedDuration,
                resolution = validRes,
                aspectRatio = validRatio
            )
        }
    }

    fun selectAspectRatio(aspectRatio: String) {
        _settings.update { it.copy(aspectRatio = aspectRatio) }
    }

    fun selectDuration(seconds: Int) {
        _settings.update { current ->
            val clamped = seconds.coerceIn(
                current.selectedModel.minDurationSeconds,
                current.selectedModel.maxDurationSeconds
            )
            current.copy(durationSeconds = clamped)
        }
    }

    fun selectResolution(resolution: String) {
        _settings.update { it.copy(resolution = resolution) }
    }

    fun startRefineMode(video: GeneratedVideoItem) {
        _refiningFromVideo.value = video
        // Ensure Gemini Omni 1.2 Flash is selected for multi-turn conversational editing
        selectModel(VideoModelId.GEMINI_OMNI_FLASH)
        _promptDraft.value = PromptDraft(
            mainScene = "",
            motionAction = "",
            environmentMood = "",
            cameraStyle = "",
            audioDescription = ""
        )
    }

    fun clearRefineMode() {
        _refiningFromVideo.value = null
    }

    fun selectHistoryVideo(video: GeneratedVideoItem) {
        _selectedVideo.value = video
        _generationState.value = GenerationUiState.Success(video)
    }

    fun dismissError() {
        if (_generationState.value is GenerationUiState.Error) {
            _generationState.value = _selectedVideo.value?.let { GenerationUiState.Success(it) }
                ?: GenerationUiState.Idle
        }
    }

    fun generateVideo() {
        val draft = _promptDraft.value
        val engineeredPrompt = PromptEngineer.buildFinalPrompt(draft)
        if (engineeredPrompt.isBlank()) {
            _generationState.value = GenerationUiState.Error(
                VideoGenerationError.UnsupportedModelOrParam("Please enter a scene description before generating.")
            )
            return
        }

        activeGenerationJob?.cancel()
        val currentSettings = _settings.value
        val previousInteractionId = _refiningFromVideo.value?.interactionId

        activeGenerationJob = viewModelScope.launch {
            _generationState.value = GenerationUiState.Generating(
                stage = "Engineering cinematic prompt…",
                activeModelName = currentSettings.selectedModel.displayName,
                elapsedSeconds = 0
            )
            try {
                val result = repository.generateVideo(
                    userPrompt = draft.mainScene.trim(),
                    engineeredPrompt = engineeredPrompt,
                    settings = currentSettings,
                    availabilityList = _modelAvailability.value,
                    previousInteractionId = previousInteractionId,
                    onProgress = { stage, modelName, elapsed ->
                        _generationState.value = GenerationUiState.Generating(
                            stage = stage,
                            activeModelName = modelName,
                            elapsedSeconds = elapsed
                        )
                    }
                )
                when (result) {
                    is GenerationResult.Success -> {
                        _selectedVideo.value = result.video
                        _history.update { listOf(result.video) + it }
                        _refiningFromVideo.value = null
                        _generationState.value = GenerationUiState.Success(result.video)
                    }
                    is GenerationResult.Failure -> {
                        _generationState.value = GenerationUiState.Error(result.error)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _generationState.value = GenerationUiState.Error(
                    VideoGenerationError.NetworkOrServer(
                        e.localizedMessage ?: "Unexpected error while generating video."
                    )
                )
            }
        }
    }

    fun cancelGeneration() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _generationState.value = _selectedVideo.value?.let { GenerationUiState.Success(it) }
            ?: GenerationUiState.Idle
    }

    fun downloadVideo(video: GeneratedVideoItem, onNeedDocumentPicker: (String) -> Unit) {
        viewModelScope.launch {
            val fileName = "CinePulse_${video.createdAtMillis}.mp4"
            val result = VideoFileExporter.saveToMediaStoreIfSupported(
                context = getApplication(),
                sourceFile = video.videoFile,
                fileName = fileName
            )
            result.onSuccess { message ->
                if (message != null) {
                    _exportMessage.value = message
                } else {
                    onNeedDocumentPicker(fileName)
                }
            }.onFailure { err ->
                _exportMessage.value = err.localizedMessage ?: "Failed to save MP4."
            }
        }
    }

    fun saveVideoToUri(video: GeneratedVideoItem, targetUri: Uri) {
        viewModelScope.launch {
            val result = VideoFileExporter.copyToUri(
                context = getApplication(),
                sourceFile = video.videoFile,
                targetUri = targetUri
            )
            _exportMessage.value = result.getOrElse {
                it.localizedMessage ?: "Failed to save MP4."
            }
        }
    }

    fun clearExportMessage() {
        _exportMessage.value = null
    }
}

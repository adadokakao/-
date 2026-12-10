package com.example.model

import java.io.File

/**
 * Supported API transport protocols for Google's video generation models.
 * - INTERACTIONS: Used by Gemini Omni Flash (`v1beta/interactions`).
 * - PREDICT_LONG_RUNNING: Used by Veo 3 / Veo 3.1 (`v1beta/models/{id}:predictLongRunning`).
 */
enum class ApiProtocol {
    INTERACTIONS,
    PREDICT_LONG_RUNNING
}

/**
 * Video generation models supported by CinePulse.
 *
 * To add or change the default model:
 * 1. Add an enum entry with its exact Google AI Studio / Gemini API model ID.
 * 2. Specify its supported aspect ratios, resolutions, and clip duration range.
 * 3. Update [DEFAULT_PRIMARY] if you wish to prefer another model by default.
 */
enum class VideoModelId(
    val modelId: String,
    val displayName: String,
    val tagline: String,
    val protocol: ApiProtocol,
    val supportedAspectRatios: List<String>,
    val supportedResolutions: List<String>,
    val minDurationSeconds: Int,
    val maxDurationSeconds: Int,
    val defaultDurationSeconds: Int,
    val supportsConversationalEdit: Boolean
) {
    GEMINI_OMNI_FLASH(
        modelId = "gemini-omni-1.2-flash",
        displayName = "Gemini Omni 1.2 Flash",
        tagline = "Fast · Native audio · Up to 15s · Conversational edit",
        protocol = ApiProtocol.INTERACTIONS,
        supportedAspectRatios = listOf("16:9", "9:16"),
        supportedResolutions = listOf("360p", "720p", "1080p", "4k"),
        minDurationSeconds = 3,
        maxDurationSeconds = 15,
        defaultDurationSeconds = 8,
        supportsConversationalEdit = true
    ),
    VEO_3_1_PREVIEW(
        modelId = "veo-3.1-generate-preview",
        displayName = "Veo 3.1",
        tagline = "Cinematic high-fidelity · Native synchronized audio",
        protocol = ApiProtocol.PREDICT_LONG_RUNNING,
        supportedAspectRatios = listOf("16:9", "9:16"),
        supportedResolutions = listOf("720p", "1080p"),
        minDurationSeconds = 4,
        maxDurationSeconds = 8,
        defaultDurationSeconds = 8,
        supportsConversationalEdit = false
    ),
    VEO_3_1_FAST(
        modelId = "veo-3.1-fast-generate-preview",
        displayName = "Veo 3.1 Fast",
        tagline = "Faster Veo 3.1 variant · Native audio",
        protocol = ApiProtocol.PREDICT_LONG_RUNNING,
        supportedAspectRatios = listOf("16:9", "9:16"),
        supportedResolutions = listOf("720p", "1080p"),
        minDurationSeconds = 4,
        maxDurationSeconds = 8,
        defaultDurationSeconds = 8,
        supportsConversationalEdit = false
    ),
    VEO_3_0(
        modelId = "veo-3.0-generate-001",
        displayName = "Veo 3",
        tagline = "Veo 3 · Synchronized dialogue, SFX & music",
        protocol = ApiProtocol.PREDICT_LONG_RUNNING,
        supportedAspectRatios = listOf("16:9", "9:16"),
        supportedResolutions = listOf("720p", "1080p"),
        minDurationSeconds = 4,
        maxDurationSeconds = 8,
        defaultDurationSeconds = 8,
        supportsConversationalEdit = false
    );

    companion object {
        val DEFAULT_PRIMARY: VideoModelId = GEMINI_OMNI_FLASH
    }
}

enum class ModelAvailabilityStatus {
    CHECKING,
    AVAILABLE,
    UNAVAILABLE,
    UNKNOWN
}

data class ModelAvailability(
    val model: VideoModelId,
    val status: ModelAvailabilityStatus,
    val statusDetail: String
)

data class PromptDraft(
    val mainScene: String = "",
    val motionAction: String = "",
    val environmentMood: String = "",
    val cameraStyle: String = "",
    val audioDescription: String = ""
)

data class VideoGenerationSettings(
    val selectedModel: VideoModelId = VideoModelId.DEFAULT_PRIMARY,
    val aspectRatio: String = "16:9",
    val durationSeconds: Int = VideoModelId.DEFAULT_PRIMARY.defaultDurationSeconds,
    val resolution: String = "720p"
)

data class GeneratedVideoItem(
    val id: String,
    val videoFile: File,
    val userPrompt: String,
    val engineeredPrompt: String,
    val modelId: String,
    val modelDisplayName: String,
    val aspectRatio: String,
    val durationSeconds: Int,
    val resolution: String,
    val interactionId: String? = null,
    val fallbackFromModel: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

sealed interface VideoGenerationError {
    data object MissingApiKey : VideoGenerationError
    data class ContentPolicyViolation(val message: String) : VideoGenerationError
    data class QuotaExceeded(val message: String) : VideoGenerationError
    data class UnsupportedModelOrParam(val message: String) : VideoGenerationError
    data class Timeout(val message: String) : VideoGenerationError
    data class NetworkOrServer(val message: String) : VideoGenerationError
}

sealed interface GenerationUiState {
    data object Idle : GenerationUiState
    data class Generating(
        val stage: String,
        val activeModelName: String,
        val elapsedSeconds: Int
    ) : GenerationUiState
    data class Success(val video: GeneratedVideoItem) : GenerationUiState
    data class Error(val error: VideoGenerationError) : GenerationUiState
}

package com.example.network

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.model.ApiProtocol
import com.example.model.GeneratedVideoItem
import com.example.model.ModelAvailability
import com.example.model.ModelAvailabilityStatus
import com.example.model.VideoGenerationError
import com.example.model.VideoGenerationSettings
import com.example.model.VideoModelId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val TAG = "GeminiVideoRepo"
private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
private const val POLL_INTERVAL_MS = 4_000L
private const val MAX_GENERATION_POLL_MS = 180_000L

sealed interface GenerationResult {
    data class Success(val video: GeneratedVideoItem) : GenerationResult
    data class Failure(val error: VideoGenerationError) : GenerationResult
}

/**
 * Handles model availability discovery and text-to-video generation against the Gemini API.
 *
 * Configuration Notes:
 * - API Key: Provided automatically via `BuildConfig.GEMINI_API_KEY` from the AI Studio Secrets panel
 *   (`.env` / `.env.example`). Never hardcode keys in source files.
 * - Changing the default model: Adjust [VideoModelId.DEFAULT_PRIMARY] or select a model in the UI.
 *   `gemini-omni-1.2-flash` uses the Interactions API (`/v1beta/interactions`) and supports 3-15s
 *   clips, 360p-4k output, native audio, and conversational editing via `previous_interaction_id`.
 *   Veo 3 / Veo 3.1 models (when active in the environment) use `:predictLongRunning`.
 */
class GeminiVideoRepository(
    private val context: Context
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun isApiKeyConfigured(): Boolean {
        val key = BuildConfig.GEMINI_API_KEY.trim()
        return key.isNotEmpty() && key != "MY_GEMINI_API_KEY"
    }

    /**
     * Queries `/v1beta/models` in the current Google AI Studio environment to verify which
     * video generation models (`gemini-omni-1.2-flash`, `veo-3.1-*`, `veo-3.0-*`) are live.
     */
    suspend fun checkModelAvailability(): List<ModelAvailability> = withContext(Dispatchers.IO) {
        if (!isApiKeyConfigured()) {
            return@withContext VideoModelId.entries.map { model ->
                ModelAvailability(
                    model = model,
                    status = ModelAvailabilityStatus.UNKNOWN,
                    statusDetail = "Configure GEMINI_API_KEY in AI Studio Secrets to verify"
                )
            }
        }

        val discoveredIds = mutableSetOf<String>()
        var pageToken: String? = null
        var pagesFetched = 0

        try {
            do {
                val urlBuilder = StringBuilder("$BASE_URL/models?pageSize=100")
                if (!pageToken.isNullOrBlank()) {
                    urlBuilder.append("&pageToken=").append(pageToken)
                }

                val request = Request.Builder()
                    .url(urlBuilder.toString())
                    .header("x-goog-api-key", BuildConfig.GEMINI_API_KEY.trim())
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Model discovery failed (${response.code}): $body")
                        return@withContext VideoModelId.entries.map { model ->
                            ModelAvailability(
                                model = model,
                                status = if (model == VideoModelId.GEMINI_OMNI_FLASH) {
                                    ModelAvailabilityStatus.AVAILABLE
                                } else {
                                    ModelAvailabilityStatus.UNKNOWN
                                },
                                statusDetail = if (model == VideoModelId.GEMINI_OMNI_FLASH) {
                                    "Primary Interactions API model"
                                } else {
                                    "Could not verify (HTTP ${response.code})"
                                }
                            )
                        }
                    }

                    val json = JSONObject(body)
                    val modelsArray = json.optJSONArray("models") ?: JSONArray()
                    for (i in 0 until modelsArray.length()) {
                        val item = modelsArray.optJSONObject(i) ?: continue
                        val rawName = item.optString("name", "")
                        val cleanId = rawName.removePrefix("models/")
                        if (cleanId.isNotBlank()) {
                            discoveredIds.add(cleanId)
                        }
                    }
                    pageToken = json.optString("nextPageToken", "").ifBlank { null }
                    pagesFetched++
                }
            } while (pageToken != null && pagesFetched < 4)

            VideoModelId.entries.map { model ->
                val isFound = discoveredIds.any { id ->
                    id.equals(model.modelId, ignoreCase = true) ||
                        id.startsWith(model.modelId, ignoreCase = true)
                }
                when {
                    isFound -> ModelAvailability(
                        model = model,
                        status = ModelAvailabilityStatus.AVAILABLE,
                        statusDetail = "Verified live in your AI Studio environment"
                    )
                    model == VideoModelId.GEMINI_OMNI_FLASH -> ModelAvailability(
                        model = model,
                        status = ModelAvailabilityStatus.AVAILABLE,
                        statusDetail = "Active via Gemini Interactions API"
                    )
                    else -> ModelAvailability(
                        model = model,
                        status = ModelAvailabilityStatus.UNAVAILABLE,
                        statusDetail = "Not listed in environment (auto-fallback to Gemini Omni 1.2 Flash)"
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Model availability discovery failed", e)
            VideoModelId.entries.map { model ->
                ModelAvailability(
                    model = model,
                    status = if (model == VideoModelId.GEMINI_OMNI_FLASH) {
                        ModelAvailabilityStatus.AVAILABLE
                    } else {
                        ModelAvailabilityStatus.UNKNOWN
                    },
                    statusDetail = "Network unavailable while checking models"
                )
            }
        }
    }

    /**
     * Generates a video with synchronized audio using the selected model, automatically falling
     * back to an available model if the primary model is unavailable or shut down in the environment.
     */
    suspend fun generateVideo(
        userPrompt: String,
        engineeredPrompt: String,
        settings: VideoGenerationSettings,
        availabilityList: List<ModelAvailability>,
        previousInteractionId: String? = null,
        onProgress: (stage: String, activeModelName: String, elapsedSeconds: Int) -> Unit
    ): GenerationResult = withContext(Dispatchers.IO) {
        if (!isApiKeyConfigured()) {
            return@withContext GenerationResult.Failure(VideoGenerationError.MissingApiKey)
        }

        val startTimeMs = System.currentTimeMillis()
        fun elapsedSec(): Int = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt()

        // Check if the chosen model is known unavailable in this AI Studio environment
        val selectedAvailability = availabilityList.firstOrNull { it.model == settings.selectedModel }
        var activeModel = settings.selectedModel
        var fallbackFromModel: String? = null

        if (selectedAvailability?.status == ModelAvailabilityStatus.UNAVAILABLE &&
            activeModel != VideoModelId.GEMINI_OMNI_FLASH
        ) {
            fallbackFromModel = activeModel.displayName
            activeModel = VideoModelId.GEMINI_OMNI_FLASH
            onProgress(
                "${fallbackFromModel} unavailable; switching to ${activeModel.displayName}…",
                activeModel.displayName,
                elapsedSec()
            )
        }

        // Clamp duration and resolution to the active model's supported ranges
        val clampedDuration = settings.durationSeconds.coerceIn(
            activeModel.minDurationSeconds,
            activeModel.maxDurationSeconds
        )
        val safeResolution = if (settings.resolution in activeModel.supportedResolutions) {
            settings.resolution
        } else {
            activeModel.supportedResolutions.firstOrNull { it == "720p" }
                ?: activeModel.supportedResolutions.first()
        }
        val safeAspectRatio = if (settings.aspectRatio in activeModel.supportedAspectRatios) {
            settings.aspectRatio
        } else {
            activeModel.supportedAspectRatios.first()
        }

        val primaryResult = executeForModel(
            model = activeModel,
            userPrompt = userPrompt,
            engineeredPrompt = engineeredPrompt,
            aspectRatio = safeAspectRatio,
            durationSeconds = clampedDuration,
            resolution = safeResolution,
            previousInteractionId = if (activeModel.supportsConversationalEdit) previousInteractionId else null,
            fallbackFromModel = fallbackFromModel,
            startTimeMs = startTimeMs,
            onProgress = onProgress
        )

        // Automatic fallback if a Veo model returned Unsupported/Not Found at request time
        if (primaryResult is GenerationResult.Failure &&
            primaryResult.error is VideoGenerationError.UnsupportedModelOrParam &&
            activeModel != VideoModelId.GEMINI_OMNI_FLASH
        ) {
            val fallbackModel = VideoModelId.GEMINI_OMNI_FLASH
            onProgress(
                "${activeModel.displayName} unsupported here; falling back to ${fallbackModel.displayName}…",
                fallbackModel.displayName,
                elapsedSec()
            )
            val fallbackDuration = settings.durationSeconds.coerceIn(
                fallbackModel.minDurationSeconds,
                fallbackModel.maxDurationSeconds
            )
            val fallbackResolution = if (settings.resolution in fallbackModel.supportedResolutions) {
                settings.resolution
            } else {
                "720p"
            }
            return@withContext executeForModel(
                model = fallbackModel,
                userPrompt = userPrompt,
                engineeredPrompt = engineeredPrompt,
                aspectRatio = safeAspectRatio,
                durationSeconds = fallbackDuration,
                resolution = fallbackResolution,
                previousInteractionId = null,
                fallbackFromModel = activeModel.displayName,
                startTimeMs = startTimeMs,
                onProgress = onProgress
            )
        }

        primaryResult
    }

    private suspend fun executeForModel(
        model: VideoModelId,
        userPrompt: String,
        engineeredPrompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        resolution: String,
        previousInteractionId: String?,
        fallbackFromModel: String?,
        startTimeMs: Long,
        onProgress: (stage: String, activeModelName: String, elapsedSeconds: Int) -> Unit
    ): GenerationResult {
        return when (model.protocol) {
            ApiProtocol.INTERACTIONS -> executeInteractionsGeneration(
                model = model,
                userPrompt = userPrompt,
                engineeredPrompt = engineeredPrompt,
                aspectRatio = aspectRatio,
                durationSeconds = durationSeconds,
                resolution = resolution,
                previousInteractionId = previousInteractionId,
                fallbackFromModel = fallbackFromModel,
                startTimeMs = startTimeMs,
                onProgress = onProgress
            )

            ApiProtocol.PREDICT_LONG_RUNNING -> executeVeoPredictLongRunning(
                model = model,
                userPrompt = userPrompt,
                engineeredPrompt = engineeredPrompt,
                aspectRatio = aspectRatio,
                durationSeconds = durationSeconds,
                resolution = resolution,
                fallbackFromModel = fallbackFromModel,
                startTimeMs = startTimeMs,
                onProgress = onProgress
            )
        }
    }

    /**
     * Calls the Gemini Interactions API (`POST /v1beta/interactions`) for `gemini-omni-1.2-flash`.
     * Handles both immediate synchronous responses and async `background: true` polling.
     */
    private suspend fun executeInteractionsGeneration(
        model: VideoModelId,
        userPrompt: String,
        engineeredPrompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        resolution: String,
        previousInteractionId: String?,
        fallbackFromModel: String?,
        startTimeMs: Long,
        onProgress: (stage: String, activeModelName: String, elapsedSeconds: Int) -> Unit
    ): GenerationResult {
        fun elapsedSec(): Int = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt()

        onProgress("Submitting prompt to ${model.displayName}…", model.displayName, elapsedSec())

        val payload = JSONObject().apply {
            put("model", model.modelId)
            put("input", engineeredPrompt)
            if (!previousInteractionId.isNullOrBlank()) {
                put("previous_interaction_id", previousInteractionId)
            }
            put("response_modalities", JSONArray().apply { put("video") })
            put(
                "response_format",
                JSONObject().apply {
                    put("type", "video")
                    put("duration", "${durationSeconds}s")
                    put("resolution", resolution)
                    put("aspect_ratio", aspectRatio)
                }
            )
            put("background", true)
            put("store", true)
        }

        val initialJson = try {
            val request = Request.Builder()
                .url("$BASE_URL/interactions")
                .header("x-goog-api-key", BuildConfig.GEMINI_API_KEY.trim())
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return GenerationResult.Failure(classifyHttpError(response.code, body))
                }
                JSONObject(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            return GenerationResult.Failure(
                VideoGenerationError.Timeout("Request timed out while contacting ${model.displayName}. Please try again.")
            )
        } catch (e: IOException) {
            return GenerationResult.Failure(
                VideoGenerationError.NetworkOrServer("Network error: ${e.localizedMessage ?: "Unable to reach Gemini API."}")
            )
        } catch (e: Exception) {
            return GenerationResult.Failure(
                VideoGenerationError.NetworkOrServer(e.localizedMessage ?: "Unexpected error during video request.")
            )
        }

        var currentJson = initialJson
        val interactionId = currentJson.optString("id", "").ifBlank { null }

        // Check if interaction is still running in the background and needs polling
        while (isInteractionPending(currentJson)) {
            if (System.currentTimeMillis() - startTimeMs > MAX_GENERATION_POLL_MS) {
                return GenerationResult.Failure(
                    VideoGenerationError.Timeout("Video generation exceeded 3 minutes and timed out.")
                )
            }
            if (interactionId == null) break

            onProgress(
                "Rendering video & synchronized audio (${durationSeconds}s · $resolution)…",
                model.displayName,
                elapsedSec()
            )
            delay(POLL_INTERVAL_MS)

            currentJson = try {
                val pollReq = Request.Builder()
                    .url("$BASE_URL/interactions/$interactionId")
                    .header("x-goog-api-key", BuildConfig.GEMINI_API_KEY.trim())
                    .get()
                    .build()

                httpClient.newCall(pollReq).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return GenerationResult.Failure(classifyHttpError(response.code, body))
                    }
                    JSONObject(body)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                return GenerationResult.Failure(
                    VideoGenerationError.Timeout("Polling timed out while waiting for video render.")
                )
            } catch (e: Exception) {
                return GenerationResult.Failure(
                    VideoGenerationError.NetworkOrServer(e.localizedMessage ?: "Failed while polling interaction status.")
                )
            }
        }

        // Check for interaction-level failure or policy block
        val status = currentJson.optString("status", "").lowercase()
        if (status == "failed" || status == "cancelled" || currentJson.has("error")) {
            val errMsg = currentJson.optJSONObject("error")?.optString("message")
                ?: currentJson.optString("error", currentJson.toString())
            return GenerationResult.Failure(classifyHttpError(400, errMsg))
        }

        onProgress("Decoding MP4 video & audio stream…", model.displayName, elapsedSec())

        val extractedFile = extractAndSaveVideoFromJson(currentJson)
            ?: return GenerationResult.Failure(
                classifyResponseMissingVideo(currentJson)
            )

        return GenerationResult.Success(
            GeneratedVideoItem(
                id = UUID.randomUUID().toString(),
                videoFile = extractedFile,
                userPrompt = userPrompt,
                engineeredPrompt = engineeredPrompt,
                modelId = model.modelId,
                modelDisplayName = model.displayName,
                aspectRatio = aspectRatio,
                durationSeconds = durationSeconds,
                resolution = resolution,
                interactionId = interactionId,
                fallbackFromModel = fallbackFromModel
            )
        )
    }

    /**
     * Calls `:predictLongRunning` for Veo 3 / Veo 3.1 models when available in the environment.
     */
    private suspend fun executeVeoPredictLongRunning(
        model: VideoModelId,
        userPrompt: String,
        engineeredPrompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        resolution: String,
        fallbackFromModel: String?,
        startTimeMs: Long,
        onProgress: (stage: String, activeModelName: String, elapsedSeconds: Int) -> Unit
    ): GenerationResult {
        fun elapsedSec(): Int = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt()

        onProgress("Starting ${model.displayName} render job…", model.displayName, elapsedSec())

        val payload = JSONObject().apply {
            put(
                "instances",
                JSONArray().apply {
                    put(JSONObject().apply { put("prompt", engineeredPrompt) })
                }
            )
            put(
                "parameters",
                JSONObject().apply {
                    put("aspectRatio", aspectRatio)
                    put("durationSeconds", durationSeconds)
                    put("resolution", resolution)
                }
            )
        }

        val initialJson = try {
            val request = Request.Builder()
                .url("$BASE_URL/models/${model.modelId}:predictLongRunning")
                .header("x-goog-api-key", BuildConfig.GEMINI_API_KEY.trim())
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return GenerationResult.Failure(classifyHttpError(response.code, body))
                }
                JSONObject(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            return GenerationResult.Failure(
                VideoGenerationError.Timeout("Request timed out contacting ${model.displayName}.")
            )
        } catch (e: Exception) {
            return GenerationResult.Failure(
                VideoGenerationError.NetworkOrServer(e.localizedMessage ?: "Failed to start Veo generation.")
            )
        }

        val operationName = initialJson.optString("name", "")
        var currentJson = initialJson

        while (!currentJson.optBoolean("done", false)) {
            if (System.currentTimeMillis() - startTimeMs > MAX_GENERATION_POLL_MS) {
                return GenerationResult.Failure(
                    VideoGenerationError.Timeout("Veo video generation timed out after 3 minutes.")
                )
            }
            if (operationName.isBlank()) break

            onProgress(
                "Generating cinematic Veo video & audio…",
                model.displayName,
                elapsedSec()
            )
            delay(POLL_INTERVAL_MS)

            currentJson = try {
                val pollReq = Request.Builder()
                    .url("$BASE_URL/$operationName")
                    .header("x-goog-api-key", BuildConfig.GEMINI_API_KEY.trim())
                    .get()
                    .build()

                httpClient.newCall(pollReq).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return GenerationResult.Failure(classifyHttpError(response.code, body))
                    }
                    JSONObject(body)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                return GenerationResult.Failure(
                    VideoGenerationError.Timeout("Polling timed out while generating Veo video.")
                )
            } catch (e: Exception) {
                return GenerationResult.Failure(
                    VideoGenerationError.NetworkOrServer(e.localizedMessage ?: "Failed while polling Veo operation.")
                )
            }
        }

        if (currentJson.has("error")) {
            return GenerationResult.Failure(
                classifyHttpError(400, currentJson.optJSONObject("error")?.toString().orEmpty())
            )
        }

        onProgress("Decoding MP4 file…", model.displayName, elapsedSec())

        val extractedFile = extractAndSaveVideoFromJson(currentJson)
            ?: return GenerationResult.Failure(classifyResponseMissingVideo(currentJson))

        return GenerationResult.Success(
            GeneratedVideoItem(
                id = UUID.randomUUID().toString(),
                videoFile = extractedFile,
                userPrompt = userPrompt,
                engineeredPrompt = engineeredPrompt,
                modelId = model.modelId,
                modelDisplayName = model.displayName,
                aspectRatio = aspectRatio,
                durationSeconds = durationSeconds,
                resolution = resolution,
                fallbackFromModel = fallbackFromModel
            )
        )
    }

    private fun isInteractionPending(json: JSONObject): Boolean {
        val status = json.optString("status", "").lowercase()
        if (status in setOf("in_progress", "pending", "queued", "running", "processing")) {
            return true
        }
        // If no explicit status, check whether outputs/steps already exist
        return false
    }

    /**
     * Recursively searches JSON objects/arrays for either inline Base64 video bytes (`data` /
     * `bytesBase64Encoded`) or a remote download `uri` / `url`, and writes a playable `.mp4` file
     * into `cacheDir/generated_videos/`.
     */
    private fun extractAndSaveVideoFromJson(root: JSONObject): File? {
        val videoCandidate = findVideoCandidate(root) ?: return null
        val outputDir = File(context.cacheDir, "generated_videos").apply { mkdirs() }
        val targetFile = File(outputDir, "cinepulse_${System.currentTimeMillis()}.mp4")

        videoCandidate.base64Data?.let { b64 ->
            val cleaned = b64.substringAfter("base64,").trim()
            val bytes = Base64.decode(cleaned, Base64.DEFAULT)
            if (bytes.isNotEmpty()) {
                targetFile.writeBytes(bytes)
                return targetFile
            }
        }

        videoCandidate.downloadUri?.let { uri ->
            val req = Request.Builder()
                .url(uri)
                .header("x-goog-api-key", BuildConfig.GEMINI_API_KEY.trim())
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes()
                    if (bytes != null && bytes.isNotEmpty()) {
                        targetFile.writeBytes(bytes)
                        return targetFile
                    }
                } else {
                    Log.e(TAG, "Failed downloading video URI (${resp.code})")
                }
            }
        }

        return null
    }

    private data class VideoCandidate(
        val base64Data: String? = null,
        val downloadUri: String? = null
    )

    private fun findVideoCandidate(node: Any?): VideoCandidate? {
        when (node) {
            is JSONObject -> {
                val type = node.optString("type", "").lowercase()
                val mime = (node.optString("mime_type", "") + node.optString("mimeType", "")).lowercase()
                val data = node.optString("data", "").ifBlank {
                    node.optString("bytesBase64Encoded", "")
                }
                val uri = node.optString("uri", "").ifBlank {
                    node.optString("url", "")
                }

                val looksLikeVideo = type == "video" ||
                    mime.startsWith("video/") ||
                    node.has("bytesBase64Encoded")

                if (looksLikeVideo && data.isNotBlank()) {
                    return VideoCandidate(base64Data = data)
                }
                if (looksLikeVideo && uri.isNotBlank()) {
                    return VideoCandidate(downloadUri = uri)
                }

                // Check nested `video` or `output_video` objects first
                for (priorityKey in listOf("output_video", "video", "outputs", "steps", "response", "generateVideoResponse", "generatedSamples")) {
                    if (node.has(priorityKey)) {
                        findVideoCandidate(node.opt(priorityKey))?.let { return it }
                    }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    findVideoCandidate(node.opt(key))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findVideoCandidate(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun classifyHttpError(code: Int, rawBody: String): VideoGenerationError {
        val lower = rawBody.lowercase()
        val parsedMessage = try {
            val json = JSONObject(rawBody)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: rawBody
        } catch (_: Exception) {
            rawBody
        }

        return when {
            "safety" in lower || "policy" in lower || "prohibited" in lower ||
                "harm_category" in lower || "blocked" in lower || "rai" in lower -> {
                VideoGenerationError.ContentPolicyViolation(
                    "Your prompt violated Google's content safety policies. Please revise any sensitive, violent, or restricted descriptions using neutral language."
                )
            }
            code == 429 || "quota" in lower || "resource_exhausted" in lower || "rate limit" in lower -> {
                VideoGenerationError.QuotaExceeded(
                    "API quota or rate limit exceeded. Wait a moment or check your Google AI Studio billing/quota tier."
                )
            }
            code == 404 || "not found" in lower || "not supported" in lower ||
                "shut down" in lower || "deprecated" in lower ||
                (code == 400 && ("model" in lower || "aspect" in lower || "resolution" in lower || "duration" in lower)) -> {
                VideoGenerationError.UnsupportedModelOrParam(
                    "Unsupported model or parameter: $parsedMessage"
                )
            }
            code == 408 || code == 504 || "deadline" in lower || "timeout" in lower -> {
                VideoGenerationError.Timeout(
                    "Video generation timed out on the server. Try a shorter duration or lower resolution."
                )
            }
            code == 401 || code == 403 || "api key" in lower || "permission" in lower -> {
                VideoGenerationError.NetworkOrServer(
                    "Authentication error (HTTP $code): Verify GEMINI_API_KEY in the AI Studio Secrets panel."
                )
            }
            else -> {
                VideoGenerationError.NetworkOrServer(
                    "Generation failed (HTTP $code): ${parsedMessage.take(220)}"
                )
            }
        }
    }

    private fun classifyResponseMissingVideo(json: JSONObject): VideoGenerationError {
        val raw = json.toString()
        val lower = raw.lowercase()
        if ("safety" in lower || "prohibited" in lower || "blocked" in lower || "policy" in lower) {
            return VideoGenerationError.ContentPolicyViolation(
                "The generated output was blocked by Google's content safety policies. Please adjust your prompt."
            )
        }
        return VideoGenerationError.NetworkOrServer(
            "The model completed without returning playable MP4 video data."
        )
    }
}

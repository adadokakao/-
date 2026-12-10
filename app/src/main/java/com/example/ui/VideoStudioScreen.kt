package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.media.VideoFileExporter
import com.example.model.GeneratedVideoItem
import com.example.model.GenerationUiState
import com.example.ui.components.ApiKeyWarningCard
import com.example.ui.components.GenerationStageCard
import com.example.ui.components.ModelSelectionBottomSheet
import com.example.ui.components.ProductionSettingsCard
import com.example.ui.components.PromptComposerCard
import com.example.ui.components.SessionHistorySection
import com.example.ui.components.StudioTopBar
import com.example.viewmodel.VideoStudioViewModel

@Composable
fun VideoStudioScreen(
    viewModel: VideoStudioViewModel,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit
) {
    val context = LocalContext.current
    val promptDraft by viewModel.promptDraft.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val availabilityList by viewModel.modelAvailability.collectAsStateWithLifecycle()
    val generationState by viewModel.generationState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val selectedVideo by viewModel.selectedVideo.collectAsStateWithLifecycle()
    val refiningFromVideo by viewModel.refiningFromVideo.collectAsStateWithLifecycle()
    val exportMessage by viewModel.exportMessage.collectAsStateWithLifecycle()
    val isApiKeyMissing by viewModel.isApiKeyMissing.collectAsStateWithLifecycle()

    var showModelSheet by remember { mutableStateOf(false) }
    var pendingSaveVideo by remember { mutableStateOf<GeneratedVideoItem?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        val video = pendingSaveVideo
        pendingSaveVideo = null
        if (uri != null && video != null) {
            viewModel.saveVideoToUri(video, uri)
        }
    }

    LaunchedEffect(exportMessage) {
        val msg = exportMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearExportMessage()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            StudioTopBar(
                selectedModel = settings.selectedModel,
                availabilityList = availabilityList,
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenModelSheet = { showModelSheet = true },
                onRefreshModels = { viewModel.refreshModelAvailability() }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isWideScreen = maxWidth >= 840.dp
            val isGenerating = generationState is GenerationUiState.Generating

            if (isWideScreen) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        if (isApiKeyMissing) {
                            item {
                                ApiKeyWarningCard(onRefresh = { viewModel.refreshModelAvailability() })
                            }
                        }
                        item {
                            PromptComposerCard(
                                draft = promptDraft,
                                refiningFromVideo = refiningFromVideo,
                                onMainSceneChange = viewModel::updateMainScene,
                                onMotionChange = viewModel::updateMotionAction,
                                onEnvironmentChange = viewModel::updateEnvironmentMood,
                                onCameraChange = viewModel::updateCameraStyle,
                                onAudioChange = viewModel::updateAudioDescription,
                                onApplyPreset = viewModel::applyPreset,
                                onClearPrompt = viewModel::clearPrompt,
                                onClearRefine = viewModel::clearRefineMode
                            )
                        }
                        item {
                            ProductionSettingsCard(
                                settings = settings,
                                availabilityList = availabilityList,
                                onOpenModelSheet = { showModelSheet = true },
                                onSelectAspectRatio = viewModel::selectAspectRatio,
                                onSelectResolution = viewModel::selectResolution,
                                onSelectDuration = viewModel::selectDuration
                            )
                        }
                        item {
                            GenerateVideoButton(
                                isGenerating = isGenerating,
                                isRefining = refiningFromVideo != null,
                                onClick = viewModel::generateVideo
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1.1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        item {
                            GenerationStageCard(
                                uiState = generationState,
                                onCancelGeneration = viewModel::cancelGeneration,
                                onDismissError = viewModel::dismissError,
                                onRetry = viewModel::generateVideo,
                                onDownloadMp4 = { video ->
                                    viewModel.downloadVideo(video) { suggestedName ->
                                        pendingSaveVideo = video
                                        createDocumentLauncher.launch(suggestedName)
                                    }
                                },
                                onShareMp4 = { video ->
                                    VideoFileExporter.shareVideo(context, video.videoFile)
                                },
                                onRefineScene = viewModel::startRefineMode
                            )
                        }
                        item {
                            SessionHistorySection(
                                history = history,
                                selectedVideoId = selectedVideo?.id,
                                onSelectVideo = viewModel::selectHistoryVideo
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (isApiKeyMissing) {
                        item {
                            ApiKeyWarningCard(onRefresh = { viewModel.refreshModelAvailability() })
                        }
                    }

                    item {
                        GenerationStageCard(
                            uiState = generationState,
                            onCancelGeneration = viewModel::cancelGeneration,
                            onDismissError = viewModel::dismissError,
                            onRetry = viewModel::generateVideo,
                            onDownloadMp4 = { video ->
                                viewModel.downloadVideo(video) { suggestedName ->
                                    pendingSaveVideo = video
                                    createDocumentLauncher.launch(suggestedName)
                                }
                            },
                            onShareMp4 = { video ->
                                VideoFileExporter.shareVideo(context, video.videoFile)
                            },
                            onRefineScene = viewModel::startRefineMode
                        )
                    }

                    item {
                        PromptComposerCard(
                            draft = promptDraft,
                            refiningFromVideo = refiningFromVideo,
                            onMainSceneChange = viewModel::updateMainScene,
                            onMotionChange = viewModel::updateMotionAction,
                            onEnvironmentChange = viewModel::updateEnvironmentMood,
                            onCameraChange = viewModel::updateCameraStyle,
                            onAudioChange = viewModel::updateAudioDescription,
                            onApplyPreset = viewModel::applyPreset,
                            onClearPrompt = viewModel::clearPrompt,
                            onClearRefine = viewModel::clearRefineMode
                        )
                    }

                    item {
                        GenerateVideoButton(
                            isGenerating = isGenerating,
                            isRefining = refiningFromVideo != null,
                            onClick = viewModel::generateVideo
                        )
                    }

                    item {
                        ProductionSettingsCard(
                            settings = settings,
                            availabilityList = availabilityList,
                            onOpenModelSheet = { showModelSheet = true },
                            onSelectAspectRatio = viewModel::selectAspectRatio,
                            onSelectResolution = viewModel::selectResolution,
                            onSelectDuration = viewModel::selectDuration
                        )
                    }

                    item {
                        SessionHistorySection(
                            history = history,
                            selectedVideoId = selectedVideo?.id,
                            onSelectVideo = viewModel::selectHistoryVideo
                        )
                    }

                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    if (showModelSheet) {
        ModelSelectionBottomSheet(
            selectedModel = settings.selectedModel,
            availabilityList = availabilityList,
            onSelectModel = viewModel::selectModel,
            onDismiss = { showModelSheet = false }
        )
    }
}

@Composable
private fun GenerateVideoButton(
    isGenerating: Boolean,
    isRefining: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = !isGenerating,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .minimumInteractiveComponentSize()
            .testTag("generate_video_button")
    ) {
        Icon(
            imageVector = Icons.Filled.MovieFilter,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = when {
                isGenerating -> "Generating Video & Audio…"
                isRefining -> stringResource(R.string.refine_scene_cta)
                else -> stringResource(R.string.generate_video_cta)
            },
            style = MaterialTheme.typography.titleMedium
        )
    }
}

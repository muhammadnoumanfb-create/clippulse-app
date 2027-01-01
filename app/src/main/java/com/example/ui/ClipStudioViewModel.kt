package com.example.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.ClipAiService
import com.example.ai.SeoPostKit
import com.example.auth.GeminiKeyStore
import com.example.data.AiDirectorBlueprint
import com.example.data.AspectRatioOption
import com.example.data.CaptionLanguage
import com.example.data.CaptionStyle
import com.example.data.ClipCountOption
import com.example.data.ClipDurationOption
import com.example.data.ClipRepository
import com.example.data.ExportQualityOption
import com.example.data.GeneratedClip
import com.example.data.RenderFpsOption
import com.example.data.StudioRenderOptions
import com.example.data.UserSettings
import com.example.data.VideoFilterPreset
import com.example.media.AudioTrackExtractor
import com.example.media.ClipExportManager
import com.example.media.FaceMotionTrack
import com.example.media.FaceTrackingAnalyzer
import com.example.media.LinkMetadataFetcher
import com.example.media.SocialPublishPackage
import com.example.media.SocialTarget
import com.example.notifications.ClipNotificationHelper
import com.example.service.ClipGenerationCoordinator
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

private const val TAG = "ClipStudioViewModel"

sealed interface ClipsUiState {
    data object Loading : ClipsUiState
    data class Success(val clips: List<GeneratedClip>) : ClipsUiState
    data class Error(val message: String) : ClipsUiState
}

sealed interface GenerationStatus {
    data object Idle : GenerationStatus
    data class Running(
        val stepIndex: Int,
        val totalSteps: Int,
        val stageLabel: String,
        val detail: String,
        val progress: Float,
        val currentClipIndex: Int = 0,
        val totalClips: Int = 0,
    ) : GenerationStatus {
        val percent: Int
            get() = (progress * 100f).roundToInt().coerceIn(0, 100)
    }

    data class Completed(
        val generatedCount: Int,
        val firstClipId: String?,
        val notified: Boolean,
        val note: String? = null,
    ) : GenerationStatus

    data class Failed(
        val message: String,
        val stageLabel: String = "Clip Generation",
        val technicalDetail: String? = null,
        val failedAtPercent: Int = 0,
    ) : GenerationStatus
}

enum class DiagnosticStatus {
    PASS,
    WARN,
    FAIL,
}

data class DiagnosticCheckResult(
    val title: String,
    val detail: String,
    val status: DiagnosticStatus,
)

class ClipStudioViewModel(
    private val appContext: Context,
    private val repository: ClipRepository,
    private val currentUserId: String,
    private val currentUserDisplayName: String,
    private val aiService: ClipAiService = ClipAiService(),
    private val keyStore: GeminiKeyStore = GeminiKeyStore(appContext),
    private val linkFetcher: LinkMetadataFetcher = LinkMetadataFetcher(),
    private val faceAnalyzer: FaceTrackingAnalyzer = FaceTrackingAnalyzer(),
    private val audioExtractor: AudioTrackExtractor = AudioTrackExtractor(),
    private val exportManager: ClipExportManager = ClipExportManager(appContext),
) : ViewModel() {

    val clipsState: StateFlow<ClipsUiState> = repository.observeClips(currentUserId)
        .map<List<GeneratedClip>, ClipsUiState> { ClipsUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing clips", rootError)
            emit(ClipsUiState.Error(rootError.localizedMessage ?: "Failed to load clip history"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ClipsUiState.Loading
        )

    val settingsState: StateFlow<UserSettings?> = repository.observeUserSettings(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing user settings", firestoreError ?: error)
            emit(null)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = null
        )

    private val _hasGeminiApiKey = MutableStateFlow(keyStore.hasKey(currentUserId))
    val hasGeminiApiKey: StateFlow<Boolean> = _hasGeminiApiKey.asStateFlow()

    private val _maskedGeminiKey = MutableStateFlow(
        keyStore.getKey(currentUserId)?.let { GeminiKeyStore.maskKey(it) }
    )
    val maskedGeminiKey: StateFlow<String?> = _maskedGeminiKey.asStateFlow()

    private val _verifyingApiKey = MutableStateFlow(false)
    val verifyingApiKey: StateFlow<Boolean> = _verifyingApiKey.asStateFlow()

    private val _apiKeyError = MutableStateFlow<String?>(null)
    val apiKeyError: StateFlow<String?> = _apiKeyError.asStateFlow()

    /**
     * Backed by application-scoped ClipGenerationCoordinator so live 0%-100% progress
     * persists across backgrounding, screen lock, and Activity recreation.
     */
    val generationStatus: StateFlow<GenerationStatus> = ClipGenerationCoordinator.status

    private val _diagnostics = MutableStateFlow<List<DiagnosticCheckResult>>(emptyList())
    val diagnostics: StateFlow<List<DiagnosticCheckResult>> = _diagnostics.asStateFlow()

    private val _selectedClipId = MutableStateFlow<String?>(null)
    val selectedClipId: StateFlow<String?> = _selectedClipId.asStateFlow()

    private val _exportBusy = MutableStateFlow(false)
    val exportBusy: StateFlow<Boolean> = _exportBusy.asStateFlow()

    private val _translatingCaptions = MutableStateFlow(false)
    val translatingCaptions: StateFlow<Boolean> = _translatingCaptions.asStateFlow()

    private val _optimizingSeo = MutableStateFlow(false)
    val optimizingSeo: StateFlow<Boolean> = _optimizingSeo.asStateFlow()

    private val _runningAiDirector = MutableStateFlow(false)
    val runningAiDirector: StateFlow<Boolean> = _runningAiDirector.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _activeRenderOptions = MutableStateFlow(StudioRenderOptions())
    val activeRenderOptions: StateFlow<StudioRenderOptions> = _activeRenderOptions.asStateFlow()

    private sealed interface LastGenerationRequest {
        data class LocalVideo(
            val videoUri: Uri,
            val clipCountOption: ClipCountOption,
            val durationOption: ClipDurationOption,
            val captionsEnabled: Boolean,
            val captionStyle: CaptionStyle,
            val captionLanguage: CaptionLanguage,
            val faceTrackingEnabled: Boolean,
            val aspectRatio: AspectRatioOption,
            val renderOptions: StudioRenderOptions,
        ) : LastGenerationRequest

        data class VideoLink(
            val rawUrl: String,
            val clipCountOption: ClipCountOption,
            val durationOption: ClipDurationOption,
            val captionsEnabled: Boolean,
            val captionStyle: CaptionStyle,
            val captionLanguage: CaptionLanguage,
            val faceTrackingEnabled: Boolean,
            val aspectRatio: AspectRatioOption,
            val renderOptions: StudioRenderOptions,
        ) : LastGenerationRequest
    }

    private var lastGenerationRequest: LastGenerationRequest? = null
    private val editedClipIds = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            repository.ensureUserSettings(currentUserDisplayName)
        }
        viewModelScope.launch {
            ClipGenerationCoordinator.lastEventMessage.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    _snackbarMessage.value = msg
                    ClipGenerationCoordinator.consumeEventMessage()
                }
            }
        }
        refreshDiagnostics()
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            val checks = withContext(Dispatchers.IO) {
                val hasKey = keyStore.hasKey(currentUserId)
                val preferredModel = keyStore.getPreferredModel(currentUserId) ?: "gemini-2.5-flash"
                val notifEnabled = ClipNotificationHelper.hasNotificationPermission(appContext)
                val hasInternet = isInternetConnected()
                val h264Ready = exportManager.isH264EncoderAvailable()
                val clipsDir = File(appContext.filesDir, "clips").apply { if (!exists()) mkdirs() }
                val storageWritable = clipsDir.exists() && clipsDir.canWrite()

                listOf(
                    DiagnosticCheckResult(
                        title = "Google Account & Cloud Sync",
                        detail = if (currentUserId.isNotBlank()) "Signed in • Firestore history active"
                        else "Not signed in",
                        status = if (currentUserId.isNotBlank()) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                    ),
                    DiagnosticCheckResult(
                        title = "Personal Gemini API Key",
                        detail = if (hasKey) "Encrypted on device • Model: $preferredModel"
                        else "Missing — add your Gemini API key",
                        status = if (hasKey) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                    ),
                    DiagnosticCheckResult(
                        title = "Always-On Progress & Ready Alerts",
                        detail = if (notifEnabled) "Allowed • Live 0%–100% foreground notification ready"
                        else "Blocked — tap Open Settings to allow notifications",
                        status = if (notifEnabled) DiagnosticStatus.PASS else DiagnosticStatus.WARN,
                    ),
                    DiagnosticCheckResult(
                        title = "Internet Connection",
                        detail = if (hasInternet) "Connected • Ready for Gemini AI & Cloud Sync"
                        else "Offline — connect to Wi-Fi or mobile data",
                        status = if (hasInternet) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                    ),
                    DiagnosticCheckResult(
                        title = "H.264 HD Video & Face-Track Encoder",
                        detail = if (h264Ready) "Hardware AVC ready (720p HD / 1080p Full HD + Low-End Safe Mode)"
                        else "Hardware AVC unavailable — safe software HD encoder enabled",
                        status = if (h264Ready) DiagnosticStatus.PASS else DiagnosticStatus.WARN,
                    ),
                    DiagnosticCheckResult(
                        title = "Local Clip Storage",
                        detail = if (storageWritable) "Writable • Ready to render & export MP4s"
                        else "Storage unavailable — free up space on device",
                        status = if (storageWritable) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                    ),
                )
            }
            _diagnostics.value = checks
        }
    }

    private fun isInternetConnected(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    fun clearApiKeyError() {
        _apiKeyError.value = null
    }

    fun verifyAndSaveGeminiKey(rawKey: String, onSuccess: () -> Unit = {}) {
        if (_verifyingApiKey.value) return
        viewModelScope.launch {
            _verifyingApiKey.value = true
            _apiKeyError.value = null
            try {
                val result = aiService.validateApiKey(rawKey)
                result.onSuccess { bestModel ->
                    keyStore.saveKey(currentUserId, rawKey, bestModel)
                    _hasGeminiApiKey.value = true
                    _maskedGeminiKey.value = GeminiKeyStore.maskKey(rawKey)
                    _snackbarMessage.value = "Gemini API key verified and saved securely!"
                    refreshDiagnostics()
                    onSuccess()
                }.onFailure { err ->
                    _apiKeyError.value = err.localizedMessage ?: "Invalid Gemini API key."
                }
            } finally {
                _verifyingApiKey.value = false
            }
        }
    }

    fun clearGeminiApiKey() {
        keyStore.clearKey(currentUserId)
        _hasGeminiApiKey.value = false
        _maskedGeminiKey.value = null
        _apiKeyError.value = null
        refreshDiagnostics()
        _snackbarMessage.value = "Gemini API key removed from this device."
    }

    fun selectClip(clipId: String?) {
        _selectedClipId.value = clipId
    }

    fun loadMotionTrack(clip: GeneratedClip): FaceMotionTrack? =
        exportManager.loadMotionTrackForPath(clip.localFilePath)

    fun dismissGenerationBanner() {
        ClipGenerationCoordinator.dismissBanner()
    }

    fun cancelGeneration() {
        ClipGenerationCoordinator.cancelCurrentJob()
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun postMessage(message: String) {
        _snackbarMessage.value = message
    }

    fun generateFromLocalVideo(
        videoUri: Uri,
        clipCountOption: ClipCountOption,
        durationOption: ClipDurationOption,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        faceTrackingEnabled: Boolean,
        aspectRatio: AspectRatioOption,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
    ) {
        _activeRenderOptions.value = renderOptions
        lastGenerationRequest = LastGenerationRequest.LocalVideo(
            videoUri = videoUri,
            clipCountOption = clipCountOption,
            durationOption = durationOption,
            captionsEnabled = captionsEnabled,
            captionStyle = captionStyle,
            captionLanguage = captionLanguage,
            faceTrackingEnabled = faceTrackingEnabled,
            aspectRatio = aspectRatio,
            renderOptions = renderOptions,
        )
        val notificationsAllowed = settingsState.value?.notificationsEnabled ?: true
        ClipGenerationCoordinator.startLocalVideoJob(
            appContext = appContext,
            repository = repository,
            aiService = aiService,
            keyStore = keyStore,
            faceAnalyzer = faceAnalyzer,
            audioExtractor = audioExtractor,
            exportManager = exportManager,
            currentUserId = currentUserId,
            videoUri = videoUri,
            clipCountOption = clipCountOption,
            durationOption = durationOption,
            captionsEnabled = captionsEnabled,
            captionStyle = captionStyle,
            captionLanguage = captionLanguage,
            faceTrackingEnabled = faceTrackingEnabled,
            aspectRatio = aspectRatio,
            notificationsAllowed = notificationsAllowed,
            renderOptions = renderOptions,
            onMissingApiKey = { _hasGeminiApiKey.value = false },
        )
    }

    fun generateFromVideoLink(
        rawUrl: String,
        clipCountOption: ClipCountOption,
        durationOption: ClipDurationOption,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        faceTrackingEnabled: Boolean,
        aspectRatio: AspectRatioOption,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
    ) {
        _activeRenderOptions.value = renderOptions
        lastGenerationRequest = LastGenerationRequest.VideoLink(
            rawUrl = rawUrl,
            clipCountOption = clipCountOption,
            durationOption = durationOption,
            captionsEnabled = captionsEnabled,
            captionStyle = captionStyle,
            captionLanguage = captionLanguage,
            faceTrackingEnabled = faceTrackingEnabled,
            aspectRatio = aspectRatio,
            renderOptions = renderOptions,
        )
        val notificationsAllowed = settingsState.value?.notificationsEnabled ?: true
        ClipGenerationCoordinator.startVideoLinkJob(
            appContext = appContext,
            repository = repository,
            aiService = aiService,
            keyStore = keyStore,
            linkFetcher = linkFetcher,
            faceAnalyzer = faceAnalyzer,
            audioExtractor = audioExtractor,
            exportManager = exportManager,
            currentUserId = currentUserId,
            rawUrl = rawUrl,
            clipCountOption = clipCountOption,
            durationOption = durationOption,
            captionsEnabled = captionsEnabled,
            captionStyle = captionStyle,
            captionLanguage = captionLanguage,
            faceTrackingEnabled = faceTrackingEnabled,
            aspectRatio = aspectRatio,
            notificationsAllowed = notificationsAllowed,
            renderOptions = renderOptions,
            onMissingApiKey = { _hasGeminiApiKey.value = false },
        )
    }

    /**
     * One-tap Auto Error Fix & Retry: inspects the last failure, applies targeted recovery
     * (e.g., opens Gemini API Key settings on auth errors, switches to safe 24fps on memory/encoder
     * pressure, or retries fresh stream mirrors on link errors), and resumes automatically.
     */
    fun autoFixAndRetryLastJob(onOpenApiKeySetup: () -> Unit = {}) {
        val currentFailure = generationStatus.value as? GenerationStatus.Failed
        val combinedErr = "${currentFailure?.message.orEmpty()} ${currentFailure?.technicalDetail.orEmpty()}"
        val isApiKeyFailure = combinedErr.contains("API key", ignoreCase = true) ||
            combinedErr.contains("401") ||
            combinedErr.contains("403") ||
            combinedErr.contains("PERMISSION_DENIED", ignoreCase = true)

        if (isApiKeyFailure) {
            dismissGenerationBanner()
            onOpenApiKeySetup()
            _snackbarMessage.value = "Auto-Fix: Open your personal Gemini API Key settings to update your key."
            return
        }

        val lastReq = lastGenerationRequest
        if (lastReq == null) {
            dismissGenerationBanner()
            refreshDiagnostics()
            _snackbarMessage.value = "Cleared error state. Select a video or paste a link to run."
            return
        }

        val isMemoryOrEncoder = combinedErr.contains("memory", ignoreCase = true) ||
            combinedErr.contains("OutOfMemory", ignoreCase = true) ||
            combinedErr.contains("encode", ignoreCase = true) ||
            combinedErr.contains("codec", ignoreCase = true)

        dismissGenerationBanner()
        when (lastReq) {
            is LastGenerationRequest.LocalVideo -> {
                val tunedOpts = if (isMemoryOrEncoder) {
                    lastReq.renderOptions.copy(
                        exportQuality = ExportQualityOption.HD_720P,
                        fpsOption = RenderFpsOption.CINEMA_24,
                        lowEndDeviceMode = true,
                    )
                } else lastReq.renderOptions
                val tunedCount = if (isMemoryOrEncoder && lastReq.clipCountOption == ClipCountOption.AUTO) {
                    ClipCountOption.THREE
                } else lastReq.clipCountOption
                _snackbarMessage.value = if (isMemoryOrEncoder) {
                    "Auto-Fix: Enabled Safe 720p HD (24fps Low-GPU) Mode & retrying…"
                } else {
                    "Auto-Fix: Retrying video clip generation…"
                }
                generateFromLocalVideo(
                    videoUri = lastReq.videoUri,
                    clipCountOption = tunedCount,
                    durationOption = lastReq.durationOption,
                    captionsEnabled = lastReq.captionsEnabled,
                    captionStyle = lastReq.captionStyle,
                    captionLanguage = lastReq.captionLanguage,
                    faceTrackingEnabled = lastReq.faceTrackingEnabled,
                    aspectRatio = lastReq.aspectRatio,
                    renderOptions = tunedOpts,
                )
            }
            is LastGenerationRequest.VideoLink -> {
                val tunedOpts = if (isMemoryOrEncoder) {
                    lastReq.renderOptions.copy(
                        exportQuality = ExportQualityOption.HD_720P,
                        fpsOption = RenderFpsOption.CINEMA_24,
                        lowEndDeviceMode = true,
                    )
                } else lastReq.renderOptions
                _snackbarMessage.value = if (isMemoryOrEncoder) {
                    "Auto-Fix: Enabled Safe 720p HD Mode & retrying link clips…"
                } else {
                    "Auto-Fix: Re-scanning link mirrors & retrying real video download…"
                }
                generateFromVideoLink(
                    rawUrl = lastReq.rawUrl,
                    clipCountOption = lastReq.clipCountOption,
                    durationOption = lastReq.durationOption,
                    captionsEnabled = lastReq.captionsEnabled,
                    captionStyle = lastReq.captionStyle,
                    captionLanguage = lastReq.captionLanguage,
                    faceTrackingEnabled = lastReq.faceTrackingEnabled,
                    aspectRatio = lastReq.aspectRatio,
                    renderOptions = tunedOpts,
                )
            }
        }
    }

    fun updateRenderOptions(clipId: String?, transform: (StudioRenderOptions) -> StudioRenderOptions) {
        _activeRenderOptions.value = transform(_activeRenderOptions.value)
        if (!clipId.isNullOrBlank()) {
            editedClipIds.add(clipId)
        }
    }

    fun translateClipCaptions(
        clip: GeneratedClip,
        currentHook: String,
        currentCaptionText: String,
        targetLanguage: CaptionLanguage,
        onTranslated: (newHook: String, newCaptions: String, newLanguage: CaptionLanguage) -> Unit,
    ) {
        if (_translatingCaptions.value) return
        val resolvedTarget = if (targetLanguage == CaptionLanguage.AUTO) CaptionLanguage.EN else targetLanguage
        viewModelScope.launch {
            val userApiKey = keyStore.getKey(currentUserId)
            if (userApiKey.isNullOrBlank()) {
                _hasGeminiApiKey.value = false
                _snackbarMessage.value = "Please add your Gemini API key first."
                return@launch
            }
            _translatingCaptions.value = true
            try {
                val translated = aiService.translateCaptions(
                    apiKey = userApiKey,
                    preferredModel = keyStore.getPreferredModel(currentUserId),
                    openingHook = currentHook.ifBlank { clip.title },
                    captionText = currentCaptionText.ifBlank { clip.captionText },
                    targetLanguage = resolvedTarget,
                )
                val joinedCaptions = translated.captionLines.joinToString("\n")
                onTranslated(translated.openingHook, joinedCaptions, resolvedTarget)
                _snackbarMessage.value = "Translated captions to ${resolvedTarget.englishName} (${resolvedTarget.nativeLabel}). Tap Save to sync!"
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Caption translation timed out", e)
                _snackbarMessage.value = "Translation timed out. Please try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Caption translation failed", e)
                _snackbarMessage.value = e.localizedMessage ?: "Could not translate captions."
            } finally {
                _translatingCaptions.value = false
            }
        }
    }

    fun optimizeClipPostKit(
        clip: GeneratedClip,
        currentTitle: String,
        currentHook: String,
        currentCaptionText: String,
        onResult: (SeoPostKit) -> Unit,
    ) {
        if (_optimizingSeo.value) return
        viewModelScope.launch {
            val userApiKey = keyStore.getKey(currentUserId)
            if (userApiKey.isNullOrBlank()) {
                _hasGeminiApiKey.value = false
                _snackbarMessage.value = "Please add your Gemini API key first."
                return@launch
            }
            _optimizingSeo.value = true
            try {
                val kit = aiService.generateSeoPostKit(
                    apiKey = userApiKey,
                    preferredModel = keyStore.getPreferredModel(currentUserId),
                    clipTitle = currentTitle.ifBlank { clip.title },
                    openingHook = currentHook.ifBlank { clip.openingHook },
                    captionText = currentCaptionText.ifBlank { clip.captionText },
                    contentPreset = _activeRenderOptions.value.contentPreset,
                )
                onResult(kit)
                _snackbarMessage.value = "AI generated viral Title, Description, Tags & Hashtags!"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "SEO post kit generation failed", e)
                _snackbarMessage.value = e.localizedMessage ?: "Could not optimize post metadata."
            } finally {
                _optimizingSeo.value = false
            }
        }
    }

    fun runAiDirectorForClip(
        clip: GeneratedClip,
        currentTitle: String,
        currentHook: String,
        currentCaptionText: String,
        onApplied: (AiDirectorBlueprint) -> Unit,
    ) {
        if (_runningAiDirector.value) return
        viewModelScope.launch {
            val userApiKey = keyStore.getKey(currentUserId)
            if (userApiKey.isNullOrBlank()) {
                _hasGeminiApiKey.value = false
                _snackbarMessage.value = "Please add your Gemini API key first."
                return@launch
            }
            _runningAiDirector.value = true
            try {
                val blueprint = aiService.generateDirectorBlueprint(
                    apiKey = userApiKey,
                    preferredModel = keyStore.getPreferredModel(currentUserId),
                    clipTitle = currentTitle.ifBlank { clip.title },
                    openingHook = currentHook.ifBlank { clip.openingHook },
                    captionText = currentCaptionText.ifBlank { clip.captionText },
                    durationSec = clip.durationSec.coerceIn(5L, 60L),
                    contentPreset = _activeRenderOptions.value.contentPreset,
                )
                _activeRenderOptions.value = _activeRenderOptions.value.copy(
                    introTransition = blueprint.introTransition,
                    sfxPack = blueprint.sfxPack,
                    filterPreset = blueprint.filterPreset,
                    motionPanMode = blueprint.motionPanMode,
                    backgroundBeat = blueprint.backgroundBeat,
                    zoomPunchesEnabled = blueprint.zoomPunchesEnabled,
                    zoomPunchTimesSec = blueprint.zoomPunchTimesSec,
                    cameraShakeEnabled = blueprint.cameraShakeEnabled,
                    voiceClarityBoost = blueprint.voiceClarityBoost,
                    showHookBanner = blueprint.showHookBanner,
                    cinematicVignette = blueprint.cinematicVignette,
                    directorSummary = blueprint.directorSummary,
                )
                editedClipIds.add(clip.id)
                onApplied(blueprint)
                _snackbarMessage.value = "AI Director configured FX, SFX & transitions! Tap Save or Export to render."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI Director blueprint failed", e)
                _snackbarMessage.value = e.localizedMessage ?: "AI Director could not analyze this clip."
            } finally {
                _runningAiDirector.value = false
            }
        }
    }

    fun updateExportFilter(filter: VideoFilterPreset, clipId: String) {
        _activeRenderOptions.value = _activeRenderOptions.value.copy(filterPreset = filter)
        editedClipIds.add(clipId)
    }

    fun updateClip(
        clip: GeneratedClip,
        title: String,
        openingHook: String,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        captionText: String,
        faceTrackingEnabled: Boolean,
        faceCenterX: Double,
        aspectRatio: AspectRatioOption,
        durationSec: Long,
        filterPreset: VideoFilterPreset = _activeRenderOptions.value.filterPreset,
        startTimeSec: Long = clip.startTimeSec,
        hashtags: List<String>? = null,
    ) {
        _activeRenderOptions.value = _activeRenderOptions.value.copy(filterPreset = filterPreset)
        viewModelScope.launch {
            val result = repository.updateClipDetails(
                clipId = clip.id,
                title = title,
                openingHook = openingHook,
                captionsEnabled = captionsEnabled,
                captionStyle = captionStyle,
                captionLanguage = captionLanguage,
                captionText = captionText,
                faceTrackingEnabled = faceTrackingEnabled,
                faceCenterX = faceCenterX,
                aspectRatio = aspectRatio,
                startTimeSec = startTimeSec,
                durationSec = durationSec,
                hashtags = hashtags,
            )
            if (result.isSuccess) {
                editedClipIds.add(clip.id)
                _snackbarMessage.value = "Clip edits saved! Export will re-render at ${_activeRenderOptions.value.fpsOption.fps} FPS (${filterPreset.label})."
            } else {
                _snackbarMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Could not save changes"
            }
        }
    }

    fun toggleFavorite(clip: GeneratedClip) {
        viewModelScope.launch {
            val result = repository.toggleFavorite(clip.id, !clip.favorite)
            if (result.isFailure) {
                _snackbarMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Update failed"
            }
        }
    }

    fun deleteClip(clip: GeneratedClip) {
        viewModelScope.launch {
            val result = repository.deleteClip(clip.id)
            if (result.isSuccess) {
                exportManager.deleteClipArtifacts(clip.localFilePath)
                editedClipIds.remove(clip.id)
                if (_selectedClipId.value == clip.id) {
                    _selectedClipId.value = null
                }
                _snackbarMessage.value = "Clip deleted from history"
            } else {
                _snackbarMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Delete failed"
            }
        }
    }

    fun downloadClipToGallery(clip: GeneratedClip) {
        if (_exportBusy.value) return
        viewModelScope.launch {
            _exportBusy.value = true
            try {
                val file = ensurePlayableFile(clip)
                if (file == null) {
                    _snackbarMessage.value = "Could not render clip MP4 for download."
                    return@launch
                }
                val saved = exportManager.saveClipToGallery(clip, file)
                saved.onSuccess { location ->
                    repository.recordExport(clip.id, file.absolutePath)
                    _snackbarMessage.value = "Saved to Gallery ($location)"
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Download failed"
                }
            } finally {
                _exportBusy.value = false
            }
        }
    }

    fun shareClip(
        clip: GeneratedClip,
        target: SocialTarget,
        publishPackage: SocialPublishPackage? = null,
    ) {
        if (_exportBusy.value) return
        viewModelScope.launch {
            _exportBusy.value = true
            try {
                val file = ensurePlayableFile(clip)
                if (file == null) {
                    _snackbarMessage.value = "Could not prepare MP4 for ${target.label}."
                    return@launch
                }
                repository.recordExport(clip.id, file.absolutePath)
                val msg = exportManager.shareClipToSocial(clip, file, target, publishPackage)
                _snackbarMessage.value = msg
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Social share failed", e)
                _snackbarMessage.value = e.localizedMessage ?: "Export failed"
            } finally {
                _exportBusy.value = false
            }
        }
    }

    private suspend fun ensurePlayableFile(clip: GeneratedClip): File? {
        val forceReRender = editedClipIds.remove(clip.id)
        val existingPath = clip.localFilePath
        val existingFile = existingPath?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?.takeIf { it.exists() && it.length() > 1024L }
        if (!forceReRender && existingFile != null) {
            return existingFile
        }

        // Re-render real video from its raw source segment + face motion track + original audio!
        val renderOpts = _activeRenderOptions.value
        val rawSource = exportManager.findRawSourceForPath(existingPath)
        if (rawSource != null) {
            val baseKey = exportManager.extractClipFileKey(existingPath)
                ?: clip.id.ifBlank { UUID.randomUUID().toString().take(12) }
            val renderKey = "${baseKey}_r${System.currentTimeMillis() % 10000}"
            val motionTrack = exportManager.loadMotionTrackForPath(existingPath)
            val reRendered = exportManager.renderFaceTrackedLocalClip(
                rawSourceFile = rawSource,
                clip = clip,
                motionTrack = motionTrack,
                clipFileKey = renderKey,
                renderOptions = renderOpts,
            )
            // NEVER replace a real video with a static-thumbnail slideshow!
            return reRendered ?: existingFile ?: rawSource
        }

        // If we already have a real rendered clip on disk, preserve it rather than turning it into a still image!
        if (existingFile != null) return existingFile

        val bgBitmap = clip.thumbnailUrl?.let { linkFetcher.fetchBitmap(it) }
        val key = "${clip.id.ifBlank { UUID.randomUUID().toString().take(12) }}_${System.currentTimeMillis() % 10000}"
        return exportManager.renderVerticalMp4Clip(
            clip = clip,
            backgroundBitmap = bgBitmap,
            clipFileKey = key,
            sceneBitmaps = listOfNotNull(bgBitmap),
            renderOptions = renderOpts,
        )
    }

    fun updateSettings(
        displayName: String,
        notificationsEnabled: Boolean,
        defaultCaptionsEnabled: Boolean,
        defaultFaceTrackingEnabled: Boolean,
        defaultCaptionStyle: CaptionStyle,
        defaultCaptionLanguage: CaptionLanguage = CaptionLanguage.AUTO,
    ) {
        viewModelScope.launch {
            val result = repository.updateUserSettings(
                displayName = displayName,
                notificationsEnabled = notificationsEnabled,
                defaultCaptionsEnabled = defaultCaptionsEnabled,
                defaultFaceTrackingEnabled = defaultFaceTrackingEnabled,
                defaultCaptionStyle = defaultCaptionStyle,
                defaultCaptionLanguage = defaultCaptionLanguage,
            )
            if (result.isFailure) {
                _snackbarMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Failed to save settings"
            } else {
                refreshDiagnostics()
            }
        }
    }

    fun sendTestNotification() {
        val sent = ClipNotificationHelper.showClipsReadyNotification(
            context = appContext,
            clipCount = 2,
            firstClipTitle = "Your Studio Alert Test Clip",
            firstClipId = null,
        )
        _snackbarMessage.value = if (sent) {
            "Test notification sent! Check your notification shade."
        } else {
            "Notifications are blocked by Android. Tap 'Open Settings' to enable them."
        }
        refreshDiagnostics()
    }

    /**
     * Immediately applies the creator's latest edits (Framing Layout, Viral Pace, Filter, Captions, SFX, AI Director)
     * and GPU re-renders the clip MP4 so they can watch & hear the updated clip live inside Clip Preview!
     */
    fun reRenderPreviewClip(clip: GeneratedClip) {
        if (_exportBusy.value) return
        viewModelScope.launch {
            _exportBusy.value = true
            try {
                editedClipIds.add(clip.id)
                val file = ensurePlayableFile(clip)
                if (file == null || !file.exists() || file.length() < 1024L) {
                    _snackbarMessage.value = "Could not re-render preview. Try turning on Low-End Safe Mode (720p HD 24fps)."
                    return@launch
                }
                repository.recordExport(clip.id, file.absolutePath)
                val opts = _activeRenderOptions.value
                _snackbarMessage.value = "Preview updated (${opts.effectiveExportQuality.shortLabel} • ${opts.framingLayout.shortLabel} • ${opts.filterPreset.label})!"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Preview re-render failed", e)
                _snackbarMessage.value = e.localizedMessage ?: "Preview re-render failed."
            } finally {
                _exportBusy.value = false
            }
        }
    }

    /**
     * Saves a batch of filtered clips straight to Movies/ClipPulse in Android Gallery with progress feedback.
     */
    fun batchSaveClipsToGallery(clips: List<GeneratedClip>) {
        if (_exportBusy.value || clips.isEmpty()) return
        viewModelScope.launch {
            _exportBusy.value = true
            try {
                var savedCount = 0
                for (clip in clips) {
                    val file = ensurePlayableFile(clip) ?: continue
                    val res = exportManager.saveClipToGallery(clip, file)
                    if (res.isSuccess) {
                        repository.recordExport(clip.id, file.absolutePath)
                        savedCount++
                    }
                }
                _snackbarMessage.value = if (savedCount > 0) {
                    "Saved $savedCount of ${clips.size} clips to Gallery (Movies/ClipPulse)!"
                } else {
                    "Could not save clips to Gallery. Please try an individual clip."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Batch gallery save failed", e)
                _snackbarMessage.value = e.localizedMessage ?: "Batch save failed."
            } finally {
                _exportBusy.value = false
            }
        }
    }
}

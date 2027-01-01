package com.example.service

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.ai.AiClipSuggestion
import com.example.ai.ClipAiService
import com.example.auth.GeminiKeyStore
import com.example.data.AspectRatioOption
import com.example.data.CaptionLanguage
import com.example.data.CaptionStyle
import com.example.data.ClipCountOption
import com.example.data.ClipDurationOption
import com.example.data.ClipRepository
import com.example.data.ClipSourceType
import com.example.data.GeneratedClip
import com.example.data.StudioRenderOptions
import com.example.media.AudioTrackExtractor
import com.example.media.AutoBestEditEngine
import com.example.media.ClipExportManager
import com.example.media.ClipYtDlpEngine
import com.example.media.FaceTrackingAnalyzer
import com.example.media.LinkMetadataFetcher
import com.example.media.LinkVideoMetadata
import com.example.media.LocalVideoAnalysis
import com.example.notifications.ClipNotificationHelper
import com.example.ui.GenerationStatus
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

private const val TAG = "ClipGenCoordinator"

/**
 * Application-scoped coordinator that owns active clip generation jobs so progress survives
 * backgrounding, screen lock, configuration changes, and ViewModel recreation.
 *
 * Includes a self-healing Auto Error Fix engine across link extraction, AI analysis,
 * GPU video rendering, and cloud history sync.
 */
object ClipGenerationCoordinator {

    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _status = MutableStateFlow<GenerationStatus>(GenerationStatus.Idle)
    val status: StateFlow<GenerationStatus> = _status.asStateFlow()

    private val _lastEventMessage = MutableStateFlow<String?>(null)
    val lastEventMessage: StateFlow<String?> = _lastEventMessage.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var cancelledByUser: Boolean = false

    fun consumeEventMessage() {
        _lastEventMessage.value = null
    }

    fun dismissBanner() {
        if (_status.value !is GenerationStatus.Running) {
            _status.value = GenerationStatus.Idle
        }
    }

    fun cancelCurrentJob() {
        val job = activeJob
        if (job != null && job.isActive) {
            cancelledByUser = true
            job.cancel()
        }
        activeJob = null
        _status.value = GenerationStatus.Idle
        _lastEventMessage.value = "Clip generation cancelled."
    }

    fun startLocalVideoJob(
        appContext: Context,
        repository: ClipRepository,
        aiService: ClipAiService,
        keyStore: GeminiKeyStore,
        faceAnalyzer: FaceTrackingAnalyzer,
        audioExtractor: AudioTrackExtractor,
        exportManager: ClipExportManager,
        currentUserId: String,
        videoUri: Uri,
        clipCountOption: ClipCountOption = ClipCountOption.AUTO,
        durationOption: ClipDurationOption,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        faceTrackingEnabled: Boolean,
        aspectRatio: AspectRatioOption,
        notificationsAllowed: Boolean,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
        onMissingApiKey: () -> Unit,
    ) {
        if (_status.value is GenerationStatus.Running) return
        val safeContext = appContext.applicationContext
        cancelledByUser = false

        var currentStage = "Preparing video"
        var lastPercent = 2
        val autoFixes = mutableListOf<String>()

        fun updateProgress(
            stepIndex: Int,
            stageLabel: String,
            detail: String,
            progress: Float,
            currentClipIndex: Int = 0,
            totalClips: Int = 0,
        ) {
            val clamped = progress.coerceIn(0f, 1f)
            currentStage = stageLabel
            lastPercent = (clamped * 100f).roundToInt().coerceIn(0, 100)
            _status.value = GenerationStatus.Running(
                stepIndex = stepIndex,
                totalSteps = 4,
                stageLabel = stageLabel,
                detail = detail,
                progress = clamped,
                currentClipIndex = currentClipIndex,
                totalClips = totalClips,
            )
        }

        fun recordAutoFix(note: String, stepIndex: Int, progress: Float) {
            if (note !in autoFixes) autoFixes.add(note)
            updateProgress(
                stepIndex = stepIndex,
                stageLabel = "Auto-Fixing issue",
                detail = note,
                progress = progress,
            )
        }

        updateProgress(
            stepIndex = 1,
            stageLabel = "Preparing video & face scanner",
            detail = "Validating Gemini API key and reading video metadata…",
            progress = 0.03f,
        )
        ClipGenerationService.start(safeContext)

        activeJob = coordinatorScope.launch {
            try {
                val userApiKey = keyStore.getKey(currentUserId)
                if (userApiKey.isNullOrBlank()) {
                    onMissingApiKey()
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "API Key Check",
                        failedAtPercent = lastPercent,
                        message = "No personal Gemini API key is saved. Add your Gemini API key in Settings to generate clips.",
                        technicalDetail = "GeminiKeyStore.getKey returned null/blank",
                    )
                    return@launch
                }

                ensureActive()
                updateProgress(
                    stepIndex = 1,
                    stageLabel = "Scanning video & audio",
                    detail = "Tracking faces & extracting spoken audio in parallel…",
                    progress = 0.06f,
                )

                // Run face/keyframe analysis AND audio extraction in parallel — cuts Step 1 time by 30-50%!
                val (analysis, extractedAudio) = coroutineScope {
                    val analysisDef = async {
                        faceAnalyzer.analyzeLocalVideo(
                            context = safeContext,
                            videoUri = videoUri,
                            enableFaceTracking = faceTrackingEnabled,
                            onSampleProgress = { sampled, total ->
                                val frac = if (total > 0) sampled.toFloat() / total.toFloat() else 0f
                                updateProgress(
                                    stepIndex = 1,
                                    stageLabel = "Scanning video & audio",
                                    detail = "Sampled frame $sampled of $total • extracting speech…",
                                    progress = 0.06f + frac * 0.22f,
                                )
                            }
                        )
                    }
                    val audioDef = async {
                        runCatching {
                            audioExtractor.extractAudioForAi(
                                context = safeContext,
                                videoUri = videoUri,
                            )
                        }.getOrElse { err ->
                            Log.w(TAG, "Audio extraction failed; continuing with visual keyframe analysis: ${err.message}")
                            recordAutoFix("Skipped unreadable audio track — analyzing keyframes instead", 1, 0.28f)
                            null
                        }
                    }
                    analysisDef.await() to audioDef.await()
                }

                ensureActive()
                val targetClipCount = ClipCountOption.resolveTargetCount(
                    option = clipCountOption,
                    videoDurationSec = analysis.durationSec,
                    durationOption = durationOption,
                )

                ensureActive()
                val countLabel = if (clipCountOption == ClipCountOption.AUTO) {
                    "up to $targetClipCount Auto-Max"
                } else {
                    "$targetClipCount"
                }
                val audioStatusNote = if (extractedAudio != null) {
                    "Gemini listening to ${extractedAudio.coveredDurationSec}s of speech for $countLabel clips (${captionLanguage.nativeLabel})…"
                } else {
                    "Gemini analyzing ${analysis.sampledFrames.size} keyframes for $countLabel viral clips (${captionLanguage.nativeLabel})…"
                }
                updateProgress(
                    stepIndex = 2,
                    stageLabel = "AI analyzing hooks & exact speech",
                    detail = audioStatusNote,
                    progress = 0.36f,
                )

                val suggestions = aiService.generateClipsPlan(
                    apiKey = userApiKey,
                    preferredModel = keyStore.getPreferredModel(currentUserId),
                    sourceType = ClipSourceType.UPLOAD,
                    sourceTitle = analysis.displayName,
                    sourceUrl = null,
                    author = null,
                    description = "Uploaded local video (${analysis.width}x${analysis.height}, ${analysis.durationSec}s)",
                    totalDurationSec = analysis.durationSec,
                    requestedClipCount = targetClipCount,
                    autoMaxMode = clipCountOption == ClipCountOption.AUTO,
                    durationOption = durationOption,
                    contentPreset = renderOptions.contentPreset,
                    focusTopic = renderOptions.focusTopic.takeIf { it.isNotBlank() },
                    captionsEnabled = captionsEnabled,
                    captionLanguage = captionLanguage,
                    faceTrackingEnabled = faceTrackingEnabled,
                    facesDetected = analysis.faceTracking.facesDetected,
                    keyframes = analysis.sampledFrames,
                    audioPayload = extractedAudio,
                    onAutoFix = { fixMsg -> recordAutoFix(fixMsg, 2, 0.44f) },
                )

                if (suggestions.isEmpty()) {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "AI Hook Analysis",
                        failedAtPercent = lastPercent,
                        message = "Gemini returned 0 clip suggestions for this video. Try a different clip duration or video.",
                        technicalDetail = "generateClipsPlan returned empty list",
                    )
                    return@launch
                }

                ensureActive()
                val generatedClips = renderRealVideoClips(
                    sourceUri = videoUri,
                    sourceType = ClipSourceType.UPLOAD,
                    sourceLabel = analysis.displayName,
                    sourceUrl = null,
                    thumbnailUrl = null,
                    currentUserId = currentUserId,
                    analysis = analysis,
                    suggestions = suggestions,
                    aspectRatio = aspectRatio,
                    captionsEnabled = captionsEnabled,
                    captionStyle = captionStyle,
                    faceTrackingEnabled = faceTrackingEnabled,
                    renderOptions = renderOptions,
                    faceAnalyzer = faceAnalyzer,
                    exportManager = exportManager,
                    renderRangeStart = 0.50f,
                    renderRangeSpan = 0.42f,
                    autoFixes = autoFixes,
                    onProgress = ::updateProgress,
                )

                if (generatedClips.isEmpty()) {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "Rendering Clips",
                        failedAtPercent = lastPercent,
                        message = "Could not encode playable clips from this video. Tap Auto-Fix & Retry (enables Low-End Safe HD Mode) or try another video.",
                        technicalDetail = "All clip render attempts failed",
                    )
                    return@launch
                }

                ensureActive()
                val summaryNote = buildAutoFixSummary(autoFixes)
                saveAndNotifyClips(
                    context = safeContext,
                    repository = repository,
                    clips = generatedClips,
                    notificationsAllowed = notificationsAllowed,
                    fallbackNote = summaryNote,
                    autoFixes = autoFixes,
                    onSyncProgress = { pct, detail ->
                        updateProgress(
                            stepIndex = 4,
                            stageLabel = "Syncing to cloud history",
                            detail = detail,
                            progress = pct,
                            currentClipIndex = generatedClips.size,
                            totalClips = generatedClips.size,
                        )
                    }
                )
            } catch (e: CancellationException) {
                if (cancelledByUser) {
                    _status.value = GenerationStatus.Idle
                    _lastEventMessage.value = "Clip generation cancelled."
                } else {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = currentStage,
                        failedAtPercent = lastPercent,
                        message = "Clip generation timed out or was interrupted while $currentStage. Tap Auto-Fix & Retry.",
                        technicalDetail = "${e.javaClass.simpleName}: ${e.message ?: "Cancelled"}",
                    )
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Local video generation failed at $lastPercent% ($currentStage)", t)
                val (friendly, tech) = diagnoseError(t, currentStage)
                failWithNotification(
                    context = safeContext,
                    notificationsAllowed = notificationsAllowed,
                    stageLabel = currentStage,
                    failedAtPercent = lastPercent,
                    message = friendly,
                    technicalDetail = tech,
                )
            } finally {
                activeJob = null
            }
        }
    }

    /**
     * Extracts and downloads the REAL video stream (H.264 video + AAC original audio) from a pasted link,
     * then runs the exact same real video clipping, verbatim speech transcription, dynamic face-tracking,
     * and GPU 30 FPS rendering pipeline as local uploads — never faking a static image + voiceover.
     */
    fun startVideoLinkJob(
        appContext: Context,
        repository: ClipRepository,
        aiService: ClipAiService,
        keyStore: GeminiKeyStore,
        linkFetcher: LinkMetadataFetcher,
        faceAnalyzer: FaceTrackingAnalyzer,
        audioExtractor: AudioTrackExtractor,
        exportManager: ClipExportManager,
        currentUserId: String,
        rawUrl: String,
        clipCountOption: ClipCountOption = ClipCountOption.AUTO,
        durationOption: ClipDurationOption,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        faceTrackingEnabled: Boolean,
        aspectRatio: AspectRatioOption,
        notificationsAllowed: Boolean,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
        onMissingApiKey: () -> Unit,
    ) {
        if (_status.value is GenerationStatus.Running) return
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isBlank()) {
            _lastEventMessage.value = "Please paste a YouTube, TikTok, Vimeo, or video link first."
            return
        }

        val safeContext = appContext.applicationContext
        cancelledByUser = false
        var currentStage = "Preparing link"
        var lastPercent = 3
        val autoFixes = mutableListOf<String>()

        fun updateProgress(
            stepIndex: Int,
            stageLabel: String,
            detail: String,
            progress: Float,
            currentClipIndex: Int = 0,
            totalClips: Int = 0,
        ) {
            val clamped = progress.coerceIn(0f, 1f)
            currentStage = stageLabel
            lastPercent = (clamped * 100f).roundToInt().coerceIn(0, 100)
            _status.value = GenerationStatus.Running(
                stepIndex = stepIndex,
                totalSteps = 4,
                stageLabel = stageLabel,
                detail = detail,
                progress = clamped,
                currentClipIndex = currentClipIndex,
                totalClips = totalClips,
            )
        }

        fun recordAutoFix(note: String, stepIndex: Int, progress: Float) {
            if (note !in autoFixes) autoFixes.add(note)
            updateProgress(
                stepIndex = stepIndex,
                stageLabel = "Auto-Fixing issue",
                detail = note,
                progress = progress,
            )
        }

        updateProgress(
            stepIndex = 1,
            stageLabel = "Resolving real video stream",
            detail = "Checking Gemini API key & extracting playable video from link…",
            progress = 0.04f,
        )
        ClipGenerationService.start(safeContext)

        activeJob = coordinatorScope.launch {
            var downloadedVideoFile: File? = null
            try {
                val userApiKey = keyStore.getKey(currentUserId)
                if (userApiKey.isNullOrBlank()) {
                    onMissingApiKey()
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "API Key Check",
                        failedAtPercent = lastPercent,
                        message = "No personal Gemini API key is saved. Add your Gemini API key first.",
                        technicalDetail = "GeminiKeyStore.getKey returned null/blank",
                    )
                    return@launch
                }

                ensureActive()
                val sourceType = ClipSourceType.detectFromUrl(trimmedUrl)
                val dlTarget = File(
                    safeContext.cacheDir,
                    "link_real_${UUID.randomUUID().toString().replace("-", "").take(10)}.mp4"
                )

                // Engine #1: Embedded yt-dlp + FFmpeg + aria2c (with optional private YouTube login cookies!)
                updateProgress(
                    stepIndex = 1,
                    stageLabel = "Downloading HD video",
                    detail = "Starting link download for ${sourceType.label}…",
                    progress = 0.06f,
                )
                var ytDlpError: String? = null
                val ytResult = ClipYtDlpEngine.downloadForClipping(
                    context = safeContext,
                    rawUrl = trimmedUrl,
                    targetFile = dlTarget,
                    onProgress = { dlFrac, statusMsg ->
                        updateProgress(
                            stepIndex = 1,
                            stageLabel = "Downloading HD video",
                            detail = statusMsg,
                            progress = 0.06f + dlFrac.coerceIn(0f, 1f) * 0.18f, // 6% -> 24%
                        )
                    }
                )

                val meta: LinkVideoMetadata
                if (ytResult.isSuccess) {
                    val res = ytResult.getOrThrow()
                    downloadedVideoFile = res.file
                    autoFixes.add("Downloaded HD video")
                    meta = LinkVideoMetadata(
                        url = trimmedUrl,
                        sourceType = sourceType,
                        title = res.title?.takeIf { it.isNotBlank() } ?: "${sourceType.label} Video",
                        author = res.author,
                        description = null,
                        durationSec = res.durationSec,
                        thumbnailUrl = res.thumbnailUrl,
                        thumbnailBitmap = res.thumbnailUrl?.let { linkFetcher.fetchBitmap(it) },
                        directVideoUrl = null,
                        candidateStreams = emptyList(),
                        extractionNotes = listOf("Downloaded HD video"),
                    )
                } else {
                    ytDlpError = ytResult.exceptionOrNull()?.message
                    Log.w(TAG, "Primary link engine failed, falling back: $ytDlpError")
                    recordAutoFix("Switching to backup stream source", 1, 0.09f)

                    meta = linkFetcher.fetchMetadata(
                        rawUrl = trimmedUrl,
                        context = safeContext,
                        onStatus = { statusText ->
                            updateProgress(
                                stepIndex = 1,
                                stageLabel = "Trying backup stream mirrors",
                                detail = statusText,
                                progress = 0.10f,
                            )
                        }
                    )

                    if (meta.candidateStreams.isEmpty()) {
                        val combinedReason = listOfNotNull(
                            ytDlpError?.takeIf { it.isNotBlank() },
                            meta.extractionNotes.take(3).joinToString(" | ").takeIf { it.isNotBlank() }
                        ).joinToString(" • ")
                        val isBot = !ytDlpError.isNullOrBlank() && ClipYtDlpEngine.isBotCheckError(ytDlpError)
                        val userMsg = when {
                            isBot -> "YouTube asked for verification. Sign in to YouTube to avoid bot checks."
                            !ytDlpError.isNullOrBlank() -> "Link download failed: $ytDlpError"
                            else -> "Could not unlock a playable stream from this ${meta.sourceType.label} link. Try signing in to YouTube or uploading the video file from your device."
                        }
                        failWithNotification(
                            context = safeContext,
                            notificationsAllowed = notificationsAllowed,
                            stageLabel = "Extracting Video Stream",
                            failedAtPercent = lastPercent,
                            message = userMsg,
                            technicalDetail = combinedReason.ifBlank { "No playable stream for ${meta.sourceType.label}" },
                        )
                        return@launch
                    }

                    ensureActive()
                    downloadedVideoFile = linkFetcher.downloadPlayableVideo(
                        streams = meta.candidateStreams,
                        targetFile = dlTarget,
                        cacheDir = safeContext.cacheDir,
                        onProgress = { dlFrac, statusMsg ->
                            updateProgress(
                                stepIndex = 1,
                                stageLabel = "Downloading real HD video",
                                detail = statusMsg,
                                progress = 0.12f + dlFrac.coerceIn(0f, 1f) * 0.12f, // 12% -> 24%
                            )
                        }
                    )
                }

                val realVideo = downloadedVideoFile
                if (realVideo == null || !realVideo.exists() || realVideo.length() < 16_000L) {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "Downloading Video Stream",
                        failedAtPercent = lastPercent,
                        message = ytDlpError?.takeIf { it.isNotBlank() }
                            ?: "The source platform blocked video stream download across all mirrors. Tap 'Sign in to YouTube' or upload the video from your device.",
                        technicalDetail = "Downloaded file missing/too small for ${meta.sourceType.label}",
                    )
                    return@launch
                }

                ensureActive()
                val realVideoUri = Uri.fromFile(realVideo)
                updateProgress(
                    stepIndex = 1,
                    stageLabel = "Scanning video & audio",
                    detail = "Analyzing \"${meta.title.take(30)}\" faces & speech in parallel…",
                    progress = 0.25f,
                )

                // Run face tracking & audio extraction in parallel — cuts Step 1 time by 30-50%!
                val (analysis, extractedAudio) = coroutineScope {
                    val analysisDef = async {
                        faceAnalyzer.analyzeLocalVideo(
                            context = safeContext,
                            videoUri = realVideoUri,
                            enableFaceTracking = faceTrackingEnabled,
                            onSampleProgress = { sampled, total ->
                                val frac = if (total > 0) sampled.toFloat() / total.toFloat() else 0f
                                updateProgress(
                                    stepIndex = 1,
                                    stageLabel = "Scanning video & audio",
                                    detail = "Sampled frame $sampled of $total • extracting speech…",
                                    progress = 0.25f + frac * 0.11f, // 25% -> 36%
                                )
                            }
                        )
                    }
                    val audioDef = async {
                        runCatching {
                            audioExtractor.extractAudioForAi(
                                context = safeContext,
                                videoUri = realVideoUri,
                            )
                        }.getOrElse { err ->
                            Log.w(TAG, "Link video audio extraction skipped: ${err.message}")
                            recordAutoFix("Skipped audio extraction — using real video keyframes", 1, 0.36f)
                            null
                        }
                    }
                    analysisDef.await() to audioDef.await()
                }

                val realDurationSec = if (analysis.durationSec > 0L) {
                    analysis.durationSec
                } else {
                    meta.durationSec?.takeIf { it > 0L } ?: 60L
                }
                val targetClipCount = ClipCountOption.resolveTargetCount(
                    option = clipCountOption,
                    videoDurationSec = realDurationSec,
                    durationOption = durationOption,
                )

                ensureActive()
                val countLabel = if (clipCountOption == ClipCountOption.AUTO) {
                    "up to $targetClipCount Auto-Max"
                } else {
                    "$targetClipCount"
                }
                updateProgress(
                    stepIndex = 2,
                    stageLabel = "AI analyzing hooks & exact speech",
                    detail = if (extractedAudio != null) {
                        "Gemini listening to ${extractedAudio.coveredDurationSec}s of real audio for $countLabel clips…"
                    } else {
                        "Gemini scanning real video scenes for $countLabel viral hooks…"
                    },
                    progress = 0.40f,
                )

                val suggestions = aiService.generateClipsPlan(
                    apiKey = userApiKey,
                    preferredModel = keyStore.getPreferredModel(currentUserId),
                    sourceType = meta.sourceType,
                    sourceTitle = meta.title,
                    sourceUrl = meta.url,
                    author = meta.author,
                    description = meta.description ?: "Real downloaded ${meta.sourceType.label} video (${analysis.width}x${analysis.height}, ${realDurationSec}s)",
                    totalDurationSec = realDurationSec,
                    requestedClipCount = targetClipCount,
                    autoMaxMode = clipCountOption == ClipCountOption.AUTO,
                    durationOption = durationOption,
                    contentPreset = renderOptions.contentPreset,
                    focusTopic = renderOptions.focusTopic.takeIf { it.isNotBlank() },
                    captionsEnabled = captionsEnabled,
                    captionLanguage = captionLanguage,
                    faceTrackingEnabled = faceTrackingEnabled,
                    facesDetected = analysis.faceTracking.facesDetected,
                    keyframes = analysis.sampledFrames.ifEmpty { listOfNotNull(meta.thumbnailBitmap) },
                    audioPayload = extractedAudio,
                    onAutoFix = { fixMsg -> recordAutoFix(fixMsg, 2, 0.46f) },
                )

                if (suggestions.isEmpty()) {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "AI Hook Analysis",
                        failedAtPercent = lastPercent,
                        message = "Gemini returned 0 clip suggestions for this video. Try another link or check your API quota.",
                        technicalDetail = "generateClipsPlan returned empty list",
                    )
                    return@launch
                }

                ensureActive()
                val generatedClips = renderRealVideoClips(
                    sourceUri = realVideoUri,
                    sourceType = meta.sourceType,
                    sourceLabel = meta.title,
                    sourceUrl = meta.url,
                    thumbnailUrl = meta.thumbnailUrl,
                    currentUserId = currentUserId,
                    analysis = analysis,
                    suggestions = suggestions,
                    aspectRatio = aspectRatio,
                    captionsEnabled = captionsEnabled,
                    captionStyle = captionStyle,
                    faceTrackingEnabled = faceTrackingEnabled,
                    renderOptions = renderOptions,
                    faceAnalyzer = faceAnalyzer,
                    exportManager = exportManager,
                    renderRangeStart = 0.50f,
                    renderRangeSpan = 0.42f,
                    autoFixes = autoFixes,
                    onProgress = ::updateProgress,
                )

                if (generatedClips.isEmpty()) {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = "Rendering Clips",
                        failedAtPercent = lastPercent,
                        message = "Could not encode playable clips from the downloaded stream. Tap Auto-Fix & Retry to lower encoding load.",
                        technicalDetail = "All link clip render attempts failed",
                    )
                    return@launch
                }

                ensureActive()
                val summaryNote = buildAutoFixSummary(autoFixes)
                saveAndNotifyClips(
                    context = safeContext,
                    repository = repository,
                    clips = generatedClips,
                    notificationsAllowed = notificationsAllowed,
                    fallbackNote = summaryNote,
                    autoFixes = autoFixes,
                    onSyncProgress = { pct, detail ->
                        updateProgress(
                            stepIndex = 4,
                            stageLabel = "Syncing to cloud history",
                            detail = detail,
                            progress = pct,
                            currentClipIndex = generatedClips.size,
                            totalClips = generatedClips.size,
                        )
                    }
                )
            } catch (e: CancellationException) {
                if (cancelledByUser) {
                    _status.value = GenerationStatus.Idle
                    _lastEventMessage.value = "Clip generation cancelled."
                } else {
                    failWithNotification(
                        context = safeContext,
                        notificationsAllowed = notificationsAllowed,
                        stageLabel = currentStage,
                        failedAtPercent = lastPercent,
                        message = "Link clipping timed out or was interrupted during $currentStage. Tap Auto-Fix & Retry.",
                        technicalDetail = "${e.javaClass.simpleName}: ${e.message ?: "Cancelled"}",
                    )
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Link generation failed at $lastPercent% ($currentStage)", t)
                val (friendly, tech) = diagnoseError(t, currentStage)
                failWithNotification(
                    context = safeContext,
                    notificationsAllowed = notificationsAllowed,
                    stageLabel = currentStage,
                    failedAtPercent = lastPercent,
                    message = friendly,
                    technicalDetail = tech,
                )
            } finally {
                runCatching { downloadedVideoFile?.delete() }
                activeJob = null
            }
        }
    }

    /**
     * Shared real-video clipping, per-clip dynamic face tracking, and 30 FPS GPU rendering loop
     * used by BOTH device uploads and downloaded video links, with per-clip fault isolation.
     */
    private suspend fun renderRealVideoClips(
        sourceUri: Uri,
        sourceType: ClipSourceType,
        sourceLabel: String,
        sourceUrl: String?,
        thumbnailUrl: String?,
        currentUserId: String,
        analysis: LocalVideoAnalysis,
        suggestions: List<AiClipSuggestion>,
        aspectRatio: AspectRatioOption,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        faceTrackingEnabled: Boolean,
        renderOptions: StudioRenderOptions,
        faceAnalyzer: FaceTrackingAnalyzer,
        exportManager: ClipExportManager,
        renderRangeStart: Float,
        renderRangeSpan: Float,
        autoFixes: MutableList<String>,
        onProgress: (
            stepIndex: Int,
            stageLabel: String,
            detail: String,
            progress: Float,
            currentClipIndex: Int,
            totalClips: Int,
        ) -> Unit,
    ): List<GeneratedClip> {
        val totalClips = suggestions.size
        val slicePerClip = renderRangeSpan / totalClips.coerceAtLeast(1).toFloat()
        val renderedClips = mutableListOf<GeneratedClip>()
        var rawFallbackCount = 0

        for ((idx, suggestion) in suggestions.withIndex()) {
            coroutineContext.ensureActive()
            val clipNum = idx + 1
            val clipStartProg = renderRangeStart + idx * slicePerClip
            val clipFileKey = UUID.randomUUID().toString().replace("-", "").take(16)
            val clipDurationSec = (suggestion.endTimeSec - suggestion.startTimeSec).coerceIn(1L, 300L)

            try {
                onProgress(
                    3,
                    "Trimming clip $clipNum of $totalClips",
                    "Cutting \"${suggestion.title.take(36)}\" (${clipDurationSec}s)…",
                    clipStartProg + slicePerClip * 0.06f,
                    clipNum,
                    totalClips,
                )

                val rawTrimmedFile = exportManager.trimLocalVideoSegment(
                    sourceUri = sourceUri,
                    clipId = clipFileKey,
                    startSec = suggestion.startTimeSec,
                    endSec = suggestion.endTimeSec,
                    filePrefix = "raw_",
                )
                val hasRawTrim = rawTrimmedFile != null && rawTrimmedFile.exists() && rawTrimmedFile.length() >= 4_096L

                coroutineContext.ensureActive()
                val motionTrack = if (faceTrackingEnabled && hasRawTrim && rawTrimmedFile != null) {
                    runCatching {
                        faceAnalyzer.analyzeClipSegmentFaces(
                            sourceFile = rawTrimmedFile,
                            durationSec = clipDurationSec,
                            enableFaceTracking = true,
                            onSampleProgress = { sampleIdx, totalSamples ->
                                val f = if (totalSamples > 0) sampleIdx.toFloat() / totalSamples.toFloat() else 0f
                                onProgress(
                                    3,
                                    "Face-tracking clip $clipNum of $totalClips",
                                    "Tracking speaker (${renderOptions.motionPanMode.label}) • sample $sampleIdx/$totalSamples…",
                                    clipStartProg + slicePerClip * (0.14f + f * 0.22f),
                                    clipNum,
                                    totalClips,
                                )
                            }
                        ).also { track ->
                            exportManager.saveMotionTrack(clipFileKey, track)
                        }
                    }.getOrElse { err ->
                        Log.w(TAG, "Face tracking failed on clip $clipNum; using fallback framing: ${err.message}")
                        if ("Used fallback framing on a tricky clip" !in autoFixes) {
                            autoFixes.add("Used fallback framing on a tricky clip")
                        }
                        null
                    }
                } else null

                val resolvedFaceX = (motionTrack?.avgCenterX ?: analysis.faceTracking.faceCenterX).coerceIn(0.05, 0.95)
                val resolvedFaceY = (motionTrack?.avgCenterY ?: analysis.faceTracking.faceCenterY).coerceIn(0.05, 0.95)
                val resolvedFacesCount = maxOf(
                    motionTrack?.maxFacesDetected ?: 0,
                    analysis.faceTracking.facesDetected
                ).toLong().coerceAtLeast(0L)

                val baseDraftClip = GeneratedClip(
                    userId = currentUserId,
                    title = suggestion.title.ifBlank { "Highlight Clip #$clipNum" }.take(120),
                    openingHook = suggestion.openingHook.ifBlank { suggestion.title }.take(160),
                    hookSummary = suggestion.hookSummary.take(300),
                    sourceType = sourceType.name,
                    sourceLabel = sourceLabel.take(120),
                    sourceUrl = sourceUrl,
                    localFilePath = rawTrimmedFile?.absolutePath,
                    thumbnailUrl = thumbnailUrl,
                    startTimeSec = suggestion.startTimeSec.coerceAtLeast(0L),
                    endTimeSec = suggestion.endTimeSec.coerceAtLeast(suggestion.startTimeSec + 1L),
                    durationSec = clipDurationSec,
                    aspectRatio = aspectRatio.wireValue,
                    viralScore = suggestion.viralScore.coerceIn(60L, 99L),
                    captionsEnabled = captionsEnabled,
                    captionStyle = captionStyle.name,
                    captionLanguage = suggestion.detectedLanguage,
                    captionText = suggestion.captionLines.joinToString("\n"),
                    faceTrackingEnabled = faceTrackingEnabled,
                    faceCenterX = resolvedFaceX,
                    faceCenterY = resolvedFaceY,
                    faceDetectedCount = resolvedFacesCount,
                    hashtags = suggestion.hashtags.take(6),
                    exportedCount = 0L,
                    favorite = false,
                )

                val autoEditResult = if (renderOptions.autoBestEdit) {
                    AutoBestEditEngine.optimizeForClip(
                        baseOptions = renderOptions,
                        motionTrack = motionTrack,
                        facesDetected = resolvedFacesCount.toInt(),
                        sourceWidth = analysis.width,
                        sourceHeight = analysis.height,
                        targetAspect = aspectRatio,
                        durationSec = clipDurationSec,
                        captionText = baseDraftClip.captionText,
                        openingHook = baseDraftClip.openingHook,
                        currentCaptionStyle = captionStyle,
                    )
                } else null

                val clipRenderOptions = autoEditResult?.renderOptions ?: renderOptions
                val draftClip = if (autoEditResult != null) {
                    val autoNote = "Auto Best Edit: ${autoEditResult.summary}"
                    if (autoNote !in autoFixes) autoFixes.add(autoNote)
                    baseDraftClip.copy(captionStyle = autoEditResult.recommendedCaptionStyle.name)
                } else {
                    baseDraftClip
                }

                coroutineContext.ensureActive()
                val qualityTag = clipRenderOptions.effectiveExportQuality.shortLabel
                val fpsTag = clipRenderOptions.effectiveFpsOption.fps
                val safeTag = if (clipRenderOptions.lowEndDeviceMode) "Safe " else ""
                val frameProgressCallback: (Float) -> Unit = { frameFrac ->
                    val framePct = (frameFrac * 100f).roundToInt().coerceIn(0, 100)
                    onProgress(
                        3,
                        "$safeTag$qualityTag • ${fpsTag}fps ${aspectRatio.wireValue} clip $clipNum/$totalClips",
                        "${clipRenderOptions.framingLayout.shortLabel} • ${clipRenderOptions.motionPanMode.label} • ${clipRenderOptions.filterPreset.label} ($framePct%)…",
                        clipStartProg + slicePerClip * (0.36f + frameFrac.coerceIn(0f, 1f) * 0.62f),
                        clipNum,
                        totalClips,
                    )
                }

                val rendered = if (hasRawTrim && rawTrimmedFile != null) {
                    exportManager.renderFaceTrackedLocalClip(
                        rawSourceFile = rawTrimmedFile,
                        clip = draftClip,
                        motionTrack = motionTrack,
                        clipFileKey = clipFileKey,
                        renderOptions = clipRenderOptions,
                        onAutoFix = { fixMsg ->
                            if (fixMsg !in autoFixes) autoFixes.add(fixMsg)
                        },
                        onFrameProgress = frameProgressCallback,
                    )
                } else {
                    // Universal Direct-from-URI HD Decoder for WebM / VP9 / AV1 / MKV / MOV containers
                    val directNote = "Used universal direct HD decoder for non-MP4 video format"
                    if (directNote !in autoFixes) autoFixes.add(directNote)
                    Log.i(TAG, "Fast MP4 trim unavailable for clip #$clipNum; decoding directly from sourceUri in HD")
                    exportManager.renderFaceTrackedDirectFromUri(
                        sourceUri = sourceUri,
                        clip = draftClip,
                        motionTrack = motionTrack,
                        clipFileKey = clipFileKey,
                        seekStartSec = suggestion.startTimeSec,
                        renderOptions = clipRenderOptions,
                        onAutoFix = { fixMsg ->
                            if (fixMsg !in autoFixes) autoFixes.add(fixMsg)
                        },
                        onFrameProgress = frameProgressCallback,
                    )
                }

                val finalFile = when {
                    rendered != null && rendered.exists() && rendered.length() > 4_096L -> rendered
                    hasRawTrim && rawTrimmedFile != null -> {
                        rawFallbackCount++
                        rawTrimmedFile
                    }
                    else -> null
                }

                if (finalFile != null) {
                    renderedClips.add(draftClip.copy(localFilePath = finalFile.absolutePath))
                } else {
                    val skipNote = "Skipped unreadable segment #$clipNum (${suggestion.startTimeSec}s-${suggestion.endTimeSec}s)"
                    Log.w(TAG, skipNote)
                    if (skipNote !in autoFixes) autoFixes.add(skipNote)
                }

                if (renderOptions.lowEndDeviceMode) {
                    System.gc()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Auto-isolating error on clip #$clipNum: ${t.message}", t)
                val note = "Auto-isolated an encoder error on clip #$clipNum and continued"
                if (note !in autoFixes) autoFixes.add(note)
            }
        }

        if (rawFallbackCount > 0) {
            autoFixes.add("Fast-saved $rawFallbackCount clip(s) with original trim after encoder limit")
        }
        return renderedClips
    }

    private fun buildAutoFixSummary(autoFixes: List<String>): String? {
        if (autoFixes.isEmpty()) return null
        return "Auto-Fix active: ${autoFixes.distinct().take(2).joinToString(" • ")}"
    }

    private fun sanitizeClipForCloud(clip: GeneratedClip): GeneratedClip = clip.copy(
        title = clip.title.trim().ifBlank { "Viral Clip" }.take(120),
        openingHook = clip.openingHook.trim().ifBlank { clip.title }.take(160),
        hookSummary = clip.hookSummary.trim().take(300),
        sourceLabel = clip.sourceLabel.trim().ifBlank { "Video" }.take(120),
        durationSec = clip.durationSec.coerceIn(1L, 600L),
        viralScore = clip.viralScore.coerceIn(0L, 100L),
        faceCenterX = clip.faceCenterX.coerceIn(0.0, 1.0),
        faceCenterY = clip.faceCenterY.coerceIn(0.0, 1.0),
        faceDetectedCount = clip.faceDetectedCount.coerceAtLeast(0L),
        hashtags = clip.hashtags.map { it.trim().take(40) }.filter { it.isNotBlank() }.take(8),
    )

    private suspend fun saveAndNotifyClips(
        context: Context,
        repository: ClipRepository,
        clips: List<GeneratedClip>,
        notificationsAllowed: Boolean,
        fallbackNote: String?,
        autoFixes: MutableList<String>,
        onSyncProgress: (Float, String) -> Unit,
    ) {
        val sanitizedClips = clips.map(::sanitizeClipForCloud)
        onSyncProgress(0.94f, "Saving ${sanitizedClips.size} clips to cloud history…")

        var saveResult = repository.saveGeneratedClips(sanitizedClips)
        if (saveResult.isFailure) {
            // Auto Error Fix: retry transient Firestore sync once after a short backoff
            val err = saveResult.exceptionOrNull()
            val retryable = err is IOException ||
                (err is FirebaseFirestoreException && err.code in setOf(
                    FirebaseFirestoreException.Code.UNAVAILABLE,
                    FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                    FirebaseFirestoreException.Code.ABORTED,
                    FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
                ))
            if (retryable) {
                onSyncProgress(0.96f, "Auto-Fixing: temporary cloud sync drop, retrying…")
                autoFixes.add("Auto-retried cloud history sync")
                delay(1800L)
                saveResult = repository.saveGeneratedClips(sanitizedClips)
            }
        }

        saveResult.onSuccess { savedIds ->
            onSyncProgress(1.0f, "All ${sanitizedClips.size} clips saved!")
            val firstId = savedIds.firstOrNull()
            val firstTitle = sanitizedClips.firstOrNull()?.title ?: "Short Clip"
            val notified = if (notificationsAllowed) {
                ClipNotificationHelper.showClipsReadyNotification(
                    context = context,
                    clipCount = sanitizedClips.size,
                    firstClipTitle = firstTitle,
                    firstClipId = firstId,
                )
            } else {
                false
            }
            val finalNote = buildAutoFixSummary(autoFixes) ?: fallbackNote
            _status.value = GenerationStatus.Completed(
                generatedCount = sanitizedClips.size,
                firstClipId = firstId,
                notified = notified,
                note = finalNote,
            )
            _lastEventMessage.value = if (notified) {
                "${sanitizedClips.size} clips ready (100%)! Notification sent."
            } else {
                "${sanitizedClips.size} clips generated (100%) and saved to History."
            }
        }.onFailure { err ->
            val (friendly, tech) = diagnoseError(err, "Syncing to cloud history")
            failWithNotification(
                context = context,
                notificationsAllowed = notificationsAllowed,
                stageLabel = "Syncing to cloud history",
                failedAtPercent = 95,
                message = friendly,
                technicalDetail = tech,
            )
        }
    }

    private fun failWithNotification(
        context: Context,
        notificationsAllowed: Boolean,
        stageLabel: String,
        failedAtPercent: Int,
        message: String,
        technicalDetail: String?,
    ) {
        _status.value = GenerationStatus.Failed(
            message = message,
            stageLabel = stageLabel,
            technicalDetail = technicalDetail,
            failedAtPercent = failedAtPercent.coerceIn(0, 100),
        )
        if (notificationsAllowed) {
            ClipNotificationHelper.showGenerationErrorNotification(
                context = context,
                stageLabel = stageLabel,
                failedAtPercent = failedAtPercent,
                errorMessage = message,
            )
        }
        _lastEventMessage.value = "Failed at $failedAtPercent%: $message"
    }

    internal fun diagnoseError(error: Throwable, stageLabel: String): Pair<String, String> {
        val rawMsg = error.localizedMessage?.trim().orEmpty()
        val tech = "${error.javaClass.simpleName}: ${rawMsg.ifBlank { error.toString() }}".take(240)

        val friendly = when {
            error is TimeoutCancellationException || error is SocketTimeoutException ->
                "Request timed out during $stageLabel. Tap Auto-Fix & Retry to recover automatically."

            error is UnknownHostException ->
                "No internet connection detected during $stageLabel. Reconnect to Wi-Fi or mobile data and tap Auto-Fix & Retry."

            error is SecurityException ->
                "Lost read access to the selected video file. Tap 'Choose Video from Device' again and retry."

            error is OutOfMemoryError ->
                "Your phone ran low on memory while processing this video. Tap Auto-Fix & Retry to switch to safe 24fps mode."

            rawMsg.contains("API key", ignoreCase = true) ||
                rawMsg.contains("401", ignoreCase = true) ||
                rawMsg.contains("403", ignoreCase = true) ||
                rawMsg.contains("PERMISSION_DENIED", ignoreCase = true) ->
                "Your Gemini API key was rejected or lacks permission. Tap Auto-Fix & Retry to open your Gemini API Key settings."

            rawMsg.contains("429", ignoreCase = true) ||
                rawMsg.contains("quota", ignoreCase = true) ||
                rawMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ->
                "Your Gemini API key hit its rate limit or free quota. Wait 1 minute or tap Auto-Fix & Retry."

            error is FirebaseFirestoreException ->
                "Cloud sync failed (${error.code.name}): ${error.localizedMessage ?: "Check your connection and sign-in status."}"

            error is IOException ->
                "Network or file read error during $stageLabel: ${rawMsg.ifBlank { "Tap Auto-Fix & Retry." }}"

            rawMsg.isNotBlank() -> rawMsg
            else -> "Unexpected error during $stageLabel. Tap Auto-Fix & Retry."
        }
        return friendly to tech
    }
}

package com.example.ui.screens

import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.SeoPostKit
import com.example.data.AiDirectorBlueprint
import com.example.data.AspectRatioOption
import com.example.data.BackgroundBeatPreset
import com.example.data.CaptionLanguage
import com.example.data.CaptionPosition
import com.example.data.CaptionSizeOption
import com.example.data.CaptionStyle
import com.example.data.ClipSpeedOption
import com.example.data.ExportQualityOption
import com.example.data.FramingLayoutMode
import com.example.data.GeneratedClip
import com.example.data.IntroTransition
import com.example.data.MotionPanMode
import com.example.data.RenderFpsOption
import com.example.data.SfxPackPreset
import com.example.data.StudioRenderOptions
import com.example.data.VideoFilterPreset
import com.example.data.formatTimecode
import com.example.data.parseCaptionCues
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import com.example.media.AutoBestEditEngine
import com.example.media.ClipExportManager
import com.example.media.FaceMotionTrack
import com.example.media.SocialPublishPackage
import com.example.media.SocialTarget
import com.example.ui.components.Interactive3DShowcaseStage
import com.example.ui.components.Interactive3DStudioCard
import com.example.ui.components.Studio3DFaceRadarOverlay
import com.example.ui.components.Studio3DShimmerButton
import com.example.ui.components.StudioAmbient3DBackground
import com.example.ui.components.studio3DEntrance
import com.example.ui.theme.CoralPulse
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ViralAmber
import kotlinx.coroutines.delay
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipPreviewScreen(
    clip: GeneratedClip,
    motionTrack: FaceMotionTrack? = null,
    exportBusy: Boolean,
    translatingCaptions: Boolean = false,
    optimizingSeo: Boolean = false,
    runningAiDirector: Boolean = false,
    initialFilter: VideoFilterPreset = VideoFilterPreset.ORIGINAL,
    renderOptions: StudioRenderOptions = StudioRenderOptions(filterPreset = initialFilter),
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onFilterChanged: (VideoFilterPreset) -> Unit = {},
    onUpdateRenderOptions: (StudioRenderOptions) -> Unit = {},
    onCopyHookAndTags: (String) -> Unit = {},
    onTranslateCaptions: (
        currentHook: String,
        currentCaptionText: String,
        targetLanguage: CaptionLanguage,
        onResult: (newHook: String, newCaptions: String, newLanguage: CaptionLanguage) -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    onOptimizeSeo: (
        currentTitle: String,
        currentHook: String,
        currentCaptionText: String,
        onResult: (SeoPostKit) -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    onRunAiDirector: (
        currentTitle: String,
        currentHook: String,
        currentCaptionText: String,
        onApplied: (AiDirectorBlueprint) -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    onSaveEdits: (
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
    ) -> Unit,
    onSaveFullEdits: ((
        title: String,
        openingHook: String,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        captionText: String,
        faceTrackingEnabled: Boolean,
        faceCenterX: Double,
        aspectRatio: AspectRatioOption,
        startTimeSec: Long,
        durationSec: Long,
        hashtags: List<String>,
    ) -> Unit)? = null,
    onDownload: () -> Unit,
    onShare: (SocialTarget) -> Unit,
    onShareWithPackage: ((SocialTarget, SocialPublishPackage) -> Unit)? = null,
    onReRenderPreview: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    val clipboard = LocalClipboardManager.current

    var title by remember(clip.id) { mutableStateOf(clip.title) }
    var openingHook by remember(clip.id) { mutableStateOf(clip.openingHook.ifBlank { clip.title }) }
    var postDescription by remember(clip.id) { mutableStateOf(clip.hookSummary.ifBlank { clip.openingHook.ifBlank { clip.title } }) }
    var hashtagsInput by remember(clip.id) { mutableStateOf(clip.hashtags.joinToString(" ")) }
    var seoTagsInput by remember(clip.id) {
        mutableStateOf(clip.hashtags.joinToString(", ") { it.removePrefix("#") })
    }
    var captionsEnabled by remember(clip.id) { mutableStateOf(clip.captionsEnabled) }
    var captionStyle by remember(clip.id) { mutableStateOf(clip.resolvedCaptionStyle) }
    var captionLanguage by remember(clip.id) { mutableStateOf(clip.resolvedCaptionLanguage) }
    var captionText by remember(clip.id) { mutableStateOf(clip.captionText) }
    var captionPosition by remember(clip.id, renderOptions.captionPosition) { mutableStateOf(renderOptions.captionPosition) }
    var captionSize by remember(clip.id, renderOptions.captionSize) { mutableStateOf(renderOptions.captionSize) }
    var showHookBanner by remember(clip.id, renderOptions.showHookBanner) { mutableStateOf(renderOptions.showHookBanner) }
    var cinematicVignette by remember(clip.id, renderOptions.cinematicVignette) { mutableStateOf(renderOptions.cinematicVignette) }
    var faceTrackingEnabled by remember(clip.id) { mutableStateOf(clip.faceTrackingEnabled) }
    var faceCenterX by remember(clip.id) { mutableFloatStateOf(clip.faceCenterX.toFloat()) }
    var aspectRatio by remember(clip.id) { mutableStateOf(clip.resolvedAspectRatio) }
    var startTimeSec by remember(clip.id) { mutableFloatStateOf(clip.startTimeSec.coerceAtLeast(0L).toFloat()) }
    var durationSec by remember(clip.id) { mutableFloatStateOf(clip.durationSec.coerceIn(5L, 60L).toFloat()) }
    var selectedFilter by remember(clip.id, initialFilter) { mutableStateOf(initialFilter) }
    var selectedPanMode by remember(clip.id, renderOptions.motionPanMode) { mutableStateOf(renderOptions.motionPanMode) }
    var autoZoomEnabled by remember(clip.id, renderOptions.autoZoomEnabled) { mutableStateOf(renderOptions.autoZoomEnabled) }
    var manualZoom by remember(clip.id, renderOptions.manualZoomOverride) { mutableStateOf(renderOptions.manualZoomOverride) }
    var verticalHeadroom by remember(clip.id, renderOptions.verticalHeadroom) {
        mutableFloatStateOf(renderOptions.verticalHeadroom ?: 0.35f)
    }
    var introTransition by remember(clip.id, renderOptions.introTransition) { mutableStateOf(renderOptions.introTransition) }
    var sfxPack by remember(clip.id, renderOptions.sfxPack) { mutableStateOf(renderOptions.sfxPack) }
    var backgroundBeat by remember(clip.id, renderOptions.backgroundBeat) { mutableStateOf(renderOptions.backgroundBeat) }
    var zoomPunchesEnabled by remember(clip.id, renderOptions.zoomPunchesEnabled) { mutableStateOf(renderOptions.zoomPunchesEnabled) }
    var cameraShakeEnabled by remember(clip.id, renderOptions.cameraShakeEnabled) { mutableStateOf(renderOptions.cameraShakeEnabled) }
    var voiceClarityBoost by remember(clip.id, renderOptions.voiceClarityBoost) { mutableStateOf(renderOptions.voiceClarityBoost) }
    var audioSyncOffsetMs by remember(clip.id, renderOptions.audioSyncOffsetMs) { mutableFloatStateOf(renderOptions.audioSyncOffsetMs.toFloat()) }
    var framingLayout by remember(clip.id, renderOptions.framingLayout) { mutableStateOf(renderOptions.framingLayout) }
    var clipSpeed by remember(clip.id, renderOptions.clipSpeed) { mutableStateOf(renderOptions.clipSpeed) }
    var exportQuality by remember(clip.id, renderOptions.exportQuality) { mutableStateOf(renderOptions.exportQuality) }
    var lowEndDeviceMode by remember(clip.id, renderOptions.lowEndDeviceMode) { mutableStateOf(renderOptions.lowEndDeviceMode) }
    var showProgressBar by remember(clip.id, renderOptions.showProgressBar) { mutableStateOf(renderOptions.showProgressBar) }
    var directorSummary by remember(clip.id, renderOptions.directorSummary) { mutableStateOf(renderOptions.directorSummary) }
    var showcase3DFloat by remember(clip.id) { mutableStateOf(false) }

    fun parsedHashtags(): List<String> = hashtagsInput
        .split(Regex("[\\s,]+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .map { if (it.startsWith("#")) it else "#$it" }
        .distinct()
        .take(10)

    fun parsedSeoTags(): List<String> = seoTagsInput
        .split(Regex("[,\\n]+"))
        .map { it.trim().removePrefix("#") }
        .filter { it.isNotBlank() }
        .distinct()
        .take(12)

    fun buildPublishPackage(): SocialPublishPackage = SocialPublishPackage(
        title = title.ifBlank { clip.title },
        description = postDescription.ifBlank { openingHook },
        hashtags = parsedHashtags().ifEmpty { clip.hashtags },
        tags = parsedSeoTags(),
    )

    fun dispatchShare(target: SocialTarget) {
        val pkg = buildPublishPackage()
        if (onShareWithPackage != null) {
            onShareWithPackage(target, pkg)
        } else {
            onShare(target)
        }
    }

    var isPlaying by remember(clip.id) { mutableStateOf(true) }
    var isMuted by remember(clip.id) { mutableStateOf(false) }
    var playbackSpeed by remember(clip.id) { mutableFloatStateOf(1.0f) }
    var mediaPlayerRef by remember(clip.id) { mutableStateOf<MediaPlayer?>(null) }
    var playbackSec by remember(clip.id) { mutableFloatStateOf(0f) }

    val localFile = remember(clip.localFilePath) {
        clip.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 1024L }
    }
    // When playing a rendered MP4 that already has burned-in hook & captions, hide live Compose
    // caption overlays by default so captions never double-stack — auto-show if user edits overlays
    val hasUnsavedOverlayEdits = remember(
        openingHook,
        captionsEnabled,
        captionStyle,
        captionText,
        captionPosition,
        captionSize,
        showHookBanner,
        clip,
        renderOptions,
    ) {
        openingHook != clip.openingHook.ifBlank { clip.title } ||
            captionsEnabled != clip.captionsEnabled ||
            captionStyle != clip.resolvedCaptionStyle ||
            captionText != clip.captionText ||
            captionPosition != CaptionPosition.BOTTOM ||
            captionSize != CaptionSizeOption.STANDARD ||
            !showHookBanner
    }
    var forceLiveHudOverlay by remember(clip.id) { mutableStateOf(localFile == null) }
    val showLiveCaptionOverlay = forceLiveHudOverlay || localFile == null || hasUnsavedOverlayEdits

    val cues = remember(captionText, clip.durationSec) {
        parseCaptionCues(captionText, clip.durationSec)
    }

    // Compute live face-tracking coordinates following the recorded speaker motion path
    val userManualOffsetX = remember(faceCenterX, motionTrack) {
        if (motionTrack != null && motionTrack.points.isNotEmpty()) {
            (faceCenterX - motionTrack.avgCenterX.toFloat()).coerceIn(-0.35f, 0.35f)
        } else 0f
    }
    val (liveFaceX, liveFaceY) = remember(motionTrack, playbackSec, faceCenterX, clip.faceCenterY, selectedPanMode, verticalHeadroom) {
        if (selectedPanMode == MotionPanMode.LOCKED_CENTER) {
            faceCenterX.coerceIn(0.06f, 0.94f) to verticalHeadroom.coerceIn(0.20f, 0.55f)
        } else if (motionTrack != null && motionTrack.points.isNotEmpty()) {
            val sample = motionTrack.sampleFrameAt(
                elapsedSec = playbackSec,
                fallbackX = faceCenterX,
                fallbackY = clip.faceCenterY.toFloat(),
                panMode = selectedPanMode,
            )
            (sample.centerX + userManualOffsetX).coerceIn(0.06f, 0.94f) to sample.centerY.coerceIn(0.14f, 0.78f)
        } else {
            faceCenterX.coerceIn(0.06f, 0.94f) to verticalHeadroom.coerceIn(0.20f, 0.55f)
        }
    }

    // Drive synchronized preview caption & word-level karaoke ticker (locked to real MediaPlayer clock when playing!)
    LaunchedEffect(clip.id, isPlaying, playbackSpeed, mediaPlayerRef) {
        val total = clip.durationSec.coerceAtLeast(4L).toFloat()
        while (isPlaying) {
            delay(200L)
            val realPosSec = runCatching {
                val mp = mediaPlayerRef
                if (mp != null && mp.isPlaying) mp.currentPosition / 1000f else null
            }.getOrNull()
            playbackSec = realPosSec ?: ((playbackSec + 0.2f * playbackSpeed) % total)
        }
    }

    // Apply mute & speed changes live to MediaPlayer
    LaunchedEffect(mediaPlayerRef, isMuted, playbackSpeed) {
        val mp = mediaPlayerRef ?: return@LaunchedEffect
        runCatching {
            val vol = if (isMuted) 0f else 1f
            mp.setVolume(vol, vol)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = mp.playbackParams
                params.speed = playbackSpeed
                mp.playbackParams = params
            }
        }
    }

    val activeCueIndex = remember(cues, playbackSec) {
        cues.indexOfLast { playbackSec >= it.startSec }.let { if (it < 0) 0 else it }
    }
    val activeCue = cues.getOrNull(activeCueIndex)
    val nextCueStart = cues.getOrNull(activeCueIndex + 1)?.startSec ?: clip.durationSec.coerceAtLeast(4L).toFloat()
    val wordProgress = remember(activeCue, nextCueStart, playbackSec) {
        val span = (nextCueStart - (activeCue?.startSec ?: 0f)).coerceAtLeast(0.8f)
        ((playbackSec - (activeCue?.startSec ?: 0f)) / span).coerceIn(0f, 1f)
    }
    val activeCaption = activeCue?.text?.ifBlank { title } ?: title

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        StudioAmbient3DBackground(showPerspectiveGrid = true)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Preview Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("preview_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = clip.resolvedSourceType.label + " • " + formatTimecode(clip.startTimeSec) + "–" + formatTimecode(clip.endTimeSec) + " • " + captionLanguage.nativeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Viral Hook Score ${clip.viralScore}/100",
                        style = MaterialTheme.typography.titleSmall,
                        color = CoralPulse
                    )
                }
                // 3D Stage Tilt Showcase Toggle
                IconButton(
                    onClick = { showcase3DFloat = !showcase3DFloat },
                    modifier = Modifier.testTag("toggle_3d_stage_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ViewInAr,
                        contentDescription = "Toggle 3D Stage Showcase",
                        tint = if (showcase3DFloat) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (clip.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.cd_favorite),
                        tint = if (clip.favorite) CoralPulse else MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Interactive 3D Showcase Video Stage (drag to tilt in 3D or tap 3D button!)
                Interactive3DShowcaseStage(
                    showcaseFloatEnabled = showcase3DFloat,
                    rimColor = if (faceTrackingEnabled) ElectricCyan else CoralPulse,
                    modifier = Modifier
                        .widthIn(max = 310.dp)
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio.ratio)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF191D2A),
                                    Color(0xFF0E121A),
                                    Color(0xFF102424)
                                )
                            )
                        )
                        .clickable { isPlaying = !isPlaying }
                        .testTag("clip_video_preview_stage")
                ) {
                    if (localFile != null) {
                        key(localFile.absolutePath, clip.exportedCount) {
                            var videoPrepared by remember(localFile.absolutePath, clip.exportedCount) {
                                mutableStateOf(false)
                            }
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        setVideoURI(Uri.fromFile(localFile))
                                        setOnPreparedListener { mp ->
                                            videoPrepared = true
                                            mp.isLooping = true
                                            mediaPlayerRef = mp
                                            val vol = if (isMuted) 0f else 1f
                                            runCatching { mp.setVolume(vol, vol) }
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && playbackSpeed != 1f) {
                                                runCatching {
                                                    val params = mp.playbackParams
                                                    params.speed = playbackSpeed
                                                    mp.playbackParams = params
                                                }
                                            }
                                            if (isPlaying) start()
                                        }
                                    }
                                },
                                update = { view ->
                                    if (!videoPrepared) return@AndroidView
                                    if (isPlaying && !view.isPlaying) {
                                        runCatching { view.start() }
                                    } else if (!isPlaying && view.isPlaying) {
                                        runCatching { view.pause() }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else if (!clip.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = clip.thumbnailUrl,
                            contentDescription = clip.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Bottom readability scrim (only when showing live Compose overlays or fallback thumbnail)
                    if (showLiveCaptionOverlay) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.25f),
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.65f)
                                        )
                                    )
                                )
                        )
                    }

                    // Animated 3D Face-Tracking Radar Reticle & Pan Vector Overlay (toggleable via HUD)
                    if (faceTrackingEnabled && showLiveCaptionOverlay) {
                        Studio3DFaceRadarOverlay(
                            focusX = liveFaceX,
                            focusY = liveFaceY,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Status Pills (Top)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (faceTrackingEnabled) {
                            val panPct = (liveFaceX * 100).toInt()
                            val hasMotionPath = motionTrack != null && motionTrack.points.size >= 2
                            Surface(
                                color = Color.Black.copy(alpha = 0.70f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.75f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.CenterFocusStrong, null, tint = ElectricCyan, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = when {
                                            hasMotionPath -> "${selectedPanMode.label} ${panPct}% • ${aspectRatio.wireValue}"
                                            clip.faceDetectedCount > 0 -> "${selectedPanMode.label} (${clip.faceDetectedCount}) • ${panPct}%"
                                            else -> "${selectedPanMode.label} • ${panPct}%"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ElectricCyan
                                    )
                                }
                            }
                        }
                    }

                    // Mute & Play/Pause indicators (Top End)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.58f),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { isMuted = !isMuted }
                                .testTag("preview_mute_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = if (isMuted) "Unmute clip" else "Mute clip",
                                    tint = if (isMuted) CoralPulse else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Surface(
                            color = Color.Black.copy(alpha = 0.58f),
                            shape = CircleShape,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_pause),
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Opening 0-3s Hook Banner Overlay (respects showHookBanner toggle)
                    if (showHookBanner && showLiveCaptionOverlay && openingHook.isNotBlank() && playbackSec <= 3.2f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 54.dp, start = 14.dp, end = 14.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.horizontalGradient(listOf(CoralPulse, Color(0xFFFF8C42)))
                                )
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                .testTag("preview_hook_banner")
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Bolt, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = openingHook,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    maxLines = 2,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    // Live Styled Captions Overlay (positioned by captionPosition & scaled by captionSize)
                    if (showLiveCaptionOverlay && captionsEnabled && activeCaption.isNotBlank()) {
                        val captionAlign = when (captionPosition) {
                            CaptionPosition.TOP -> Alignment.TopCenter
                            CaptionPosition.MIDDLE -> Alignment.Center
                            CaptionPosition.BOTTOM -> Alignment.BottomCenter
                        }
                        val captionMod = when (captionPosition) {
                            CaptionPosition.TOP -> Modifier
                                .align(captionAlign)
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = if (showHookBanner) 108.dp else 62.dp)
                            CaptionPosition.MIDDLE -> Modifier
                                .align(captionAlign)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                            CaptionPosition.BOTTOM -> Modifier
                                .align(captionAlign)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 22.dp)
                        }
                        Box(
                            modifier = captionMod,
                            contentAlignment = Alignment.Center
                        ) {
                            LiveCaptionPreviewBadge(
                                text = activeCaption,
                                style = captionStyle,
                                wordProgress = wordProgress,
                                sizeScale = captionSize.scale
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Quick Playback Speed & Live HUD Controls Bar
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 420.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(0.75f to "0.75x", 1.0f to "1x", 1.25f to "1.25x", 1.5f to "1.5x").forEach { (spd, label) ->
                        FilterChip(
                            selected = kotlin.math.abs(playbackSpeed - spd) < 0.01f,
                            onClick = { playbackSpeed = spd },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                selectedLabelColor = ElectricCyan
                            ),
                            modifier = Modifier.testTag("speed_chip_${label.replace(".", "_")}")
                        )
                    }
                    if (localFile != null) {
                        FilterChip(
                            selected = forceLiveHudOverlay,
                            onClick = { forceLiveHudOverlay = !forceLiveHudOverlay },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (forceLiveHudOverlay) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                                    contentDescription = "Toggle tracking HUD",
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            label = {
                                Text(
                                    "HUD",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                                selectedLabelColor = CoralPulse
                            ),
                            modifier = Modifier.testTag("toggle_hud_overlay_chip")
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Direct Upload & Viral Post Kit Card (YouTube Shorts, Facebook Reels, TikTok, Instagram Reels)
                Interactive3DStudioCard(
                    accentGlow = CoralPulse,
                    cornerRadius = 20.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .studio3DEntrance(delayMillis = 40)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Direct Upload & Viral Post Kit",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (exportBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = CoralPulse)
                            } else if (clip.exportedCount > 0) {
                                Text(
                                    text = "${clip.exportedCount} exports",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                        }

                        // Row 1: YouTube Shorts & Facebook Reels Direct Upload
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { dispatchShare(SocialTarget.YOUTUBE_SHORTS) },
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD91A2A)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("export_youtube_button")
                            ) {
                                Icon(Icons.Filled.SmartDisplay, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("YT Shorts", color = Color.White, maxLines = 1)
                            }

                            Button(
                                onClick = { dispatchShare(SocialTarget.FACEBOOK_REELS) },
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1877F2)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("export_facebook_button")
                            ) {
                                Icon(Icons.Filled.Public, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("FB Reels", color = Color.White, maxLines = 1)
                            }
                        }

                        // Row 2: TikTok & Instagram Reels Direct Upload
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { dispatchShare(SocialTarget.TIKTOK) },
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF141821)),
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("export_tiktok_button")
                            ) {
                                Icon(Icons.Filled.MusicNote, null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.preview_export_tiktok), color = Color.White, maxLines = 1)
                            }

                            Button(
                                onClick = { dispatchShare(SocialTarget.INSTAGRAM_REELS) },
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CoralPulse),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("export_reels_button")
                            ) {
                                Icon(Icons.Filled.SlowMotionVideo, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.preview_export_reels), maxLines = 1)
                            }
                        }

                        // Row 3: Save to Gallery & More Apps
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDownload,
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("export_download_button")
                            ) {
                                Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.preview_download))
                            }

                            OutlinedButton(
                                onClick = { dispatchShare(SocialTarget.SHARE_SHEET) },
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("export_share_button")
                            ) {
                                Icon(Icons.Filled.Share, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.preview_share))
                            }
                        }

                        // Editable Viral Post Kit (Title, Description, Hashtags & SEO Tags + 1-tap AI Optimizer)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.Tag, null, tint = ViralAmber, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Title, Tags & Hashtags",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onOptimizeSeo(title, openingHook, captionText) { kit ->
                                                if (kit.title.isNotBlank()) title = kit.title.take(100)
                                                if (kit.description.isNotBlank()) postDescription = kit.description.take(260)
                                                if (kit.hashtags.isNotEmpty()) hashtagsInput = kit.hashtags.joinToString(" ")
                                                if (kit.seoTags.isNotEmpty()) seoTagsInput = kit.seoTags.joinToString(", ")
                                            }
                                        },
                                        enabled = !optimizingSeo,
                                        border = BorderStroke(1.dp, ViralAmber.copy(alpha = 0.65f)),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("ai_optimize_seo_button")
                                    ) {
                                        if (optimizingSeo) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = ViralAmber)
                                            Spacer(Modifier.width(6.dp))
                                            Text("Optimizing…", color = ViralAmber)
                                        } else {
                                            Icon(Icons.Filled.AutoAwesome, null, tint = ViralAmber, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("AI SEO Kit", color = ViralAmber)
                                        }
                                    }
                                }

                                Text(
                                    text = "Automatically attached & copied to your clipboard when uploading to YouTube Shorts, Facebook Reels, TikTok, or Instagram.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                OutlinedTextField(
                                    value = postDescription,
                                    onValueChange = { postDescription = it.take(300) },
                                    label = { Text("Post Description / Caption") },
                                    minLines = 2,
                                    maxLines = 3,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("preview_post_description_input")
                                )

                                OutlinedTextField(
                                    value = hashtagsInput,
                                    onValueChange = { hashtagsInput = it.take(220) },
                                    label = { Text("Hashtags (#shorts #reels #viral)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("preview_hashtags_input")
                                )

                                OutlinedTextField(
                                    value = seoTagsInput,
                                    onValueChange = { seoTagsInput = it.take(240) },
                                    label = { Text("SEO Tags (comma-separated for YT / FB)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("preview_seo_tags_input")
                                )

                                OutlinedButton(
                                    onClick = {
                                        val copy = ClipExportManager.formatPostCopy(
                                            buildPublishPackage(),
                                            SocialTarget.YOUTUBE_SHORTS
                                        )
                                        clipboard.setText(AnnotatedString(copy))
                                        onCopyHookAndTags("Copied full Title, Description, Tags & Hashtags!")
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .testTag("copy_hook_hashtags_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Copy Full Post Kit (Title + Tags + Hashtags)")
                                }
                            }
                        }

                        val displayTags = parsedHashtags()
                        if (displayTags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                displayTags.forEach { tag ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = CircleShape
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // AI Auto-Edit Director & Pro FX / SFX / Lip-Sync Studio Card
                Interactive3DStudioCard(
                    accentGlow = ViralAmber,
                    cornerRadius = 20.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .studio3DEntrance(delayMillis = 65)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.MovieFilter, null, tint = ViralAmber, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "AI Director & Pro FX Studio",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = "Gemini tailors transitions, SFX, zoom punches, color grade & voice DSP to this clip",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // 1-Tap Instant Auto Best Edit (zero-latency smart framing, 1.15x pace, zoom punches, SFX & Voice DSP)
                        Button(
                            onClick = {
                                val (srcW, srcH) = renderOptions.effectiveExportQuality.resolveDimensions(aspectRatio)
                                val result = AutoBestEditEngine.optimizeForClip(
                                    baseOptions = renderOptions.copy(
                                        lowEndDeviceMode = lowEndDeviceMode,
                                        exportQuality = exportQuality,
                                    ),
                                    motionTrack = motionTrack,
                                    facesDetected = clip.faceDetectedCount.toInt(),
                                    sourceWidth = if (clip.resolvedAspectRatio == AspectRatioOption.VERTICAL_9_16) 1920 else srcW,
                                    sourceHeight = if (clip.resolvedAspectRatio == AspectRatioOption.VERTICAL_9_16) 1080 else srcH,
                                    targetAspect = aspectRatio,
                                    durationSec = durationSec.toLong().coerceIn(5L, 60L),
                                    captionText = captionText,
                                    openingHook = openingHook,
                                    currentCaptionStyle = captionStyle,
                                )
                                val opt = result.renderOptions
                                framingLayout = opt.framingLayout
                                selectedPanMode = opt.motionPanMode
                                autoZoomEnabled = opt.autoZoomEnabled
                                clipSpeed = opt.clipSpeed
                                selectedFilter = opt.filterPreset
                                introTransition = opt.introTransition
                                sfxPack = opt.sfxPack
                                zoomPunchesEnabled = opt.zoomPunchesEnabled
                                cameraShakeEnabled = opt.cameraShakeEnabled
                                voiceClarityBoost = opt.voiceClarityBoost
                                showHookBanner = opt.showHookBanner
                                cinematicVignette = opt.cinematicVignette
                                showProgressBar = opt.showProgressBar
                                captionStyle = result.recommendedCaptionStyle
                                directorSummary = result.summary
                                onFilterChanged(opt.filterPreset)
                                onUpdateRenderOptions(opt)
                                onCopyHookAndTags("Auto Best Edit applied: ${result.summary}")
                            },
                            enabled = !exportBusy && !runningAiDirector,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCyan,
                                contentColor = ObsidianBg
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("preview_auto_best_edit_button")
                        ) {
                            Icon(Icons.Filled.AutoFixHigh, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Auto Best Edit (1-Tap Instant)", fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = {
                                onRunAiDirector(title, openingHook, captionText) { bp ->
                                    introTransition = bp.introTransition
                                    sfxPack = bp.sfxPack
                                    selectedFilter = bp.filterPreset
                                    selectedPanMode = bp.motionPanMode
                                    captionStyle = bp.captionStyle
                                    backgroundBeat = bp.backgroundBeat
                                    zoomPunchesEnabled = bp.zoomPunchesEnabled
                                    cameraShakeEnabled = bp.cameraShakeEnabled
                                    voiceClarityBoost = bp.voiceClarityBoost
                                    showHookBanner = bp.showHookBanner
                                    cinematicVignette = bp.cinematicVignette
                                    directorSummary = bp.directorSummary
                                }
                            },
                            enabled = !runningAiDirector && !exportBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ViralAmber,
                                contentColor = ObsidianBg
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("ai_director_edit_button")
                        ) {
                            if (runningAiDirector) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = ObsidianBg
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Gemini Directing FX & SFX…", fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("AI Auto-Edit This Clip (Gemini Director)", fontWeight = FontWeight.Bold)
                            }
                        }

                        if (!directorSummary.isNullOrBlank()) {
                            Surface(
                                color = ViralAmber.copy(alpha = 0.13f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ViralAmber.copy(alpha = 0.42f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, null, tint = ViralAmber, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "AI Director Plan: ${directorSummary.orEmpty()}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        // Intro Transition Selector
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Opening Transition",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = introTransition.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CoralPulse
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(IntroTransition.entries) { tr ->
                                    FilterChip(
                                        selected = tr == introTransition,
                                        onClick = {
                                            introTransition = tr
                                            onUpdateRenderOptions(renderOptions.copy(introTransition = tr))
                                        },
                                        label = { Text(tr.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                            selectedLabelColor = CoralPulse
                                        ),
                                        modifier = Modifier.testTag("preview_transition_${tr.name}")
                                    )
                                }
                            }
                        }

                        // SFX Sound Effects Pack Selector
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.GraphicEq, null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "SFX Sound Pack (Synced to Cuts & Hooks)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = sfxPack.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(SfxPackPreset.entries) { pack ->
                                    FilterChip(
                                        selected = pack == sfxPack,
                                        onClick = {
                                            sfxPack = pack
                                            onUpdateRenderOptions(renderOptions.copy(sfxPack = pack))
                                        },
                                        label = { Text(pack.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("preview_sfx_${pack.name}")
                                    )
                                }
                            }
                            Text(
                                text = sfxPack.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Background Music Bed (Auto-Ducked under Voice)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.MusicNote, null, tint = ViralAmber, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Background Music Bed (Auto-Ducked)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = backgroundBeat.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ViralAmber
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(BackgroundBeatPreset.entries) { beat ->
                                    FilterChip(
                                        selected = beat == backgroundBeat,
                                        onClick = {
                                            backgroundBeat = beat
                                            onUpdateRenderOptions(renderOptions.copy(backgroundBeat = beat))
                                        },
                                        label = { Text(beat.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                            selectedLabelColor = ViralAmber
                                        ),
                                        modifier = Modifier.testTag("preview_beat_${beat.name}")
                                    )
                                }
                            }
                        }

                        // Motion FX & Studio Voice Clarity Toggles
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = zoomPunchesEnabled,
                                    onClick = {
                                        val next = !zoomPunchesEnabled
                                        zoomPunchesEnabled = next
                                        onUpdateRenderOptions(renderOptions.copy(zoomPunchesEnabled = next))
                                    },
                                    label = { Text(if (zoomPunchesEnabled) "Zoom Punches On" else "Zoom Punches Off") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                        selectedLabelColor = CoralPulse
                                    ),
                                    modifier = Modifier.testTag("preview_zoom_punches_chip")
                                )
                            }
                            item {
                                FilterChip(
                                    selected = cameraShakeEnabled,
                                    onClick = {
                                        val next = !cameraShakeEnabled
                                        cameraShakeEnabled = next
                                        onUpdateRenderOptions(renderOptions.copy(cameraShakeEnabled = next))
                                    },
                                    label = { Text(if (cameraShakeEnabled) "Impact Shake On" else "Impact Shake Off") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                        selectedLabelColor = ViralAmber
                                    ),
                                    modifier = Modifier.testTag("preview_camera_shake_chip")
                                )
                            }
                            item {
                                FilterChip(
                                    selected = voiceClarityBoost,
                                    onClick = {
                                        val next = !voiceClarityBoost
                                        voiceClarityBoost = next
                                        onUpdateRenderOptions(renderOptions.copy(voiceClarityBoost = next))
                                    },
                                    label = { Text(if (voiceClarityBoost) "Voice Clarity On" else "Voice Clarity Off") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("preview_voice_boost_chip")
                                )
                            }
                        }

                        // Audio Lip-Sync Fine-Tune Slider (-500ms..+500ms)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.22f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.Sync, null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        val offsetInt = ((audioSyncOffsetMs / 25f).toInt() * 25)
                                        val signedLabel = if (offsetInt > 0) "+${offsetInt}ms" else "${offsetInt}ms"
                                        Text(
                                            text = "Audio Lip-Sync Fine-Tune ($signedLabel)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    if (audioSyncOffsetMs != 0f) {
                                        TextButton(
                                            onClick = {
                                                audioSyncOffsetMs = 0f
                                                onUpdateRenderOptions(renderOptions.copy(audioSyncOffsetMs = 0))
                                            }
                                        ) {
                                            Text("Reset 0ms", color = ElectricCyan)
                                        }
                                    }
                                }
                                Slider(
                                    value = audioSyncOffsetMs,
                                    onValueChange = { raw ->
                                        val snapped = ((raw / 25f).toInt() * 25).coerceIn(-500, 500)
                                        audioSyncOffsetMs = snapped.toFloat()
                                        onUpdateRenderOptions(renderOptions.copy(audioSyncOffsetMs = snapped))
                                    },
                                    valueRange = -500f..500f,
                                    steps = 39,
                                    colors = SliderDefaults.colors(
                                        thumbColor = ElectricCyan,
                                        activeTrackColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("preview_audio_sync_slider")
                                )
                                Text(
                                    text = "Frame-accurate A/V lock is automatic. Nudge only if the source video itself had audio offset.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // GPU Framing Layout (Face Crop / Blur Cinema / Dual Split Podcast)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.ViewAgenda, null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "GPU Framing Layout",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = framingLayout.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(FramingLayoutMode.entries) { layout ->
                                    FilterChip(
                                        selected = layout == framingLayout,
                                        onClick = {
                                            framingLayout = layout
                                            onUpdateRenderOptions(renderOptions.copy(framingLayout = layout))
                                        },
                                        label = { Text(layout.shortLabel) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("preview_layout_${layout.name}")
                                    )
                                }
                            }
                        }

                        // Viral Retention Pace (Pitch-Locked 1.0x / 1.15x / 1.25x)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.FlashOn, null, tint = ViralAmber, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Viral Retention Pace",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = clipSpeed.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ViralAmber
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(ClipSpeedOption.entries) { spd ->
                                    FilterChip(
                                        selected = spd == clipSpeed,
                                        onClick = {
                                            clipSpeed = spd
                                            onUpdateRenderOptions(renderOptions.copy(clipSpeed = spd))
                                        },
                                        label = { Text(spd.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                            selectedLabelColor = ViralAmber
                                        ),
                                        modifier = Modifier.testTag("preview_pace_${spd.name}")
                                    )
                                }
                            }
                        }

                        // Export HD Quality & Low-End Safe Phone Mode
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val effectiveQual = if (lowEndDeviceMode) ExportQualityOption.HD_720P else exportQuality
                            val (dimW, dimH) = effectiveQual.resolveDimensions(aspectRatio)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.HighQuality, null, tint = CoralPulse, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Export Quality & Phone Mode",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${dimW}×${dimH} • ${if (lowEndDeviceMode) "Safe 24fps" else effectiveQual.shortLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (lowEndDeviceMode) ElectricCyan else CoralPulse
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(ExportQualityOption.entries) { qual ->
                                    FilterChip(
                                        selected = effectiveQual == qual,
                                        onClick = {
                                            exportQuality = qual
                                            val nextLowEnd = if (qual == ExportQualityOption.FULL_HD_1080P) false else lowEndDeviceMode
                                            lowEndDeviceMode = nextLowEnd
                                            onUpdateRenderOptions(
                                                renderOptions.copy(
                                                    exportQuality = qual,
                                                    lowEndDeviceMode = nextLowEnd,
                                                )
                                            )
                                        },
                                        label = { Text(qual.shortLabel) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                            selectedLabelColor = CoralPulse
                                        ),
                                        modifier = Modifier.testTag("preview_quality_${qual.name}")
                                    )
                                }
                                item {
                                    FilterChip(
                                        selected = lowEndDeviceMode,
                                        onClick = {
                                            val next = !lowEndDeviceMode
                                            lowEndDeviceMode = next
                                            if (next) exportQuality = ExportQualityOption.HD_720P
                                            onUpdateRenderOptions(
                                                renderOptions.copy(
                                                    lowEndDeviceMode = next,
                                                    exportQuality = if (next) ExportQualityOption.HD_720P else exportQuality,
                                                    fpsOption = if (next) RenderFpsOption.CINEMA_24 else renderOptions.fpsOption,
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Filled.Memory, contentDescription = null, modifier = Modifier.size(15.dp))
                                        },
                                        label = { Text(if (lowEndDeviceMode) "Safe Low-GPU On" else "Safe Low-GPU") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("preview_low_end_mode_chip")
                                    )
                                }
                            }
                        }

                        if (onReRenderPreview != null) {
                            OutlinedButton(
                                onClick = onReRenderPreview,
                                enabled = !exportBusy && !runningAiDirector,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.2.dp, ElectricCyan.copy(alpha = 0.75f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("preview_rerender_button")
                            ) {
                                if (exportBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = ElectricCyan
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("GPU Re-Rendering Preview…", color = ElectricCyan)
                                } else {
                                    Icon(Icons.Filled.Refresh, null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Apply & Re-Render Live Preview",
                                        color = ElectricCyan,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Edit Hook, Captions, Language, Face Tracking & Format Card
                Interactive3DStudioCard(
                    accentGlow = ElectricCyan,
                    cornerRadius = 20.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .studio3DEntrance(delayMillis = 80)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.preview_edit_captions),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it.take(120) },
                            label = { Text("Clip Title") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = openingHook,
                            onValueChange = { openingHook = it.take(160) },
                            label = { Text("AI Opening Hook (0–3s Attention Line)") },
                            minLines = 1,
                            maxLines = 2,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("preview_hook_input")
                        )

                        if (clip.hookSummary.isNotBlank()) {
                            Surface(
                                color = CoralPulse.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, CoralPulse.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(Icons.Filled.Bolt, null, tint = CoralPulse, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Why this hooks viewers: ${clip.hookSummary}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Bolt, null, tint = CoralPulse, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Opening Hook Banner (0–3s)", style = MaterialTheme.typography.titleSmall)
                            }
                            Switch(
                                checked = showHookBanner,
                                onCheckedChange = { enabled ->
                                    showHookBanner = enabled
                                    onUpdateRenderOptions(renderOptions.copy(showHookBanner = enabled))
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = CoralPulse),
                                modifier = Modifier.testTag("preview_hook_banner_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.ClosedCaption, null, tint = ViralAmber, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Captions Overlay", style = MaterialTheme.typography.titleSmall)
                            }
                            Switch(
                                checked = captionsEnabled,
                                onCheckedChange = { captionsEnabled = it },
                                colors = SwitchDefaults.colors(checkedTrackColor = CoralPulse)
                            )
                        }

                        if (captionsEnabled) {
                            Text(
                                text = "Caption Style (${captionStyle.label})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(CaptionStyle.entries) { style ->
                                    FilterChip(
                                        selected = style == captionStyle,
                                        onClick = { captionStyle = style },
                                        label = { Text(style.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                            selectedLabelColor = ViralAmber
                                        ),
                                        modifier = Modifier.testTag("preview_style_${style.name}")
                                    )
                                }
                            }

                            // Language selector + Instant AI Translate
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Language (${captionLanguage.englishName})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = {
                                        val target = if (captionLanguage == CaptionLanguage.AUTO) CaptionLanguage.EN else captionLanguage
                                        onTranslateCaptions(openingHook, captionText, target) { newHook, newCaps, newLang ->
                                            openingHook = newHook
                                            captionText = newCaps
                                            captionLanguage = newLang
                                        }
                                    },
                                    enabled = !translatingCaptions,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.testTag("translate_captions_button")
                                ) {
                                    if (translatingCaptions) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = CoralPulse)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Translating…")
                                    } else {
                                        Icon(Icons.Filled.Translate, null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("AI Translate")
                                    }
                                }
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(CaptionLanguage.entries) { lang ->
                                    FilterChip(
                                        selected = lang == captionLanguage,
                                        onClick = { captionLanguage = lang },
                                        label = { Text(lang.nativeLabel) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                                            selectedLabelColor = CoralPulse
                                        ),
                                        modifier = Modifier.testTag("preview_lang_${lang.code}")
                                    )
                                }
                            }

                            // Caption Position (Top / Middle / Bottom) & Size (Compact / Standard / Large)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Caption Placement & Size",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${captionPosition.label} • ${captionSize.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(CaptionPosition.entries) { pos ->
                                    FilterChip(
                                        selected = pos == captionPosition,
                                        onClick = {
                                            captionPosition = pos
                                            onUpdateRenderOptions(renderOptions.copy(captionPosition = pos))
                                        },
                                        label = { Text(pos.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("preview_caption_pos_${pos.name}")
                                    )
                                }
                                items(CaptionSizeOption.entries) { sizeOpt ->
                                    FilterChip(
                                        selected = sizeOpt == captionSize,
                                        onClick = {
                                            captionSize = sizeOpt
                                            onUpdateRenderOptions(renderOptions.copy(captionSize = sizeOpt))
                                        },
                                        label = { Text(sizeOpt.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                            selectedLabelColor = ViralAmber
                                        ),
                                        modifier = Modifier.testTag("preview_caption_size_${sizeOpt.name}")
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = captionText,
                                onValueChange = { captionText = it.take(2000) },
                                label = { Text("Exact Spoken Captions (MM:SS Text)") },
                                minLines = 3,
                                maxLines = 7,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.CenterFocusStrong, null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Face Tracking Framing", style = MaterialTheme.typography.titleSmall)
                            }
                            Switch(
                                checked = faceTrackingEnabled,
                                onCheckedChange = { faceTrackingEnabled = it },
                                colors = SwitchDefaults.colors(checkedTrackColor = ElectricCyan)
                            )
                        }

                        if (faceTrackingEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.Tune, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Motion Pan (${selectedPanMode.label})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            faceCenterX = clip.faceCenterX.toFloat().coerceIn(0.06f, 0.94f)
                                            verticalHeadroom = 0.35f
                                            selectedPanMode = MotionPanMode.SMART_FOLLOW
                                            autoZoomEnabled = true
                                            manualZoom = null
                                            onUpdateRenderOptions(
                                                renderOptions.copy(
                                                    motionPanMode = MotionPanMode.SMART_FOLLOW,
                                                    autoZoomEnabled = true,
                                                    manualZoomOverride = null,
                                                    verticalHeadroom = null,
                                                )
                                            )
                                        },
                                        modifier = Modifier.testTag("preview_reset_framing_button")
                                    ) {
                                        Icon(Icons.Filled.RestartAlt, null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Reset", color = ElectricCyan)
                                    }
                                }

                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(MotionPanMode.entries) { mode ->
                                        FilterChip(
                                            selected = mode == selectedPanMode,
                                            onClick = {
                                                selectedPanMode = mode
                                                onUpdateRenderOptions(
                                                    renderOptions.copy(
                                                        motionPanMode = mode,
                                                        autoZoomEnabled = autoZoomEnabled,
                                                        manualZoomOverride = manualZoom,
                                                        verticalHeadroom = verticalHeadroom,
                                                    )
                                                )
                                            },
                                            label = { Text(mode.label) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                                selectedLabelColor = ElectricCyan
                                            ),
                                            modifier = Modifier.testTag("preview_pan_mode_${mode.name}")
                                        )
                                    }
                                }

                                Column {
                                    Text(
                                        text = "Horizontal Pan X (${(faceCenterX * 100).toInt()}%)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Slider(
                                        value = faceCenterX,
                                        onValueChange = { faceCenterX = it },
                                        valueRange = 0.06f..0.94f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = ElectricCyan,
                                            activeTrackColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("preview_pan_x_slider")
                                    )
                                }

                                Column {
                                    Text(
                                        text = "Vertical Headroom Y (${(verticalHeadroom * 100).toInt()}%)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Slider(
                                        value = verticalHeadroom,
                                        onValueChange = { newY ->
                                            verticalHeadroom = newY
                                            onUpdateRenderOptions(
                                                renderOptions.copy(
                                                    motionPanMode = selectedPanMode,
                                                    autoZoomEnabled = autoZoomEnabled,
                                                    manualZoomOverride = manualZoom,
                                                    verticalHeadroom = newY,
                                                )
                                            )
                                        },
                                        valueRange = 0.22f..0.50f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = ElectricCyan,
                                            activeTrackColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("preview_headroom_slider")
                                    )
                                }

                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Filled.ZoomIn, null, tint = CoralPulse, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            val zoomLabel = manualZoom?.let { String.format("%.2fx Manual", it) }
                                                ?: if (autoZoomEnabled) "Auto-Zoom" else "1.00x Fixed"
                                            Text(
                                                text = "Framing Zoom ($zoomLabel)",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        FilterChip(
                                            selected = manualZoom == null && autoZoomEnabled,
                                            onClick = {
                                                manualZoom = null
                                                autoZoomEnabled = !autoZoomEnabled
                                                onUpdateRenderOptions(
                                                    renderOptions.copy(
                                                        motionPanMode = selectedPanMode,
                                                        autoZoomEnabled = autoZoomEnabled,
                                                        manualZoomOverride = null,
                                                        verticalHeadroom = verticalHeadroom,
                                                    )
                                                )
                                            },
                                            label = { Text("Auto") },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                                selectedLabelColor = CoralPulse
                                            ),
                                            modifier = Modifier.testTag("preview_auto_zoom_chip")
                                        )
                                    }
                                    Slider(
                                        value = manualZoom ?: 1.08f,
                                        onValueChange = { z ->
                                            manualZoom = z
                                            onUpdateRenderOptions(
                                                renderOptions.copy(
                                                    motionPanMode = selectedPanMode,
                                                    autoZoomEnabled = autoZoomEnabled,
                                                    manualZoomOverride = z,
                                                    verticalHeadroom = verticalHeadroom,
                                                )
                                            )
                                        },
                                        valueRange = 1.00f..1.35f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = CoralPulse,
                                            activeTrackColor = CoralPulse
                                        ),
                                        modifier = Modifier.testTag("preview_zoom_slider")
                                    )
                                }
                            }
                        }

                        Column {
                            val maxTrimStart = maxOf(60f, clip.startTimeSec.toFloat() + 60f)
                            Text(
                                text = "Clip Start Offset (${formatTimecode(startTimeSec.toLong())})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = startTimeSec.coerceIn(0f, maxTrimStart),
                                onValueChange = { startTimeSec = it },
                                valueRange = 0f..maxTrimStart,
                                colors = SliderDefaults.colors(
                                    thumbColor = ElectricCyan,
                                    activeTrackColor = ElectricCyan
                                ),
                                modifier = Modifier.testTag("preview_start_offset_slider")
                            )
                        }

                        Column {
                            Text(
                                text = "Clip Duration (${durationSec.toInt()}s)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = durationSec,
                                onValueChange = { durationSec = it },
                                valueRange = 5f..60f,
                                colors = SliderDefaults.colors(
                                    thumbColor = CoralPulse,
                                    activeTrackColor = CoralPulse
                                ),
                                modifier = Modifier.testTag("preview_duration_slider")
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AspectRatioOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = opt == aspectRatio,
                                    onClick = { aspectRatio = opt },
                                    label = { Text(opt.wireValue) },
                                    modifier = Modifier.testTag("preview_aspect_${opt.name}")
                                )
                            }
                        }

                        // Color Grade Filter & Cinematic Vignette for Re-render / Export
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.AutoFixHigh, null, tint = ViralAmber, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Export Color Grade",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = selectedFilter.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ViralAmber
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VideoFilterPreset.entries) { preset ->
                                    FilterChip(
                                        selected = preset == selectedFilter,
                                        onClick = {
                                            selectedFilter = preset
                                            onFilterChanged(preset)
                                        },
                                        label = { Text(preset.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                            selectedLabelColor = ViralAmber
                                        ),
                                        modifier = Modifier.testTag("preview_filter_${preset.name}")
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Cinematic Edge Vignette",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Switch(
                                    checked = cinematicVignette,
                                    onCheckedChange = { enabled ->
                                        cinematicVignette = enabled
                                        onUpdateRenderOptions(renderOptions.copy(cinematicVignette = enabled))
                                    },
                                    colors = SwitchDefaults.colors(checkedTrackColor = ViralAmber),
                                    modifier = Modifier.testTag("preview_vignette_switch")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Retention Progress Bar (GPU)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Switch(
                                    checked = showProgressBar,
                                    onCheckedChange = { enabled ->
                                        showProgressBar = enabled
                                        onUpdateRenderOptions(renderOptions.copy(showProgressBar = enabled))
                                    },
                                    colors = SwitchDefaults.colors(checkedTrackColor = ElectricCyan),
                                    modifier = Modifier.testTag("preview_progress_bar_switch")
                                )
                            }
                        }

                        Studio3DShimmerButton(
                            onClick = {
                                val resolvedStart = startTimeSec.toLong().coerceAtLeast(0L)
                                val resolvedDur = durationSec.toLong().coerceIn(5L, 60L)
                                val resolvedTags = parsedHashtags().ifEmpty { clip.hashtags }
                                if (onSaveFullEdits != null) {
                                    onSaveFullEdits(
                                        title,
                                        openingHook,
                                        captionsEnabled,
                                        captionStyle,
                                        captionLanguage,
                                        captionText,
                                        faceTrackingEnabled,
                                        faceCenterX.toDouble(),
                                        aspectRatio,
                                        resolvedStart,
                                        resolvedDur,
                                        resolvedTags,
                                    )
                                } else {
                                    onSaveEdits(
                                        title,
                                        openingHook,
                                        captionsEnabled,
                                        captionStyle,
                                        captionLanguage,
                                        captionText,
                                        faceTrackingEnabled,
                                        faceCenterX.toDouble(),
                                        aspectRatio,
                                        resolvedDur,
                                    )
                                }
                            },
                            enabled = true,
                            height = 50.dp,
                            cornerRadius = 15.dp,
                            modifier = Modifier.testTag("save_clip_edits_button")
                        ) {
                            Icon(Icons.Filled.Save, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_save),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White
                            )
                        }
                    }
                }

                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun LiveCaptionPreviewBadge(
    text: String,
    style: CaptionStyle,
    wordProgress: Float,
    sizeScale: Float = 1.0f,
) {
    val scale = sizeScale.coerceIn(0.8f, 1.25f)
    when (style) {
        CaptionStyle.CAPCUT_BOUNCE, CaptionStyle.CAPCUT_GREEN_POP -> {
            val activeColor = if (style == CaptionStyle.CAPCUT_BOUNCE) {
                Color(0xFFFFE600)
            } else {
                Color(0xFF2BFF88)
            }
            val words = remember(text) { text.uppercase().split(Regex("\\s+")).filter { it.isNotBlank() } }
            val activeIdx = ((words.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            val annotated = buildAnnotatedString {
                words.forEachIndexed { idx, w ->
                    if (idx > 0) append(" ")
                    if (idx == activeIdx) {
                        withStyle(
                            SpanStyle(
                                color = activeColor,
                                fontWeight = FontWeight.Black,
                                fontSize = (21f * scale).sp,
                                shadow = Shadow(color = Color.Black, offset = Offset(0f, 3f), blurRadius = 6f)
                            )
                        ) {
                            append(w)
                        }
                    } else {
                        withStyle(
                            SpanStyle(
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = (18f * scale).sp,
                                shadow = Shadow(color = Color.Black, offset = Offset(0f, 3f), blurRadius = 6f)
                            )
                        ) {
                            append(w)
                        }
                    }
                }
            }
            Text(
                text = annotated,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }

        CaptionStyle.CAPCUT_RED_HIGHLIGHT, CaptionStyle.CAPCUT_BLUE_BOX -> {
            val pillColor = if (style == CaptionStyle.CAPCUT_RED_HIGHLIGHT) {
                Color(0xFFFF2D55)
            } else {
                Color(0xFF1E6BFF)
            }
            val words = remember(text) { text.split(Regex("\\s+")).filter { it.isNotBlank() } }
            val activeIdx = ((words.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            val annotated = buildAnnotatedString {
                words.forEachIndexed { idx, w ->
                    if (idx > 0) append(" ")
                    if (idx == activeIdx) {
                        withStyle(
                            SpanStyle(
                                color = Color.White,
                                background = pillColor,
                                fontWeight = FontWeight.ExtraBold
                            )
                        ) {
                            append(" $w ")
                        }
                    } else {
                        withStyle(
                            SpanStyle(
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                shadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 5f)
                            )
                        ) {
                            append(w)
                        }
                    }
                }
            }
            Text(
                text = annotated,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }

        CaptionStyle.CAPCUT_YELLOW_STROKE -> {
            Text(
                text = text.uppercase(),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Black,
                    fontStyle = FontStyle.Italic,
                    shadow = Shadow(color = Color.Black, offset = Offset(3f, 3f), blurRadius = 4f)
                ),
                color = Color(0xFFFFD60A),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }

        CaptionStyle.CAPCUT_GLOW_WAVE -> {
            val words = remember(text) { text.split(Regex("\\s+")).filter { it.isNotBlank() } }
            val activeIdx = ((words.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            val annotated = buildAnnotatedString {
                words.forEachIndexed { idx, w ->
                    if (idx > 0) append(" ")
                    when {
                        idx == activeIdx -> withStyle(
                            SpanStyle(
                                color = Color(0xFFE8FFFF),
                                fontWeight = FontWeight.ExtraBold,
                                shadow = Shadow(color = ElectricCyan, blurRadius = 14f)
                            )
                        ) { append(w) }
                        idx < activeIdx -> withStyle(
                            SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)
                        ) { append(w) }
                        else -> withStyle(
                            SpanStyle(color = Color.White.copy(alpha = 0.58f), fontWeight = FontWeight.Medium)
                        ) { append(w) }
                    }
                }
            }
            Surface(
                color = Color(0xFF080C14).copy(alpha = 0.52f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = annotated,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        CaptionStyle.BOLD_POP -> {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = text.uppercase(),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        shadow = Shadow(color = Color.Black, offset = Offset(0f, 3f), blurRadius = 6f)
                    ),
                    color = ViralAmber,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        CaptionStyle.KARAOKE_HIGHLIGHT -> {
            val words = remember(text) { text.split(Regex("\\s+")).filter { it.isNotBlank() } }
            val activeIdx = ((words.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            val annotated = buildAnnotatedString {
                words.forEachIndexed { idx, w ->
                    if (idx > 0) append(" ")
                    if (idx == activeIdx) {
                        withStyle(
                            SpanStyle(
                                color = ObsidianBg,
                                background = ViralAmber,
                                fontWeight = FontWeight.ExtraBold
                            )
                        ) {
                            append(" $w ")
                        }
                    } else {
                        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                            append(w)
                        }
                    }
                }
            }
            Surface(
                color = Color.Black.copy(alpha = 0.48f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = annotated,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        CaptionStyle.HORMOZI_IMPACT -> {
            val words = remember(text) { text.uppercase().split(Regex("\\s+")).filter { it.isNotBlank() } }
            val annotated = buildAnnotatedString {
                words.forEachIndexed { idx, w ->
                    if (idx > 0) append(" ")
                    val color = when {
                        idx % 3 == 1 -> Color(0xFFFFE14D)
                        idx % 3 == 2 -> CoralPulse
                        else -> Color.White
                    }
                    withStyle(
                        SpanStyle(
                            color = color,
                            fontWeight = FontWeight.Black,
                            shadow = Shadow(color = Color.Black, offset = Offset(3f, 3f), blurRadius = 4f)
                        )
                    ) {
                        append(w)
                    }
                }
            }
            Text(
                text = annotated,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }

        CaptionStyle.NEON_GLOW -> {
            Surface(
                color = Color(0xFF061B1A).copy(alpha = 0.84f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, ElectricCyan)
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        shadow = Shadow(color = ElectricCyan.copy(alpha = 0.7f), blurRadius = 10f)
                    ),
                    color = ElectricCyan,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        CaptionStyle.GRADIENT_PILL -> {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(CoralPulse, ViralAmber)))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
            }
        }

        CaptionStyle.CLEAN_BOX -> {
            Surface(
                color = Color.Black.copy(alpha = 0.84f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        CaptionStyle.MINIMAL -> {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    shadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 6f)
                ),
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }
    }
}

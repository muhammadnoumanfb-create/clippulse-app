package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import coil.compose.AsyncImage
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.ContentScale
import com.example.YouTubeCookieLoginActivity
import com.example.media.ClipLinkPreview
import com.example.media.ClipYtDlpEngine
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ZoomIn
import com.example.R
import com.example.data.AspectRatioOption
import com.example.data.BackgroundBeatPreset
import com.example.data.CaptionLanguage
import com.example.data.CaptionStyle
import com.example.data.ClipCountOption
import com.example.data.ClipDurationOption
import com.example.data.ClipSourceType
import com.example.data.ClipSpeedOption
import com.example.data.ContentPreset
import com.example.data.ExportQualityOption
import com.example.data.FramingLayoutMode
import com.example.data.GeneratedClip
import com.example.data.IntroTransition
import com.example.data.MotionPanMode
import com.example.data.RenderFpsOption
import com.example.data.SfxPackPreset
import com.example.data.StudioRenderOptions
import com.example.data.UserSettings
import com.example.data.VideoFilterPreset
import com.example.data.formatTimecode
import com.example.data.recommendedIntroTransition
import com.example.data.recommendedSfxPack
import com.example.data.recommendedVoiceBoost
import com.example.notifications.ClipNotificationHelper
import com.example.ui.GenerationStatus
import com.example.ui.components.Interactive3DStudioCard
import com.example.ui.components.Orbiting3DRingsBadge
import com.example.ui.components.Studio3DShimmerButton
import com.example.ui.components.Wireframe3DStudioPrism
import com.example.ui.components.studio3DEntrance
import com.example.ui.theme.CoralPulse
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ViralAmber
import androidx.compose.ui.graphics.Color

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateStudioScreen(
    settings: UserSettings?,
    recentClips: List<GeneratedClip>,
    generationStatus: GenerationStatus,
    onGenerateFromUpload: (Uri, ClipCountOption, ClipDurationOption, Boolean, CaptionStyle, CaptionLanguage, Boolean, AspectRatioOption, StudioRenderOptions) -> Unit,
    onGenerateFromLink: (String, ClipCountOption, ClipDurationOption, Boolean, CaptionStyle, CaptionLanguage, Boolean, AspectRatioOption, StudioRenderOptions) -> Unit,
    onOpenClip: (GeneratedClip) -> Unit,
    onDismissStatus: () -> Unit,
    onCancelGeneration: () -> Unit,
    onViewHistory: () -> Unit,
    onAutoFixRetry: () -> Unit = {},
    sharedVideoUrl: String? = null,
    onSharedUrlConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var sourceModeIndex by rememberSaveable { mutableIntStateOf(0) } // 0 = Upload, 1 = Link
    var selectedVideoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedVideoName by rememberSaveable { mutableStateOf<String?>(null) }
    var videoUrl by rememberSaveable { mutableStateOf("") }

    var selectedContentPresetName by rememberSaveable { mutableStateOf(ContentPreset.AUTO_VIRAL.name) }
    var captionsEnabled by rememberSaveable { mutableStateOf(true) }
    var faceTrackingEnabled by rememberSaveable { mutableStateOf(true) }
    var selectedPanModeName by rememberSaveable { mutableStateOf(MotionPanMode.SMART_FOLLOW.name) }
    var autoZoomEnabled by rememberSaveable { mutableStateOf(true) }
    var showHookBanner by rememberSaveable { mutableStateOf(true) }
    var cinematicVignette by rememberSaveable { mutableStateOf(true) }
    var selectedCaptionStyleName by rememberSaveable { mutableStateOf(CaptionStyle.BOLD_POP.name) }
    var selectedCaptionLanguageCode by rememberSaveable { mutableStateOf(CaptionLanguage.AUTO.code) }
    var selectedAspectWire by rememberSaveable { mutableStateOf(AspectRatioOption.VERTICAL_9_16.wireValue) }
    var selectedDurationName by rememberSaveable { mutableStateOf(ClipDurationOption.AUTO.name) }
    var selectedClipCountName by rememberSaveable { mutableStateOf(ClipCountOption.AUTO.name) }
    var selectedFpsName by rememberSaveable { mutableStateOf(RenderFpsOption.SMOOTH_30.name) }
    var selectedQualityName by rememberSaveable { mutableStateOf(ExportQualityOption.HD_720P.name) }
    var lowEndDeviceMode by rememberSaveable { mutableStateOf(false) }
    var selectedFilterName by rememberSaveable { mutableStateOf(VideoFilterPreset.ORIGINAL.name) }
    var selectedIntroTransitionName by rememberSaveable { mutableStateOf(IntroTransition.ZOOM_IN_PUNCH.name) }
    var selectedSfxPackName by rememberSaveable { mutableStateOf(SfxPackPreset.VIRAL_POP.name) }
    var selectedFramingLayoutName by rememberSaveable { mutableStateOf(FramingLayoutMode.FACE_CROP.name) }
    var selectedClipSpeedName by rememberSaveable { mutableStateOf(ClipSpeedOption.NORMAL_1_0X.name) }
    var focusTopic by rememberSaveable { mutableStateOf("") }
    var autoBestEditEnabled by rememberSaveable { mutableStateOf(true) }
    var voiceClarityBoost by rememberSaveable { mutableStateOf(false) }
    var zoomPunchesEnabled by rememberSaveable { mutableStateOf(true) }
    var showWatermark by rememberSaveable { mutableStateOf(false) }
    var defaultsApplied by rememberSaveable { mutableStateOf(false) }
    var askedNotifOnce by rememberSaveable { mutableStateOf(false) }

    val studioScrollState = rememberScrollState()

    LaunchedEffect(sharedVideoUrl) {
        val incoming = sharedVideoUrl?.trim()
        if (!incoming.isNullOrBlank()) {
            sourceModeIndex = 1
            videoUrl = incoming
            studioScrollState.animateScrollTo(0)
            onSharedUrlConsumed()
        }
    }

    LaunchedEffect(settings) {
        if (settings != null && !defaultsApplied) {
            captionsEnabled = settings.defaultCaptionsEnabled
            faceTrackingEnabled = settings.defaultFaceTrackingEnabled
            selectedCaptionStyleName = settings.defaultCaptionStyle
            selectedCaptionLanguageCode = settings.defaultCaptionLanguage
            defaultsApplied = true
        }
    }

    var hasNotificationPerm by remember {
        mutableStateOf(ClipNotificationHelper.hasNotificationPermission(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationPerm = ClipNotificationHelper.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        hasNotificationPerm = ClipNotificationHelper.hasNotificationPermission(context)
    }

    // Zero-permission Android Photo Picker for Video selection (Play Policy compliant)
    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedVideoUriString = uri.toString()
            selectedVideoName = resolveVideoName(context, uri)
        }
    }

    val selectedContentPreset = ContentPreset.fromRaw(selectedContentPresetName)
    val selectedStyle = CaptionStyle.fromRaw(selectedCaptionStyleName)
    val selectedLanguage = CaptionLanguage.fromCode(selectedCaptionLanguageCode)
    val selectedAspect = AspectRatioOption.fromWire(selectedAspectWire)
    val selectedDuration = ClipDurationOption.fromRaw(selectedDurationName)
    val selectedClipCount = ClipCountOption.fromRaw(selectedClipCountName)
    val selectedPanMode = MotionPanMode.fromRaw(selectedPanModeName)
    val selectedFps = RenderFpsOption.fromRaw(selectedFpsName)
    val selectedQuality = ExportQualityOption.fromRaw(selectedQualityName)
    val selectedFilter = VideoFilterPreset.fromRaw(selectedFilterName)
    val selectedIntroTransition = IntroTransition.fromRaw(selectedIntroTransitionName)
    val selectedSfxPack = SfxPackPreset.fromRaw(selectedSfxPackName)
    val selectedFramingLayout = FramingLayoutMode.fromRaw(selectedFramingLayoutName)
    val selectedClipSpeed = ClipSpeedOption.fromRaw(selectedClipSpeedName)
    val creatorTag = remember(settings?.displayName) {
        val cleaned = settings?.displayName?.trim()?.replace(Regex("\\s+"), "")?.take(18)
        if (!cleaned.isNullOrBlank()) "@$cleaned" else "@ClipPulse"
    }
    val currentRenderOptions = remember(
        selectedContentPreset,
        selectedFps,
        selectedQuality,
        lowEndDeviceMode,
        selectedFilter,
        selectedPanMode,
        autoZoomEnabled,
        showHookBanner,
        cinematicVignette,
        selectedIntroTransition,
        selectedSfxPack,
        selectedFramingLayout,
        selectedClipSpeed,
        focusTopic,
        autoBestEditEnabled,
        voiceClarityBoost,
        zoomPunchesEnabled,
        showWatermark,
        creatorTag,
    ) {
        StudioRenderOptions(
            contentPreset = selectedContentPreset,
            fpsOption = selectedFps,
            exportQuality = selectedQuality,
            lowEndDeviceMode = lowEndDeviceMode,
            filterPreset = selectedFilter,
            voiceoverForLinks = false,
            backgroundBeat = BackgroundBeatPreset.NONE,
            watermarkText = if (showWatermark) creatorTag else null,
            motionPanMode = selectedPanMode,
            autoZoomEnabled = autoZoomEnabled,
            showHookBanner = showHookBanner,
            cinematicVignette = cinematicVignette,
            introTransition = selectedIntroTransition,
            sfxPack = selectedSfxPack,
            zoomPunchesEnabled = zoomPunchesEnabled,
            cameraShakeEnabled = selectedContentPreset == ContentPreset.GAMING_ACTION,
            voiceClarityBoost = voiceClarityBoost,
            framingLayout = selectedFramingLayout,
            clipSpeed = selectedClipSpeed,
            focusTopic = focusTopic.trim(),
            autoBestEdit = autoBestEditEnabled,
        )
    }
    val isRunning = generationStatus is GenerationStatus.Running

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .verticalScroll(studioScrollState)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Header with Live 3D Rotating Studio Prism
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 0),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.studio_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.studio_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Wireframe3DStudioPrism(
                    size = 64.dp,
                    speedMultiplier = if (isRunning) 2.2f else 0.9f,
                )
            }

            // Notification Permission Prompt (shows if runtime permission OR system channel is disabled)
            if (!hasNotificationPerm) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Enable live progress & ready alerts",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Shows an always-on 0%–100% bar while generating so progress is never lost in the background.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                        ) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                OutlinedButton(
                                    onClick = {
                                        askedNotifOnce = true
                                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                    modifier = Modifier.testTag("allow_notifications_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.studio_notif_allow),
                                        color = ElectricCyan
                                    )
                                }
                            }
                            TextButton(
                                onClick = { ClipNotificationHelper.openAppNotificationSettings(context) },
                                modifier = Modifier.testTag("open_notification_settings_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.studio_notif_open_settings),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Active Generation Progress / Result Banner
            AnimatedVisibility(visible = generationStatus !is GenerationStatus.Idle) {
                GenerationStatusCard(
                    status = generationStatus,
                    onViewHistory = onViewHistory,
                    onCancel = onCancelGeneration,
                    onDismiss = onDismissStatus,
                    onAutoFixRetry = onAutoFixRetry,
                    onPickLocalVideo = if (sourceModeIndex == 1) {
                        {
                            onDismissStatus()
                            sourceModeIndex = 0
                            videoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        }
                    } else null,
                )
            }

            // Source Switcher Card (Upload vs Paste Link)
            Interactive3DStudioCard(
                accentGlow = CoralPulse,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 45)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = sourceModeIndex == 0,
                            onClick = { sourceModeIndex = 0 },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            icon = { Icon(Icons.Filled.UploadFile, contentDescription = null, Modifier.size(18.dp)) },
                            modifier = Modifier.testTag("mode_upload_tab")
                        ) {
                            Text(stringResource(R.string.studio_tab_upload))
                        }
                        SegmentedButton(
                            selected = sourceModeIndex == 1,
                            onClick = { sourceModeIndex = 1 },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            icon = { Icon(Icons.Filled.Link, contentDescription = null, Modifier.size(18.dp)) },
                            modifier = Modifier.testTag("mode_link_tab")
                        ) {
                            Text(stringResource(R.string.studio_tab_link))
                        }
                    }

                    if (sourceModeIndex == 0) {
                        // Upload Video Dropzone
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(
                                1.5.dp,
                                if (selectedVideoUriString != null) ElectricCyan.copy(alpha = 0.6f)
                                else MaterialTheme.colorScheme.outline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = !isRunning) {
                                    videoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                }
                                .testTag("pick_video_zone")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp, horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Orbiting3DRingsBadge(
                                    size = 68.dp,
                                    primaryColor = if (selectedVideoUriString != null) ElectricCyan else CoralPulse,
                                    secondaryColor = if (selectedVideoUriString != null) ViralAmber else ElectricCyan,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selectedVideoUriString != null) ElectricCyan.copy(alpha = 0.2f)
                                                else CoralPulse.copy(alpha = 0.2f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (selectedVideoUriString != null) Icons.Filled.VideoFile else Icons.Filled.UploadFile,
                                            contentDescription = null,
                                            tint = if (selectedVideoUriString != null) ElectricCyan else CoralPulse,
                                            modifier = Modifier.size(25.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = selectedVideoName ?: stringResource(R.string.studio_pick_video),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (selectedVideoUriString != null) {
                                        "Tap to choose a different video from your device"
                                    } else {
                                        "MP4, MOV, MKV • Uses secure Android Photo Picker"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        // Paste YouTube / TikTok / XYZ Link Input
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = videoUrl,
                                onValueChange = { videoUrl = it },
                                label = { Text(stringResource(R.string.studio_url_label)) },
                                placeholder = { Text(stringResource(R.string.studio_url_placeholder)) },
                                singleLine = true,
                                enabled = !isRunning,
                                trailingIcon = {
                                    TextButton(
                                        onClick = {
                                            clipboard.getText()?.text?.let { pasted ->
                                                videoUrl = pasted.trim()
                                            }
                                        },
                                        modifier = Modifier.testTag("paste_url_button")
                                    ) {
                                        Icon(
                                            Icons.Filled.ContentPaste,
                                            contentDescription = stringResource(R.string.studio_paste_clipboard),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.studio_paste_clipboard))
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CoralPulse,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("video_url_input")
                            )

                            val detectedPlatform = if (videoUrl.isNotBlank()) {
                                ClipSourceType.detectFromUrl(videoUrl)
                            } else null

                            val uiScope = rememberCoroutineScope()
                            var ytConnected by remember { mutableStateOf(ClipYtDlpEngine.hasCookies(context)) }
                            var previewBusy by remember { mutableStateOf(false) }
                            var linkPreview by remember(videoUrl) { mutableStateOf<ClipLinkPreview?>(null) }
                            var previewError by remember(videoUrl) { mutableStateOf<String?>(null) }

                            val ytLoginLauncher = rememberLauncherForActivityResult(
                                contract = ActivityResultContracts.StartActivityForResult()
                            ) {
                                ytConnected = ClipYtDlpEngine.hasCookies(context)
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf("YouTube", "TikTok", "Instagram", "Vimeo / Web").forEach { name ->
                                    val highlighted = detectedPlatform != null &&
                                        name.startsWith(detectedPlatform.label, ignoreCase = true)
                                    Surface(
                                        color = if (highlighted) CoralPulse.copy(alpha = 0.2f)
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                        shape = CircleShape,
                                        border = if (highlighted) BorderStroke(1.dp, CoralPulse) else null
                                    ) {
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (highlighted) CoralPulse
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        ytLoginLauncher.launch(Intent(context, YouTubeCookieLoginActivity::class.java))
                                    },
                                    enabled = !isRunning,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = if (ytConnected) Icons.Filled.Verified else Icons.Filled.Link,
                                        contentDescription = null,
                                        tint = if (ytConnected) ElectricCyan else CoralPulse,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (ytConnected) "YouTube Connected" else "Sign in to YouTube",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        if (previewBusy || videoUrl.isBlank()) return@OutlinedButton
                                        previewBusy = true
                                        previewError = null
                                        uiScope.launch {
                                            val res = ClipYtDlpEngine.fetchPreview(context, videoUrl)
                                            previewBusy = false
                                            res.fold(
                                                onSuccess = { linkPreview = it },
                                                onFailure = { previewError = it.message ?: "Preview failed." }
                                            )
                                        }
                                    },
                                    enabled = !isRunning && !previewBusy && videoUrl.isNotBlank(),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    if (previewBusy) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Loading…", style = MaterialTheme.typography.labelMedium)
                                    } else {
                                        Icon(Icons.Filled.Search, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Preview", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }

                            previewError?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            linkPreview?.let { prev ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (!prev.thumbnailUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = prev.thumbnailUrl,
                                                contentDescription = prev.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(width = 88.dp, height = 52.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = prev.title,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val metaLine = listOfNotNull(
                                                prev.author,
                                                prev.durationSec?.let { formatTimecode(it) },
                                                prev.sourceLabel
                                            ).joinToString(" • ")
                                            if (metaLine.isNotBlank()) {
                                                Text(
                                                    text = metaLine,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ElectricCyan,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Text(
                                text = "Sign in to YouTube to avoid bot checks.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ElectricCyan.copy(alpha = 0.9f)
                            )
                        }
                    }
                }
            }

            // Clipping Controls Card: Captions + Face Tracking + Format + Count
            Interactive3DStudioCard(
                accentGlow = ElectricCyan,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 90)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.studio_options_header),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    // Per-Clip Auto Best Edit Engine Toggle Card
                    Surface(
                        color = if (autoBestEditEnabled) ViralAmber.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            1.dp,
                            if (autoBestEditEnabled) ViralAmber.copy(alpha = 0.65f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (autoBestEditEnabled) ViralAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Auto Best Edit Engine",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Per clip: picks Dual Split vs Face Crop, 1.15x pace, synced zoom punches, SFX & Voice DSP",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = autoBestEditEnabled,
                                onCheckedChange = { autoBestEditEnabled = it },
                                enabled = !isRunning,
                                colors = SwitchDefaults.colors(checkedTrackColor = ViralAmber),
                                modifier = Modifier.testTag("toggle_auto_best_edit_switch")
                            )
                        }
                    }

                    // Creator Content Style Presets (Auto Viral, Podcast, Nature, Documentary, Gaming, Tutorial)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AutoAwesome, null, tint = CoralPulse, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Creator Content Preset",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = selectedContentPreset.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = CoralPulse
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ContentPreset.entries) { preset ->
                                FilterChip(
                                    selected = preset == selectedContentPreset,
                                    onClick = {
                                        selectedContentPresetName = preset.name
                                        selectedPanModeName = preset.recommendedPanMode.name
                                        selectedCaptionStyleName = preset.recommendedCaptionStyle.name
                                        selectedFilterName = preset.recommendedFilter.name
                                        selectedDurationName = preset.recommendedDuration.name
                                        autoZoomEnabled = preset.recommendedAutoZoom
                                        faceTrackingEnabled = preset.recommendedFaceTracking
                                        showHookBanner = preset.recommendedHookBanner
                                        cinematicVignette = preset.recommendedVignette
                                        selectedIntroTransitionName = preset.recommendedIntroTransition.name
                                        selectedSfxPackName = preset.recommendedSfxPack.name
                                        voiceClarityBoost = preset.recommendedVoiceBoost
                                        zoomPunchesEnabled = preset == ContentPreset.AUTO_VIRAL || preset == ContentPreset.GAMING_ACTION
                                        selectedFramingLayoutName = when (preset) {
                                            ContentPreset.NATURE, ContentPreset.GAMING_ACTION -> FramingLayoutMode.BLUR_CINEMA.name
                                            else -> FramingLayoutMode.FACE_CROP.name
                                        }
                                    },
                                    enabled = !isRunning,
                                    label = { Text(preset.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.24f),
                                        selectedLabelColor = CoralPulse
                                    ),
                                    modifier = Modifier.testTag("content_preset_chip_${preset.name}")
                                )
                            }
                        }
                        Text(
                            text = selectedContentPreset.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan.copy(alpha = 0.92f)
                        )
                    }

                    // AI Moment Finder (Optional Focus Topic — tell Gemini exact moments to hunt!)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Search, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "AI Moment Finder (Optional)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (focusTopic.isNotBlank()) {
                                TextButton(
                                    onClick = { focusTopic = "" },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("Clear", style = MaterialTheme.typography.labelSmall, color = CoralPulse)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = focusTopic,
                            onValueChange = { focusTopic = it.take(90) },
                            placeholder = { Text("e.g. funny jokes, money advice, key takeaways, boss fights…") },
                            singleLine = true,
                            enabled = !isRunning,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("studio_focus_topic_input")
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("Best Hooks", "Funny Moments", "Money & Tips", "Dramatic Climax")) { quickTopic ->
                                val selected = focusTopic.equals(quickTopic, ignoreCase = true)
                                FilterChip(
                                    selected = selected,
                                    onClick = { focusTopic = if (selected) "" else quickTopic },
                                    enabled = !isRunning,
                                    label = { Text(quickTopic) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("focus_topic_chip_${quickTopic.replace(" ", "_")}")
                                )
                            }
                        }
                    }

                    // Optional Auto Captions Toggle
                    FeatureToggleRow(
                        icon = Icons.Filled.ClosedCaption,
                        iconTint = ViralAmber,
                        title = stringResource(R.string.studio_captions_title),
                        subtitle = stringResource(R.string.studio_captions_desc),
                        checked = captionsEnabled,
                        enabled = !isRunning,
                        onCheckedChange = { captionsEnabled = it },
                        testTag = "toggle_captions"
                    )

                    AnimatedVisibility(visible = captionsEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.studio_caption_style_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(CaptionStyle.entries) { style ->
                                        FilterChip(
                                            selected = style == selectedStyle,
                                            onClick = { selectedCaptionStyleName = style.name },
                                            enabled = !isRunning,
                                            label = { Text(style.label) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                                selectedLabelColor = ViralAmber
                                            ),
                                            modifier = Modifier.testTag("style_chip_${style.name}")
                                        )
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.studio_caption_language_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = selectedLanguage.englishName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CoralPulse
                                    )
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(CaptionLanguage.entries) { lang ->
                                        FilterChip(
                                            selected = lang == selectedLanguage,
                                            onClick = { selectedCaptionLanguageCode = lang.code },
                                            enabled = !isRunning,
                                            label = { Text(lang.nativeLabel) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                                                selectedLabelColor = CoralPulse
                                            ),
                                            modifier = Modifier.testTag("lang_chip_${lang.code}")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Active Face Tracking Toggle + Motion Pan & Auto-Zoom Controls
                    FeatureToggleRow(
                        icon = Icons.Filled.CenterFocusStrong,
                        iconTint = ElectricCyan,
                        title = stringResource(R.string.studio_face_tracking_title),
                        subtitle = stringResource(R.string.studio_face_tracking_desc),
                        checked = faceTrackingEnabled,
                        enabled = !isRunning,
                        onCheckedChange = { faceTrackingEnabled = it },
                        testTag = "toggle_face_tracking"
                    )

                    AnimatedVisibility(visible = faceTrackingEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Tune, null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Motion Pan Control",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = selectedPanMode.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(MotionPanMode.entries) { mode ->
                                    FilterChip(
                                        selected = mode == selectedPanMode,
                                        onClick = { selectedPanModeName = mode.name },
                                        enabled = !isRunning,
                                        label = { Text(mode.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("pan_mode_chip_${mode.name}")
                                    )
                                }
                                item {
                                    FilterChip(
                                        selected = autoZoomEnabled,
                                        onClick = { autoZoomEnabled = !autoZoomEnabled },
                                        enabled = !isRunning,
                                        leadingIcon = {
                                            Icon(Icons.Filled.ZoomIn, null, modifier = Modifier.size(16.dp))
                                        },
                                        label = { Text(if (autoZoomEnabled) "Auto-Zoom On" else "Auto-Zoom Off") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                                            selectedLabelColor = CoralPulse
                                        ),
                                        modifier = Modifier.testTag("toggle_auto_zoom_chip")
                                    )
                                }
                            }
                        }
                    }

                    // Duration Variation Selector (Auto / 15s / 30s / 60s)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.studio_duration_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = selectedDuration.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ClipDurationOption.entries.forEach { option ->
                                FilterChip(
                                    selected = option == selectedDuration,
                                    onClick = { selectedDurationName = option.name },
                                    enabled = !isRunning,
                                    label = { Text(option.shortLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("duration_chip_${option.name}")
                                )
                            }
                        }
                    }

                    // Clips to Generate (Auto Max Quality / 3 / 5 / 8)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.studio_clip_count_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = selectedClipCount.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = CoralPulse
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ClipCountOption.entries.forEach { option ->
                                FilterChip(
                                    selected = option == selectedClipCount,
                                    onClick = { selectedClipCountName = option.name },
                                    enabled = !isRunning,
                                    label = { Text(option.shortLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                        selectedLabelColor = CoralPulse
                                    ),
                                    modifier = Modifier.testTag("clip_count_chip_${option.name}")
                                )
                            }
                        }
                    }

                    // Aspect Ratio Row
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.studio_aspect_ratio_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AspectRatioOption.entries.forEach { option ->
                                FilterChip(
                                    selected = option == selectedAspect,
                                    onClick = { selectedAspectWire = option.wireValue },
                                    enabled = !isRunning,
                                    label = { Text(option.label) },
                                    modifier = Modifier.testTag("aspect_chip_${option.name}")
                                )
                            }
                        }
                    }

                    // GPU Framing Layout (Face Crop / Blurred Cinema Fit / Dual-Speaker Split Screen)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.ViewAgenda, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "GPU Framing Layout",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = selectedFramingLayout.shortLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = ElectricCyan
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FramingLayoutMode.entries.forEach { layout ->
                                FilterChip(
                                    selected = layout == selectedFramingLayout,
                                    onClick = { selectedFramingLayoutName = layout.name },
                                    enabled = !isRunning,
                                    label = { Text(layout.shortLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("framing_layout_chip_${layout.name}")
                                )
                            }
                        }
                        Text(
                            text = selectedFramingLayout.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Video Color Grade Filter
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
                                    text = "Color Grade Filter",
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
                                    onClick = { selectedFilterName = preset.name },
                                    enabled = !isRunning,
                                    label = { Text(preset.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                        selectedLabelColor = ViralAmber
                                    ),
                                    modifier = Modifier.testTag("filter_chip_${preset.name}")
                                )
                            }
                        }
                    }

                    // Pro Transitions, SFX Pack & Studio Voice Boost
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.MovieFilter, null, tint = CoralPulse, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Opening Transition & Motion FX",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = selectedIntroTransition.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = CoralPulse
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(IntroTransition.entries) { tr ->
                                FilterChip(
                                    selected = tr == selectedIntroTransition,
                                    onClick = { selectedIntroTransitionName = tr.name },
                                    enabled = !isRunning,
                                    label = { Text(tr.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                        selectedLabelColor = CoralPulse
                                    ),
                                    modifier = Modifier.testTag("studio_transition_chip_${tr.name}")
                                )
                            }
                            item {
                                FilterChip(
                                    selected = zoomPunchesEnabled,
                                    onClick = { zoomPunchesEnabled = !zoomPunchesEnabled },
                                    enabled = !isRunning,
                                    label = { Text(if (zoomPunchesEnabled) "Zoom Punches On" else "Zoom Punches Off") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("studio_zoom_punches_chip")
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.GraphicEq, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "SFX Sound Pack & Voice DSP",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = selectedSfxPack.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(SfxPackPreset.entries) { pack ->
                                FilterChip(
                                    selected = pack == selectedSfxPack,
                                    onClick = { selectedSfxPackName = pack.name },
                                    enabled = !isRunning,
                                    label = { Text(pack.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("studio_sfx_chip_${pack.name}")
                                )
                            }
                            item {
                                FilterChip(
                                    selected = voiceClarityBoost,
                                    onClick = { voiceClarityBoost = !voiceClarityBoost },
                                    enabled = !isRunning,
                                    label = { Text(if (voiceClarityBoost) "Voice Clarity On" else "Voice Clarity Off") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                        selectedLabelColor = ViralAmber
                                    ),
                                    modifier = Modifier.testTag("studio_voice_boost_chip")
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
                                Icon(Icons.Filled.FlashOn, null, tint = ViralAmber, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Viral Retention Pace",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = selectedClipSpeed.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = ViralAmber
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ClipSpeedOption.entries.forEach { speedOpt ->
                                FilterChip(
                                    selected = speedOpt == selectedClipSpeed,
                                    onClick = { selectedClipSpeedName = speedOpt.name },
                                    enabled = !isRunning,
                                    label = { Text(speedOpt.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                        selectedLabelColor = ViralAmber
                                    ),
                                    modifier = Modifier.testTag("viral_speed_chip_${speedOpt.name}")
                                )
                            }
                        }
                    }

                    // Export HD Quality (720p HD / 1080p Full HD)
                    val (previewW, previewH) = currentRenderOptions.effectiveExportQuality.resolveDimensions(selectedAspect)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.HighQuality, null, tint = CoralPulse, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "HD Export Quality",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${previewW}×${previewH} HD",
                                style = MaterialTheme.typography.labelSmall,
                                color = CoralPulse
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ExportQualityOption.entries.forEach { qualOpt ->
                                val isEffectiveSelected = currentRenderOptions.effectiveExportQuality == qualOpt
                                FilterChip(
                                    selected = isEffectiveSelected,
                                    onClick = {
                                        selectedQualityName = qualOpt.name
                                        if (qualOpt == ExportQualityOption.FULL_HD_1080P && lowEndDeviceMode) {
                                            lowEndDeviceMode = false
                                        }
                                    },
                                    enabled = !isRunning,
                                    label = { Text(qualOpt.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.22f),
                                        selectedLabelColor = CoralPulse
                                    ),
                                    modifier = Modifier.testTag("quality_chip_${qualOpt.name}")
                                )
                            }
                        }
                    }

                    // Low-End / Safe Phone Mode Toggle (Zero GPU overload while keeping crisp 720p HD!)
                    Surface(
                        color = if (lowEndDeviceMode) ElectricCyan.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            1.dp,
                            if (lowEndDeviceMode) ElectricCyan.copy(alpha = 0.65f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Memory,
                                    contentDescription = null,
                                    tint = if (lowEndDeviceMode) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Low-End / Safe Phone Mode",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Keeps crisp 720p HD while reducing GPU & RAM load (24 FPS + Lite shader)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = lowEndDeviceMode,
                                onCheckedChange = { enabled ->
                                    lowEndDeviceMode = enabled
                                    if (enabled) {
                                        selectedQualityName = ExportQualityOption.HD_720P.name
                                        selectedFpsName = RenderFpsOption.CINEMA_24.name
                                    }
                                },
                                enabled = !isRunning,
                                colors = SwitchDefaults.colors(checkedTrackColor = ElectricCyan),
                                modifier = Modifier.testTag("toggle_low_end_mode_switch")
                            )
                        }
                    }

                    // Smoothness (FPS) & Creator Watermark
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Speed, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Frame Rate & Watermark",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(RenderFpsOption.entries) { fpsOpt ->
                                FilterChip(
                                    selected = currentRenderOptions.effectiveFpsOption == fpsOpt,
                                    onClick = {
                                        selectedFpsName = fpsOpt.name
                                        if (fpsOpt != RenderFpsOption.CINEMA_24 && lowEndDeviceMode) {
                                            lowEndDeviceMode = false
                                        }
                                    },
                                    enabled = !isRunning,
                                    label = { Text(fpsOpt.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                        selectedLabelColor = ElectricCyan
                                    ),
                                    modifier = Modifier.testTag("fps_chip_${fpsOpt.name}")
                                )
                            }
                            item {
                                FilterChip(
                                    selected = showWatermark,
                                    onClick = { showWatermark = !showWatermark },
                                    enabled = !isRunning,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Verified,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = { Text(creatorTag) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                                        selectedLabelColor = CoralPulse
                                    ),
                                    modifier = Modifier.testTag("toggle_watermark_chip")
                                )
                            }
                        }
                    }

                    // Auto Error Fix status pill
                    Surface(
                        color = ElectricCyan.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.AutoFixHigh, null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Auto Error Fix enabled • Automatically recovers network, link mirror, AI quota, and encoder errors",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Primary Generate 3D Shimmer CTA
            val runningStatus = generationStatus as? GenerationStatus.Running
            val canGenerate = !isRunning && (
                (sourceModeIndex == 0 && selectedVideoUriString != null) ||
                    (sourceModeIndex == 1 && videoUrl.isNotBlank())
                )
            Studio3DShimmerButton(
                onClick = {
                    if (!hasNotificationPerm && !askedNotifOnce && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        askedNotifOnce = true
                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (sourceModeIndex == 0) {
                        val uri = selectedVideoUriString?.let { Uri.parse(it) } ?: return@Studio3DShimmerButton
                        onGenerateFromUpload(
                            uri,
                            selectedClipCount,
                            selectedDuration,
                            captionsEnabled,
                            selectedStyle,
                            selectedLanguage,
                            faceTrackingEnabled,
                            selectedAspect,
                            currentRenderOptions
                        )
                    } else {
                        onGenerateFromLink(
                            videoUrl,
                            selectedClipCount,
                            selectedDuration,
                            captionsEnabled,
                            selectedStyle,
                            selectedLanguage,
                            faceTrackingEnabled,
                            selectedAspect,
                            currentRenderOptions
                        )
                    }
                },
                enabled = canGenerate,
                height = 58.dp,
                cornerRadius = 18.dp,
                modifier = Modifier.testTag("generate_clips_button")
            ) {
                if (runningStatus != null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Color.White,
                        strokeWidth = 2.5.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Generating Clips • ${runningStatus.percent}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                } else {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = if (canGenerate) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.studio_generate_cta),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (canGenerate) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Latest Generated Clips Quick Strip
            if (recentClips.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Clips",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    TextButton(onClick = onViewHistory) {
                        Text("Manage All (${recentClips.size})", color = CoralPulse)
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(recentClips.take(6), key = { it.id }) { clip ->
                        RecentMiniClipCard(clip = clip, onClick = { onOpenClip(clip) })
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun FeatureToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: androidx.compose.ui.graphics.Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = CoralPulse),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun GenerationStatusCard(
    status: GenerationStatus,
    onViewHistory: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onAutoFixRetry: () -> Unit = {},
    onPickLocalVideo: (() -> Unit)? = null,
) {
    when (status) {
        is GenerationStatus.Running -> {
            val animatedProgress by animateFloatAsState(
                targetValue = status.progress.coerceIn(0f, 1f),
                label = "clip_generation_progress"
            )
            Interactive3DStudioCard(
                accentGlow = CoralPulse,
                cornerRadius = 20.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("generation_running_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Wireframe3DStudioPrism(
                            size = 54.dp,
                            speedMultiplier = 2.4f,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = status.stageLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = CoralPulse,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append("Step ${status.stepIndex}/${status.totalSteps}")
                                    if (status.totalClips > 0 && status.currentClipIndex > 0) {
                                        append(" • Clip ${status.currentClipIndex} of ${status.totalClips}")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        // Prominent Exact Percentage Badge
                        Surface(
                            color = CoralPulse.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, CoralPulse.copy(alpha = 0.65f)),
                            modifier = Modifier.testTag("generation_percent_badge")
                        ) {
                            Text(
                                text = "${status.percent}%",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        color = CoralPulse,
                        trackColor = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                    )

                    Text(
                        text = status.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = ElectricCyan.copy(alpha = 0.14f),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.NotificationsActive,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Running in background safely",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                        }

                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.testTag("cancel_generation_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cancel,
                                contentDescription = stringResource(R.string.action_cancel),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_cancel),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        is GenerationStatus.Completed -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${status.generatedCount} clips ready! (100%)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (status.notified) "Push alert sent • Saved to cloud history"
                            else "Saved to your cloud history",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!status.note.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = status.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = ViralAmber
                            )
                        }
                    }
                    OutlinedButton(onClick = {
                        onDismiss()
                        onViewHistory()
                    }) {
                        Text("Open", color = ElectricCyan)
                    }
                }
            }
        }

        is GenerationStatus.Failed -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("generation_failed_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Failed at ${status.failedAtPercent}% • ${status.stageLabel}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    if (!status.technicalDetail.isNullOrBlank()) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Diagnostic: ${status.technicalDetail}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onPickLocalVideo != null) {
                            OutlinedButton(
                                onClick = onPickLocalVideo,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("fallback_upload_video_button")
                            ) {
                                Icon(
                                    Icons.Filled.UploadFile,
                                    null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Upload File", color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                        Button(
                            onClick = onAutoFixRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CoralPulse,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("auto_fix_retry_button")
                        ) {
                            Icon(Icons.Filled.AutoFixHigh, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Auto-Fix & Retry")
                        }
                    }
                }
            }
        }

        GenerationStatus.Idle -> Unit
    }
}

@Composable
private fun RecentMiniClipCard(
    clip: GeneratedClip,
    onClick: () -> Unit,
) {
    Interactive3DStudioCard(
        accentGlow = if (clip.faceTrackingEnabled) ElectricCyan else CoralPulse,
        cornerRadius = 18.dp,
        onClick = onClick,
        modifier = Modifier
            .width(168.dp)
            .testTag("recent_clip_${clip.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                CoralPulse.copy(alpha = 0.25f),
                                MaterialTheme.colorScheme.surfaceVariant,
                                ElectricCyan.copy(alpha = 0.20f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(34.dp)
                )
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.8f),
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "${clip.viralScore}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = CoralPulse,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = formatTimecode(clip.durationSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = clip.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${clip.resolvedSourceType.label} • ${clip.aspectRatio}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun resolveVideoName(context: android.content.Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Selected Video"
}

package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.authStateFlow
import com.example.auth.signOutUser
import com.example.data.ClipRepository
import com.example.firebase.configureAppCheck
import com.example.media.ClipYtDlpEngine
import com.example.notifications.ClipNotificationHelper
import com.example.updates.AppUpdateChecker
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.example.ui.ClipStudioViewModel
import com.example.ui.ClipsUiState
import com.example.ui.components.StudioAmbient3DBackground
import com.example.ui.screens.ApiKeySetupScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ClipHistoryScreen
import com.example.ui.screens.ClipPreviewScreen
import com.example.ui.screens.CreateStudioScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.ClipPulseTheme
import com.example.ui.theme.CoralPulse
import com.example.ui.theme.ElectricCyan
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private enum class StudioTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String,
) {
    STUDIO(R.string.nav_studio, Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_tab_studio"),
    HISTORY(R.string.nav_history, Icons.Filled.History, Icons.Outlined.History, "nav_tab_history"),
    SETTINGS(R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_tab_settings"),
}

class MainActivity : ComponentActivity() {

    private var pendingDeepLinkClipId by mutableStateOf<String?>(null)
    private var pendingSharedVideoUrl by mutableStateOf<String?>(null)

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return null
        val match = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(text)?.value ?: return null
        return match.trimEnd('.', ',', ';', ')', ']', '"', '\'')
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or Firebase operations
        configureAppCheck(this, intent)

        ClipNotificationHelper.createNotificationChannel(this)
        pendingDeepLinkClipId = intent?.getStringExtra(ClipNotificationHelper.EXTRA_CLIP_ID)
        pendingSharedVideoUrl = extractSharedUrl(intent)
        lifecycleScope.launch(Dispatchers.IO) {
            AppUpdateChecker.maybeNotifyNewRelease(applicationContext)
            ClipYtDlpEngine.silentAutoUpdateIfDue(applicationContext)
        }

        enableEdgeToEdge()

        setContent {
            ClipPulseTheme(darkTheme = true) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ClipPulseRoot(
                        deepLinkClipId = pendingDeepLinkClipId,
                        onDeepLinkConsumed = { pendingDeepLinkClipId = null },
                        sharedVideoUrl = pendingSharedVideoUrl,
                        onSharedUrlConsumed = { pendingSharedVideoUrl = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(ClipNotificationHelper.EXTRA_CLIP_ID)?.let { clipId ->
            pendingDeepLinkClipId = clipId
        }
        extractSharedUrl(intent)?.let { url ->
            pendingSharedVideoUrl = url
        }
    }
}

@Composable
private fun ClipPulseRoot(
    deepLinkClipId: String?,
    onDeepLinkConsumed: () -> Unit,
    sharedVideoUrl: String?,
    onSharedUrlConsumed: () -> Unit,
) {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = { /* AuthStateListener transitions to studio */ })
    } else {
        key(user.uid) {
            AuthenticatedStudioShell(
                user = user,
                deepLinkClipId = deepLinkClipId,
                onDeepLinkConsumed = onDeepLinkConsumed,
                sharedVideoUrl = sharedVideoUrl,
                onSharedUrlConsumed = onSharedUrlConsumed,
            )
        }
    }
}

@Composable
private fun AuthenticatedStudioShell(
    user: FirebaseUser,
    deepLinkClipId: String?,
    onDeepLinkConsumed: () -> Unit,
    sharedVideoUrl: String?,
    onSharedUrlConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: ClipStudioViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                ClipStudioViewModel(
                    appContext = app,
                    repository = ClipRepository(db),
                    currentUserId = user.uid,
                    currentUserDisplayName = user.displayName ?: "Creator",
                )
            }
        }
    )

    val clipsState by viewModel.clipsState.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val hasGeminiApiKey by viewModel.hasGeminiApiKey.collectAsStateWithLifecycle()
    val maskedGeminiKey by viewModel.maskedGeminiKey.collectAsStateWithLifecycle()
    val verifyingApiKey by viewModel.verifyingApiKey.collectAsStateWithLifecycle()
    val apiKeyError by viewModel.apiKeyError.collectAsStateWithLifecycle()
    val generationStatus by viewModel.generationStatus.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val selectedClipId by viewModel.selectedClipId.collectAsStateWithLifecycle()
    val exportBusy by viewModel.exportBusy.collectAsStateWithLifecycle()
    val translatingCaptions by viewModel.translatingCaptions.collectAsStateWithLifecycle()
    val optimizingSeo by viewModel.optimizingSeo.collectAsStateWithLifecycle()
    val runningAiDirector by viewModel.runningAiDirector.collectAsStateWithLifecycle()
    val activeRenderOptions by viewModel.activeRenderOptions.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var activeTabName by rememberSaveable { mutableStateOf(StudioTab.STUDIO.name) }
    var editingApiKey by rememberSaveable { mutableStateOf(false) }
    val activeTab = StudioTab.entries.firstOrNull { it.name == activeTabName } ?: StudioTab.STUDIO

    val allClips = (clipsState as? ClipsUiState.Success)?.clips.orEmpty()
    val selectedClip = remember(allClips, selectedClipId) {
        selectedClipId?.let { id -> allClips.firstOrNull { it.id == id } }
    }

    LaunchedEffect(sharedVideoUrl) {
        if (!sharedVideoUrl.isNullOrBlank()) {
            activeTabName = StudioTab.STUDIO.name
            viewModel.selectClip(null)
        }
    }

    LaunchedEffect(deepLinkClipId, allClips) {
        if (!deepLinkClipId.isNullOrBlank() && allClips.any { it.id == deepLinkClipId }) {
            viewModel.selectClip(deepLinkClipId)
            onDeepLinkConsumed()
        }
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    // Prompt user to connect their own Gemini API key right after sign-up/sign-in (or when updating from Settings)
    if (!hasGeminiApiKey || editingApiKey) {
        ApiKeySetupScreen(
            userDisplayName = user.displayName ?: "Creator",
            isUpdatingExisting = hasGeminiApiKey && editingApiKey,
            isVerifying = verifyingApiKey,
            errorMessage = apiKeyError,
            onClearError = { viewModel.clearApiKeyError() },
            onVerifyAndSave = { enteredKey ->
                viewModel.verifyAndSaveGeminiKey(enteredKey) {
                    editingApiKey = false
                }
            },
            onCancelUpdate = if (hasGeminiApiKey) {
                {
                    viewModel.clearApiKeyError()
                    editingApiKey = false
                }
            } else null,
            onSignOut = {
                editingApiKey = false
                signOutUser(
                    credentialManager = credentialManager,
                    scope = scope
                )
            }
        )
        return
    }

    if (selectedClip != null) {
        val motionTrack = remember(selectedClip.id, selectedClip.localFilePath) {
            viewModel.loadMotionTrack(selectedClip)
        }
        ClipPreviewScreen(
            clip = selectedClip,
            motionTrack = motionTrack,
            exportBusy = exportBusy,
            translatingCaptions = translatingCaptions,
            optimizingSeo = optimizingSeo,
            runningAiDirector = runningAiDirector,
            initialFilter = activeRenderOptions.filterPreset,
            renderOptions = activeRenderOptions,
            onBack = { viewModel.selectClip(null) },
            onToggleFavorite = { viewModel.toggleFavorite(selectedClip) },
            onFilterChanged = { filter -> viewModel.updateExportFilter(filter, selectedClip.id) },
            onUpdateRenderOptions = { updated -> viewModel.updateRenderOptions(selectedClip.id) { updated } },
            onCopyHookAndTags = { msg -> viewModel.postMessage(msg) },
            onTranslateCaptions = { curHook, curCaps, targetLang, onResult ->
                viewModel.translateClipCaptions(selectedClip, curHook, curCaps, targetLang, onResult)
            },
            onOptimizeSeo = { curTitle, curHook, curCaps, onResult ->
                viewModel.optimizeClipPostKit(selectedClip, curTitle, curHook, curCaps, onResult)
            },
            onRunAiDirector = { curTitle, curHook, curCaps, onApplied ->
                viewModel.runAiDirectorForClip(selectedClip, curTitle, curHook, curCaps, onApplied)
            },
            onSaveEdits = { title, hook, capOn, style, lang, text, faceOn, faceX, ratio, duration ->
                viewModel.updateClip(
                    clip = selectedClip,
                    title = title,
                    openingHook = hook,
                    captionsEnabled = capOn,
                    captionStyle = style,
                    captionLanguage = lang,
                    captionText = text,
                    faceTrackingEnabled = faceOn,
                    faceCenterX = faceX,
                    aspectRatio = ratio,
                    durationSec = duration,
                    filterPreset = activeRenderOptions.filterPreset,
                )
            },
            onSaveFullEdits = { title, hook, capOn, style, lang, text, faceOn, faceX, ratio, startSec, duration, hashtags ->
                viewModel.updateClip(
                    clip = selectedClip,
                    title = title,
                    openingHook = hook,
                    captionsEnabled = capOn,
                    captionStyle = style,
                    captionLanguage = lang,
                    captionText = text,
                    faceTrackingEnabled = faceOn,
                    faceCenterX = faceX,
                    aspectRatio = ratio,
                    durationSec = duration,
                    filterPreset = activeRenderOptions.filterPreset,
                    startTimeSec = startSec,
                    hashtags = hashtags,
                )
            },
            onDownload = { viewModel.downloadClipToGallery(selectedClip) },
            onShare = { target -> viewModel.shareClip(selectedClip, target) },
            onShareWithPackage = { target, pkg -> viewModel.shareClip(selectedClip, target, pkg) },
            onReRenderPreview = { viewModel.reRenderPreviewClip(selectedClip) },
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Box(modifier = Modifier.fillMaxSize()) {
            StudioAmbient3DBackground(showPerspectiveGrid = true)

            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                Color.Transparent,
                                                CoralPulse.copy(alpha = 0.45f),
                                                ElectricCyan.copy(alpha = 0.45f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                tonalElevation = 0.dp
                            ) {
                                StudioTab.entries.forEach { tab ->
                                    val selected = tab == activeTab
                                    val iconScale by animateFloatAsState(
                                        targetValue = if (selected) 1.15f else 1f,
                                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                                        label = "nav_scale_${tab.name}"
                                    )
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { activeTabName = tab.name },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes),
                                                modifier = Modifier.graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
                                                }
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = CoralPulse,
                                            selectedTextColor = CoralPulse,
                                            indicatorColor = CoralPulse.copy(alpha = 0.18f)
                                        ),
                                        modifier = Modifier.testTag(tab.tag)
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = tab == activeTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTabName = tab.name },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }

                when (activeTab) {
                    StudioTab.STUDIO -> CreateStudioScreen(
                        settings = settings,
                        recentClips = allClips,
                        generationStatus = generationStatus,
                        onGenerateFromUpload = { uri, countOpt, durationOpt, capOn, style, lang, faceOn, ratio, renderOpts ->
                            viewModel.generateFromLocalVideo(uri, countOpt, durationOpt, capOn, style, lang, faceOn, ratio, renderOpts)
                        },
                        onGenerateFromLink = { url, countOpt, durationOpt, capOn, style, lang, faceOn, ratio, renderOpts ->
                            viewModel.generateFromVideoLink(url, countOpt, durationOpt, capOn, style, lang, faceOn, ratio, renderOpts)
                        },
                        onOpenClip = { clip -> viewModel.selectClip(clip.id) },
                        onDismissStatus = { viewModel.dismissGenerationBanner() },
                        onCancelGeneration = { viewModel.cancelGeneration() },
                        onViewHistory = { activeTabName = StudioTab.HISTORY.name },
                        onAutoFixRetry = {
                            viewModel.autoFixAndRetryLastJob(onOpenApiKeySetup = { editingApiKey = true })
                        },
                        sharedVideoUrl = sharedVideoUrl,
                        onSharedUrlConsumed = onSharedUrlConsumed,
                        modifier = Modifier.weight(1f)
                    )

                    StudioTab.HISTORY -> ClipHistoryScreen(
                        clipsState = clipsState,
                        exportBusy = exportBusy,
                        onOpenClip = { clip -> viewModel.selectClip(clip.id) },
                        onToggleFavorite = { clip -> viewModel.toggleFavorite(clip) },
                        onDownloadClip = { clip -> viewModel.downloadClipToGallery(clip) },
                        onBatchDownload = { clips -> viewModel.batchSaveClipsToGallery(clips) },
                        onShareClip = { clip, target -> viewModel.shareClip(clip, target) },
                        onDeleteClip = { clip -> viewModel.deleteClip(clip) },
                        onCreateFirst = { activeTabName = StudioTab.STUDIO.name },
                        modifier = Modifier.weight(1f)
                    )

                    StudioTab.SETTINGS -> SettingsScreen(
                        user = user,
                        settings = settings,
                        totalClipsInHistory = allClips.size,
                        maskedGeminiKey = maskedGeminiKey,
                        diagnostics = diagnostics,
                        onRefreshDiagnostics = { viewModel.refreshDiagnostics() },
                        onUpdateGeminiKey = { editingApiKey = true },
                        onRemoveGeminiKey = { viewModel.clearGeminiApiKey() },
                        onUpdateSettings = { name, notif, cap, face, style, lang ->
                            viewModel.updateSettings(name, notif, cap, face, style, lang)
                        },
                        onSendTestNotification = { viewModel.sendTestNotification() },
                        onSignOut = {
                            signOutUser(
                                credentialManager = credentialManager,
                                scope = scope
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        }
    }
}

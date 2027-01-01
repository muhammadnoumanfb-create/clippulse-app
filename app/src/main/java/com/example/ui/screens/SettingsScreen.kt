package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.R
import com.example.data.CaptionLanguage
import com.example.data.CaptionStyle
import com.example.data.UserSettings
import com.example.notifications.ClipNotificationHelper
import com.example.ui.DiagnosticCheckResult
import com.example.ui.DiagnosticStatus
import com.example.ui.components.Interactive3DStudioCard
import com.example.ui.components.studio3DEntrance
import android.provider.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import com.example.BuildConfig
import com.example.YouTubeCookieLoginActivity
import com.example.media.ClipYtDlpEngine
import com.example.updates.AppUpdateChecker
import com.example.updates.AppUpdateInfo
import kotlinx.coroutines.launch
import com.example.ui.theme.CoralPulse
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ViralAmber
import com.google.firebase.auth.FirebaseUser

@Composable
fun SettingsScreen(
    user: FirebaseUser,
    settings: UserSettings?,
    totalClipsInHistory: Int,
    maskedGeminiKey: String?,
    diagnostics: List<DiagnosticCheckResult>,
    onRefreshDiagnostics: () -> Unit,
    onUpdateGeminiKey: () -> Unit,
    onRemoveGeminiKey: () -> Unit,
    onUpdateSettings: (
        displayName: String,
        notificationsEnabled: Boolean,
        defaultCaptionsEnabled: Boolean,
        defaultFaceTrackingEnabled: Boolean,
        defaultCaptionStyle: CaptionStyle,
        defaultCaptionLanguage: CaptionLanguage,
    ) -> Unit,
    onSendTestNotification: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasNotifPerm by remember {
        mutableStateOf(ClipNotificationHelper.hasNotificationPermission(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPerm = ClipNotificationHelper.hasNotificationPermission(context)
                onRefreshDiagnostics()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifEnabled = settings?.notificationsEnabled ?: true
    val defaultCaptions = settings?.defaultCaptionsEnabled ?: true
    val defaultFace = settings?.defaultFaceTrackingEnabled ?: true
    val defaultStyle = CaptionStyle.fromRaw(settings?.defaultCaptionStyle)
    val defaultLanguage = CaptionLanguage.fromCode(settings?.defaultCaptionLanguage)
    val displayName = settings?.displayName ?: user.displayName ?: "Creator"

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val enabledNow = ClipNotificationHelper.hasNotificationPermission(context)
        hasNotifPerm = enabledNow
        onRefreshDiagnostics()
        if (enabledNow) {
            onUpdateSettings(displayName, true, defaultCaptions, defaultFace, defaultStyle, defaultLanguage)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground
            )

            // Creator Account Card
            Interactive3DStudioCard(
                accentGlow = CoralPulse,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 20)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (user.photoUrl != null) {
                        AsyncImage(
                            model = user.photoUrl,
                            contentDescription = displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(CoralPulse.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Person, null, tint = CoralPulse, modifier = Modifier.size(30.dp))
                        }
                    }

                    Spacer(Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = user.email ?: "Signed in with Google",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CloudDone, null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "$totalClipsInHistory clips synced in cloud",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    }
                }
            }

            // Notifications Card
            Interactive3DStudioCard(
                accentGlow = ElectricCyan,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 50)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.NotificationsActive, null, tint = ElectricCyan, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_notifications_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.settings_notifications_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = notifEnabled && hasNotifPerm,
                            onCheckedChange = { enable ->
                                if (enable && !hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    onUpdateSettings(displayName, enable, defaultCaptions, defaultFace, defaultStyle, defaultLanguage)
                                }
                            },
                            colors = SwitchDefaults.colors(checkedTrackColor = ElectricCyan),
                            modifier = Modifier.testTag("settings_notifications_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!hasNotifPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    onSendTestNotification()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_test_notification_button")
                        ) {
                            Text(stringResource(R.string.settings_test_notification))
                        }
                        if (!hasNotifPerm) {
                            OutlinedButton(
                                onClick = { ClipNotificationHelper.openAppNotificationSettings(context) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_open_notif_system_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.studio_notif_open_settings), color = ElectricCyan)
                            }
                        }
                    }
                }
            }

            // Studio Defaults Card
            Interactive3DStudioCard(
                accentGlow = ViralAmber,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 80)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Default Clipping Presets",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto Captions On by Default", style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = defaultCaptions,
                            onCheckedChange = {
                                onUpdateSettings(displayName, notifEnabled, it, defaultFace, defaultStyle, defaultLanguage)
                            },
                            colors = SwitchDefaults.colors(checkedTrackColor = CoralPulse)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Active Face Tracking by Default", style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = defaultFace,
                            onCheckedChange = {
                                onUpdateSettings(displayName, notifEnabled, defaultCaptions, it, defaultStyle, defaultLanguage)
                            },
                            colors = SwitchDefaults.colors(checkedTrackColor = ElectricCyan)
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Default Caption Style",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(CaptionStyle.entries) { style ->
                                FilterChip(
                                    selected = style == defaultStyle,
                                    onClick = {
                                        onUpdateSettings(displayName, notifEnabled, defaultCaptions, defaultFace, style, defaultLanguage)
                                    },
                                    label = { Text(style.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ViralAmber.copy(alpha = 0.22f),
                                        selectedLabelColor = ViralAmber
                                    )
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Default Caption Language",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(CaptionLanguage.entries) { lang ->
                                FilterChip(
                                    selected = lang == defaultLanguage,
                                    onClick = {
                                        onUpdateSettings(displayName, notifEnabled, defaultCaptions, defaultFace, defaultStyle, lang)
                                    },
                                    label = { Text(lang.nativeLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                                        selectedLabelColor = CoralPulse
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Personal Gemini API Key Card
            Interactive3DStudioCard(
                accentGlow = CoralPulse,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 110)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Key, null, tint = CoralPulse, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Personal Gemini API Key",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (!maskedGeminiKey.isNullOrBlank()) {
                                    "$maskedGeminiKey • Encrypted on device"
                                } else {
                                    "Not connected"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onUpdateGeminiKey,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_update_api_key_button")
                        ) {
                            Text("Update Key")
                        }
                        if (!maskedGeminiKey.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = onRemoveGeminiKey,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_remove_api_key_button")
                            ) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            // System Diagnostics Card
            Interactive3DStudioCard(
                accentGlow = ElectricCyan,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 135)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.HealthAndSafety,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.settings_diagnostics_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onRefreshDiagnostics,
                            modifier = Modifier.testTag("settings_recheck_diagnostics_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.settings_diagnostics_run), color = ElectricCyan)
                        }
                    }

                    diagnostics.forEach { check ->
                        val (icon, tint) = when (check.status) {
                            DiagnosticStatus.PASS -> Icons.Filled.CheckCircle to ElectricCyan
                            DiagnosticStatus.WARN -> Icons.Filled.WarningAmber to ViralAmber
                            DiagnosticStatus.FAIL -> Icons.Filled.ErrorOutline to MaterialTheme.colorScheme.error
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = check.status.name,
                                tint = tint,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = check.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = check.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // App Updates & Reliability Card (just like Caliber!)
            val updateScope = rememberCoroutineScope()
            var isCheckingUpdate by remember { mutableStateOf(false) }
            var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
            var updateError by remember { mutableStateOf<String?>(null) }
            Interactive3DStudioCard(
                accentGlow = ElectricCyan,
                modifier = Modifier
                    .fillMaxWidth()
                    .studio3DEntrance(delayMillis = 150)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Updates & Reliability",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    var ytConnected by remember { mutableStateOf(ClipYtDlpEngine.hasCookies(context)) }
                    var isUpdatingEngine by remember { mutableStateOf(false) }
                    var engineStatus by remember { mutableStateOf(ClipYtDlpEngine.getLastUpdateStatus(context)) }
                    var cacheBytes by remember { mutableStateOf(ClipYtDlpEngine.tempCacheSizeBytes(context)) }
                    val ytLoginLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.StartActivityForResult()
                    ) {
                        ytConnected = ClipYtDlpEngine.hasCookies(context)
                    }

                    Text(
                        text = "ClipPulse v${BuildConfig.VERSION_NAME} • Embedded yt-dlp + aria2c, YouTube Login cookies & Gemini multi-model fallback.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                ytLoginLauncher.launch(Intent(context, YouTubeCookieLoginActivity::class.java))
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (ytConnected) "YouTube Connected ✓" else "Sign in to YouTube")
                        }
                        if (ytConnected) {
                            TextButton(
                                onClick = {
                                    ClipYtDlpEngine.clearCookies(context)
                                    ytConnected = false
                                    Toast.makeText(context, "YouTube cookies cleared", Toast.LENGTH_SHORT).show()
                                }
                            ) { Text("Clear", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            if (isUpdatingEngine) return@OutlinedButton
                            isUpdatingEngine = true
                            engineStatus = "Updating yt-dlp engine…"
                            updateScope.launch {
                                val res = ClipYtDlpEngine.updateEngine(context)
                                isUpdatingEngine = false
                                res.fold(
                                    onSuccess = {
                                        engineStatus = it
                                        Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                                    },
                                    onFailure = {
                                        engineStatus = it.localizedMessage ?: "Engine update failed."
                                    }
                                )
                            }
                        },
                        enabled = !isUpdatingEngine,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("settings_update_engine_button")
                    ) {
                        if (isUpdatingEngine) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Updating Link Engine…")
                        } else {
                            Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Update Link Engine (yt-dlp)")
                        }
                    }
                    Text(
                        text = engineStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                    OutlinedButton(
                        onClick = {
                            val freed = ClipYtDlpEngine.cleanTempCache(context)
                            cacheBytes = 0L
                            val mb = freed / (1024.0 * 1024.0)
                            Toast.makeText(
                                context,
                                String.format("Cleared %.1f MB of temp video cache", mb),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(String.format("Clear Temp Cache (%.1f MB)", cacheBytes / (1024.0 * 1024.0)))
                    }
                    OutlinedButton(
                        onClick = {
                            if (isCheckingUpdate) return@OutlinedButton
                            isCheckingUpdate = true
                            updateError = null
                            updateScope.launch {
                                val res = AppUpdateChecker.checkGitHubUpdate(BuildConfig.VERSION_NAME)
                                isCheckingUpdate = false
                                res.fold(
                                    onSuccess = { updateInfo = it },
                                    onFailure = { updateError = it.localizedMessage ?: "Update check failed." }
                                )
                            }
                        },
                        enabled = !isCheckingUpdate,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("settings_check_update_button")
                    ) {
                        if (isCheckingUpdate) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Checking GitHub...")
                        } else {
                            Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Check for App Update")
                        }
                    }
                    updateError?.let { err ->
                        Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                    updateInfo?.let { info ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(info.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(info.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(
                                onClick = {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url))) }
                                }
                            ) { Text("Open on GitHub", color = ElectricCyan) }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val ok = runCatching {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }.isSuccess
                            if (!ok) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                        }
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Background Battery Settings")
                    }
                    Text(
                        text = "Tip: Set ClipPulse to Unrestricted battery so background clip rendering never pauses.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Simple Email Support Row
            val supportEmail = stringResource(R.string.settings_support_email)
            val supportSubject = stringResource(R.string.settings_support_subject)
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:$supportEmail")
                            putExtra(Intent.EXTRA_SUBJECT, supportSubject)
                        }
                        runCatching { context.startActivity(intent) }.onFailure {
                            clipboard.setText(AnnotatedString(supportEmail))
                            Toast.makeText(context, "Email copied: $supportEmail", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .testTag("settings_email_support_row")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MailOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_support_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = supportEmail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(supportEmail))
                            Toast.makeText(context, "Copied $supportEmail", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("settings_copy_support_email_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = stringResource(R.string.cd_copy_support_email),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Sign Out
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.settings_sign_out),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "${stringResource(R.string.app_name)} • ${stringResource(R.string.developer_credit)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

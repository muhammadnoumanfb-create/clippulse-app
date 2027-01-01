package com.example.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.BuildConfig
import com.example.R
import com.example.notifications.ClipNotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val title: String,
    val detail: String,
    val url: String,
    val updateAvailable: Boolean,
)

object AppUpdateChecker {
    private const val REPO = "muhammadnoumanfb-create/clippulse-app"
    private const val PREFS = "clippulse_update_prefs"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_LAST_NOTIFIED_TITLE = "last_notified_title"
    private const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val NOTIF_ID = 9301

    suspend fun checkGitHubUpdate(currentVersion: String = BuildConfig.VERSION_NAME): Result<AppUpdateInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val relConn = (URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "ClipPulseAndroid/$currentVersion")
                }
                try {
                    if (relConn.responseCode == 200) {
                        val obj = JSONObject(relConn.inputStream.bufferedReader().readText())
                        val tag = obj.optString("tag_name", "").trim()
                        val htmlUrl = obj.optString("html_url", "https://github.com/$REPO/releases")
                        val newer = tag.isNotBlank() &&
                            !tag.equals(currentVersion, true) &&
                            !tag.equals("v$currentVersion", true)
                        return@runCatching AppUpdateInfo(
                            title = if (newer) "New release: $tag" else "Up to date ($tag)",
                            detail = if (newer) "Tap Open on GitHub to download the latest ClipPulse APK." else "You're running the latest ClipPulse release.",
                            url = htmlUrl,
                            updateAvailable = newer,
                        )
                    }
                } finally {
                    relConn.disconnect()
                }

                val runsConn = (URL("https://api.github.com/repos/$REPO/actions/runs?status=success&per_page=1").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "ClipPulseAndroid/$currentVersion")
                }
                try {
                    require(runsConn.responseCode == 200) { "GitHub returned HTTP ${runsConn.responseCode}." }
                    val obj = JSONObject(runsConn.inputStream.bufferedReader().readText())
                    val runs = obj.optJSONArray("workflow_runs") ?: JSONArray()
                    if (runs.length() == 0) {
                        return@runCatching AppUpdateInfo(
                            title = "Up to date (v$currentVersion)",
                            detail = "No newer releases found on GitHub yet.",
                            url = "https://github.com/$REPO/releases",
                            updateAvailable = false,
                        )
                    }
                    val latest = runs.getJSONObject(0)
                    val sha = latest.optString("head_sha").take(7)
                    val htmlUrl = latest.optString("html_url", "https://github.com/$REPO/actions")
                    AppUpdateInfo(
                        title = "Latest cloud build ($sha)",
                        detail = "Tap Open on GitHub to check the newest APK build.",
                        url = htmlUrl,
                        updateAvailable = true,
                    )
                } finally {
                    runsConn.disconnect()
                }
            }
        }

    suspend fun maybeNotifyNewRelease(context: Context) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = sp.getLong(KEY_LAST_CHECK_MS, 0L)
        if (last > 0L && (now - last) < CHECK_INTERVAL_MS) return@withContext
        sp.edit().putLong(KEY_LAST_CHECK_MS, now).apply()

        if (!ClipNotificationHelper.hasNotificationPermission(appCtx)) return@withContext
        val info = checkGitHubUpdate(BuildConfig.VERSION_NAME).getOrNull() ?: return@withContext
        if (!info.updateAvailable || !info.url.contains("/releases/")) return@withContext
        val lastNotified = sp.getString(KEY_LAST_NOTIFIED_TITLE, "") ?: ""
        if (info.title == lastNotified) return@withContext
        sp.edit().putString(KEY_LAST_NOTIFIED_TITLE, info.title).apply()

        ClipNotificationHelper.createNotificationChannel(appCtx)
        val pi = PendingIntent.getActivity(
            appCtx,
            NOTIF_ID,
            Intent(Intent.ACTION_VIEW, Uri.parse(info.url)).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(appCtx, ClipNotificationHelper.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_clippulse)
            .setContentTitle("ClipPulse Update Available")
            .setContentText("${info.title} — tap to download from GitHub.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(appCtx).notify(NOTIF_ID, notif) }
    }
}

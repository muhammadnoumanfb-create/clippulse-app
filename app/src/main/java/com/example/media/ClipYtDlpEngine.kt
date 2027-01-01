package com.example.media

import android.content.Context
import android.net.Uri
import android.util.Log
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

private const val TAG = "ClipYtDlpEngine"

data class ClipLinkPreview(
    val url: String,
    val title: String,
    val author: String?,
    val durationSec: Long?,
    val thumbnailUrl: String?,
    val sourceLabel: String,
)

data class ClipYtDlpDownloadResult(
    val file: File,
    val title: String?,
    val author: String?,
    val durationSec: Long?,
    val thumbnailUrl: String?,
)

/**
 * Turbo embedded yt-dlp + FFmpeg + aria2c engine for ClipPulse.
 * Fixes dead Invidious/Piped/Cobalt scraping by resolving & downloading real H.264 MP4 + AAC audio
 * directly on-device with optional private YouTube login cookies (cookies.txt) and 16x speed.
 */
object ClipYtDlpEngine {
    private const val COOKIES_FILE_NAME = "yt_cookies.txt"
    private const val PREFS_NAME = "clippulse_ytdlp_prefs"
    private const val KEY_LAST_UPDATE_MS = "last_engine_update_ms"
    private const val KEY_LAST_UPDATE_STATUS = "last_engine_update_status"
    private const val AUTO_UPDATE_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L

    private val initLock = Any()
    @Volatile private var initialized = false
    @Volatile private var aria2cReady = false

    private val previewCache = ConcurrentHashMap<String, ClipLinkPreview>()
    private val speedRegex = Regex("""at\s+([\d.]+\s*[KMG]?i?B/s)""", RegexOption.IGNORE_CASE)

    fun cookiesFile(context: Context): File =
        File(context.applicationContext.filesDir, COOKIES_FILE_NAME)

    fun hasCookies(context: Context): Boolean =
        cookiesFile(context).let { it.exists() && it.length() > 0L }

    fun clearCookies(context: Context) {
        runCatching { cookiesFile(context).delete() }
    }

    fun importCookies(context: Context, uri: Uri): Result<Int> = runCatching {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: error("Could not read selected file.")
        val validLines = text.lineSequence().count { line ->
            val t = line.trim()
            t.isNotEmpty() && !t.startsWith("#")
        }
        require(validLines > 0) { "File appears empty or is not a valid Netscape cookies.txt export." }
        cookiesFile(context).writeText(text)
        validLines
    }

    fun getLastUpdateStatus(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return sp.getString(KEY_LAST_UPDATE_STATUS, "Built-in yt-dlp ready") ?: "Built-in yt-dlp ready"
    }

    fun tempDir(context: Context): File =
        File(context.applicationContext.cacheDir, "clip_ytdlp_temp")

    fun tempCacheSizeBytes(context: Context): Long {
        val cache = context.applicationContext.cacheDir
        val ytdlpBytes = tempDir(context).takeIf { it.exists() }
            ?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        val linkMp4Bytes = cache.listFiles { f -> f.isFile && f.name.startsWith("link_real_") }
            ?.sumOf { it.length() } ?: 0L
        return ytdlpBytes + linkMp4Bytes
    }

    fun cleanTempCache(context: Context): Long {
        val freed = tempCacheSizeBytes(context)
        runCatching { tempDir(context).deleteRecursively() }
        runCatching {
            context.applicationContext.cacheDir.listFiles { f -> f.isFile && f.name.startsWith("link_real_") }
                ?.forEach { runCatching { it.delete() } }
        }
        return freed
    }

    fun ensureInitialized(context: Context) {
        if (initialized) return
        val appCtx = context.applicationContext
        synchronized(initLock) {
            if (initialized) return
            YoutubeDL.getInstance().init(appCtx)
            FFmpeg.getInstance().init(appCtx)
            aria2cReady = runCatching {
                Aria2c.getInstance().init(appCtx)
                true
            }.getOrDefault(false)
            initialized = true
        }
    }

    suspend fun updateEngine(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val appCtx = context.applicationContext
            ensureInitialized(appCtx)
            val statusMsg = when (YoutubeDL.getInstance().updateYoutubeDL(appCtx, YoutubeDL.UpdateChannel.NIGHTLY)) {
                YoutubeDL.UpdateStatus.DONE -> "Updated to latest yt-dlp"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Already up to date"
                null -> "Update check finished"
            }
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_UPDATE_MS, System.currentTimeMillis())
                .putString(KEY_LAST_UPDATE_STATUS, statusMsg)
                .apply()
            statusMsg
        }
    }

    suspend fun silentAutoUpdateIfDue(context: Context) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = sp.getLong(KEY_LAST_UPDATE_MS, 0L)
        if (last > 0L && (System.currentTimeMillis() - last) < AUTO_UPDATE_INTERVAL_MS) return@withContext
        runCatching { updateEngine(appCtx) }
            .onFailure { Log.w(TAG, "Background yt-dlp update skipped: ${it.message}") }
    }

    suspend fun fetchPreview(context: Context, rawUrl: String): Result<ClipLinkPreview> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = rawUrl.trim()
                require(url.startsWith("http://") || url.startsWith("https://")) {
                    "Please paste a valid https:// video link."
                }
                previewCache[url]?.let { return@runCatching it }
                val appCtx = context.applicationContext
                ensureInitialized(appCtx)

                val strategies = buildClientStrategies(url, appCtx)
                val cookieFile = cookiesFile(appCtx).takeIf { it.exists() && it.length() > 0L }
                var lastErr: Throwable? = null

                for ((index, extractorArgs) in strategies.withIndex()) {
                    val req = YoutubeDLRequest(url).apply {
                        addOption("--no-playlist")
                        addOption("--no-warnings")
                        addOption("--socket-timeout", "15")
                        if (extractorArgs != null) addOption("--extractor-args", extractorArgs)
                        if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
                    }
                    try {
                        val info = YoutubeDL.getInstance().getInfo(req)
                        val preview = ClipLinkPreview(
                            url = url,
                            title = info.title?.takeIf { it.isNotBlank() }
                                ?: info.fulltitle?.takeIf { it.isNotBlank() }
                                ?: "Video Link",
                            author = info.uploader?.takeIf { it.isNotBlank() },
                            durationSec = info.duration.takeIf { it > 0 }?.toLong(),
                            thumbnailUrl = info.thumbnail?.takeIf { it.isNotBlank() },
                            sourceLabel = info.extractorKey?.takeIf { it.isNotBlank() } ?: "Web",
                        )
                        previewCache[url] = preview
                        return@runCatching preview
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        lastErr = t
                        if (!shouldRetryWithNextClient(url, t.message.orEmpty()) || index == strategies.lastIndex) {
                            throw IllegalStateException(friendlyErrorMessage(t.message.orEmpty()), t)
                        }
                    }
                }
                throw IllegalStateException(friendlyErrorMessage(lastErr?.message.orEmpty()), lastErr)
            }
        }

    suspend fun downloadForClipping(
        context: Context,
        rawUrl: String,
        targetFile: File,
        onProgress: (Float, String) -> Unit,
    ): Result<ClipYtDlpDownloadResult> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val jobDir = File(tempDir(appCtx), "job_${UUID.randomUUID().toString().replace("-", "").take(10)}")
        try {
            runCatching {
                ensureInitialized(appCtx)
                jobDir.mkdirs()

                val url = rawUrl.trim()
                val cookieFile = cookiesFile(appCtx).takeIf { it.exists() && it.length() > 0L }
                val strategies = buildClientStrategies(url, appCtx)
                var lastErr: Throwable? = null

                for ((index, extractorArgs) in strategies.withIndex()) {
                    val tryAria = aria2cReady && index == 0
                    if (index > 0) {
                        jobDir.listFiles()?.forEach { runCatching { it.delete() } }
                        onProgress(0.03f, "Switching YouTube client (${index + 1}/${strategies.size})…")
                    } else {
                        onProgress(0.02f, if (tryAria) "Turbo downloading video (16×)…" else "Downloading video…")
                    }

                    val attempt = executeDownloadAttempt(
                        url = url,
                        jobDir = jobDir,
                        extractorArgs = extractorArgs,
                        cookieFile = cookieFile,
                        useAria2c = tryAria,
                        onProgress = onProgress,
                    )

                    val finalAttempt = if (attempt.isFailure && tryAria) {
                        onProgress(0.04f, "Switching to native turbo (-N 8)…")
                        executeDownloadAttempt(
                            url = url,
                            jobDir = jobDir,
                            extractorArgs = extractorArgs,
                            cookieFile = cookieFile,
                            useAria2c = false,
                            onProgress = onProgress,
                        )
                    } else {
                        attempt
                    }

                    if (finalAttempt.isSuccess) {
                        val downloaded = jobDir.walkTopDown()
                            .filter { f ->
                                f.isFile &&
                                    f.length() > 16_000L &&
                                    !f.name.endsWith(".part", true) &&
                                    !f.name.endsWith(".ytdl", true) &&
                                    !f.name.endsWith(".aria2", true) &&
                                    f.extension.lowercase() in setOf("mp4", "mkv", "mov", "webm")
                            }
                            .maxByOrNull { it.lastModified() }
                        if (downloaded == null) {
                            lastErr = IllegalStateException("Download finished but no video file was produced.")
                            continue
                        }
                        targetFile.parentFile?.mkdirs()
                        if (targetFile.exists()) targetFile.delete()
                        if (!downloaded.renameTo(targetFile)) {
                            downloaded.copyTo(targetFile, overwrite = true)
                        }
                        val cached = previewCache[url]
                        onProgress(1f, "Video ready for AI clipping!")
                        return@runCatching ClipYtDlpDownloadResult(
                            file = targetFile,
                            title = cached?.title ?: downloaded.nameWithoutExtension.take(80),
                            author = cached?.author,
                            durationSec = cached?.durationSec,
                            thumbnailUrl = cached?.thumbnailUrl,
                        )
                    } else {
                        val err = finalAttempt.exceptionOrNull()!!
                        lastErr = err
                        if (!shouldRetryWithNextClient(url, err.message.orEmpty()) || index == strategies.lastIndex) {
                            throw IllegalStateException(friendlyErrorMessage(err.message.orEmpty()), err)
                        }
                    }
                }
                throw IllegalStateException(friendlyErrorMessage(lastErr?.message.orEmpty()), lastErr)
            }
        } finally {
            runCatching { jobDir.deleteRecursively() }
        }
    }

    private suspend fun executeDownloadAttempt(
        url: String,
        jobDir: File,
        extractorArgs: String?,
        cookieFile: File?,
        useAria2c: Boolean,
        onProgress: (Float, String) -> Unit,
    ): Result<Unit> {
        val req = YoutubeDLRequest(url).apply {
            addOption("-o", File(jobDir, "%(title).60s.%(ext)s").absolutePath)
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--no-warnings")
            addOption("--retries", "6")
            addOption("--fragment-retries", "6")
            addOption("--socket-timeout", "15")
            // H.264/MP4 up to 720p is ideal for fast Android MediaCodec clipping + crisp 9:16 shorts
            addOption(
                "-f",
                "bestvideo[vcodec^=avc1][height<=720]+bestaudio[acodec^=mp4a]/" +
                    "bestvideo[ext=mp4][height<=720]+bestaudio[ext=m4a]/" +
                    "best[ext=mp4][height<=720]/best[height<=720]/best"
            )
            addOption("--merge-output-format", "mp4")
            if (useAria2c) {
                addOption("--downloader", "libaria2c.so")
                addOption("--downloader-args", "aria2c:-x 16 -s 16 -k 1M --file-allocation=none --max-connection-per-server=16")
            } else {
                addOption("--concurrent-fragments", "8")
                addOption("--http-chunk-size", "10M")
            }
            if (extractorArgs != null) addOption("--extractor-args", extractorArgs)
            if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
        }
        val processId = "clippulse-${UUID.randomUUID()}"
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
            }
        }
        return try {
            YoutubeDL.getInstance().execute(req, processId) { progress, etaSec, line ->
                if (line.contains("[Merger]", true)) {
                    onProgress(0.95f, "Merging HD video & audio…")
                } else if (progress >= 0f) {
                    val frac = (progress / 100f).coerceIn(0f, 1f)
                    val speed = speedRegex.find(line)?.groupValues?.getOrNull(1)?.replace(" ", "")
                    val eta = if (etaSec in 1..36000) "ETA ${etaSec}s" else null
                    val detail = buildString {
                        append("${(frac * 100).toInt()}%")
                        if (!speed.isNullOrBlank()) append(" • $speed")
                        if (!eta.isNullOrBlank()) append(" • $eta")
                    }
                    onProgress(frac, detail)
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("youtube.com") || lower.contains("youtu.be")
    }

    private fun buildClientStrategies(url: String, context: Context): List<String?> {
        if (!isYouTubeUrl(url)) return listOf(null)
        if (hasCookies(context)) {
            return listOf(
                null,
                "youtube:player_client=mweb,web_safari",
                "youtube:player_client=tv,mweb",
            )
        }
        return listOf(
            "youtube:player_client=mweb,web_safari",
            "youtube:player_client=tv,mweb",
            "youtube:player_client=android_vr,web_safari",
            null,
        )
    }

    private fun shouldRetryWithNextClient(url: String, message: String): Boolean {
        if (!isYouTubeUrl(url)) return false
        val lower = message.lowercase()
        return lower.contains("not a bot") ||
            lower.contains("sign in to confirm") ||
            lower.contains("sabr") ||
            lower.contains("missing a url") ||
            lower.contains("http error 403") ||
            lower.contains("requested format is not available") ||
            lower.contains("unable to extract")
    }

    fun isBotCheckError(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("not a bot") ||
            lower.contains("sign in to confirm") ||
            lower.contains("age-restricted") ||
            lower.contains("cookies")
    }

    fun friendlyErrorMessage(raw: String): String {
        val lower = raw.lowercase()
        return when {
            lower.contains("not a bot") || lower.contains("sign in to confirm") ->
                "YouTube asked for login verification on this network. Tap 'Sign in to YouTube' to save local login cookies, or tap 'Update Link Engine'."
            lower.contains("sabr") ->
                "YouTube returned SABR-only streams. Tap 'Sign in to YouTube' or 'Update Link Engine' and retry."
            lower.contains("private video") ->
                "This video is private. Sign in to YouTube with an account that can view it."
            raw.isBlank() -> "Link download failed."
            else -> raw.lines()
                .lastOrNull { it.trim().startsWith("ERROR:", ignoreCase = true) }
                ?.trim()
                ?: raw.take(240)
        }
    }
}

package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import com.example.data.ClipSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

private const val TAG = "LinkMetadataFetcher"
private val JSON_MT = "application/json; charset=utf-8".toMediaType()
private const val BROWSER_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

data class ResolvedVideoStream(
    val videoUrl: String,
    val audioUrl: String? = null, // Non-null when adaptive H.264 video + AAC audio should be muxed on device
    val qualityLabel: String = "HD MP4",
    val resolverName: String = "Direct",
    val userAgent: String = BROWSER_UA,
    val referer: String? = null,
    val cookies: String? = null,
    val isHls: Boolean = false,
)

data class LinkVideoMetadata(
    val url: String,
    val sourceType: ClipSourceType,
    val title: String,
    val author: String?,
    val description: String?,
    val durationSec: Long? = null,
    val thumbnailUrl: String?,
    val thumbnailBitmap: Bitmap?,
    val sceneBitmaps: List<Bitmap> = emptyList(),
    val directVideoUrl: String? = null,
    val candidateStreams: List<ResolvedVideoStream> = emptyList(),
    val extractionNotes: List<String> = emptyList(),
)

/**
 * Multi-engine real video stream resolver for YouTube, TikTok, Vimeo, Instagram, and direct web video links.
 * Extracts playable H.264/MP4 video + real original audio streams (progressive or adaptive muxed on device)
 * with strict public-URL validation and automatic multi-resolver failover.
 */
class LinkMetadataFetcher(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    /** Fast client for mirror probes so dead Invidious/Piped hosts fail in 6s instead of hanging 25s! */
    private val fastProbeClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }
    suspend fun fetchMetadata(
        rawUrl: String,
        context: Context? = null,
        onStatus: (String) -> Unit = {},
    ): LinkVideoMetadata = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeUrl(rawUrl)
        require(isSafePublicHttpUrl(normalizedUrl)) {
            "Invalid or unsupported link. Please paste a public https:// video URL."
        }

        val sourceType = ClipSourceType.detectFromUrl(normalizedUrl)
        var title: String? = null
        var author: String? = null
        var description: String? = null
        var durationSec: Long? = null
        var thumbnailUrl: String? = null
        val streams = mutableListOf<ResolvedVideoStream>()
        val candidateImageUrls = linkedSetOf<String>()
        val notes = mutableListOf<String>()

        // 0. Direct playable MP4/MOV/HLS link
        if (looksLikeDirectVideoUrl(normalizedUrl)) {
            val isHls = normalizedUrl.substringBefore('?').lowercase().endsWith(".m3u8")
            streams.add(
                ResolvedVideoStream(
                    videoUrl = normalizedUrl,
                    qualityLabel = if (isHls) "Direct HLS" else "Direct Video",
                    resolverName = "Direct URL",
                    isHls = isHls,
                )
            )
        }

        // 1. Official oEmbed metadata for fast title & thumbnail
        val oembedUrl = buildOembedUrl(normalizedUrl, sourceType)
        if (oembedUrl != null) {
            runCatching {
                val jsonText = fetchText(oembedUrl, maxBytes = 120_000)
                if (!jsonText.isNullOrBlank()) {
                    val obj = JSONObject(jsonText)
                    title = obj.optString("title").takeIf { it.isNotBlank() }
                    author = obj.optString("author_name").takeIf { it.isNotBlank() }
                    thumbnailUrl = obj.optString("thumbnail_url").takeIf { it.isNotBlank() }
                    thumbnailUrl?.let { candidateImageUrls.add(it) }
                }
            }.onFailure {
                Log.w(TAG, "oEmbed lookup skipped for $sourceType: ${it.message}")
            }
        }

        // 2. Platform-specific real MP4 video stream resolution (with multi-engine auto-failover!)
        when (sourceType) {
            ClipSourceType.YOUTUBE -> {
                val videoId = extractYouTubeId(normalizedUrl)
                if (videoId != null) {
                    if (thumbnailUrl.isNullOrBlank()) {
                        thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                    }
                    candidateImageUrls.add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")

                    onStatus("Resolving real YouTube video stream…")
                    val ytResult = resolveYouTubeStreams(
                        videoId = videoId,
                        context = context,
                        onStatus = onStatus,
                    )
                    if (title.isNullOrBlank()) title = ytResult.title
                    if (author.isNullOrBlank()) author = ytResult.author
                    if (description.isNullOrBlank()) description = ytResult.description
                    if (durationSec == null) durationSec = ytResult.durationSec
                    streams.addAll(ytResult.streams)
                    notes.addAll(ytResult.notes)
                } else {
                    notes.add("Could not parse YouTube video ID from URL")
                }
            }

            ClipSourceType.TIKTOK -> {
                onStatus("Resolving real TikTok video stream…")
                val ttResult = resolveTikTokStreams(normalizedUrl)
                if (title.isNullOrBlank()) title = ttResult.title
                if (author.isNullOrBlank()) author = ttResult.author
                if (durationSec == null) durationSec = ttResult.durationSec
                if (thumbnailUrl.isNullOrBlank()) thumbnailUrl = ttResult.thumbnailUrl
                ttResult.thumbnailUrl?.let { candidateImageUrls.add(it) }
                streams.addAll(ttResult.streams)
            }

            else -> {
                if ("vimeo.com" in normalizedUrl.lowercase()) {
                    onStatus("Resolving real Vimeo video stream…")
                    val vmResult = resolveVimeoStreams(normalizedUrl)
                    if (title.isNullOrBlank()) title = vmResult.title
                    if (durationSec == null) durationSec = vmResult.durationSec
                    if (thumbnailUrl.isNullOrBlank()) thumbnailUrl = vmResult.thumbnailUrl
                    streams.addAll(vmResult.streams)
                }
            }
        }

        // 3. HTML / OpenGraph / embedded MP4 scanner for Instagram, X, and general web links
        if (streams.isEmpty() || title.isNullOrBlank() || thumbnailUrl.isNullOrBlank()) {
            onStatus("Scanning webpage for playable video stream…")
            runCatching {
                val html = fetchText(normalizedUrl, maxBytes = 420_000)
                if (!html.isNullOrBlank()) {
                    if (title.isNullOrBlank()) {
                        title = extractMeta(html, "og:title")
                            ?: extractMeta(html, "twitter:title")
                            ?: extractHtmlTitle(html)
                    }
                    if (description.isNullOrBlank()) {
                        description = extractMeta(html, "og:description")
                            ?: extractMeta(html, "description")
                    }
                    extractMeta(html, "og:image")?.let {
                        if (thumbnailUrl.isNullOrBlank()) thumbnailUrl = it
                        candidateImageUrls.add(it)
                    }
                    extractEmbeddedVideoUrls(html).forEach { foundUrl ->
                        if (isSafePublicHttpUrl(foundUrl)) {
                            streams.add(
                                ResolvedVideoStream(
                                    videoUrl = foundUrl,
                                    qualityLabel = "Web MP4",
                                    resolverName = "HTML Stream",
                                    referer = normalizedUrl,
                                    isHls = ".m3u8" in foundUrl.lowercase(),
                                )
                            )
                        }
                    }
                }
            }.onFailure {
                Log.w(TAG, "HTML stream scan skipped: ${it.message}")
            }
        }

        // 4. Native Chromium WebView resolver for non-YouTube links if HTML scan found nothing
        if (streams.isEmpty() && context != null && sourceType != ClipSourceType.YOUTUBE) {
            val wvStreams = WebViewStreamResolver.resolveStreams(
                context = context,
                targetUrl = normalizedUrl,
                youtubeVideoId = null,
                timeoutMs = 12_000L,
                onStatus = onStatus,
            )
            if (wvStreams.isNotEmpty()) {
                streams.addAll(wvStreams)
                notes.add("WebPlayer unlocked ${wvStreams.size} stream(s)")
            }
        }

        // 5. Universal Cobalt JSON failover for YouTube / TikTok / Instagram / X when primary resolvers returned nothing
        if (streams.isEmpty()) {
            onStatus("Auto-fixing: trying cloud video resolver…")
            resolveViaCobaltFallback(normalizedUrl)?.let { streams.add(it) }
        }

        // Deduplicate & keep only validated public HTTP/HTTPS streams
        val uniqueStreams = streams
            .filter { isSafePublicHttpUrl(it.videoUrl) && (it.audioUrl == null || isSafePublicHttpUrl(it.audioUrl)) }
            .distinctBy { "${it.videoUrl}|${it.audioUrl.orEmpty()}" }

        // Fetch thumbnail bitmap for clip preview card
        var primaryBitmap: Bitmap? = null
        for (imgUrl in candidateImageUrls) {
            if (!isSafePublicHttpUrl(imgUrl)) continue
            val bmp = fetchBitmap(imgUrl) ?: continue
            if (bmp.width > 130 || bmp.height > 100) {
                primaryBitmap = bmp
                break
            } else {
                bmp.recycle()
            }
        }

        val hostLabel = runCatching { Uri.parse(normalizedUrl).host?.removePrefix("www.") }.getOrNull()
        val finalTitle = title?.trim()?.take(180)
            ?: "${sourceType.label} Video (${hostLabel ?: "Link"})"

        LinkVideoMetadata(
            url = normalizedUrl,
            sourceType = sourceType,
            title = finalTitle,
            author = author,
            description = description,
            durationSec = durationSec,
            thumbnailUrl = thumbnailUrl,
            thumbnailBitmap = primaryBitmap,
            sceneBitmaps = listOfNotNull(primaryBitmap),
            directVideoUrl = uniqueStreams.firstOrNull()?.videoUrl,
            candidateStreams = uniqueStreams,
            extractionNotes = notes.take(6),
        )
    }

    /**
     * Downloads the first working real video stream from [candidateStreams] with automatic failover:
     * - Progressive muxed MP4: downloaded directly with live 0..1 progress.
     * - Adaptive H.264 video + AAC audio: downloads both streams and muxes them cleanly into a single
     *   real MP4 with original spoken audio via MediaExtractor + MediaMuxer!
     */
    suspend fun downloadPlayableVideo(
        streams: List<ResolvedVideoStream>,
        targetFile: File,
        cacheDir: File,
        maxBytes: Long = 75L * 1024L * 1024L,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): File? = withContext(Dispatchers.IO) {
        if (streams.isEmpty()) return@withContext null

        for ((index, stream) in streams.take(8).withIndex()) {
            coroutineContext.ensureActive()
            if (!isSafePublicHttpUrl(stream.videoUrl)) continue
            if (stream.audioUrl != null && !isSafePublicHttpUrl(stream.audioUrl)) continue

            val attemptLabel = if (index == 0) {
                "Downloading ${stream.qualityLabel} via ${stream.resolverName}…"
            } else {
                "Auto-fixing: trying mirror #${index + 1} (${stream.resolverName})…"
            }
            onProgress(0.02f, attemptLabel)

            if (stream.isHls) {
                val hlsOk = downloadHlsToMp4(
                    manifestUrl = stream.videoUrl,
                    targetFile = targetFile,
                    maxBytes = maxBytes,
                    userAgent = stream.userAgent,
                    referer = stream.referer,
                    cookies = stream.cookies,
                    onFraction = { frac -> onProgress(frac, attemptLabel) }
                )
                if (hlsOk != null && isValidPlayableMp4(hlsOk)) {
                    onProgress(1f, "Real HLS video downloaded (${stream.qualityLabel})")
                    return@withContext hlsOk
                }
                runCatching { targetFile.delete() }
            } else if (stream.audioUrl == null) {
                val downloaded = downloadStreamToFile(
                    url = stream.videoUrl,
                    targetFile = targetFile,
                    maxBytes = maxBytes,
                    userAgent = stream.userAgent,
                    referer = stream.referer,
                    cookies = stream.cookies,
                    timeoutMs = 45_000L,
                    onFraction = { frac -> onProgress(frac, attemptLabel) }
                )
                if (downloaded != null && isValidPlayableMp4(downloaded)) {
                    onProgress(1f, "Real video downloaded (${stream.qualityLabel})")
                    return@withContext downloaded
                }
                runCatching { targetFile.delete() }
            } else {
                val tmpVid = File(cacheDir, "dl_v_${System.nanoTime()}.mp4")
                val tmpAud = File(cacheDir, "dl_a_${System.nanoTime()}.m4a")
                try {
                    val vidOk = downloadStreamToFile(
                        url = stream.videoUrl,
                        targetFile = tmpVid,
                        maxBytes = (maxBytes * 0.82).toLong(),
                        userAgent = stream.userAgent,
                        referer = stream.referer,
                        cookies = stream.cookies,
                        timeoutMs = 35_000L,
                        onFraction = { frac -> onProgress(frac * 0.72f, attemptLabel) }
                    )
                    if (vidOk == null) continue

                    val audOk = downloadStreamToFile(
                        url = stream.audioUrl,
                        targetFile = tmpAud,
                        maxBytes = (maxBytes * 0.18).toLong(),
                        userAgent = stream.userAgent,
                        referer = stream.referer,
                        cookies = stream.cookies,
                        timeoutMs = 20_000L,
                        onFraction = { frac -> onProgress(0.72f + frac * 0.20f, "Downloading original audio track…") }
                    )
                    if (audOk != null) {
                        onProgress(0.94f, "Merging HD video + original audio…")
                        val muxed = muxAdaptiveStreams(tmpVid, tmpAud, targetFile)
                        if (muxed && isValidPlayableMp4(targetFile)) {
                            onProgress(1f, "Real HD video + audio ready!")
                            return@withContext targetFile
                        }
                    }
                    // Even if audio adaptive download failed, check if video stream itself has audio
                    if (isValidPlayableMp4(tmpVid)) {
                        runCatching { targetFile.delete() }
                        if (tmpVid.renameTo(targetFile)) return@withContext targetFile
                    }
                } finally {
                    runCatching { tmpVid.delete() }
                    runCatching { tmpAud.delete() }
                }
            }
        }
        null
    }

    /** Backwards-compatible wrapper for direct single-URL video download. */
    suspend fun downloadDirectVideoStream(
        videoUrl: String,
        targetFile: File,
        maxBytes: Long = 55L * 1024L * 1024L,
    ): File? = downloadPlayableVideo(
        streams = listOf(ResolvedVideoStream(videoUrl = videoUrl)),
        targetFile = targetFile,
        cacheDir = targetFile.parentFile ?: File("/tmp"),
        maxBytes = maxBytes,
    )

    private data class PartialResolve(
        val title: String? = null,
        val author: String? = null,
        val description: String? = null,
        val durationSec: Long? = null,
        val thumbnailUrl: String? = null,
        val streams: List<ResolvedVideoStream> = emptyList(),
        val notes: List<String> = emptyList(),
    )

    private data class InnerTubeClientProfile(
        val name: String,
        val clientId: String,
        val version: String,
        val userAgent: String,
        val isEmbedded: Boolean = false,
    )

    /**
     * Fetches a fresh live YouTube `visitorData` token so InnerTube player calls are not rejected
     * as bot traffic.
     */
    private fun fetchYouTubeVisitorData(): String? = runCatching {
        val raw = fetchText("https://www.youtube.com/sw.js_data", maxBytes = 64_000) ?: return@runCatching null
        val match = Regex(""""(Cgt[A-Za-z0-9_\-%=]{12,120})"""").find(raw)
        match?.groupValues?.getOrNull(1)
    }.getOrNull()

    /**
     * Multi-engine YouTube real video resolver:
     * 1. InnerTube mobile & embedded clients with live visitorData & exact client headers (no mismatched Origin)
     * 2. Mobile watch-page `ytInitialPlayerResponse` JSON scanner
     * 3. Native Android Chromium `WebViewStreamResolver` (executes real YouTube JS on device IP!)
     * 4. Public Invidious + Piped stream API failover
     */
    private suspend fun resolveYouTubeStreams(
        videoId: String,
        context: Context?,
        onStatus: (String) -> Unit,
    ): PartialResolve {
        var title: String? = null
        var author: String? = null
        var description: String? = null
        var durationSec: Long? = null
        val collected = mutableListOf<ResolvedVideoStream>()
        val notes = mutableListOf<String>()

        val visitorData = fetchYouTubeVisitorData()

        val clients = listOf(
            InnerTubeClientProfile(
                name = "ANDROID_VR",
                clientId = "28",
                version = "1.71.26",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 14; Quest 3 Build/UP1A.231005.007) gzip",
            ),
            InnerTubeClientProfile(
                name = "IOS",
                clientId = "5",
                version = "20.10.4",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            ),
            InnerTubeClientProfile(
                name = "ANDROID_TESTSUITE",
                clientId = "30",
                version = "1.9",
                userAgent = "com.google.android.youtube/1.9 (Linux; U; Android 14) gzip",
            ),
            InnerTubeClientProfile(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                clientId = "85",
                version = "2.0",
                userAgent = BROWSER_UA,
                isEmbedded = true,
            ),
        )

        for (profile in clients) {
            coroutineContext.ensureActive()
            runCatching {
                val clientObj = JSONObject().apply {
                    put("clientName", profile.name)
                    put("clientVersion", profile.version)
                    put("hl", "en")
                    put("gl", "US")
                    if (!visitorData.isNullOrBlank()) {
                        put("visitorData", visitorData)
                    }
                    when {
                        profile.name == "IOS" -> {
                            put("deviceMake", "Apple")
                            put("deviceModel", "iPhone16,2")
                            put("osName", "iPhone")
                            put("osVersion", "18.3.2.22D82")
                        }
                        profile.name == "ANDROID_VR" -> {
                            put("deviceMake", "Oculus")
                            put("deviceModel", "Quest 3")
                            put("osName", "Android")
                            put("osVersion", "14")
                            put("androidSdkVersion", 34)
                        }
                        profile.name.startsWith("ANDROID") -> {
                            put("osName", "Android")
                            put("androidSdkVersion", 34)
                        }
                    }
                }
                val contextObj = JSONObject().put("client", clientObj).apply {
                    if (profile.isEmbedded) {
                        put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
                    }
                }
                val payload = JSONObject().apply {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                    put("context", contextObj)
                }

                val reqBuilder = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .header("User-Agent", profile.userAgent)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", profile.clientId)
                    .header("X-YouTube-Client-Version", profile.version)
                if (!visitorData.isNullOrBlank()) {
                    reqBuilder.header("X-Goog-Visitor-Id", visitorData)
                }
                if (profile.isEmbedded) {
                    reqBuilder.header("Origin", "https://www.youtube.com")
                    reqBuilder.header("Referer", "https://www.youtube.com/")
                }

                val req = reqBuilder
                    .post(payload.toString().toRequestBody(JSON_MT))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        notes.add("${profile.name}: HTTP ${resp.code}")
                        return@use
                    }
                    val bodyStr = resp.body?.string() ?: return@use
                    val root = JSONObject(bodyStr)

                    val playStatus = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                    val details = root.optJSONObject("videoDetails")
                    if (details != null) {
                        if (title.isNullOrBlank()) title = details.optString("title").takeIf { it.isNotBlank() }
                        if (author.isNullOrBlank()) author = details.optString("author").takeIf { it.isNotBlank() }
                        if (description.isNullOrBlank()) {
                            description = details.optString("shortDescription").takeIf { it.isNotBlank() }?.take(400)
                        }
                        if (durationSec == null) {
                            durationSec = details.optString("lengthSeconds").toLongOrNull()?.takeIf { it > 0L }
                        }
                    }

                    val streamingData = root.optJSONObject("streamingData")
                    if (streamingData != null) {
                        val parsed = parseYouTubeStreamingData(streamingData, profile.name, profile.userAgent)
                        collected.addAll(parsed)
                    } else if (playStatus.isNotBlank() && playStatus != "OK") {
                        notes.add("${profile.name}: $playStatus")
                    }
                }
            }.onFailure {
                notes.add("${profile.name}: ${it.javaClass.simpleName}")
                Log.w(TAG, "YouTube InnerTube (${profile.name}) skipped: ${it.message}")
            }

            // Stop early as soon as we have at least 2 direct streams (or 1 progressive + 1 backup)
            if (collected.count { !it.isHls } >= 2) break
        }

        // Engine 2: Native Android Chromium WebView player (executes YouTube's real player JS on user's IP!)
        if (collected.isEmpty() && context != null) {
            onStatus("Auto-fixing: unlocking YouTube stream via built-in browser player…")
            val webStreams = WebViewStreamResolver.resolveStreams(
                context = context,
                targetUrl = "https://m.youtube.com/watch?v=$videoId",
                youtubeVideoId = videoId,
                timeoutMs = 14_000L,
                onStatus = onStatus,
            )
            if (webStreams.isNotEmpty()) {
                collected.addAll(webStreams)
                notes.add("WebPlayer: ${webStreams.size} stream(s)")
            } else {
                notes.add("WebPlayer: 0 streams")
            }
        }

        // Engine 3: Public Invidious API failover
        if (collected.isEmpty()) {
            onStatus("Auto-fixing: trying Invidious YouTube stream mirrors…")
            val invidiousHosts = listOf(
                "https://inv.nadeko.net",
                "https://invidious.nerdvpn.de",
                "https://yewtu.be",
                "https://invidious.privacyredirect.com",
            )
            for (host in invidiousHosts) {
                coroutineContext.ensureActive()
                runCatching {
                    val txt = fetchText("$host/api/v1/videos/$videoId?fields=title,author,lengthSeconds,formatStreams,adaptiveFormats", maxBytes = 450_000)
                        ?: return@runCatching
                    val obj = JSONObject(txt)
                    if (title.isNullOrBlank()) title = obj.optString("title").takeIf { it.isNotBlank() }
                    if (author.isNullOrBlank()) author = obj.optString("author").takeIf { it.isNotBlank() }
                    if (durationSec == null) durationSec = obj.optLong("lengthSeconds", 0L).takeIf { it > 0L }

                    val fmtStreams = obj.optJSONArray("formatStreams")
                    if (fmtStreams != null) {
                        for (i in 0 until fmtStreams.length()) {
                            val s = fmtStreams.optJSONObject(i) ?: continue
                            val url = s.optString("url").takeIf { it.startsWith("http") } ?: continue
                            val type = s.optString("type").lowercase()
                            val quality = s.optString("qualityLabel", "HD MP4")
                            if (type.contains("video/mp4")) {
                                collected.add(
                                    ResolvedVideoStream(
                                        videoUrl = url,
                                        qualityLabel = "$quality MP4",
                                        resolverName = "Invidious HD",
                                    )
                                )
                            }
                        }
                    }

                    val adaptive = obj.optJSONArray("adaptiveFormats")
                    if (collected.isEmpty() && adaptive != null) {
                        var bestVid: Pair<Int, String>? = null
                        var bestAud: Pair<Int, String>? = null
                        for (i in 0 until adaptive.length()) {
                            val s = adaptive.optJSONObject(i) ?: continue
                            val url = s.optString("url").takeIf { it.startsWith("http") } ?: continue
                            val type = s.optString("type").lowercase()
                            if (type.contains("video/mp4") && (type.contains("avc1") || !type.contains("av01"))) {
                                val res = s.optString("resolution").substringAfter('x', "").toIntOrNull() ?: 480
                                if (res in 360..720 && res > (bestVid?.first ?: 0)) bestVid = res to url
                            } else if (type.contains("audio/mp4")) {
                                val br = s.optString("bitrate").toIntOrNull() ?: 128000
                                if (br > (bestAud?.first ?: 0)) bestAud = br to url
                            }
                        }
                        if (bestVid != null && bestAud != null) {
                            collected.add(
                                ResolvedVideoStream(
                                    videoUrl = bestVid.second,
                                    audioUrl = bestAud.second,
                                    qualityLabel = "${bestVid.first}p HD MP4",
                                    resolverName = "Invidious Adaptive",
                                )
                            )
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "Invidious mirror $host skipped: ${it.message}")
                }
                if (collected.isNotEmpty()) break
            }
        }

        // Engine 4: Public Piped API instances failover
        if (collected.isEmpty()) {
            onStatus("Auto-fixing: trying YouTube Piped stream resolver…")
            val pipedHosts = listOf(
                "https://api.piped.private.coffee",
                "https://pipedapi.kavin.rocks",
                "https://pipedapi.adminforge.de",
                "https://pipedapi.darkness.services",
            )
            for (host in pipedHosts) {
                coroutineContext.ensureActive()
                runCatching {
                    val txt = fetchText("$host/streams/$videoId", maxBytes = 400_000) ?: return@runCatching
                    val obj = JSONObject(txt)
                    if (title.isNullOrBlank()) title = obj.optString("title").takeIf { it.isNotBlank() }
                    if (author.isNullOrBlank()) author = obj.optString("uploader").takeIf { it.isNotBlank() }
                    if (durationSec == null) durationSec = obj.optLong("duration", 0L).takeIf { it > 0L }

                    val vStreams = obj.optJSONArray("videoStreams")
                    val aStreams = obj.optJSONArray("audioStreams")

                    // 1) Look for muxed MP4 first (videoOnly == false)
                    var bestAdaptiveVid: Pair<String, Int>? = null
                    if (vStreams != null) {
                        for (i in 0 until vStreams.length()) {
                            val s = vStreams.optJSONObject(i) ?: continue
                            val url = s.optString("url").takeIf { it.startsWith("http") } ?: continue
                            val mime = s.optString("mimeType").lowercase()
                            val videoOnly = s.optBoolean("videoOnly", true)
                            val height = s.optInt("height", 360)
                            if (!videoOnly && mime.contains("mp4")) {
                                collected.add(
                                    ResolvedVideoStream(
                                        videoUrl = url,
                                        qualityLabel = "${height}p MP4",
                                        resolverName = "Piped HD",
                                    )
                                )
                            } else if (videoOnly && mime.contains("mp4") && height in 360..720) {
                                val prevH = bestAdaptiveVid?.second ?: 0
                                if (height > prevH) bestAdaptiveVid = url to height
                            }
                        }
                    }

                    // 2) Or adaptive H.264 MP4 + M4A audio pair for clean on-device muxing
                    if (bestAdaptiveVid != null && aStreams != null) {
                        var bestAudUrl: String? = null
                        var bestBitrate = 0
                        for (i in 0 until aStreams.length()) {
                            val a = aStreams.optJSONObject(i) ?: continue
                            val url = a.optString("url").takeIf { it.startsWith("http") } ?: continue
                            val mime = a.optString("mimeType").lowercase()
                            val bitrate = a.optInt("bitrate", 0)
                            if ((mime.contains("mp4") || mime.contains("m4a")) && bitrate > bestBitrate) {
                                bestBitrate = bitrate
                                bestAudUrl = url
                            }
                        }
                        if (bestAudUrl != null) {
                            collected.add(
                                ResolvedVideoStream(
                                    videoUrl = bestAdaptiveVid.first,
                                    audioUrl = bestAudUrl,
                                    qualityLabel = "${bestAdaptiveVid.second}p HD MP4",
                                    resolverName = "Piped Adaptive",
                                )
                            )
                        }
                    }

                    // 3) Or HLS manifest from Piped if present
                    obj.optString("hls").takeIf { it.startsWith("http") }?.let { hlsUrl ->
                        collected.add(
                            ResolvedVideoStream(
                                videoUrl = hlsUrl,
                                qualityLabel = "Piped HLS",
                                resolverName = "Piped HLS",
                                isHls = true,
                            )
                        )
                    }
                }.onFailure {
                    Log.w(TAG, "Piped mirror $host skipped: ${it.message}")
                }
                if (collected.isNotEmpty()) break
            }
        }

        return PartialResolve(
            title = title,
            author = author,
            description = description,
            durationSec = durationSec,
            streams = collected,
            notes = notes,
        )
    }

    internal fun parseYouTubeStreamingData(
        streamingData: JSONObject,
        clientName: String,
        ua: String,
    ): List<ResolvedVideoStream> {
        val out = mutableListOf<ResolvedVideoStream>()

        // 1. Progressive muxed MP4 formats (contains both H.264 video + AAC audio in one stream!)
        val formats = streamingData.optJSONArray("formats")
        val progressiveCandidates = mutableListOf<Pair<Int, ResolvedVideoStream>>()
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
                val mime = f.optString("mimeType").lowercase()
                if (!mime.contains("video/mp4")) continue
                val height = f.optInt("height", 360)
                if (height > 1080) continue
                progressiveCandidates.add(
                    height to ResolvedVideoStream(
                        videoUrl = url,
                        qualityLabel = "${height}p MP4",
                        resolverName = "YouTube ($clientName)",
                        userAgent = ua,
                    )
                )
            }
        }
        // Prefer 720p first, then 480p/360p (fast mobile download + crisp quality)
        progressiveCandidates
            .sortedByDescending { if (it.first <= 720) it.first else 720 - (it.first - 720) }
            .forEach { out.add(it.second) }

        // 2. Adaptive H.264 MP4 video + AAC M4A audio pair (if progressive wasn't high-res or missing)
        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        if (adaptive != null) {
            var bestVideo: Pair<Int, String>? = null
            var bestAudio: Pair<Int, String>? = null
            for (i in 0 until adaptive.length()) {
                val f = adaptive.optJSONObject(i) ?: continue
                val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
                val mime = f.optString("mimeType").lowercase()
                if (mime.contains("video/mp4") && (mime.contains("avc1") || !mime.contains("av01"))) {
                    val h = f.optInt("height", 0)
                    if (h in 360..720 && h > (bestVideo?.first ?: 0)) {
                        bestVideo = h to url
                    }
                } else if (mime.contains("audio/mp4")) {
                    val br = f.optInt("bitrate", 0)
                    if (br > (bestAudio?.first ?: 0)) {
                        bestAudio = br to url
                    }
                }
            }
            if (bestVideo != null && bestAudio != null) {
                out.add(
                    ResolvedVideoStream(
                        videoUrl = bestVideo.second,
                        audioUrl = bestAudio.second,
                        qualityLabel = "${bestVideo.first}p HD MP4",
                        resolverName = "YouTube HD ($clientName)",
                        userAgent = ua,
                    )
                )
            }
        }

        // 3. HLS manifest URL (frequently provided by YouTube iOS client even when formats are restricted!)
        val hlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.startsWith("http") }
        if (hlsUrl != null) {
            out.add(
                ResolvedVideoStream(
                    videoUrl = hlsUrl,
                    qualityLabel = "YouTube HLS",
                    resolverName = "YouTube HLS ($clientName)",
                    userAgent = ua,
                    isHls = true,
                )
            )
        }
        return out
    }

    private fun resolveTikTokStreams(url: String): PartialResolve {
        val streams = mutableListOf<ResolvedVideoStream>()
        var title: String? = null
        var author: String? = null
        var durationSec: Long? = null
        var thumb: String? = null

        runCatching {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val json = fetchText("https://www.tikwm.com/api/?url=$encoded&hd=1", maxBytes = 200_000)
            if (!json.isNullOrBlank()) {
                val root = JSONObject(json)
                val data = root.optJSONObject("data")
                if (data != null) {
                    title = data.optString("title").takeIf { it.isNotBlank() }
                    author = data.optJSONObject("author")?.optString("nickname")?.takeIf { it.isNotBlank() }
                    durationSec = data.optLong("duration", 0L).takeIf { it > 0L }
                    thumb = data.optString("cover").takeIf { it.startsWith("http") }
                    val hdPlay = data.optString("hdplay").takeIf { it.startsWith("http") }
                    val play = data.optString("play").takeIf { it.startsWith("http") }
                    if (play != null) {
                        streams.add(
                            ResolvedVideoStream(
                                videoUrl = play,
                                qualityLabel = "TikTok MP4",
                                resolverName = "TikTok Direct",
                            )
                        )
                    }
                    if (hdPlay != null && hdPlay != play) {
                        streams.add(
                            ResolvedVideoStream(
                                videoUrl = hdPlay,
                                qualityLabel = "TikTok HD MP4",
                                resolverName = "TikTok HD",
                            )
                        )
                    }
                }
            }
        }.onFailure {
            Log.w(TAG, "TikTok stream lookup skipped: ${it.message}")
        }

        return PartialResolve(
            title = title,
            author = author,
            durationSec = durationSec,
            thumbnailUrl = thumb,
            streams = streams,
        )
    }

    private fun resolveVimeoStreams(url: String): PartialResolve {
        val idMatch = Regex("vimeo\\.com/(?:video/)?(\\d+)").find(url) ?: return PartialResolve()
        val videoId = idMatch.groupValues[1]
        val streams = mutableListOf<ResolvedVideoStream>()
        var title: String? = null
        var durationSec: Long? = null
        var thumb: String? = null

        runCatching {
            val json = fetchText("https://player.vimeo.com/video/$videoId/config", maxBytes = 350_000)
            if (!json.isNullOrBlank()) {
                val root = JSONObject(json)
                val videoObj = root.optJSONObject("video")
                title = videoObj?.optString("title")?.takeIf { it.isNotBlank() }
                durationSec = videoObj?.optLong("duration", 0L)?.takeIf { it > 0L }
                thumb = videoObj?.optJSONObject("thumbs")?.optString("640")?.takeIf { it.startsWith("http") }

                val prog = root.optJSONObject("request")
                    ?.optJSONObject("files")
                    ?.optJSONArray("progressive")
                if (prog != null) {
                    val ranked = mutableListOf<Pair<Int, String>>()
                    for (i in 0 until prog.length()) {
                        val item = prog.optJSONObject(i) ?: continue
                        val sUrl = item.optString("url").takeIf { it.startsWith("http") } ?: continue
                        val h = item.optInt("height", 360)
                        if (h <= 1080) ranked.add(h to sUrl)
                    }
                    ranked.sortedByDescending { if (it.first <= 720) it.first else 720 - (it.first - 720) }
                        .forEach { (h, sUrl) ->
                            streams.add(
                                ResolvedVideoStream(
                                    videoUrl = sUrl,
                                    qualityLabel = "${h}p Vimeo MP4",
                                    resolverName = "Vimeo Direct",
                                )
                            )
                        }
                }
            }
        }.onFailure {
            Log.w(TAG, "Vimeo config lookup skipped: ${it.message}")
        }

        return PartialResolve(title = title, durationSec = durationSec, thumbnailUrl = thumb, streams = streams)
    }

    private fun resolveViaCobaltFallback(url: String): ResolvedVideoStream? {
        val endpoints = listOf(
            "https://api.cobalt.tools/",
            "https://cobalt-api.kwiatekmiki.com/",
        )
        for (endpoint in endpoints) {
            val resolved = runCatching {
                val body = JSONObject().apply {
                    put("url", url)
                    put("videoQuality", "720")
                    put("downloadMode", "auto")
                }.toString().toRequestBody(JSON_MT)

                val req = Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .header("User-Agent", BROWSER_UA)
                    .post(body)
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val txt = resp.body?.string() ?: return@use null
                    val obj = JSONObject(txt)
                    val streamUrl = obj.optString("url").takeIf { it.startsWith("http") } ?: return@use null
                    if (!isSafePublicHttpUrl(streamUrl)) return@use null
                    ResolvedVideoStream(
                        videoUrl = streamUrl,
                        qualityLabel = "720p MP4",
                        resolverName = "Cloud Stream Resolver",
                    )
                }
            }.getOrNull()
            if (resolved != null) return resolved
        }
        return null
    }

    internal fun extractEmbeddedVideoUrls(html: String): List<String> {
        val found = linkedSetOf<String>()
        listOf("og:video:secure_url", "og:video:url", "og:video").forEach { key ->
            extractMeta(html, key)?.let { candidate ->
                if (looksLikeDirectVideoUrl(candidate)) found.add(candidate)
            }
        }
        val patterns = listOf(
            Regex("""<source[^>]+src\s*=\s*["'](https?://[^"']+\.mp4[^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""<video[^>]+src\s*=\s*["'](https?://[^"']+\.mp4[^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex(""""(?:contentUrl|video_url|playable_url|hd_src|sd_src|playAddr)"\s*:\s*"(https?:\\?/\\?/[^"]+)""""),
        )
        patterns.forEach { regex ->
            regex.findAll(html).take(3).forEach { m ->
                val raw = m.groupValues.getOrNull(1)
                    ?.replace("\\/", "/")
                    ?.replace("\\u0026", "&")
                    ?.let { decodeHtmlEntities(it) }
                    ?.trim()
                if (!raw.isNullOrBlank() && (looksLikeDirectVideoUrl(raw) || "video" in raw.lowercase())) {
                    found.add(raw)
                }
            }
        }
        return found.toList()
    }

    private suspend fun downloadStreamToFile(
        url: String,
        targetFile: File,
        maxBytes: Long,
        userAgent: String,
        referer: String?,
        cookies: String? = null,
        timeoutMs: Long,
        onFraction: (Float) -> Unit,
    ): File? = withTimeoutOrNull(timeoutMs) {
        runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
            if (!referer.isNullOrBlank()) {
                reqBuilder.header("Referer", referer)
            }
            if (!cookies.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookies)
            }
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    return@use null
                }
                val body = response.body ?: return@use null
                val expectedLen = body.contentLength().takeIf { it > 0L }?.coerceAtMost(maxBytes)
                val input = body.byteStream()
                var total = 0L
                var lastPct = -1
                targetFile.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) break
                        out.write(buf, 0, read)
                        if (expectedLen != null) {
                            val frac = (total.toFloat() / expectedLen.toFloat()).coerceIn(0f, 1f)
                            val pct = (frac * 100f).toInt()
                            if (pct >= lastPct + 4) {
                                lastPct = pct
                                onFraction(frac)
                            }
                        }
                    }
                }
                if (targetFile.exists() && targetFile.length() > 24 * 1024L) {
                    targetFile
                } else {
                    runCatching { targetFile.delete() }
                    null
                }
            }
        }.onFailure {
            Log.w(TAG, "Stream download failed: ${it.message}")
            runCatching { targetFile.delete() }
        }.getOrNull()
    }

    /**
     * Downloads an HLS `.m3u8` stream (resolving master playlist -> best <=720p media playlist ->
     * optional `#EXT-X-MAP` init segment + media segments) into a single local file that Android's
     * MediaExtractor can read directly.
     */
    private suspend fun downloadHlsToMp4(
        manifestUrl: String,
        targetFile: File,
        maxBytes: Long,
        userAgent: String,
        referer: String?,
        cookies: String?,
        onFraction: (Float) -> Unit,
    ): File? = withTimeoutOrNull(40_000L) {
        runCatching {
            val masterText = fetchTextWithHeaders(manifestUrl, userAgent, referer, cookies) ?: return@runCatching null
            val mediaPlaylistUrl = if ("#EXT-X-STREAM-INF" in masterText) {
                pickBestHlsVariantUrl(manifestUrl, masterText) ?: return@runCatching null
            } else {
                manifestUrl
            }
            if (!isSafePublicHttpUrl(mediaPlaylistUrl)) return@runCatching null

            val mediaText = if (mediaPlaylistUrl == manifestUrl) {
                masterText
            } else {
                fetchTextWithHeaders(mediaPlaylistUrl, userAgent, referer, cookies) ?: return@runCatching null
            }

            val baseUri = URI(mediaPlaylistUrl)
            val segments = mutableListOf<String>()
            val mapMatch = Regex("""#EXT-X-MAP:URI="([^"]+)"""").find(mediaText)
            mapMatch?.groupValues?.getOrNull(1)?.let { rel ->
                runCatching { baseUri.resolve(rel).toString() }.getOrNull()?.let { segments.add(it) }
            }
            mediaText.lines().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isNotBlank() && !line.startsWith("#")) {
                    runCatching { baseUri.resolve(line).toString() }.getOrNull()?.let { abs ->
                        if (isSafePublicHttpUrl(abs)) segments.add(abs)
                    }
                }
            }
            if (segments.isEmpty()) return@runCatching null

            var totalBytes = 0L
            val maxSegments = segments.size.coerceAtMost(90)
            targetFile.outputStream().use { out ->
                for (i in 0 until maxSegments) {
                    coroutineContext.ensureActive()
                    if (totalBytes >= maxBytes) break
                    val segUrl = segments[i]
                    val reqBuilder = Request.Builder()
                        .url(segUrl)
                        .header("User-Agent", userAgent)
                    if (!referer.isNullOrBlank()) reqBuilder.header("Referer", referer)
                    if (!cookies.isNullOrBlank()) reqBuilder.header("Cookie", cookies)

                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val bytes = resp.body?.bytes() ?: return@use
                        out.write(bytes)
                        totalBytes += bytes.size
                    }
                    onFraction(((i + 1).toFloat() / maxSegments.toFloat()).coerceIn(0f, 1f))
                }
            }
            if (targetFile.exists() && targetFile.length() > 32 * 1024L) targetFile else {
                runCatching { targetFile.delete() }
                null
            }
        }.onFailure {
            Log.w(TAG, "HLS download failed: ${it.message}")
            runCatching { targetFile.delete() }
        }.getOrNull()
    }

    private fun pickBestHlsVariantUrl(baseUrl: String, masterPlaylist: String): String? {
        val baseUri = runCatching { URI(baseUrl) }.getOrNull() ?: return null
        val lines = masterPlaylist.lines().map { it.trim() }
        val variants = mutableListOf<Pair<Int, String>>()
        for (i in lines.indices) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val resMatch = Regex("""RESOLUTION=\d+x(\d+)""").find(line)
                val height = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 480
                val nextUrl = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (nextUrl != null) {
                    val abs = runCatching { baseUri.resolve(nextUrl).toString() }.getOrNull()
                    if (abs != null && isSafePublicHttpUrl(abs)) {
                        variants.add(height to abs)
                    }
                }
            }
        }
        return variants
            .sortedByDescending { if (it.first <= 720) it.first else 720 - (it.first - 720) }
            .firstOrNull()?.second
    }

    private fun fetchTextWithHeaders(
        url: String,
        userAgent: String,
        referer: String?,
        cookies: String?,
    ): String? {
        if (!isSafePublicHttpUrl(url)) return null
        val reqBuilder = Request.Builder().url(url).header("User-Agent", userAgent)
        if (!referer.isNullOrBlank()) reqBuilder.header("Referer", referer)
        if (!cookies.isNullOrBlank()) reqBuilder.header("Cookie", cookies)
        return httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }

    private fun isValidPlayableMp4(file: File): Boolean {
        if (!file.exists() || file.length() < 24 * 1024L) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var hasVideo = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    hasVideo = true
                    break
                }
            }
            hasVideo
        } catch (_: Exception) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun muxAdaptiveStreams(videoFile: File, audioFile: File, outFile: File): Boolean {
        val vExt = MediaExtractor()
        val aExt = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            vExt.setDataSource(videoFile.absolutePath)
            var vTrack = -1
            for (i in 0 until vExt.trackCount) {
                if (vExt.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    vTrack = i
                    break
                }
            }
            if (vTrack < 0) return false

            aExt.setDataSource(audioFile.absolutePath)
            var aTrack = -1
            for (i in 0 until aExt.trackCount) {
                if (aExt.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    aTrack = i
                    break
                }
            }
            if (aTrack < 0) return false

            if (outFile.exists()) outFile.delete()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            vExt.selectTrack(vTrack)
            val dstV = muxer.addTrack(vExt.getTrackFormat(vTrack))
            aExt.selectTrack(aTrack)
            val dstA = muxer.addTrack(aExt.getTrackFormat(aTrack))
            muxer.start()

            val buf = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                info.offset = 0
                info.size = vExt.readSampleData(buf, 0)
                if (info.size < 0) break
                info.presentationTimeUs = vExt.sampleTime.coerceAtLeast(0L)
                info.flags = vExt.sampleFlags
                muxer.writeSampleData(dstV, buf, info)
                vExt.advance()
            }
            while (true) {
                info.offset = 0
                info.size = aExt.readSampleData(buf, 0)
                if (info.size < 0) break
                info.presentationTimeUs = aExt.sampleTime.coerceAtLeast(0L)
                info.flags = aExt.sampleFlags
                muxer.writeSampleData(dstA, buf, info)
                aExt.advance()
            }
            muxer.stop()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Adaptive stream mux failed: ${e.message}")
            runCatching { outFile.delete() }
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { vExt.release() }
            runCatching { aExt.release() }
        }
    }

    private fun looksLikeDirectVideoUrl(url: String): Boolean {
        val clean = url.substringBefore('?').lowercase()
        return clean.endsWith(".mp4") || clean.endsWith(".mov") || clean.endsWith(".m4v") ||
            clean.endsWith(".webm") || clean.endsWith(".m3u8")
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun buildOembedUrl(url: String, sourceType: ClipSourceType): String? {
        val encoded = URLEncoder.encode(url, "UTF-8")
        return when (sourceType) {
            ClipSourceType.YOUTUBE -> "https://www.youtube.com/oembed?url=$encoded&format=json"
            ClipSourceType.TIKTOK -> "https://www.tiktok.com/oembed?url=$encoded"
            else -> if ("vimeo.com" in url.lowercase()) {
                "https://vimeo.com/api/oembed.json?url=$encoded"
            } else null
        }
    }

    internal fun extractYouTubeId(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty()
        val query = uri.rawQuery.orEmpty()
        val candidate = when {
            "youtu.be" in host -> path.trimStart('/').substringBefore('/')
            path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
            path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore('/')
            path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
            else -> query.split('&')
                .firstOrNull { it.startsWith("v=") }
                ?.substringAfter("v=")
        }
        return candidate?.takeIf { it.matches(Regex("^[a-zA-Z0-9_\\-]{6,20}$")) }
    }

    private fun fetchText(url: String, maxBytes: Int = 250_000): String? {
        if (!isSafePublicHttpUrl(url)) return null
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .build()
        val lowerUrl = url.lowercase()
        val client = if ("inv." in lowerUrl || "invidious" in lowerUrl || "yewtu" in lowerUrl || "piped" in lowerUrl || "cobalt" in lowerUrl || "oembed" in lowerUrl) {
            fastProbeClient
        } else {
            httpClient
        }
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val stream = body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < maxBytes) {
                val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }

    suspend fun fetchBitmap(imageUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        if (!isSafePublicHttpUrl(imageUrl)) return@withContext null
        runCatching {
            val request = Request.Builder()
                .url(imageUrl)
                .header("User-Agent", BROWSER_UA)
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val bytes = response.body?.bytes() ?: return@use null
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@use null
                scaleDown(raw, 800)
            }
        }.getOrNull()
    }

    private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * ratio).toInt().coerceAtLeast(1)
        val newH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun extractMeta(html: String, propertyName: String): String? {
        val escaped = Regex.escape(propertyName)
        val pattern1 = Regex(
            "<meta[^>]+(?:property|name)\\s*=\\s*[\"']$escaped[\"'][^>]+content\\s*=\\s*[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        )
        val pattern2 = Regex(
            "<meta[^>]+content\\s*=\\s*[\"']([^\"']+)[\"'][^>]+(?:property|name)\\s*=\\s*[\"']$escaped[\"']",
            RegexOption.IGNORE_CASE
        )
        val raw = pattern1.find(html)?.groupValues?.getOrNull(1)
            ?: pattern2.find(html)?.groupValues?.getOrNull(1)
            ?: return null
        return decodeHtmlEntities(raw).trim().takeIf { it.isNotBlank() }
    }

    private fun extractHtmlTitle(html: String): String? {
        val regex = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)
        val raw = regex.find(html)?.groupValues?.getOrNull(1) ?: return null
        return decodeHtmlEntities(raw).trim().takeIf { it.isNotBlank() }
    }

    private fun decodeHtmlEntities(input: String): String =
        input.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")

    companion object {
        /**
         * Validates that a user-supplied or extracted URL uses only http/https and never points to
         * loopback, link-local, or private internal network addresses.
         */
        fun isSafePublicHttpUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
            if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
                return false
            }
            if (host == "::1" || host == "[::1]" || host == "0.0.0.0") return false
            // Numeric IPv4 literal check without blocking on DNS
            val ipv4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(host)
            if (ipv4 != null) {
                val a = ipv4.groupValues[1].toIntOrNull() ?: return false
                val b = ipv4.groupValues[2].toIntOrNull() ?: return false
                if (a == 127 || a == 10 || a == 0) return false
                if (a == 169 && b == 254) return false
                if (a == 192 && b == 168) return false
                if (a == 172 && b in 16..31) return false
            }
            // If host resolves synchronously and is loopback/private, reject
            val addrCheck = runCatching {
                val addr = InetAddress.getByName(host)
                !(addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress)
            }.getOrDefault(true)
            return addrCheck
        }
    }
}

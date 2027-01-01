package com.example.media

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

private const val WV_TAG = "WebViewStreamResolver"
private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/**
 * Resolves real playable video + audio streams using Android's native Chromium WebView
 * when direct HTTP/InnerTube APIs are challenged by signature JS or PO-tokens.
 *
 * Strictly loads only validated public HTTP/HTTPS URLs with file/content access disabled,
 * intercepts signed `googlevideo.com/videoplayback` (or `.mp4`/`.m3u8`) requests in memory,
 * and tears down the WebView cleanly within a bounded timeout.
 */
object WebViewStreamResolver {

    /**
     * Strips YouTube player chunk/range query parameters (`range`, `rn`, `rbuf`, `ump`, `srfvp`, `alr`)
     * so a captured `googlevideo.com/videoplayback` URL downloads as a complete playable file.
     * Pure Kotlin so it can be unit-tested on the JVM without Android stubs.
     */
    fun stripRangeParams(rawUrl: String): String {
        val qIdx = rawUrl.indexOf('?')
        if (qIdx < 0) return rawUrl
        val base = rawUrl.substring(0, qIdx)
        val query = rawUrl.substring(qIdx + 1)
        val dropKeys = setOf("range", "rn", "rbuf", "ump", "srfvp", "alr", "cver")
        val kept = query.split('&').filter { part ->
            val key = part.substringBefore('=').lowercase()
            part.isNotBlank() && key !in dropKeys
        }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }

    /**
     * Classifies a captured `googlevideo.com/videoplayback` URL by MIME & itag.
     * Pure Kotlin for JVM unit testing.
     */
    internal enum class CapturedTrackKind { PROGRESSIVE_MP4, VIDEO_MP4, AUDIO_MP4, HLS, OTHER }

    internal fun classifyCapturedUrl(url: String): CapturedTrackKind {
        val lower = url.lowercase()
        if (".m3u8" in lower || "manifest/hls_variant" in lower || "manifest/hls_playlist" in lower) {
            return CapturedTrackKind.HLS
        }
        if ("googlevideo.com" in lower && "videoplayback" in lower) {
            val params = parseQueryParams(url)
            val mime = params["mime"].orEmpty().lowercase()
            val itag = params["itag"]?.toIntOrNull()
            // Progressive muxed MP4 itags (18 = 360p H.264+AAC, 22 = 720p H.264+AAC)
            if (itag == 18 || itag == 22) return CapturedTrackKind.PROGRESSIVE_MP4
            if (mime.contains("audio/mp4") || itag == 140 || itag == 139 || itag == 141) {
                return CapturedTrackKind.AUDIO_MP4
            }
            if (mime.contains("video/mp4") || itag in setOf(134, 135, 136, 137, 160, 133, 298, 299)) {
                return CapturedTrackKind.VIDEO_MP4
            }
            return CapturedTrackKind.OTHER
        }
        val cleanPath = lower.substringBefore('?')
        if (cleanPath.endsWith(".mp4") || cleanPath.endsWith(".m4v") || cleanPath.endsWith(".mov")) {
            return CapturedTrackKind.PROGRESSIVE_MP4
        }
        return CapturedTrackKind.OTHER
    }

    private fun parseQueryParams(url: String): Map<String, String> {
        val q = runCatching { URI(url).rawQuery }.getOrNull() ?: url.substringAfter('?', "")
        if (q.isBlank()) return emptyMap()
        val out = mutableMapOf<String, String>()
        q.split('&').forEach { entry ->
            val idx = entry.indexOf('=')
            if (idx > 0) {
                val k = entry.substring(0, idx).lowercase()
                val v = runCatching { URLDecoder.decode(entry.substring(idx + 1), "UTF-8") }
                    .getOrDefault(entry.substring(idx + 1))
                out[k] = v
            }
        }
        return out
    }

    /**
     * Runs a headless Chromium WebView on the main thread for up to [timeoutMs] milliseconds to capture
     * real signed video/audio URLs for YouTube or general web video pages.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolveStreams(
        context: Context,
        targetUrl: String,
        youtubeVideoId: String? = null,
        timeoutMs: Long = 14_000L,
        onStatus: (String) -> Unit = {},
    ): List<ResolvedVideoStream> {
        val loadUrl = if (!youtubeVideoId.isNullOrBlank()) {
            "https://m.youtube.com/watch?v=$youtubeVideoId&bpctr=9999999999"
        } else {
            targetUrl
        }
        if (!LinkMetadataFetcher.isSafePublicHttpUrl(loadUrl)) return emptyList()

        val deferred = CompletableDeferred<List<ResolvedVideoStream>>()
        val progressiveUrls = CopyOnWriteArrayList<String>()
        val hlsUrls = CopyOnWriteArrayList<String>()
        val adaptiveVideos = CopyOnWriteArrayList<String>()
        val adaptiveAudios = CopyOnWriteArrayList<String>()

        fun buildCurrentStreams(ua: String, referer: String): List<ResolvedVideoStream> {
            val cookies = runCatching { CookieManager.getInstance().getCookie(referer) }.getOrNull()
            val out = mutableListOf<ResolvedVideoStream>()
            progressiveUrls.distinct().forEach { u ->
                out.add(
                    ResolvedVideoStream(
                        videoUrl = stripRangeParams(u),
                        qualityLabel = "Browser MP4",
                        resolverName = "Native WebPlayer",
                        userAgent = ua,
                        referer = referer,
                        cookies = cookies,
                    )
                )
            }
            val bestV = adaptiveVideos.firstOrNull()
            val bestA = adaptiveAudios.firstOrNull()
            if (bestV != null && bestA != null) {
                out.add(
                    ResolvedVideoStream(
                        videoUrl = stripRangeParams(bestV),
                        audioUrl = stripRangeParams(bestA),
                        qualityLabel = "Browser HD MP4",
                        resolverName = "Native WebPlayer HD",
                        userAgent = ua,
                        referer = referer,
                        cookies = cookies,
                    )
                )
            }
            hlsUrls.distinct().forEach { u ->
                out.add(
                    ResolvedVideoStream(
                        videoUrl = u,
                        qualityLabel = "HLS Stream",
                        resolverName = "Native WebPlayer HLS",
                        userAgent = ua,
                        referer = referer,
                        cookies = cookies,
                        isHls = true,
                    )
                )
            }
            return out
        }

        fun checkComplete(ua: String, referer: String) {
            if (deferred.isCompleted) return
            val hasProgressive = progressiveUrls.isNotEmpty()
            val hasAdaptivePair = adaptiveVideos.isNotEmpty() && adaptiveAudios.isNotEmpty()
            if (hasProgressive || hasAdaptivePair) {
                deferred.complete(buildCurrentStreams(ua, referer))
            }
        }

        return withContext(Dispatchers.Main) {
            var webView: WebView? = null
            try {
                onStatus("Running built-in Chromium player to unlock stream…")
                val wv = WebView(context.applicationContext)
                webView = wv

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    allowFileAccess = false
                    allowContentAccess = false
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    userAgentString = MOBILE_CHROME_UA
                }
                val activeUa = wv.settings.userAgentString ?: MOBILE_CHROME_UA

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val reqUrl = request?.url?.toString().orEmpty()
                        return !LinkMetadataFetcher.isSafePublicHttpUrl(reqUrl)
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString() ?: return null
                        if (!LinkMetadataFetcher.isSafePublicHttpUrl(reqUrl)) return null

                        when (classifyCapturedUrl(reqUrl)) {
                            CapturedTrackKind.PROGRESSIVE_MP4 -> {
                                progressiveUrls.add(reqUrl)
                                checkComplete(activeUa, loadUrl)
                            }
                            CapturedTrackKind.VIDEO_MP4 -> {
                                adaptiveVideos.add(reqUrl)
                                checkComplete(activeUa, loadUrl)
                            }
                            CapturedTrackKind.AUDIO_MP4 -> {
                                adaptiveAudios.add(reqUrl)
                                checkComplete(activeUa, loadUrl)
                            }
                            CapturedTrackKind.HLS -> {
                                hlsUrls.add(reqUrl)
                            }
                            CapturedTrackKind.OTHER -> Unit
                        }
                        return null
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (view == null || deferred.isCompleted) return

                        // Trigger muted video playback & inspect ytInitialPlayerResponse in JS memory
                        val probeJs = """
                            (function() {
                              try {
                                var v = document.querySelector('video');
                                if (v) {
                                  v.muted = true;
                                  var p = v.play();
                                  if (p && p.catch) p.catch(function(){});
                                }
                                var btn = document.querySelector('.ytp-large-play-button, button[aria-label*="Play"], .player-controls-content button');
                                if (btn) btn.click();
                                var out = { videoSrc: (v && v.currentSrc && v.currentSrc.indexOf('http') === 0) ? v.currentSrc : null, formats: [], hls: null };
                                var pr = window.ytInitialPlayerResponse;
                                if (pr && pr.streamingData) {
                                  if (pr.streamingData.hlsManifestUrl) out.hls = pr.streamingData.hlsManifestUrl;
                                  var fmts = pr.streamingData.formats || [];
                                  for (var i = 0; i < fmts.length; i++) {
                                    if (fmts[i].url) out.formats.push(fmts[i].url);
                                  }
                                }
                                return JSON.stringify(out);
                              } catch(e) { return "{}"; }
                            })();
                        """.trimIndent()

                        view.evaluateJavascript(probeJs) { rawResult ->
                            if (rawResult.isNullOrBlank() || rawResult == "null") return@evaluateJavascript
                            runCatching {
                                val unescaped = JSONObject("{\"v\":$rawResult}").optString("v")
                                val obj = JSONObject(unescaped)
                                obj.optString("videoSrc").takeIf { it.startsWith("http") && !it.startsWith("blob:") }?.let { src ->
                                    if (LinkMetadataFetcher.isSafePublicHttpUrl(src)) {
                                        progressiveUrls.add(src)
                                    }
                                }
                                obj.optString("hls").takeIf { it.startsWith("http") }?.let { hls ->
                                    if (LinkMetadataFetcher.isSafePublicHttpUrl(hls)) {
                                        hlsUrls.add(hls)
                                    }
                                }
                                val arr = obj.optJSONArray("formats")
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val u = arr.optString(i)
                                        if (u.startsWith("http") && LinkMetadataFetcher.isSafePublicHttpUrl(u)) {
                                            progressiveUrls.add(u)
                                        }
                                    }
                                }
                                checkComplete(activeUa, loadUrl)
                            }
                        }
                    }
                }

                // Trigger a second gentle play nudge at 4s in case YouTube SPA hydrated lazily
                val nudgeJob = launch {
                    delay(4_000L)
                    if (!deferred.isCompleted) {
                        runCatching {
                            wv.evaluateJavascript(
                                "(function(){var v=document.querySelector('video');if(v){v.muted=true;v.play().catch(function(){});}var b=document.querySelector('.ytp-large-play-button,button[aria-label*=\"Play\"]');if(b)b.click();})();",
                                null
                            )
                        }
                    }
                    delay(4_500L)
                    if (!deferred.isCompleted && hlsUrls.isNotEmpty()) {
                        deferred.complete(buildCurrentStreams(activeUa, loadUrl))
                    }
                }

                wv.loadUrl(loadUrl)
                val resolved = withTimeoutOrNull(timeoutMs) { deferred.await() }
                nudgeJob.cancel()

                resolved ?: buildCurrentStreams(activeUa, loadUrl)
            } catch (t: Throwable) {
                Log.w(WV_TAG, "WebView stream resolver skipped: ${t.message}")
                emptyList()
            } finally {
                runCatching {
                    webView?.stopLoading()
                    webView?.loadUrl("about:blank")
                    webView?.clearHistory()
                    webView?.destroy()
                }
            }
        }
    }
}

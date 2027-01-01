package com.example.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.example.data.AspectRatioOption
import com.example.data.CaptionCue
import com.example.data.CaptionPosition
import com.example.data.CaptionSizeOption
import com.example.data.CaptionStyle
import com.example.data.ExportQualityOption
import com.example.data.GeneratedClip
import com.example.data.RenderFpsOption
import com.example.data.StudioRenderOptions
import com.example.data.VideoFilterPreset
import com.example.data.parseCaptionCues
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "ClipExportManager"

enum class SocialTarget(val label: String) {
    YOUTUBE_SHORTS("YouTube Shorts"),
    FACEBOOK_REELS("Facebook Reels"),
    TIKTOK("TikTok"),
    INSTAGRAM_REELS("Instagram Reels"),
    SHARE_SHEET("Share"),
}

data class SocialPublishPackage(
    val title: String,
    val description: String = "",
    val hashtags: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
)

class ClipExportManager(
    private val context: Context,
    private val hardwareTranscoder: HardwareFaceTrackTranscoder = HardwareFaceTrackTranscoder(),
    private val audioSynthesizer: ClipAudioSynthesizer = ClipAudioSynthesizer(context),
    private val audioMixer: ClipAudioMixer = ClipAudioMixer(),
) {

    private val clipsDir: File
        get() = File(context.filesDir, "clips").apply { if (!exists()) mkdirs() }

    /**
     * Quick diagnostic check to verify the device provides an H.264 AVC encoder.
     */
    fun isH264EncoderAvailable(): Boolean = runCatching {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val ok = codec.name.isNotBlank()
        codec.release()
        ok
    }.getOrDefault(false)

    fun saveMotionTrack(clipFileKey: String, track: FaceMotionTrack) {
        runCatching {
            File(clipsDir, "track_${clipFileKey}.json").writeText(track.toJsonString())
        }
    }

    fun loadMotionTrackForPath(localFilePath: String?): FaceMotionTrack? {
        val key = extractClipFileKey(localFilePath) ?: return null
        val file = File(clipsDir, "track_${key}.json")
        if (!file.exists()) return null
        return runCatching { FaceMotionTrack.fromJsonString(file.readText()) }.getOrNull()
    }

    fun findRawSourceForPath(localFilePath: String?): File? {
        val key = extractClipFileKey(localFilePath) ?: return null
        val raw = File(clipsDir, "raw_${key}.mp4")
        return raw.takeIf { it.exists() && it.length() > 1024L }
    }

    fun extractClipFileKey(localFilePath: String?): String? {
        if (localFilePath.isNullOrBlank()) return null
        val name = File(localFilePath).nameWithoutExtension
        return when {
            name.startsWith("clip_") -> name.removePrefix("clip_").substringBefore("_r")
            name.startsWith("raw_") -> name.removePrefix("raw_")
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

    fun deleteClipArtifacts(localFilePath: String?) {
        if (localFilePath.isNullOrBlank()) return
        runCatching { File(localFilePath).delete() }
        val key = extractClipFileKey(localFilePath) ?: return
        runCatching { File(clipsDir, "raw_${key}.mp4").delete() }
        runCatching { File(clipsDir, "track_${key}.json").delete() }
        runCatching { File(clipsDir, "leadin_${key}.txt").delete() }
    }

    fun saveTrimLeadInUs(clipFileKey: String, leadInUs: Long) {
        runCatching {
            File(clipsDir, "leadin_${clipFileKey}.txt").writeText(leadInUs.coerceAtLeast(0L).toString())
        }
    }

    fun loadTrimLeadInUs(clipFileKey: String): Long {
        return runCatching {
            File(clipsDir, "leadin_${clipFileKey}.txt").takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()
        }.getOrNull()?.coerceAtLeast(0L) ?: 0L
    }

    /**
     * Keyframe-anchored lossless trim of [startSec..endSec] from a video URI into `raw_<clipKey>.mp4`
     * with GUARANTEED frame-accurate A/V lip-sync:
     * 1. Seeks video to the previous IDR sync keyframe (`videoSyncStartUs <= startUs`) and NEVER drops
     *    that opening keyframe (preventing the 2–6s video skip that previously broke audio/video sync!).
     * 2. Uses a dedicated audio extractor anchored to the EXACT SAME `videoSyncStartUs` clock origin
     *    so video and audio packets share identical `t = 0` alignment inside `raw_<clipKey>.mp4`.
     * 3. Persists `leadInOffsetUs = startUs - videoSyncStartUs` so `HardwareFaceTrackTranscoder` decodes
     *    cleanly from the IDR keyframe and starts rendering at the exact requested hook timestamp!
     */
    suspend fun trimLocalVideoSegment(
        sourceUri: Uri,
        clipId: String,
        startSec: Long,
        endSec: Long,
        filePrefix: String = "raw_",
    ): File? = withContext(Dispatchers.IO) {
        val outFile = File(clipsDir, "${filePrefix}${clipId}.mp4")
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(context, sourceUri, null)
            var srcVideoTrack = -1
            var videoFormat: MediaFormat? = null
            var srcAudioTrack = -1
            var audioFormat: MediaFormat? = null
            // Minimum 4 MB buffer (up to 8 MB) so 1080p/4K IDR keyframes never throw IllegalArgumentException: Buffer too small
            var maxBufferSize = 4 * 1024 * 1024

            for (i in 0 until videoExtractor.trackCount) {
                val format = videoExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && srcVideoTrack < 0) {
                    srcVideoTrack = i
                    videoFormat = format
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                } else if (mime.startsWith("audio/") && srcAudioTrack < 0) {
                    srcAudioTrack = i
                    audioFormat = format
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }

            if (srcVideoTrack < 0 || videoFormat == null) return@withContext null

            if (outFile.exists()) outFile.delete()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            videoExtractor.selectTrack(srcVideoTrack)
            val dstVideoTrack = muxer.addTrack(videoFormat)
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                runCatching { muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION)) }
            }

            var dstAudioTrack = -1
            if (srcAudioTrack >= 0 && audioFormat != null) {
                // Guard unsupported MP4 audio tracks (Opus, Vorbis, PCM, AC3) so they never abort video trimming
                dstAudioTrack = runCatching {
                    audioExtractor.setDataSource(context, sourceUri, null)
                    audioExtractor.selectTrack(srcAudioTrack)
                    muxer.addTrack(audioFormat)
                }.getOrElse { err ->
                    Log.w(TAG, "Skipping MP4-incompatible audio track during fast trim (${err.message}); audio will be decoded directly during render")
                    -1
                }
            }

            val totalDurationUs = if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) {
                runCatching { videoFormat.getLong(MediaFormat.KEY_DURATION) }.getOrNull()?.takeIf { it > 0L }
            } else null

            val rawStartUs = startSec.coerceAtLeast(0L) * 1_000_000L
            val rawEndUs = endSec.coerceAtLeast(startSec + 1L) * 1_000_000L
            val startUs = if (totalDurationUs != null && rawStartUs >= totalDurationUs - 1_500_000L) {
                (totalDurationUs - (rawEndUs - rawStartUs).coerceAtLeast(5_000_000L)).coerceAtLeast(0L)
            } else {
                rawStartUs
            }
            val endUs = if (totalDurationUs != null) {
                rawEndUs.coerceIn(startUs + 1_000_000L, totalDurationUs + 500_000L)
            } else {
                rawEndUs
            }
            val copyEndUs = endUs + 600_000L

            muxer.start()

            val videoBuf = ByteBuffer.allocate(maxBufferSize.coerceIn(4 * 1024 * 1024, 8 * 1024 * 1024))
            val audioBuf = ByteBuffer.allocate(512 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()

            // Anchor video strictly at an intact IDR sync keyframe <= startUs
            videoExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var videoSyncStartUs = -1L
            var firstSamplePtsUs = -1L
            while (true) {
                val sz = videoExtractor.readSampleData(videoBuf, 0)
                if (sz < 0) break
                val pts = videoExtractor.sampleTime
                if (firstSamplePtsUs < 0L && pts >= 0L) firstSamplePtsUs = pts
                val isSync = (videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                if (isSync || pts >= startUs || (firstSamplePtsUs >= 0L && pts - firstSamplePtsUs > 4_000_000L)) {
                    videoSyncStartUs = pts.coerceAtLeast(0L)
                    break
                }
                if (!videoExtractor.advance()) break
            }

            if (videoSyncStartUs < 0L) {
                runCatching { outFile.delete() }
                return@withContext null
            }

            val leadInOffsetUs = (startUs - videoSyncStartUs).coerceAtLeast(0L)
            saveTrimLeadInUs(clipId, leadInOffsetUs)

            // Position audio extractor at the EXACT SAME videoSyncStartUs clock origin!
            var hasAudio = dstAudioTrack >= 0
            if (hasAudio) {
                val audioSeekUs = (videoSyncStartUs - 150_000L).coerceAtLeast(0L)
                audioExtractor.seekTo(audioSeekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (true) {
                    val aPts = audioExtractor.sampleTime
                    if (aPts < 0L) {
                        hasAudio = false
                        break
                    }
                    if (aPts >= videoSyncStartUs - 10_000L) break
                    if (!audioExtractor.advance()) {
                        hasAudio = false
                        break
                    }
                }
            }

            // CRITICAL FIX FOR >=30s CLIPS: Interleave video & audio chronologically by PTS!
            // Android MediaMuxer (MPEG4Writer) can drop or corrupt audio tracks on 30-60s+ clips
            // when all video samples are dumped before any audio samples.
            var videoDone = false
            var audioDone = !hasAudio
            var lastVideoPtsUs = -1L
            var lastAudioPtsUs = -1L
            var videoPackets = 0
            var audioPackets = 0

            while (!videoDone || !audioDone) {
                val nextVideoPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                val nextAudioPts = if (!audioDone) audioExtractor.sampleTime else Long.MAX_VALUE

                if (!videoDone && (nextVideoPts < 0L || nextVideoPts > copyEndUs)) {
                    videoDone = true
                    continue
                }
                if (!audioDone && (nextAudioPts < 0L || nextAudioPts > copyEndUs)) {
                    audioDone = true
                    continue
                }

                val writeVideo = !videoDone && (audioDone || nextVideoPts <= nextAudioPts)
                if (writeVideo) {
                    val sz = videoExtractor.readSampleData(videoBuf, 0)
                    if (sz < 0) {
                        videoDone = true
                    } else {
                        val relPts = (nextVideoPts - videoSyncStartUs).coerceAtLeast(0L)
                        val safePts = if (relPts <= lastVideoPtsUs) lastVideoPtsUs + 1_000L else relPts
                        lastVideoPtsUs = safePts
                        bufferInfo.offset = 0
                        bufferInfo.size = sz
                        bufferInfo.presentationTimeUs = safePts
                        bufferInfo.flags = videoExtractor.sampleFlags
                        muxer.writeSampleData(dstVideoTrack, videoBuf, bufferInfo)
                        videoPackets++
                        if (!videoExtractor.advance()) videoDone = true
                    }
                } else if (!audioDone) {
                    val sz = audioExtractor.readSampleData(audioBuf, 0)
                    if (sz < 0) {
                        audioDone = true
                    } else {
                        val relPts = (nextAudioPts - videoSyncStartUs).coerceAtLeast(0L)
                        val safePts = if (relPts <= lastAudioPtsUs) lastAudioPtsUs + 1_000L else relPts
                        lastAudioPtsUs = safePts
                        bufferInfo.offset = 0
                        bufferInfo.size = sz
                        bufferInfo.presentationTimeUs = safePts
                        bufferInfo.flags = audioExtractor.sampleFlags
                        muxer.writeSampleData(dstAudioTrack, audioBuf, bufferInfo)
                        audioPackets++
                        if (!audioExtractor.advance()) audioDone = true
                    }
                }
            }

            muxer.stop()
            Log.i(
                TAG,
                "Interleaved keyframe trim complete for $clipId: syncOriginMs=${videoSyncStartUs / 1000L}, " +
                    "leadInMs=${leadInOffsetUs / 1000L}, vPkts=$videoPackets, aPkts=$audioPackets, bytes=${outFile.length()}"
            )
            if (videoPackets > 0 && outFile.exists() && outFile.length() > 1024L) outFile else null
        } catch (e: Exception) {
            Log.e(TAG, "Local video trim failed; will render vertical MP4 fallback", e)
            runCatching { outFile.delete() }
            null
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    fun resolveRenderDimensions(aspectRatio: AspectRatioOption): Pair<Int, Int> =
        ExportQualityOption.HD_720P.resolveDimensions(aspectRatio)

    fun resolveRenderDimensions(
        aspectRatio: AspectRatioOption,
        renderOptions: StudioRenderOptions,
    ): Pair<Int, Int> = renderOptions.effectiveExportQuality.resolveDimensions(aspectRatio)

    /**
     * Computes the exact aspect-ratio crop rectangle inside a source frame (bmpW x bmpH)
     * centered on the live face-tracked focus point (focusX, focusY) with optional smooth zoom.
     */
    fun computeFaceTrackedCropRect(
        bmpW: Int,
        bmpH: Int,
        targetWidth: Int,
        targetHeight: Int,
        focusX: Float,
        focusY: Float,
        zoom: Float = 1.0f,
    ): Rect {
        val safeW = bmpW.coerceAtLeast(2).toFloat()
        val safeH = bmpH.coerceAtLeast(2).toFloat()
        val targetAspect = targetWidth.toFloat() / targetHeight.coerceAtLeast(1).toFloat()
        val sourceAspect = safeW / safeH

        var cropW: Float
        var cropH: Float
        if (sourceAspect > targetAspect) {
            // Source is wider than target (e.g. 16:9 -> 9:16): pan horizontally across full height
            cropH = safeH / zoom.coerceIn(1.0f, 1.35f)
            cropW = cropH * targetAspect
        } else {
            // Source is taller or equal (e.g. 9:16 -> 1:1): pan vertically across full width
            cropW = safeW / zoom.coerceIn(1.0f, 1.35f)
            cropH = cropW / targetAspect
        }

        cropW = cropW.coerceIn(2f, safeW)
        cropH = cropH.coerceIn(2f, safeH)

        // Full horizontal pan range (0.06..0.94) + upper-third vertical headroom keeps face above captions
        val clampedFocusX = focusX.coerceIn(0.06f, 0.94f)
        val clampedFocusY = focusY.coerceIn(0.12f, 0.78f)
        val faceScreenY = when {
            targetAspect < 0.70f -> 0.35f // 9:16 Reels/Shorts
            targetAspect < 0.90f -> 0.38f // 4:5 Portrait
            else -> 0.43f                 // 1:1 Square
        }
        val left = (clampedFocusX * safeW - cropW / 2f).coerceIn(0f, (safeW - cropW).coerceAtLeast(0f))
        val top = (clampedFocusY * safeH - cropH * faceScreenY).coerceIn(0f, (safeH - cropH).coerceAtLeast(0f))

        return Rect(
            left.toInt(),
            top.toInt(),
            (left + cropW).toInt().coerceIn(left.toInt() + 1, bmpW),
            (top + cropH).toInt().coerceIn(top.toInt() + 1, bmpH),
        )
    }

    /**
     * Renders a crisp HD (720p HD default / 1080p Full HD optional) smooth-motion H.264 MP4 clip from a
     * trimmed local segment (`rawSourceFile`), with a Low-End Phone Safe Mode & automatic HD retry ladder.
     */
    suspend fun renderFaceTrackedLocalClip(
        rawSourceFile: File,
        clip: GeneratedClip,
        motionTrack: FaceMotionTrack?,
        clipFileKey: String,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
        onAutoFix: (String) -> Unit = {},
        onFrameProgress: (Float) -> Unit = {},
    ): File? = renderFaceTrackedPipeline(
        rawSourceFile = rawSourceFile,
        sourceUri = null,
        seekStartSec = 0L,
        clip = clip,
        motionTrack = motionTrack,
        clipFileKey = clipFileKey,
        renderOptions = renderOptions,
        onAutoFix = onAutoFix,
        onFrameProgress = onFrameProgress,
    )

    /**
     * Universal Direct-from-URI HD Renderer for containers that Android MediaMuxer cannot raw-copy
     * (e.g., WebM / VP9 / AV1 / MKV / MOV / 4K HEVC with Opus/Vorbis audio).
     * Decodes video & audio directly from `sourceUri` into a crisp HD H.264 + AAC MP4 clip!
     */
    suspend fun renderFaceTrackedDirectFromUri(
        sourceUri: Uri,
        clip: GeneratedClip,
        motionTrack: FaceMotionTrack?,
        clipFileKey: String,
        seekStartSec: Long,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
        onAutoFix: (String) -> Unit = {},
        onFrameProgress: (Float) -> Unit = {},
    ): File? = renderFaceTrackedPipeline(
        rawSourceFile = null,
        sourceUri = sourceUri,
        seekStartSec = seekStartSec,
        clip = clip,
        motionTrack = motionTrack,
        clipFileKey = clipFileKey,
        renderOptions = renderOptions,
        onAutoFix = onAutoFix,
        onFrameProgress = onFrameProgress,
    )

    private suspend fun renderFaceTrackedPipeline(
        rawSourceFile: File?,
        sourceUri: Uri?,
        seekStartSec: Long,
        clip: GeneratedClip,
        motionTrack: FaceMotionTrack?,
        clipFileKey: String,
        renderOptions: StudioRenderOptions,
        onAutoFix: (String) -> Unit,
        onFrameProgress: (Float) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        val hasRawFile = rawSourceFile != null && rawSourceFile.exists()
        if (!hasRawFile && sourceUri == null) return@withContext null

        val tempVideoOnly = File(clipsDir, "tmp_vid_${clipFileKey}.mp4")
        val finalOutFile = File(clipsDir, "clip_${clipFileKey}.mp4")
        val (width, height) = resolveRenderDimensions(clip.resolvedAspectRatio, renderOptions)
        val (hdWidth, hdHeight) = ExportQualityOption.HD_720P.resolveDimensions(clip.resolvedAspectRatio)
        val trimLeadInUs = if (hasRawFile) loadTrimLeadInUs(clipFileKey) else 0L
        val directSeekUs = if (!hasRawFile) seekStartSec.coerceAtLeast(0L) * 1_000_000L else 0L

        val overlayBlock: (Canvas, Int, Int, GeneratedClip, List<CaptionCue>, Float, String?) -> Unit =
            { canvas, w, h, c, cues, elapsedSec, watermark ->
                drawOverlayLayer(
                    canvas = canvas,
                    width = w,
                    height = h,
                    clip = c,
                    cues = cues,
                    elapsedSec = elapsedSec,
                    progress = (elapsedSec / c.durationSec.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f),
                    watermarkText = watermark,
                    audioEnvelope = null,
                    captionPosition = renderOptions.captionPosition,
                    captionSize = renderOptions.captionSize,
                    showHookBanner = renderOptions.showHookBanner,
                    drawProgressBar = false,
                )
            }

        // PASS 1: Requested HD Quality (720p HD or 1080p Full HD) + Smart Mali-safe GPU Shader Selection
        // Uses ultra-fast 1-sample shader when Low-End Safe Mode is ON OR when no blur/filter/vignette/progress bar is needed!
        val canUseFastSimpleShader = renderOptions.lowEndDeviceMode || (
            renderOptions.framingLayout == com.example.data.FramingLayoutMode.FACE_CROP &&
                renderOptions.filterPreset == VideoFilterPreset.ORIGINAL &&
                !renderOptions.cinematicVignette &&
                !renderOptions.showProgressBar
            )
        var hwResult = hardwareTranscoder.transcodeVideoOnly(
            rawSourceFile = rawSourceFile,
            tempVideoOutFile = tempVideoOnly,
            outWidth = width,
            outHeight = height,
            clip = clip,
            motionTrack = motionTrack,
            renderOptions = renderOptions,
            trimLeadInUs = trimLeadInUs,
            preferSoftwareCodecs = false,
            useLightweightShader = canUseFastSimpleShader,
            sourceContext = if (sourceUri != null) context else null,
            sourceUri = sourceUri,
            seekStartUs = directSeekUs,
            overlayRenderer = overlayBlock,
            onProgress = { p -> onFrameProgress(p * 0.85f) },
        )

        // PASS 2 (AUTO-FIX 1 — Crisp 720p HD Safe Software/Lite-Shader Pass):
        // Keeps full crisp 720p HD resolution while switching to Android's universal C2/OMX codecs,
        // lightweight single-pass GPU shader, and smooth 24fps so phones without high-end GPUs succeed cleanly!
        if (!hwResult.success) {
            val safeFps = if (renderOptions.effectiveFpsOption == RenderFpsOption.ULTRA_60) {
                RenderFpsOption.SMOOTH_30
            } else {
                RenderFpsOption.CINEMA_24
            }
            Log.w(
                TAG,
                "Pass 1 HD GPU transcode failed for $clipFileKey (${hwResult.failureReason}); " +
                    "auto-fixing with crisp 720p HD (${hdWidth}x${hdHeight}) ${safeFps.fps}fps Safe Mode"
            )
            onAutoFix("Auto-switched to Safe 720p HD (${safeFps.fps}fps Lite GPU) for smooth playback")
            val safeOpts = renderOptions.copy(
                exportQuality = ExportQualityOption.HD_720P,
                fpsOption = safeFps,
                lowEndDeviceMode = true,
            )
            hwResult = hardwareTranscoder.transcodeVideoOnly(
                rawSourceFile = rawSourceFile,
                tempVideoOutFile = tempVideoOnly,
                outWidth = hdWidth,
                outHeight = hdHeight,
                clip = clip,
                motionTrack = motionTrack,
                renderOptions = safeOpts,
                trimLeadInUs = trimLeadInUs,
                preferSoftwareCodecs = true,
                useLightweightShader = true,
                sourceContext = if (sourceUri != null) context else null,
                sourceUri = sourceUri,
                seekStartUs = directSeekUs,
                overlayRenderer = overlayBlock,
                onProgress = { p -> onFrameProgress(p * 0.85f) },
            )
        }

        // PASS 3 (AUTO-FIX 2 — Ultra-Safe Low-RAM Fallback):
        // Only runs if 720p still hit an OOM/driver ceiling on an entry-level phone.
        if (!hwResult.success) {
            val compactW = ((hdWidth * 3) / 4 / 16).coerceAtLeast(24) * 16
            val compactH = ((hdHeight * 3) / 4 / 16).coerceAtLeast(24) * 16
            Log.w(
                TAG,
                "Retrying GPU transcode at low-RAM ${compactW}x${compactH} 24fps for $clipFileKey (${hwResult.failureReason})"
            )
            onAutoFix("Used Low-RAM Safe encoder (${compactW}×${compactH} 24fps) to finish without crashing")
            val ultraSafeOpts = renderOptions.copy(
                exportQuality = ExportQualityOption.HD_720P,
                fpsOption = RenderFpsOption.CINEMA_24,
                lowEndDeviceMode = true,
            )
            hwResult = hardwareTranscoder.transcodeVideoOnly(
                rawSourceFile = rawSourceFile,
                tempVideoOutFile = tempVideoOnly,
                outWidth = compactW,
                outHeight = compactH,
                clip = clip,
                motionTrack = motionTrack,
                renderOptions = ultraSafeOpts,
                trimLeadInUs = trimLeadInUs,
                preferSoftwareCodecs = true,
                useLightweightShader = true,
                sourceContext = if (sourceUri != null) context else null,
                sourceUri = sourceUri,
                seekStartUs = directSeekUs,
                overlayRenderer = overlayBlock,
                onProgress = { p -> onFrameProgress(p * 0.85f) },
            )
        }

        if (hwResult.success && tempVideoOnly.exists() && tempVideoOnly.length() > 2048L) {
            onFrameProgress(0.88f)
            val exactAudioDurUs = hwResult.renderedDurationUs.coerceAtLeast(1_000_000L)
            val exactAudioStartUs = hwResult.effectiveStartPtsUs.coerceAtLeast(0L)

            val tempMixedAudio = File(clipsDir, "tmp_dsp_aud_${clipFileKey}.mp4")
            var mixedAudioReady = false
            // Run native DSP audio mixer when SFX/Speed/Beat/VoiceBoost are requested OR when decoding
            // directly from a non-MP4 URI (WebM/Opus/MKV) so any audio codec is cleanly transcoded to AAC!
            val shouldRunAudioMixer = renderOptions.needsAudioDspMix || (!hasRawFile && sourceUri != null)
            if (shouldRunAudioMixer) {
                val speedMult = renderOptions.clipSpeed.multiplier.coerceIn(1.0f, 1.5f)
                val cues = parseCaptionCues(clip.captionText, clip.durationSec)
                val sfxTimeline = if (renderOptions.needsAudioDspMix) {
                    renderOptions.sfxPack.buildSfxTimeline(
                        durationSec = exactAudioDurUs / 1_000_000f,
                        captionCueTimes = cues.map { it.startSec / speedMult },
                        punchTimes = renderOptions.zoomPunchTimesSec.map { it / speedMult },
                    )
                } else {
                    emptyList()
                }
                mixedAudioReady = audioMixer.mixOriginalAudioWithEffects(
                    audioSourceFile = rawSourceFile,
                    outputAacMp4 = tempMixedAudio,
                    audioStartPtsUs = exactAudioStartUs,
                    durationUs = exactAudioDurUs,
                    sourceAudioDurationUs = hwResult.sourceWindowDurationUs.coerceAtLeast(exactAudioDurUs),
                    speedFactor = speedMult,
                    syncOffsetMs = renderOptions.audioSyncOffsetMs,
                    voiceClarityBoost = renderOptions.voiceClarityBoost,
                    sfxEvents = sfxTimeline,
                    beatPreset = renderOptions.backgroundBeat,
                    sourceContext = if (sourceUri != null) context else null,
                    sourceUri = sourceUri,
                )
            }

            onFrameProgress(0.95f)
            val muxed = when {
                mixedAudioReady && tempMixedAudio.exists() && tempMixedAudio.length() > 1024L -> {
                    val ok = muxVideoWithOriginalAudio(
                        videoOnlyFile = tempVideoOnly,
                        audioSourceFile = tempMixedAudio,
                        outputFile = finalOutFile,
                        maxDurationUs = exactAudioDurUs,
                        audioStartPtsUs = 0L, // already aligned to 0 by ClipAudioMixer
                        audioSyncOffsetMs = 0,
                    )
                    runCatching { tempMixedAudio.delete() }
                    ok
                }
                hasRawFile && rawSourceFile != null -> {
                    runCatching { tempMixedAudio.delete() }
                    muxVideoWithOriginalAudio(
                        videoOnlyFile = tempVideoOnly,
                        audioSourceFile = rawSourceFile,
                        outputFile = finalOutFile,
                        maxDurationUs = exactAudioDurUs,
                        audioStartPtsUs = exactAudioStartUs,
                        audioSyncOffsetMs = renderOptions.audioSyncOffsetMs,
                    )
                }
                else -> {
                    runCatching { tempMixedAudio.delete() }
                    false
                }
            }
            onFrameProgress(1.0f)
            return@withContext if (muxed && finalOutFile.exists() && finalOutFile.length() > 1024L) {
                runCatching { tempVideoOnly.delete() }
                finalOutFile
            } else {
                runCatching { finalOutFile.delete() }
                if (tempVideoOnly.renameTo(finalOutFile)) finalOutFile else tempVideoOnly
            }
        }

        // PASS 4 (REAL-VIDEO SAFETY NET): NEVER convert a real video into a laggy still-image slideshow!
        if (hasRawFile && rawSourceFile != null) {
            Log.w(
                TAG,
                "All 3 GPU passes failed for $clipFileKey (${hwResult.failureReason}); " +
                    "preserving real full-motion video via lossless copy"
            )
            onAutoFix("Preserved real full-motion HD video after GPU codec limit")
            onFrameProgress(0.95f)
            val lossless = exportLosslessRealVideoFallback(
                rawSourceFile = rawSourceFile,
                outputFile = finalOutFile,
            )
            onFrameProgress(1.0f)
            return@withContext lossless
        }

        null
    }

    /**
     * Lossless real-video safety net: copies the already keyframe-aligned, A/V-interleaved
     * real video segment (`rawSourceFile`) directly to `outputFile` so a real video is NEVER
     * degraded into moving still pictures.
     */
    private fun exportLosslessRealVideoFallback(
        rawSourceFile: File,
        outputFile: File,
    ): File? {
        return runCatching {
            if (!rawSourceFile.exists() || rawSourceFile.length() <= 1024L) return null
            if (outputFile.exists()) outputFile.delete()
            rawSourceFile.copyTo(outputFile, overwrite = true)
            if (outputFile.exists() && outputFile.length() > 1024L) outputFile else rawSourceFile
        }.getOrElse { err ->
            Log.w(TAG, "Lossless real-video copy failed (${err.message}); returning raw source directly")
            rawSourceFile.takeIf { it.exists() && it.length() > 1024L }
        }
    }

    internal fun muxVideoWithOriginalAudio(
        videoOnlyFile: File,
        audioSourceFile: File,
        outputFile: File,
        maxDurationUs: Long,
        audioStartPtsUs: Long = 0L,
        audioSyncOffsetMs: Int = 0,
    ): Boolean {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        return try {
            videoExtractor.setDataSource(videoOnlyFile.absolutePath)
            var videoTrackSrc = -1
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    videoTrackSrc = i
                    break
                }
            }
            if (videoTrackSrc < 0) return false

            audioExtractor.setDataSource(audioSourceFile.absolutePath)
            var audioTrackSrc = -1
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrackSrc = i
                    break
                }
            }
            if (audioTrackSrc < 0) return false

            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            videoExtractor.selectTrack(videoTrackSrc)
            val dstVideoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrackSrc))

            audioExtractor.selectTrack(audioTrackSrc)
            val dstAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrackSrc))

            muxer.start()

            val videoBuf = ByteBuffer.allocate(1024 * 1024)
            val audioBuf = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()

            // Align audio extractor to exact targetAudioStartUs (with safe fallback scan from 0 if seek overshoots)
            val targetAudioStartUs = (audioStartPtsUs + audioSyncOffsetMs * 1_000L).coerceAtLeast(0L)
            if (targetAudioStartUs > 0L) {
                audioExtractor.seekTo((targetAudioStartUs - 120_000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                if (audioExtractor.sampleTime < 0L || audioExtractor.sampleTime > targetAudioStartUs + 1_500_000L) {
                    audioExtractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
            }
            var audioReady = true
            while (true) {
                val rawA = audioExtractor.sampleTime
                if (rawA < 0L) {
                    audioReady = false
                    break
                }
                if (rawA >= targetAudioStartUs - 10_000L) break
                if (!audioExtractor.advance()) {
                    audioReady = false
                    break
                }
            }

            // CRITICAL FIX FOR >=30s CLIPS: Chronologically interleave video & audio packets into MediaMuxer!
            var videoDone = false
            var audioDone = !audioReady
            var lastVideoPtsUs = -1L
            var lastAudioPtsUs = -1L
            var videoPackets = 0
            var audioPackets = 0

            while (!videoDone || !audioDone) {
                val rawVPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                val rawAPts = if (!audioDone) audioExtractor.sampleTime else Long.MAX_VALUE

                if (!videoDone && (rawVPts < 0L || rawVPts > maxDurationUs + 80_000L)) {
                    videoDone = true
                    continue
                }
                val relVPts = if (!videoDone) rawVPts.coerceAtLeast(0L) else Long.MAX_VALUE
                val relAPts = if (!audioDone && rawAPts >= 0L) {
                    (rawAPts - targetAudioStartUs).coerceAtLeast(0L)
                } else Long.MAX_VALUE

                val audioCapUs = if (videoDone && lastVideoPtsUs > 0L) {
                    minOf(maxDurationUs, lastVideoPtsUs + 80_000L).coerceAtLeast(500_000L)
                } else {
                    maxDurationUs + 80_000L
                }
                if (!audioDone && (rawAPts < 0L || relAPts > audioCapUs)) {
                    audioDone = true
                    continue
                }

                val writeVideo = !videoDone && (audioDone || relVPts <= relAPts)
                if (writeVideo) {
                    val sz = videoExtractor.readSampleData(videoBuf, 0)
                    if (sz < 0) {
                        videoDone = true
                    } else {
                        val safePts = if (relVPts <= lastVideoPtsUs) lastVideoPtsUs + 1_000L else relVPts
                        lastVideoPtsUs = safePts
                        info.offset = 0
                        info.size = sz
                        info.presentationTimeUs = safePts
                        info.flags = videoExtractor.sampleFlags
                        muxer.writeSampleData(dstVideoTrack, videoBuf, info)
                        videoPackets++
                        if (!videoExtractor.advance()) videoDone = true
                    }
                } else if (!audioDone) {
                    val sz = audioExtractor.readSampleData(audioBuf, 0)
                    if (sz < 0) {
                        audioDone = true
                    } else {
                        val safePts = if (relAPts <= lastAudioPtsUs) lastAudioPtsUs + 1_000L else relAPts
                        lastAudioPtsUs = safePts
                        info.offset = 0
                        info.size = sz
                        info.presentationTimeUs = safePts
                        info.flags = audioExtractor.sampleFlags
                        muxer.writeSampleData(dstAudioTrack, audioBuf, info)
                        audioPackets++
                        if (!audioExtractor.advance()) audioDone = true
                    }
                }
            }

            muxer.stop()
            Log.i(TAG, "Interleaved A/V mux complete: vPkts=$videoPackets, aPkts=$audioPackets, bytes=${outputFile.length()}")
            videoPackets > 0 && audioPackets > 0 && outputFile.exists() && outputFile.length() > 1024L
        } catch (e: Exception) {
            Log.w(TAG, "Audio mux failed (video-only fallback will be used): ${e.message}")
            runCatching { outputFile.delete() }
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    /**
     * Renders a silky-smooth 24–30 FPS multi-scene H.264 MP4 highlight reel for YouTube/TikTok/Web links:
     * - Smoothly crossfades across multiple real video scenes (or dynamic camera angles) with Ken Burns pan/zoom
     * - Synthesizes real AI Voiceover narration (in the clip's language) + procedural studio beat music via Hardware AAC
     * - Animates beat/speech-reactive equalizer waveform bars, 0–3s hook banner, styled captions & progress bar
     */
    suspend fun renderVerticalMp4Clip(
        clip: GeneratedClip,
        backgroundBitmap: Bitmap?,
        clipFileKey: String,
        sceneBitmaps: List<Bitmap> = emptyList(),
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
        onFrameProgress: (Float) -> Unit = {},
    ): File? = withTimeoutOrNull(45_000L) {
        withContext(Dispatchers.IO) {
            val tempVideoOnly = File(clipsDir, "tmp_link_vid_${clipFileKey}.mp4")
            val tempAudioOnly = File(clipsDir, "tmp_link_aud_${clipFileKey}.mp4")
            val outFile = File(clipsDir, "clip_${clipFileKey}.mp4")
            val (width, height) = resolveRenderDimensions(clip.resolvedAspectRatio, renderOptions)
            val durationSec = clip.durationSec.coerceIn(5L, 60L).toInt()
            val fps = renderOptions.effectiveFpsOption.fps.coerceIn(24, 30)
            val frameDurationUs = 1_000_000L / fps
            val totalFrames = durationSec * fps

            val effectiveScenes = buildList {
                sceneBitmaps.filterNot { it.isRecycled }.forEach { add(it) }
                if (isEmpty() && backgroundBitmap != null && !backgroundBitmap.isRecycled) {
                    add(backgroundBitmap)
                }
            }

            // 1. Synthesize real AAC audio track (Voiceover in clip's language + Studio Music Beat)
            onFrameProgress(0.06f)
            val narrationScript = buildString {
                if (clip.openingHook.isNotBlank()) {
                    append(clip.openingHook.trim())
                    append(". ")
                }
                val captionLines = parseCaptionCues(clip.captionText, clip.durationSec)
                    .map { it.text.trim() }
                    .filter { it.isNotBlank() }
                if (captionLines.isNotEmpty()) {
                    append(captionLines.joinToString(". "))
                } else if (clip.hookSummary.isNotBlank()) {
                    append(clip.hookSummary.trim())
                } else {
                    append(clip.title)
                }
            }
            val synthAudio = audioSynthesizer.synthesizeClipAudio(
                outputAacMp4 = tempAudioOnly,
                durationSec = durationSec,
                narrationText = narrationScript,
                language = clip.resolvedCaptionLanguage,
                enableVoiceover = renderOptions.voiceoverForLinks,
                beatPreset = renderOptions.backgroundBeat,
            )
            onFrameProgress(0.16f)

            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            var trackIndex = -1

            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(
                        MediaFormat.KEY_BIT_RATE,
                        renderOptions.effectiveExportQuality.resolveBitrate(fps, renderOptions.lowEndDeviceMode)
                    )
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }

                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val inputSurface = encoder.createInputSurface()
                encoder.start()

                if (tempVideoOnly.exists()) tempVideoOnly.delete()
                muxer = MediaMuxer(tempVideoOnly.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val bufferInfo = MediaCodec.BufferInfo()
                val cues = parseCaptionCues(clip.captionText, clip.durationSec)

                val activeEncoder = encoder
                val activeMuxer = muxer
                var encodedFrames = 0L

                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) {
                        runCatching { activeEncoder.signalEndOfInputStream() }
                    }
                    var emptyPolls = 0
                    val maxEmptyPolls = if (endOfStream) 80 else 6
                    val maxIterations = if (endOfStream) 400 else 32
                    var iterations = 0

                    while (iterations < maxIterations) {
                        iterations++
                        val status = activeEncoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                        when {
                            status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!endOfStream) break
                                emptyPolls++
                                if (emptyPolls >= maxEmptyPolls) break
                            }
                            status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (!muxerStarted) {
                                    val newFormat = activeEncoder.outputFormat
                                    trackIndex = activeMuxer.addTrack(newFormat)
                                    activeMuxer.start()
                                    muxerStarted = true
                                }
                            }
                            status >= 0 -> {
                                emptyPolls = 0
                                val encodedData = activeEncoder.getOutputBuffer(status)
                                if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                        encodedData.position(bufferInfo.offset)
                                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                        bufferInfo.presentationTimeUs = encodedFrames * frameDurationUs
                                        encodedFrames++
                                        activeMuxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                                    }
                                }
                                activeEncoder.releaseOutputBuffer(status, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                            }
                            else -> {
                                emptyPolls++
                                if (emptyPolls >= maxEmptyPolls) break
                            }
                        }
                    }
                }

                var lastReportedPct = -1
                val startWallMs = System.currentTimeMillis()
                for (frameIdx in 0 until totalFrames) {
                    coroutineContext.ensureActive()
                    if (System.currentTimeMillis() - startWallMs > 30_000L) break

                    val progress = frameIdx.toFloat() / totalFrames.coerceAtLeast(1).toFloat()
                    val elapsedSec = frameIdx.toFloat() / fps.toFloat()

                    val canvas = inputSurface.lockCanvas(null)
                    try {
                        drawVerticalClipFrame(
                            canvas = canvas,
                            width = width,
                            height = height,
                            clip = clip,
                            sceneBitmaps = effectiveScenes,
                            cues = cues,
                            elapsedSec = elapsedSec,
                            progress = progress,
                            focusX = if (clip.faceTrackingEnabled) clip.faceCenterX.toFloat() else 0.5f,
                            focusY = if (clip.faceTrackingEnabled) clip.faceCenterY.toFloat() else 0.44f,
                            subtleZoom = 1.08f,
                            filterPreset = renderOptions.filterPreset,
                            watermarkText = renderOptions.watermarkText,
                            audioEnvelope = synthAudio?.energyEnvelope,
                            renderOptions = renderOptions,
                        )
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drainEncoder(false)

                    val pctInt = (progress * 74f).toInt()
                    if (pctInt >= lastReportedPct + 4 || frameIdx == totalFrames - 1) {
                        lastReportedPct = pctInt
                        onFrameProgress((0.16f + progress * 0.74f).coerceIn(0.16f, 0.90f))
                    }
                }

                drainEncoder(true)
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { encoder.stop() }
                runCatching { encoder.release() }
                encoder = null
                runCatching { muxer.release() }
                muxer = null

                if (!tempVideoOnly.exists() || tempVideoOnly.length() <= 1024L) {
                    runCatching { tempVideoOnly.delete() }
                    runCatching { tempAudioOnly.delete() }
                    return@withContext null
                }

                onFrameProgress(0.94f)
                val finalFile = if (synthAudio != null && tempAudioOnly.exists()) {
                    val muxed = muxVideoWithOriginalAudio(
                        videoOnlyFile = tempVideoOnly,
                        audioSourceFile = tempAudioOnly,
                        outputFile = outFile,
                        maxDurationUs = durationSec * 1_000_000L,
                    )
                    runCatching { tempAudioOnly.delete() }
                    if (muxed && outFile.exists() && outFile.length() > 1024L) {
                        runCatching { tempVideoOnly.delete() }
                        outFile
                    } else {
                        runCatching { outFile.delete() }
                        if (tempVideoOnly.renameTo(outFile)) outFile else tempVideoOnly
                    }
                } else {
                    runCatching { outFile.delete() }
                    if (tempVideoOnly.renameTo(outFile)) outFile else tempVideoOnly
                }

                onFrameProgress(1f)
                if (finalFile.exists() && finalFile.length() > 1024L) finalFile else null
            } catch (e: CancellationException) {
                runCatching { tempVideoOnly.delete() }
                runCatching { tempAudioOnly.delete() }
                runCatching { outFile.delete() }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Vertical MP4 render failed: ${e.message}", e)
                runCatching { tempVideoOnly.delete() }
                runCatching { tempAudioOnly.delete() }
                runCatching { outFile.delete() }
                null
            } finally {
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                runCatching { muxer?.release() }
            }
        }
    }

    private fun buildColorFilter(preset: VideoFilterPreset): ColorMatrixColorFilter? {
        return when (preset) {
            VideoFilterPreset.ORIGINAL -> null
            VideoFilterPreset.CINEMATIC -> ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        1.15f, 0f, 0f, 0f, -6f,
                        0f, 1.05f, 0f, 0f, -2f,
                        -0.05f, 0.04f, 1.08f, 0f, 4f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
            VideoFilterPreset.VIVID -> {
                val cm = ColorMatrix().apply { setSaturation(1.34f) }
                val contrast = ColorMatrix(
                    floatArrayOf(
                        1.08f, 0f, 0f, 0f, -4f,
                        0f, 1.08f, 0f, 0f, -4f,
                        0f, 0f, 1.08f, 0f, -4f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
                cm.postConcat(contrast)
                ColorMatrixColorFilter(cm)
            }
            VideoFilterPreset.WARM_GLOW -> ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        1.12f, 0f, 0f, 0f, 8f,
                        0f, 1.04f, 0f, 0f, 3f,
                        0f, 0f, 0.88f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
            VideoFilterPreset.NOIR -> {
                val bw = ColorMatrix().apply { setSaturation(0f) }
                val contrast = ColorMatrix(
                    floatArrayOf(
                        1.26f, 0f, 0f, 0f, -24f,
                        0f, 1.26f, 0f, 0f, -24f,
                        0f, 0f, 1.26f, 0f, -24f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
                bw.postConcat(contrast)
                ColorMatrixColorFilter(bw)
            }
        }
    }

    private fun drawVerticalClipFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        clip: GeneratedClip,
        sceneBitmaps: List<Bitmap>,
        cues: List<CaptionCue>,
        elapsedSec: Float,
        progress: Float,
        focusX: Float,
        focusY: Float,
        subtleZoom: Float,
        filterPreset: VideoFilterPreset,
        watermarkText: String?,
        audioEnvelope: FloatArray?,
        renderOptions: StudioRenderOptions = StudioRenderOptions(),
    ) {
        // Animated rich studio background (also visible if link has no thumbnail)
        val shift = sin(progress * Math.PI * 2.0).toFloat() * width * 0.2f
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                shift, 0f, width.toFloat() - shift, height.toFloat(),
                intArrayOf(Color.parseColor("#0D0F14"), Color.parseColor("#24152B"), Color.parseColor("#0B2426")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Multi-scene dynamic Ken Burns motion & smooth crossfade dissolve
        if (sceneBitmaps.isNotEmpty()) {
            val sceneDurationSec = 4.2f
            val rawSceneIdx = (elapsedSec / sceneDurationSec).toInt()
            val sceneLocalT = ((elapsedSec % sceneDurationSec) / sceneDurationSec).coerceIn(0f, 1f)
            val currentBmp = sceneBitmaps[rawSceneIdx % sceneBitmaps.size]
            val nextBmp = sceneBitmaps[(rawSceneIdx + 1) % sceneBitmaps.size]

            val colorFilter = buildColorFilter(filterPreset)
            val dstRect = Rect(0, 0, width, height)

            fun drawSceneShot(bmp: Bitmap, shotVariant: Int, localT: Float, alpha: Int) {
                if (bmp.isRecycled || alpha <= 0) return
                // Alternating cinematic camera moves so every shot feels alive!
                val (panX, panY, zoom) = when (shotVariant % 4) {
                    0 -> Triple(
                        (focusX - 0.09f + 0.18f * localT).coerceIn(0.15f, 0.85f),
                        focusY,
                        subtleZoom + 0.16f * localT
                    )
                    1 -> Triple(
                        (focusX + 0.08f - 0.16f * localT).coerceIn(0.15f, 0.85f),
                        (focusY - 0.04f + 0.06f * localT).coerceIn(0.18f, 0.72f),
                        subtleZoom + 0.18f - 0.14f * localT
                    )
                    2 -> Triple(
                        (focusX + sin(localT * Math.PI).toFloat() * 0.08f).coerceIn(0.15f, 0.85f),
                        (focusY + 0.03f - 0.06f * localT).coerceIn(0.18f, 0.72f),
                        subtleZoom + 0.06f + 0.20f * localT
                    )
                    else -> Triple(
                        (focusX - 0.07f + 0.14f * localT).coerceIn(0.15f, 0.85f),
                        focusY,
                        subtleZoom + 0.14f - 0.08f * localT
                    )
                }
                val srcRect = computeFaceTrackedCropRect(
                    bmpW = bmp.width,
                    bmpH = bmp.height,
                    targetWidth = width,
                    targetHeight = height,
                    focusX = panX,
                    focusY = panY,
                    zoom = zoom.coerceIn(1.02f, 1.34f),
                )
                val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    this.alpha = alpha.coerceIn(0, 255)
                    this.colorFilter = colorFilter
                }
                canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
            }

            // Smooth 0.65s crossfade dissolve at the end of each scene
            val crossfadeStart = 0.84f
            if (sceneLocalT >= crossfadeStart) {
                val blend = ((sceneLocalT - crossfadeStart) / (1f - crossfadeStart)).coerceIn(0f, 1f)
                drawSceneShot(currentBmp, rawSceneIdx, sceneLocalT, 255)
                drawSceneShot(nextBmp, rawSceneIdx + 1, 0f, (blend * 255f).toInt())
            } else {
                drawSceneShot(currentBmp, rawSceneIdx, sceneLocalT, 255)
            }
        }

        if (renderOptions.cinematicVignette) {
            // Subtle studio dark vignette for legible captions
            val vignette = Paint().apply {
                shader = LinearGradient(
                    0f, height * 0.48f, 0f, height.toFloat(),
                    Color.TRANSPARENT, Color.argb(210, 10, 12, 18),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignette)
        }

        // Shared overlay layer: Audio Equalizer + Hook Banner + Timed Captions + Watermark + Progress Bar
        drawOverlayLayer(
            canvas = canvas,
            width = width,
            height = height,
            clip = clip,
            cues = cues,
            elapsedSec = elapsedSec,
            progress = progress,
            watermarkText = watermarkText,
            audioEnvelope = audioEnvelope,
            captionPosition = renderOptions.captionPosition,
            captionSize = renderOptions.captionSize,
            showHookBanner = renderOptions.showHookBanner,
            drawProgressBar = renderOptions.showProgressBar,
        )
    }

    /**
     * Reusable transparent overlay layer rendered by BOTH the 30 FPS GPU Hardware Transcoder
     * and the Multi-Scene Link Renderer.
     */
    fun drawOverlayLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        clip: GeneratedClip,
        cues: List<CaptionCue>,
        elapsedSec: Float,
        progress: Float,
        watermarkText: String?,
        audioEnvelope: FloatArray?,
        captionPosition: CaptionPosition = CaptionPosition.BOTTOM,
        captionSize: CaptionSizeOption = CaptionSizeOption.STANDARD,
        showHookBanner: Boolean = true,
        drawProgressBar: Boolean = true,
    ) {
        // Resolution-independent vector scaling so CapCut captions, thick strokes, pills, and hook banners
        // stay razor-sharp and proportionally identical across 720p HD (720×1280) and 1080p Full HD (1080×1920)!
        val resScale = (width / 576f).coerceIn(0.6f, 2.5f)
        val logW = 576
        val logH = (height / resScale).roundToInt().coerceAtLeast(360)

        canvas.save()
        canvas.scale(resScale, resScale)
        try {
            // Optional subtle creator watermark in top-left corner
            if (!watermarkText.isNullOrBlank()) {
                val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 20f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    color = Color.argb(190, 255, 255, 255)
                    setShadowLayer(4f, 0f, 2f, Color.argb(180, 0, 0, 0))
                }
                canvas.drawText(watermarkText.take(24), 24f, 46f, wmPaint)
            }

            // Live Audio-Reactive Equalizer Visualizer Bars (for Link Voiceover/Beat clips!)
            if (audioEnvelope != null && audioEnvelope.isNotEmpty()) {
                drawAudioEqualizerBars(canvas, logW, logH, progress, elapsedSec, audioEnvelope)
            }

            // Opening 0-3s Hook Callout Banner for immediate scroll-stopping retention
            if (showHookBanner && clip.openingHook.isNotBlank() && elapsedSec <= 3.2f) {
                drawOpeningHookBanner(canvas, logW, logH, clip.openingHook)
            }

            // Timed captions burned in with active word-progress for Karaoke style
            if (clip.captionsEnabled) {
                val activeIdx = cues.indexOfLast { elapsedSec >= it.startSec }.let { if (it < 0) 0 else it }
                val activeCue = cues.getOrNull(activeIdx)
                val nextStart = cues.getOrNull(activeIdx + 1)?.startSec ?: clip.durationSec.toFloat()
                val cueSpan = (nextStart - (activeCue?.startSec ?: 0f)).coerceAtLeast(0.8f)
                val wordProgress = ((elapsedSec - (activeCue?.startSec ?: 0f)) / cueSpan).coerceIn(0f, 1f)
                val captionLine = activeCue?.text?.ifBlank { clip.title } ?: clip.title
                drawCaptionOverlay(
                    canvas = canvas,
                    width = logW,
                    height = logH,
                    text = captionLine,
                    style = clip.resolvedCaptionStyle,
                    wordProgress = wordProgress,
                    captionPosition = captionPosition,
                    captionSize = captionSize,
                )
            }

            // Sleek bottom retention progress bar (only when Canvas renderer draws it; GPU shader draws it otherwise)
            if (drawProgressBar) {
                val barH = 6f
                val barTop = logH - barH
                val trackPaint = Paint().apply { color = Color.argb(90, 255, 255, 255) }
                canvas.drawRect(0f, barTop, logW.toFloat(), logH.toFloat(), trackPaint)
                val fillPaint = Paint().apply {
                    shader = LinearGradient(
                        0f, barTop, logW.toFloat(), barTop,
                        Color.parseColor("#FF576A"), Color.parseColor("#2CEAD8"),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, barTop, (logW * progress.coerceIn(0f, 1f)), logH.toFloat(), fillPaint)
            }
        } finally {
            canvas.restore()
        }
    }

    private fun drawAudioEqualizerBars(
        canvas: Canvas,
        width: Int,
        height: Int,
        progress: Float,
        elapsedSec: Float,
        envelope: FloatArray,
    ) {
        val bucket = (progress * envelope.lastIndex).toInt().coerceIn(0, envelope.lastIndex)
        val baseEnergy = envelope[bucket].coerceIn(0.15f, 1.0f)

        val barCount = 14
        val barW = 7f
        val gap = 6f
        val totalW = barCount * barW + (barCount - 1) * gap
        val startX = (width - totalW) / 2f
        val baselineY = height * 0.66f
        val maxBarH = 54f

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                startX, baselineY - maxBarH, startX + totalW, baselineY,
                Color.parseColor("#00E5C4"), Color.parseColor("#FF4D6D"),
                Shader.TileMode.CLAMP
            )
        }

        for (i in 0 until barCount) {
            val wave = 0.45f + 0.55f * ((sin(elapsedSec * 9.5 + i * 0.72) + cos(elapsedSec * 5.2 - i * 0.45)).toFloat() * 0.5f + 0.5f)
            val centerBias = 1.0f - kotlin.math.abs((i - (barCount - 1) / 2f) / (barCount / 2f)) * 0.35f
            val h = (maxBarH * baseEnergy * wave * centerBias).coerceIn(8f, maxBarH)
            val left = startX + i * (barW + gap)
            canvas.drawRoundRect(
                RectF(left, baselineY - h, left + barW, baselineY),
                4f, 4f, barPaint
            )
        }
    }

    private fun drawOpeningHookBanner(
        canvas: Canvas,
        width: Int,
        height: Int,
        hook: String,
    ) {
        val hookPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 25f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = Color.WHITE
        }
        val lines = wrapText(hook, hookPaint, width - 96f).take(2)
        if (lines.isEmpty()) return

        val top = height * 0.11f
        val lineH = 32f
        val boxBottom = top + lines.size * lineH + 22f
        val pillRect = RectF(32f, top, width - 32f, boxBottom)
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                Color.parseColor("#FF4D6D"), Color.parseColor("#FF8C42"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(pillRect, 18f, 18f, pillPaint)
        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, width / 2f, top + 34f + idx * lineH, hookPaint)
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (word in words) {
            val test = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(test) > maxWidth && current.isNotEmpty()) {
                lines.add(current.toString())
                current = StringBuilder(word)
            } else {
                current = StringBuilder(test)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    private fun drawCaptionOverlay(
        canvas: Canvas,
        width: Int,
        height: Int,
        text: String,
        style: CaptionStyle,
        wordProgress: Float = 0.5f,
        captionPosition: CaptionPosition = CaptionPosition.BOTTOM,
        captionSize: CaptionSizeOption = CaptionSizeOption.STANDARD,
    ) {
        val displayText = when (style) {
            CaptionStyle.CAPCUT_BOUNCE,
            CaptionStyle.CAPCUT_GREEN_POP,
            CaptionStyle.CAPCUT_YELLOW_STROKE,
            CaptionStyle.BOLD_POP,
            CaptionStyle.HORMOZI_IMPACT -> text.uppercase()
            else -> text
        }
        val sizeScale = captionSize.scale
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = (when (style) {
                CaptionStyle.CAPCUT_BOUNCE,
                CaptionStyle.CAPCUT_GREEN_POP,
                CaptionStyle.HORMOZI_IMPACT -> 37f
                CaptionStyle.CAPCUT_YELLOW_STROKE -> 36f
                CaptionStyle.CAPCUT_RED_HIGHLIGHT,
                CaptionStyle.CAPCUT_BLUE_BOX -> 34f
                CaptionStyle.CAPCUT_GLOW_WAVE -> 33f
                CaptionStyle.MINIMAL -> 30f
                else -> 34f
            }) * sizeScale
            typeface = when (style) {
                CaptionStyle.CAPCUT_YELLOW_STROKE -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
                else -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            color = when (style) {
                CaptionStyle.CAPCUT_YELLOW_STROKE -> Color.parseColor("#FFD60A")
                CaptionStyle.BOLD_POP -> Color.parseColor("#FFB800")
                CaptionStyle.NEON_GLOW -> Color.parseColor("#00E5C4")
                else -> Color.WHITE
            }
            setShadowLayer(8f, 0f, 3f, Color.BLACK)
        }

        val lines = wrapText(displayText, textPaint, width - 84f).take(3)
        if (lines.isEmpty()) return

        val startY = height * captionPosition.verticalRatio
        val lineHeight = 48f * sizeScale
        val boxTop = startY - 40f * sizeScale
        val boxBottom = startY + (lines.size - 1) * lineHeight + 20f * sizeScale

        when (style) {
            CaptionStyle.CLEAN_BOX -> {
                val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(205, 13, 15, 20) }
                canvas.drawRoundRect(RectF(28f, boxTop, width - 28f, boxBottom), 18f, 18f, boxPaint)
            }
            CaptionStyle.NEON_GLOW -> {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(195, 6, 27, 26) }
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#00E5C4")
                    strokeWidth = 3f
                    this.style = Paint.Style.STROKE
                }
                val rect = RectF(28f, boxTop, width - 28f, boxBottom)
                canvas.drawRoundRect(rect, 18f, 18f, bgPaint)
                canvas.drawRoundRect(rect, 18f, 18f, borderPaint)
            }
            CaptionStyle.GRADIENT_PILL -> {
                val rect = RectF(28f, boxTop, width - 28f, boxBottom)
                val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        rect.left, rect.top, rect.right, rect.bottom,
                        Color.parseColor("#FF4D6D"), Color.parseColor("#FFB800"),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, 22f, 22f, gradPaint)
            }
            else -> Unit
        }

        val isRtlText = displayText.any { ch ->
            ch in '\u0590'..'\u08FF' || ch in '\uFB1D'..'\uFDFF' || ch in '\uFE70'..'\uFEFF'
        }

        // Preserve proper RTL connected shaping & right-to-left word order for Urdu, Arabic, Persian & Hebrew
        if (isRtlText && (
                style == CaptionStyle.CAPCUT_BOUNCE ||
                    style == CaptionStyle.CAPCUT_GREEN_POP ||
                    style == CaptionStyle.CAPCUT_RED_HIGHLIGHT ||
                    style == CaptionStyle.CAPCUT_BLUE_BOX ||
                    style == CaptionStyle.KARAOKE_HIGHLIGHT ||
                    style == CaptionStyle.CAPCUT_GLOW_WAVE
                )
        ) {
            val strokePaint = Paint(textPaint).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 9f * sizeScale
                strokeJoin = Paint.Join.ROUND
                color = Color.BLACK
                clearShadowLayer()
            }
            val rtlFillPaint = Paint(textPaint).apply {
                color = when (style) {
                    CaptionStyle.CAPCUT_BOUNCE, CaptionStyle.KARAOKE_HIGHLIGHT -> Color.parseColor("#FFE600")
                    CaptionStyle.CAPCUT_GREEN_POP -> Color.parseColor("#2BFF88")
                    CaptionStyle.CAPCUT_GLOW_WAVE -> Color.parseColor("#E8FFFF")
                    else -> Color.WHITE
                }
            }
            if (style == CaptionStyle.CAPCUT_RED_HIGHLIGHT ||
                style == CaptionStyle.CAPCUT_BLUE_BOX ||
                style == CaptionStyle.CAPCUT_GLOW_WAVE
            ) {
                val bgColor = when (style) {
                    CaptionStyle.CAPCUT_RED_HIGHLIGHT -> Color.argb(225, 255, 45, 85)
                    CaptionStyle.CAPCUT_BLUE_BOX -> Color.argb(225, 30, 107, 255)
                    else -> Color.argb(145, 8, 12, 20)
                }
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
                canvas.drawRoundRect(RectF(28f, boxTop, width - 28f, boxBottom), 18f, 18f, bgPaint)
            }
            lines.forEachIndexed { idx, line ->
                val y = startY + idx * lineHeight
                canvas.drawText(line, width / 2f, y, strokePaint)
                canvas.drawText(line, width / 2f, y, rtlFillPaint)
            }
            return
        }

        // CapCut Classic Bounce (Bold white stroke + popping yellow active word)
        // & CapCut Green Pop (Bold white stroke + electric neon-green active word)
        if (style == CaptionStyle.CAPCUT_BOUNCE || style == CaptionStyle.CAPCUT_GREEN_POP) {
            val activeColor = if (style == CaptionStyle.CAPCUT_BOUNCE) {
                Color.parseColor("#FFE600")
            } else {
                Color.parseColor("#2BFF88")
            }
            val allWords = lines.flatMap { it.split(" ").filter { w -> w.isNotBlank() } }
            val activeIdx = ((allWords.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            var runningIdx = 0

            val baseFill = Paint(textPaint).apply {
                textAlign = Paint.Align.LEFT
                color = Color.WHITE
                setShadowLayer(6f, 0f, 4f, Color.argb(220, 0, 0, 0))
            }
            val baseStroke = Paint(baseFill).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 10f
                strokeJoin = Paint.Join.ROUND
                color = Color.BLACK
                clearShadowLayer()
            }
            val activeFill = Paint(baseFill).apply {
                textSize = textPaint.textSize * 1.15f
                color = activeColor
                setShadowLayer(12f, 0f, 3f, Color.argb(190, 0, 0, 0))
            }
            val activeStroke = Paint(baseStroke).apply {
                textSize = activeFill.textSize
                strokeWidth = 12f
            }
            val spaceW = baseFill.measureText(" ")

            lines.forEachIndexed { lineIdx, line ->
                val lineWords = line.split(" ").filter { it.isNotBlank() }
                // Measure exact total width accounting for the popped word size
                var lineTotalW = 0f
                lineWords.forEachIndexed { wi, w ->
                    val isAct = (runningIdx + wi) == activeIdx
                    lineTotalW += (if (isAct) activeFill else baseFill).measureText(w)
                    if (wi < lineWords.lastIndex) lineTotalW += spaceW
                }
                var cursorX = (width - lineTotalW) / 2f
                val baselineY = startY + lineIdx * lineHeight
                lineWords.forEach { w ->
                    val isAct = runningIdx == activeIdx
                    if (isAct) {
                        canvas.drawText(w, cursorX, baselineY - 2f, activeStroke)
                        canvas.drawText(w, cursorX, baselineY - 2f, activeFill)
                        cursorX += activeFill.measureText(w) + spaceW
                    } else {
                        canvas.drawText(w, cursorX, baselineY, baseStroke)
                        canvas.drawText(w, cursorX, baselineY, baseFill)
                        cursorX += baseFill.measureText(w) + spaceW
                    }
                    runningIdx++
                }
            }
            return
        }

        // CapCut Red Box / CapCut Blue Pill / Karaoke Word Highlight
        if (style == CaptionStyle.CAPCUT_RED_HIGHLIGHT ||
            style == CaptionStyle.CAPCUT_BLUE_BOX ||
            style == CaptionStyle.KARAOKE_HIGHLIGHT
        ) {
            val allWords = lines.flatMap { it.split(" ").filter { w -> w.isNotBlank() } }
            val activeWordGlobalIdx = ((allWords.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            var runningWordIdx = 0
            val pillColor = when (style) {
                CaptionStyle.CAPCUT_RED_HIGHLIGHT -> Color.parseColor("#FF2D55")
                CaptionStyle.CAPCUT_BLUE_BOX -> Color.parseColor("#1E6BFF")
                else -> Color.parseColor("#FFB800")
            }
            val activeTextColor = when (style) {
                CaptionStyle.KARAOKE_HIGHLIGHT -> Color.parseColor("#0D0F14")
                else -> Color.WHITE
            }
            val highlightBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillColor }
            val normalLeftPaint = Paint(textPaint).apply {
                textAlign = Paint.Align.LEFT
                color = Color.WHITE
            }
            val normalStrokePaint = Paint(normalLeftPaint).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 7f
                strokeJoin = Paint.Join.ROUND
                color = Color.argb(215, 0, 0, 0)
                clearShadowLayer()
            }
            val activeLeftPaint = Paint(normalLeftPaint).apply {
                color = activeTextColor
                clearShadowLayer()
            }
            val spaceW = normalLeftPaint.measureText(" ")

            lines.forEachIndexed { lineIdx, line ->
                val lineWords = line.split(" ").filter { it.isNotBlank() }
                val totalLineW = normalLeftPaint.measureText(line)
                var cursorX = (width - totalLineW) / 2f
                val baselineY = startY + lineIdx * lineHeight
                lineWords.forEach { w ->
                    val wWidth = normalLeftPaint.measureText(w)
                    if (runningWordIdx == activeWordGlobalIdx) {
                        canvas.drawRoundRect(
                            RectF(
                                cursorX - 8f * sizeScale,
                                baselineY - 33f * sizeScale,
                                cursorX + wWidth + 8f * sizeScale,
                                baselineY + 11f * sizeScale
                            ),
                            12f * sizeScale, 12f * sizeScale, highlightBg
                        )
                        canvas.drawText(w, cursorX, baselineY, activeLeftPaint)
                    } else {
                        if (style != CaptionStyle.KARAOKE_HIGHLIGHT) {
                            canvas.drawText(w, cursorX, baselineY, normalStrokePaint)
                        }
                        canvas.drawText(w, cursorX, baselineY, normalLeftPaint)
                    }
                    cursorX += wWidth + spaceW
                    runningWordIdx++
                }
            }
            return
        }

        // CapCut Soft Glow Wave (active word glows bright cyan/white, upcoming words softly dimmed)
        if (style == CaptionStyle.CAPCUT_GLOW_WAVE) {
            val allWords = lines.flatMap { it.split(" ").filter { w -> w.isNotBlank() } }
            val activeIdx = ((allWords.size - 1).coerceAtLeast(0) * wordProgress).toInt()
            var runningIdx = 0

            val spokenPaint = Paint(textPaint).apply {
                textAlign = Paint.Align.LEFT
                color = Color.WHITE
                setShadowLayer(6f, 0f, 2f, Color.argb(200, 0, 0, 0))
            }
            val activeGlowPaint = Paint(spokenPaint).apply {
                color = Color.parseColor("#E8FFFF")
                setShadowLayer(16f, 0f, 0f, Color.parseColor("#00E5C4"))
            }
            val upcomingPaint = Paint(spokenPaint).apply {
                color = Color.argb(165, 255, 255, 255)
            }
            val spaceW = spokenPaint.measureText(" ")

            // Soft dark frost backdrop behind lines for readability
            val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(115, 8, 12, 20) }
            canvas.drawRoundRect(RectF(32f, boxTop + 4f, width - 32f, boxBottom - 2f), 16f, 16f, frostPaint)

            lines.forEachIndexed { lineIdx, line ->
                val lineWords = line.split(" ").filter { it.isNotBlank() }
                val totalLineW = spokenPaint.measureText(line)
                var cursorX = (width - totalLineW) / 2f
                val baselineY = startY + lineIdx * lineHeight
                lineWords.forEach { w ->
                    val paintToUse = when {
                        runningIdx == activeIdx -> activeGlowPaint
                        runningIdx < activeIdx -> spokenPaint
                        else -> upcomingPaint
                    }
                    canvas.drawText(w, cursorX, baselineY, paintToUse)
                    cursorX += spokenPaint.measureText(w) + spaceW
                    runningIdx++
                }
            }
            return
        }

        // CapCut Yellow Bold-Italic Stroke
        if (style == CaptionStyle.CAPCUT_YELLOW_STROKE) {
            val strokePaint = Paint(textPaint).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 10f
                strokeJoin = Paint.Join.ROUND
                color = Color.BLACK
                clearShadowLayer()
            }
            lines.forEachIndexed { idx, line ->
                val y = startY + idx * lineHeight
                canvas.drawText(line, width / 2f, y, strokePaint)
                canvas.drawText(line, width / 2f, y, textPaint)
            }
            return
        }

        if (style == CaptionStyle.HORMOZI_IMPACT) {
            val strokePaint = Paint(textPaint).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 9f
                strokeJoin = Paint.Join.ROUND
                color = Color.BLACK
                clearShadowLayer()
            }
            lines.forEachIndexed { idx, line ->
                val y = startY + idx * lineHeight
                canvas.drawText(line, width / 2f, y, strokePaint)
                textPaint.color = if (idx % 2 == 0) Color.WHITE else Color.parseColor("#FFE14D")
                canvas.drawText(line, width / 2f, y, textPaint)
            }
            return
        }

        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, width / 2f, startY + idx * lineHeight, textPaint)
        }
    }

    /**
     * Saves the clip MP4 file into the device's Movies/ClipPulse gallery using MediaStore (zero permissions on API 29+).
     */
    suspend fun saveClipToGallery(clip: GeneratedClip, sourceFile: File): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                if (!sourceFile.exists()) {
                    return@withContext Result.failure(IllegalStateException("Rendered clip file not found."))
                }
                val safeTitle = clip.title.replace(Regex("[^a-zA-Z0-9_\\- ]"), "").trim()
                    .replace(" ", "_").take(40).ifBlank { "ClipPulse_Short" }
                val fileName = "${safeTitle}_${System.currentTimeMillis()}.mp4"

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ClipPulse")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: return@withContext Result.failure(IllegalStateException("Could not create MediaStore entry."))

                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    Result.success("Movies/ClipPulse/$fileName")
                } else {
                    val targetDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: clipsDir
                    if (!targetDir.exists()) targetDir.mkdirs()
                    val dest = File(targetDir, fileName)
                    sourceFile.copyTo(dest, overwrite = true)
                    Result.success(dest.absolutePath)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save clip to gallery", e)
                Result.failure(e)
            }
        }

    /**
     * Directly publishes/shares a clip MP4 to YouTube Shorts, Facebook Reels, TikTok, Instagram Reels,
     * or the Android Share Sheet via FileProvider, attaching the viral Title, Description, Platform
     * Hashtags, and SEO Tags via Intent extras AND copying the formatted Post Kit to the clipboard.
     */
    fun shareClipToSocial(
        clip: GeneratedClip,
        videoFile: File,
        target: SocialTarget,
        publishPackage: SocialPublishPackage? = null,
    ): String {
        val pkg = publishPackage ?: SocialPublishPackage(
            title = clip.title,
            description = clip.openingHook.takeIf { it.isNotBlank() && it != clip.title }.orEmpty(),
            hashtags = clip.hashtags,
            tags = clip.hashtags.map { it.removePrefix("#") },
        )
        val shareCaption = formatPostCopy(pkg, target)
        runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("ClipPulse Post Kit", shareCaption))
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            videoFile
        )

        val baseIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, pkg.title.ifBlank { clip.title })
            putExtra(Intent.EXTRA_TITLE, pkg.title.ifBlank { clip.title })
            putExtra(Intent.EXTRA_TEXT, shareCaption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val candidatePackages = when (target) {
            SocialTarget.YOUTUBE_SHORTS -> listOf("com.google.android.youtube")
            SocialTarget.FACEBOOK_REELS -> listOf("com.facebook.katana", "com.facebook.lite")
            SocialTarget.TIKTOK -> listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")
            SocialTarget.INSTAGRAM_REELS -> listOf("com.instagram.android")
            SocialTarget.SHARE_SHEET -> emptyList()
        }

        val resolvedPackage = candidatePackages.firstOrNull { candidate ->
            val testIntent = Intent(baseIntent).setPackage(candidate)
            context.packageManager.resolveActivity(testIntent, 0) != null
        }

        val launchIntent = if (resolvedPackage != null) {
            Intent(baseIntent).apply {
                setPackage(resolvedPackage)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent.createChooser(baseIntent, "Upload clip to ${target.label}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        context.startActivity(launchIntent)
        return if (resolvedPackage != null) {
            "Opening ${target.label} (title, tags & hashtags copied!)"
        } else if (target == SocialTarget.SHARE_SHEET) {
            "Share sheet opened (title, tags & hashtags copied!)"
        } else {
            "${target.label} app not installed — opened Share Sheet (post kit copied!)"
        }
    }

    companion object {
        /**
         * Formats a complete social post copy (Title, Description, Platform-Specific Hashtags, and SEO Tags)
         * tailored for YouTube Shorts, Facebook Reels, TikTok, or Instagram Reels.
         * Pure Kotlin for direct JVM unit testing.
         */
        fun formatPostCopy(pkg: SocialPublishPackage, target: SocialTarget): String {
            val requiredTag = when (target) {
                SocialTarget.YOUTUBE_SHORTS -> "#Shorts"
                SocialTarget.FACEBOOK_REELS -> "#Reels"
                SocialTarget.INSTAGRAM_REELS -> "#Reels"
                SocialTarget.TIKTOK -> "#fyp"
                SocialTarget.SHARE_SHEET -> null
            }
            val cleanHashtags = linkedSetOf<String>()
            if (requiredTag != null) cleanHashtags.add(requiredTag)
            pkg.hashtags
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .forEach { raw ->
                    val normalized = if (raw.startsWith("#")) raw else "#$raw"
                    if (cleanHashtags.none { it.equals(normalized, ignoreCase = true) }) {
                        cleanHashtags.add(normalized)
                    }
                }
            val cleanTags = pkg.tags
                .map { it.trim().removePrefix("#") }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }

            return buildString {
                if (pkg.title.isNotBlank()) {
                    append(pkg.title.trim())
                }
                if (pkg.description.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append(pkg.description.trim())
                }
                if (cleanHashtags.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append(cleanHashtags.joinToString(" "))
                }
                if (cleanTags.isNotEmpty() && (target == SocialTarget.YOUTUBE_SHORTS || target == SocialTarget.FACEBOOK_REELS)) {
                    if (isNotEmpty()) append("\n\n")
                    append("Tags: ")
                    append(cleanTags.joinToString(", "))
                }
            }.trim()
        }
    }
}

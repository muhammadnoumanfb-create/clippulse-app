package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.example.data.CaptionCue
import com.example.data.GeneratedClip
import com.example.data.IntroTransition
import com.example.data.StudioRenderOptions
import com.example.data.parseCaptionCues
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "HwFaceTrackTranscoder"
private const val EGL_RECORDABLE_ANDROID = 0x3142

data class TranscodeResult(
    val success: Boolean,
    val effectiveStartPtsUs: Long = 0L,
    val renderedDurationUs: Long = 0L,
    val sourceWindowDurationUs: Long = renderedDurationUs,
    val renderedFrames: Int = 0,
    val failureReason: String? = null,
)

/**
 * Pure-Kotlin Surface-mode MediaCodec frame acceptance check.
 * CRITICAL: When MediaCodec decodes directly to a Surface/SurfaceTexture, AOSP allows
 * decoders (Exynos, MediaTek, C2, Emulators) to report BufferInfo.size == 0 on REAL
 * decoded frames because pixel data lives in the GraphicBuffer, not a CPU ByteBuffer.
 * Only an EOS flag with zero bytes should be ignored as a non-frame sentinel.
 */
fun shouldAcceptDecodedSurfaceFrame(
    bufferSize: Int,
    isEndOfStream: Boolean,
    ptsUs: Long,
    targetRenderStartUs: Long,
): Boolean {
    if (isEndOfStream && bufferSize <= 0) return false
    return ptsUs >= targetRenderStartUs - 20_000L
}

/**
 * Pure-Kotlin smoothness quality gate that rejects frozen / slideshow transcodes
 * (e.g., 4 frames across a 15-second clip = 0.26 FPS) so the transcoder automatically
 * retries with software codecs or falls back to lossless real video instead of shipping
 * a laggy still-image clip.
 */
fun isTranscodeMotionSmooth(
    renderedFrames: Int,
    sourceWindowDurationUs: Long,
): Boolean {
    if (renderedFrames < 8) return false
    val durationSec = (sourceWindowDurationUs / 1_000_000.0).coerceAtLeast(1.0)
    val effectiveFps = renderedFrames / durationSec
    return effectiveFps >= 10.0
}

/**
 * Pure-Kotlin helper computing the vertical band [bandBottom..bandTop] (GL bottom-up [0..1])
 * for Blurred Cinema Fit mode, shifted slightly upward (center 0.54) so bottom captions
 * sit cleanly beneath the crisp widescreen video without covering the action!
 */
fun computeBlurCinemaVerticalBand(
    sourceAspect: Float,
    targetAspect: Float,
): Pair<Float, Float> {
    val safeSrc = sourceAspect.coerceAtLeast(0.25f)
    val safeTgt = targetAspect.coerceAtLeast(0.25f)
    if (safeSrc <= safeTgt) return 0f to 1f
    val fitH = (safeTgt / safeSrc).coerceIn(0.28f, 0.94f)
    val centerY = 0.54f
    val bot = (centerY - fitH * 0.5f).coerceIn(0.04f, 1f - fitH)
    val top = (bot + fitH).coerceAtMost(0.98f)
    return bot to top
}

data class FrameMotionFx(
    val zoomBoost: Float = 0f,
    val fadeAlpha: Float = 1f,
    val flashAmount: Float = 0f,
    val shakeX: Float = 0f,
    val shakeY: Float = 0f,
    val slideOffsetY: Float = 0f,
)

/**
 * Pure-Kotlin per-frame Motion & Transition FX evaluator (unit-testable on JVM!):
 * Computes smooth GPU intro/outro fade, hook flash hits, zoom-in punches, slide-up reveals,
 * and micro camera shake envelopes synced to clip timestamps.
 */
fun computeFrameMotionFx(
    elapsedSec: Float,
    durationSec: Float,
    introTransition: IntroTransition,
    zoomPunchesEnabled: Boolean,
    zoomPunchTimesSec: List<Float>,
    cameraShakeEnabled: Boolean,
): FrameMotionFx {
    val t = elapsedSec.coerceAtLeast(0f)
    val safeDur = durationSec.coerceAtLeast(2f)
    var zoomBoost = 0f
    var fadeAlpha = 1f
    var flashAmount = 0f
    var shakeX = 0f
    var shakeY = 0f
    var slideOffsetY = 0f

    // 1. Intro transition envelope (0.0s .. 0.48s)
    when (introTransition) {
        IntroTransition.NONE -> Unit
        IntroTransition.FADE_IN -> {
            val p = (t / 0.45f).coerceIn(0f, 1f)
            fadeAlpha = p * p * (3f - 2f * p)
        }
        IntroTransition.ZOOM_IN_PUNCH -> {
            if (t < 0.45f) {
                val p = (t / 0.45f).coerceIn(0f, 1f)
                val eased = 1f - (1f - p) * (1f - p) * (1f - p)
                zoomBoost += (1f - eased) * 0.16f
                fadeAlpha = (t / 0.14f).coerceIn(0.35f, 1f)
            }
        }
        IntroTransition.FLASH_WHITE -> {
            if (t < 0.30f) {
                val p = (t / 0.30f).coerceIn(0f, 1f)
                flashAmount = (1f - p) * (1f - p) * 0.72f
                zoomBoost += (1f - p) * 0.10f
            }
        }
        IntroTransition.SLIDE_UP -> {
            if (t < 0.42f) {
                val p = (t / 0.42f).coerceIn(0f, 1f)
                val eased = 1f - (1f - p) * (1f - p) * (1f - p)
                slideOffsetY = (1f - eased) * 0.10f
                fadeAlpha = (t / 0.22f).coerceIn(0.25f, 1f)
            }
        }
    }

    // Subtle 0.28s outro polish fade if Fade In was chosen
    if (introTransition == IntroTransition.FADE_IN && safeDur - t < 0.28f) {
        val outP = ((safeDur - t) / 0.28f).coerceIn(0f, 1f)
        fadeAlpha = minOf(fadeAlpha, outP)
    }

    // 2. Dynamic Beat/Emphasis Zoom Punches (+0.09x spring spike over 0.42s)
    if (zoomPunchesEnabled) {
        val effectivePunches = if (zoomPunchTimesSec.isNotEmpty()) {
            zoomPunchTimesSec
        } else {
            // Auto emphasis cadence every ~4.5s starting at 3.5s
            buildList {
                var pt = 3.5f
                while (pt < safeDur - 1.5f && size < 6) {
                    add(pt)
                    pt += 4.5f
                }
            }
        }
        for (punchT in effectivePunches) {
            val dt = t - punchT
            if (dt in 0f..0.42f) {
                val p = dt / 0.42f
                val pulse = sin(PI * p).toFloat() * exp(-dt * 2.2f)
                zoomBoost += pulse * 0.10f
                if (cameraShakeEnabled && dt < 0.22f) {
                    val decay = (1f - dt / 0.22f)
                    shakeX += sin(dt * 75f) * 0.011f * decay
                    shakeY += cos(dt * 62f) * 0.008f * decay
                }
            }
        }
    }

    // 3. Opening impact micro-shake when cameraShakeEnabled
    if (cameraShakeEnabled && t in 0.02f..0.28f) {
        val dt = t - 0.02f
        val decay = (1f - dt / 0.26f).coerceIn(0f, 1f)
        shakeX += sin(dt * 82f) * 0.012f * decay
        shakeY += cos(dt * 68f) * 0.009f * decay
    }

    return FrameMotionFx(
        zoomBoost = zoomBoost.coerceIn(0f, 0.24f),
        fadeAlpha = fadeAlpha.coerceIn(0f, 1f),
        flashAmount = flashAmount.coerceIn(0f, 0.80f),
        shakeX = shakeX.coerceIn(-0.025f, 0.025f),
        shakeY = shakeY.coerceIn(-0.025f, 0.025f),
        slideOffsetY = slideOffsetY.coerceIn(0f, 0.12f),
    )
}

data class NormalizedCropWindow(
    val glLeft: Float,
    val glBottom: Float,
    val glWidth: Float,
    val glHeight: Float,
)

/**
 * Computes the normalized OpenGL crop window (bottom-left origin, [0..1]) that pans and zooms
 * smoothly onto the active speaker (focusX, focusY) with cinema-grade vertical headroom:
 * - On vertical Shorts/Reels (9:16, 4:5), places the speaker's eyes at the upper-third (~35% from top)
 *   so there's natural headroom AND the speaker's face stays cleanly above bottom captions!
 * - Supports full horizontal panning (0.06..0.94) to cleanly track left/right podcast speakers.
 */
fun computeNormalizedFaceCrop(
    displayWidth: Int,
    displayHeight: Int,
    targetWidth: Int,
    targetHeight: Int,
    focusX: Float,
    focusY: Float,
    zoom: Float = 1.0f,
    verticalFaceAnchor: Float? = null,
): NormalizedCropWindow {
    val safeW = displayWidth.coerceAtLeast(2).toFloat()
    val safeH = displayHeight.coerceAtLeast(2).toFloat()
    val targetAspect = targetWidth.toFloat() / targetHeight.coerceAtLeast(1).toFloat()
    val sourceAspect = safeW / safeH
    val clampedZoom = zoom.coerceIn(1.0f, 1.35f)

    var cropW: Float
    var cropH: Float
    if (sourceAspect > targetAspect) {
        cropH = safeH / clampedZoom
        cropW = cropH * targetAspect
    } else {
        cropW = safeW / clampedZoom
        cropH = cropW / targetAspect
    }
    cropW = cropW.coerceIn(2f, safeW)
    cropH = cropH.coerceIn(2f, safeH)

    val normW = (cropW / safeW).coerceIn(0.05f, 1f)
    val normH = (cropH / safeH).coerceIn(0.05f, 1f)

    val cx = focusX.coerceIn(0.06f, 0.94f)
    val cyTop = focusY.coerceIn(0.12f, 0.78f) // 0=top, 1=bottom

    // Upper-third rule for vertical shorts keeps face above bottom captions with natural headroom
    val faceScreenY = verticalFaceAnchor ?: when {
        targetAspect < 0.70f -> 0.35f // 9:16 Reels / Shorts
        targetAspect < 0.90f -> 0.38f // 4:5 Portrait
        else -> 0.43f                 // 1:1 Square
    }

    val left = (cx - normW / 2f).coerceIn(0f, (1f - normW).coerceAtLeast(0f))
    val top = (cyTop - normH * faceScreenY).coerceIn(0f, (1f - normH).coerceAtLeast(0f))
    val glBottom = (1f - (top + normH)).coerceIn(0f, (1f - normH).coerceAtLeast(0f))

    return NormalizedCropWindow(
        glLeft = left,
        glBottom = glBottom,
        glWidth = normW,
        glHeight = normH,
    )
}

/**
 * Computes smart adaptive framing zoom based on detected face size in the source frame:
 * - Wide shot (small face): punches in gently (1.12x–1.20x) so the speaker fills the 9:16 screen
 * - Medium shot: subtle energetic breath (1.04x–1.08x)
 * - Tight close-up (large face): stays near 1.00x so the speaker's head/chin is never cropped
 */
fun computeAdaptiveFramingZoom(
    faceScale: Float,
    progress: Float,
    faceTrackingEnabled: Boolean,
): Float {
    if (!faceTrackingEnabled) return 1.0f
    val clampedScale = faceScale.coerceIn(0.06f, 0.55f)
    val baseZoom = when {
        clampedScale < 0.13f -> 1.15f
        clampedScale < 0.21f -> 1.06f
        clampedScale < 0.28f -> 1.02f
        else -> 1.00f
    }
    val subtleMotion = if (clampedScale < 0.26f) 0.04f * progress.coerceIn(0f, 1f) else 0f
    return (baseZoom + subtleMotion).coerceIn(1.0f, 1.24f)
}

/**
 * True hardware-accelerated GPU video transcoder:
 * MediaExtractor -> Hardware MediaCodec Decoder -> SurfaceTexture (OES) -> OpenGL ES 2.0 Shader
 * (per-frame smooth face-tracked cropping + color grading + crisp overlay captions/hook)
 * -> Hardware MediaCodec Encoder -> MediaMuxer.
 *
 * Delivers silky-smooth native 30 FPS (or 24 FPS) playback with zero slideshow stuttering.
 */
class HardwareFaceTrackTranscoder {

    suspend fun transcodeVideoOnly(
        rawSourceFile: File?,
        tempVideoOutFile: File,
        outWidth: Int,
        outHeight: Int,
        clip: GeneratedClip,
        motionTrack: FaceMotionTrack?,
        renderOptions: StudioRenderOptions,
        trimLeadInUs: Long = 0L,
        preferSoftwareCodecs: Boolean = false,
        useLightweightShader: Boolean = renderOptions.lowEndDeviceMode,
        sourceContext: Context? = null,
        sourceUri: Uri? = null,
        seekStartUs: Long = 0L,
        overlayRenderer: (
            canvas: Canvas,
            width: Int,
            height: Int,
            clip: GeneratedClip,
            cues: List<CaptionCue>,
            elapsedSec: Float,
            watermarkText: String?,
        ) -> Unit,
        onProgress: (Float) -> Unit = {},
    ): TranscodeResult {
        val dynamicTimeoutMs = (clip.durationSec.coerceIn(5L, 180L) * 3_500L).coerceIn(105_000L, 220_000L)
        return withTimeoutOrNull(dynamicTimeoutMs) {
            withContext(Dispatchers.IO) {
                val hasFile = rawSourceFile != null && rawSourceFile.exists()
                val hasUri = sourceContext != null && sourceUri != null
                if (!hasFile && !hasUri) {
                    return@withContext TranscodeResult(false, failureReason = "Raw source video missing")
                }

            val extractor = MediaExtractor()
            var decoder: MediaCodec? = null
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var decoderSurface: Surface? = null
            var surfaceTexture: SurfaceTexture? = null
            var eglHelper: EglRenderSession? = null
            var overlayBitmap: Bitmap? = null
            var frameThread: HandlerThread? = null

            try {
                if (hasFile) {
                    extractor.setDataSource(rawSourceFile!!.absolutePath)
                } else {
                    extractor.setDataSource(sourceContext!!, sourceUri!!, null)
                }
                var videoTrackIdx = -1
                var inputFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) {
                        videoTrackIdx = i
                        inputFormat = fmt
                        break
                    }
                }
                if (videoTrackIdx < 0 || inputFormat == null) {
                    return@withContext TranscodeResult(false, failureReason = "No video track found")
                }

                extractor.selectTrack(videoTrackIdx)
                val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)
                    ?: return@withContext TranscodeResult(false, failureReason = "Missing video MIME")
                val rawW = inputFormat.getInteger(MediaFormat.KEY_WIDTH).coerceAtLeast(2)
                val rawH = inputFormat.getInteger(MediaFormat.KEY_HEIGHT).coerceAtLeast(2)
                val rotation = if (inputFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                    runCatching { inputFormat.getInteger(MediaFormat.KEY_ROTATION) }.getOrDefault(0)
                } else 0
                val displayW = if (rotation == 90 || rotation == 270) rawH else rawW
                val displayH = if (rotation == 90 || rotation == 270) rawW else rawH

                val sourceDurationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    runCatching { inputFormat.getLong(MediaFormat.KEY_DURATION) }
                        .getOrDefault(clip.durationSec.coerceIn(5L, 180L) * 1_000_000L)
                        .coerceAtLeast(1_000_000L)
                } else {
                    (clip.durationSec.coerceIn(5L, 180L) * 1_000_000L) + trimLeadInUs.coerceAtLeast(0L) + seekStartUs.coerceAtLeast(0L)
                }

                // For direct-URI transcoding (e.g. WebM/VP9/AV1/MKV), seek straight to previous IDR keyframe
                val safeLeadInUs: Long
                val availableAfterLeadInUs: Long
                if (!hasFile && seekStartUs > 0L) {
                    val clampedSeekUs = seekStartUs.coerceIn(0L, (sourceDurationUs - 2_000_000L).coerceAtLeast(0L))
                    extractor.seekTo(clampedSeekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val syncedPtsUs = extractor.sampleTime.coerceAtLeast(0L)
                    safeLeadInUs = (clampedSeekUs - syncedPtsUs).coerceIn(0L, 12_000_000L)
                    availableAfterLeadInUs = (sourceDurationUs - clampedSeekUs).coerceAtLeast(1_000_000L)
                } else {
                    safeLeadInUs = trimLeadInUs.coerceIn(0L, (sourceDurationUs - 1_500_000L).coerceAtLeast(0L))
                    availableAfterLeadInUs = (sourceDurationUs - safeLeadInUs).coerceAtLeast(1_000_000L)
                }
                val maxDurationUs = minOf(availableAfterLeadInUs, clip.durationSec.coerceIn(5L, 180L) * 1_000_000L)
                    .coerceAtLeast(1_000_000L)

                val sourceFps = readFrameRateSafely(inputFormat)
                val targetFps = renderOptions.effectiveFpsOption.fps.coerceIn(24, 60)
                val speedMult = renderOptions.clipSpeed.multiplier.coerceIn(1.0f, 1.5f)
                val sourceAspect = displayW.toFloat() / displayH.coerceAtLeast(1).toFloat()
                val targetAspect = outWidth.toFloat() / outHeight.coerceAtLeast(1).toFloat()
                // ZERO-DROP VFR PASSTHROUGH: if source is <= targetFps + 5 (e.g. 24/25/29.97/30fps VFR phone video),
                // render EVERY decoded frame so VFR jitter never halves a 30fps video to 15fps!
                // Only decimate cleanly via a phase-locked accumulator when source FPS exceeds target (e.g. 60->30).
                val shouldDecimateFps = sourceFps > targetFps + 5
                val targetFrameIntervalUs = 1_000_000L / targetFps
                val encBitrate = renderOptions.effectiveExportQuality.resolveBitrate(
                    targetFps = targetFps,
                    lowEndDeviceMode = renderOptions.lowEndDeviceMode,
                )

                // 1. Configure HD H.264 Encoder (Hardware by default, or rock-solid Software AVC on retry)
                val encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outHeight).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, encBitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, minOf(sourceFps, targetFps).coerceIn(24, 60))
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (renderOptions.lowEndDeviceMode) 1 else 2)
                }
                encoder = createVideoEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, preferSoftwareCodecs)
                encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val encoderInputSurface = encoder.createInputSurface()
                encoder.start()

                // 2. Initialize EGL14 + OpenGL ES 2.0 Shaders on this dedicated IO thread
                eglHelper = EglRenderSession(
                    encoderSurface = encoderInputSurface,
                    width = outWidth,
                    height = outHeight,
                    useLightweightShader = useLightweightShader,
                )
                eglHelper.makeCurrent()

                // 3. Attach SurfaceTexture to Decoder with dedicated HandlerThread callback
                frameThread = HandlerThread("ClipPulseFrameSync").apply { start() }
                val frameSyncLock = Object()
                var frameAvailable = false

                surfaceTexture = SurfaceTexture(eglHelper.oesTextureId).apply {
                    setDefaultBufferSize(rawW, rawH)
                    setOnFrameAvailableListener(
                        {
                            synchronized(frameSyncLock) {
                                frameAvailable = true
                                frameSyncLock.notifyAll()
                            }
                        },
                        Handler(frameThread.looper)
                    )
                }
                decoderSurface = Surface(surfaceTexture)

                // 4. Configure Video Decoder (Hardware by default, or Software C2/OMX decoder on retry)
                decoder = createVideoDecoder(inputMime, preferSoftwareCodecs)
                decoder.configure(inputFormat, decoderSurface, null, 0)
                decoder.start()

                if (tempVideoOutFile.exists()) tempVideoOutFile.delete()
                muxer = MediaMuxer(tempVideoOutFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var muxerTrackIdx = -1
                var muxerStarted = false

                val decBufInfo = MediaCodec.BufferInfo()
                val encBufInfo = MediaCodec.BufferInfo()
                val cues = parseCaptionCues(clip.captionText, clip.durationSec)
                val userManualOffsetX = if (motionTrack != null && motionTrack.points.isNotEmpty()) {
                    (clip.faceCenterX.toFloat() - motionTrack.avgCenterX.toFloat()).coerceIn(-0.35f, 0.35f)
                } else 0f

                val stMatrix = FloatArray(16)
                overlayBitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
                val overlayCanvas = Canvas(overlayBitmap)
                var lastOverlayKey = ""
                var hasOverlayTexture = false

                val activeEncoder = encoder
                val activeMuxer = muxer
                var lastWrittenEncPtsUs = -1L

                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) {
                        runCatching { activeEncoder.signalEndOfInputStream() }
                    }
                    var emptyPolls = 0
                    val maxEmptyPolls = if (endOfStream) 90 else 4
                    val maxIters = if (endOfStream) 400 else 32
                    var iter = 0
                    while (iter < maxIters) {
                        iter++
                        val outIdx = activeEncoder.dequeueOutputBuffer(encBufInfo, if (endOfStream) 10_000L else 0L)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!endOfStream) break
                                emptyPolls++
                                if (emptyPolls >= maxEmptyPolls) break
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (!muxerStarted) {
                                    muxerTrackIdx = activeMuxer.addTrack(activeEncoder.outputFormat)
                                    activeMuxer.start()
                                    muxerStarted = true
                                }
                            }
                            outIdx >= 0 -> {
                                emptyPolls = 0
                                val encoded = activeEncoder.getOutputBuffer(outIdx)
                                if (encoded != null && encBufInfo.size > 0 && muxerStarted) {
                                    if ((encBufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                        encoded.position(encBufInfo.offset)
                                        encoded.limit(encBufInfo.offset + encBufInfo.size)
                                        val safePts = if (encBufInfo.presentationTimeUs <= lastWrittenEncPtsUs) {
                                            lastWrittenEncPtsUs + 1_000L
                                        } else {
                                            encBufInfo.presentationTimeUs
                                        }
                                        encBufInfo.presentationTimeUs = safePts
                                        lastWrittenEncPtsUs = safePts
                                        activeMuxer.writeSampleData(muxerTrackIdx, encoded, encBufInfo)
                                    }
                                }
                                activeEncoder.releaseOutputBuffer(outIdx, false)
                                if ((encBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                            }
                            else -> {
                                emptyPolls++
                                if (emptyPolls >= maxEmptyPolls) break
                            }
                        }
                    }
                }

                var inputDone = false
                var outputDone = false
                var firstInputPtsUs = -1L
                var firstRenderedPtsUs = -1L
                var lastRenderedRelPtsUs = -1L
                var nextTargetRelPtsUs = 0L
                var renderedFrames = 0
                var lastReportedPct = -1
                val startWallMs = System.currentTimeMillis()
                val wallBudgetMs = (dynamicTimeoutMs - 8_000L).coerceAtLeast(80_000L)
                var idleSpinCount = 0

                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (System.currentTimeMillis() - startWallMs > wallBudgetMs) {
                        Log.w(TAG, "Hardware transcode reached ${wallBudgetMs / 1000L}s budget after $renderedFrames frames; finalizing cleanly")
                        break
                    }

                    // Feed compressed input packets into hardware decoder starting from opening IDR keyframe
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                val sampleTimeUs = extractor.sampleTime
                                if (firstInputPtsUs < 0L && sampleSize > 0 && sampleTimeUs >= 0L) {
                                    firstInputPtsUs = sampleTimeUs
                                }
                                val inputCutoffUs = (if (firstInputPtsUs >= 0L) firstInputPtsUs else 0L) +
                                    safeLeadInUs + maxDurationUs + 500_000L
                                if (sampleSize < 0 || sampleTimeUs > inputCutoffUs) {
                                    decoder.queueInputBuffer(
                                        inIdx,
                                        0,
                                        0,
                                        0L,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    inputDone = true
                                } else {
                                    decoder.queueInputBuffer(
                                        inIdx,
                                        0,
                                        sampleSize,
                                        sampleTimeUs.coerceAtLeast(0L),
                                        extractor.sampleFlags
                                    )
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    // Pull decoded frames -> GPU render -> encoder
                    val outIdx = decoder.dequeueOutputBuffer(decBufInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            idleSpinCount++
                            if (inputDone && idleSpinCount > 250) {
                                outputDone = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                        outIdx >= 0 -> {
                            idleSpinCount = 0
                            val isEos = (decBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            val ptsUs = decBufInfo.presentationTimeUs
                            val baseInputOriginUs = if (firstInputPtsUs >= 0L) firstInputPtsUs else 0L
                            val targetRenderStartUs = baseInputOriginUs + safeLeadInUs

                            // Decode lead-in frames from the opening IDR keyframe cleanly, but only render once >= targetRenderStartUs!
                            // CRITICAL: Surface-mode MediaCodec decoders may legitimately report BufferInfo.size == 0 on valid frames!
                            val pastLeadIn = shouldAcceptDecodedSurfaceFrame(
                                bufferSize = decBufInfo.size,
                                isEndOfStream = isEos,
                                ptsUs = ptsUs,
                                targetRenderStartUs = targetRenderStartUs,
                            )
                            if (firstRenderedPtsUs < 0L && pastLeadIn) {
                                firstRenderedPtsUs = ptsUs
                            }
                            val rawRelPtsUs = if (firstRenderedPtsUs >= 0L) {
                                (ptsUs - firstRenderedPtsUs).coerceAtLeast(0L)
                            } else -1L
                            val relPtsUs = if (
                                renderedFrames > 0 &&
                                rawRelPtsUs == 0L &&
                                ptsUs == 0L &&
                                lastRenderedRelPtsUs >= 0L
                            ) {
                                // Guard against containers with missing/zero frame timestamps
                                lastRenderedRelPtsUs + (1_000_000L / sourceFps.coerceIn(15, 60))
                            } else {
                                rawRelPtsUs
                            }

                            val passesFpsGate = if (!shouldDecimateFps || renderedFrames == 0) {
                                // Zero-drop VFR passthrough: accept every monotonic frame!
                                relPtsUs > lastRenderedRelPtsUs || renderedFrames == 0
                            } else {
                                // Phase-locked decimation for 60fps -> 30fps without uneven judder
                                relPtsUs >= nextTargetRelPtsUs - 4_000L
                            }
                            val shouldRender = pastLeadIn &&
                                relPtsUs in 0L..maxDurationUs &&
                                passesFpsGate

                            if (shouldRender) {
                                synchronized(frameSyncLock) { frameAvailable = false }
                            }
                            decoder.releaseOutputBuffer(outIdx, shouldRender)

                            if (shouldRender) {
                                var gotFrame = false
                                synchronized(frameSyncLock) {
                                    if (!frameAvailable) {
                                        frameSyncLock.wait(600L)
                                    }
                                    gotFrame = frameAvailable
                                    frameAvailable = false
                                }

                                if (gotFrame) {
                                    surfaceTexture.updateTexImage()
                                    surfaceTexture.getTransformMatrix(stMatrix)

                                    val elapsedSec = relPtsUs / 1_000_000f
                                    val clipDurSecFloat = (maxDurationUs / 1_000_000f).coerceAtLeast(1f)
                                    val progress = (relPtsUs.toFloat() / maxDurationUs.toFloat()).coerceIn(0f, 1f)

                                    // Evaluate per-frame Motion FX (intro transitions, beat zoom punches, impact shake)
                                    val motionFx = computeFrameMotionFx(
                                        elapsedSec = elapsedSec,
                                        durationSec = clipDurSecFloat,
                                        introTransition = renderOptions.introTransition,
                                        zoomPunchesEnabled = renderOptions.zoomPunchesEnabled,
                                        zoomPunchTimesSec = renderOptions.zoomPunchTimesSec,
                                        cameraShakeEnabled = renderOptions.cameraShakeEnabled,
                                    )

                                    // Compute butter-smooth per-frame dynamic face-tracked framing using selected MotionPanMode
                                    val frameSample = if (renderOptions.motionPanMode == com.example.data.MotionPanMode.LOCKED_CENTER) {
                                        FaceFrameSample(
                                            centerX = clip.faceCenterX.toFloat().coerceIn(0.06f, 0.94f),
                                            centerY = clip.faceCenterY.toFloat().coerceIn(0.12f, 0.78f),
                                            faceScale = 0.20f,
                                        )
                                    } else if (clip.faceTrackingEnabled && motionTrack != null && motionTrack.points.isNotEmpty()) {
                                        val s = motionTrack.sampleFrameAt(
                                            elapsedSec = elapsedSec,
                                            fallbackX = clip.faceCenterX.toFloat(),
                                            fallbackY = clip.faceCenterY.toFloat(),
                                            panMode = renderOptions.motionPanMode,
                                        )
                                        s.copy(centerX = (s.centerX + userManualOffsetX).coerceIn(0.06f, 0.94f))
                                    } else if (clip.faceTrackingEnabled) {
                                        FaceFrameSample(
                                            centerX = clip.faceCenterX.toFloat().coerceIn(0.06f, 0.94f),
                                            centerY = clip.faceCenterY.toFloat().coerceIn(0.12f, 0.78f),
                                            faceScale = 0.18f,
                                        )
                                    } else {
                                        FaceFrameSample(0.5f, 0.44f, 0.25f)
                                    }

                                    val baseZoom = when {
                                        renderOptions.manualZoomOverride != null ->
                                            renderOptions.manualZoomOverride.coerceIn(1.0f, 1.35f)
                                        !renderOptions.autoZoomEnabled -> 1.0f
                                        else -> computeAdaptiveFramingZoom(
                                            faceScale = frameSample.faceScale,
                                            progress = progress,
                                            faceTrackingEnabled = clip.faceTrackingEnabled,
                                        )
                                    }
                                    val dynamicZoom = (baseZoom + motionFx.zoomBoost).coerceIn(1.0f, 1.35f)
                                    val crop = computeNormalizedFaceCrop(
                                        displayWidth = displayW,
                                        displayHeight = displayH,
                                        targetWidth = outWidth,
                                        targetHeight = outHeight,
                                        focusX = (frameSample.centerX + motionFx.shakeX).coerceIn(0.06f, 0.94f),
                                        focusY = (frameSample.centerY + motionFx.shakeY + motionFx.slideOffsetY).coerceIn(0.12f, 0.78f),
                                        zoom = dynamicZoom,
                                        verticalFaceAnchor = renderOptions.verticalHeadroom,
                                    )

                                    // Re-upload caption/hook overlay texture ONLY when caption/word/hook state changes
                                    val overlayKey = buildOverlayStateKey(
                                        clip = clip,
                                        cues = cues,
                                        elapsedSec = elapsedSec,
                                        renderOptions = renderOptions,
                                    )
                                    if (overlayKey != lastOverlayKey) {
                                        lastOverlayKey = overlayKey
                                        overlayCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                        overlayRenderer(
                                            overlayCanvas,
                                            outWidth,
                                            outHeight,
                                            clip,
                                            cues,
                                            elapsedSec,
                                            renderOptions.watermarkText,
                                        )
                                        eglHelper.uploadOverlayBitmap(overlayBitmap)
                                        hasOverlayTexture = true
                                    }

                                    eglHelper.drawFrame(
                                        stMatrix = stMatrix,
                                        crop = crop,
                                        layoutMode = renderOptions.framingLayout.shaderMode,
                                        sourceAspect = sourceAspect,
                                        targetAspect = targetAspect,
                                        filterMode = renderOptions.filterPreset.shaderMode,
                                        vignetteEnabled = renderOptions.cinematicVignette,
                                        showProgressBar = renderOptions.showProgressBar,
                                        fadeAlpha = motionFx.fadeAlpha,
                                        flashAmount = motionFx.flashAmount,
                                        progress = progress,
                                        drawOverlay = hasOverlayTexture,
                                    )
                                    val scaledOutPtsUs = (relPtsUs.toDouble() / speedMult.toDouble()).toLong().coerceAtLeast(0L)
                                    eglHelper.setPresentationTime(scaledOutPtsUs * 1_000L)
                                    eglHelper.swapBuffers()

                                    drainEncoder(false)
                                    lastRenderedRelPtsUs = relPtsUs
                                    if (shouldDecimateFps) {
                                        nextTargetRelPtsUs = if (renderedFrames == 0) {
                                            targetFrameIntervalUs
                                        } else {
                                            maxOf(nextTargetRelPtsUs + targetFrameIntervalUs, relPtsUs + (targetFrameIntervalUs / 2L))
                                        }
                                    }
                                    renderedFrames++

                                    val pctInt = (progress * 88f).toInt()
                                    if (pctInt >= lastReportedPct + 3) {
                                        lastReportedPct = pctInt
                                        onProgress((progress * 0.88f).coerceIn(0f, 0.88f))
                                    }
                                }
                            }

                            if (isEos || (firstRenderedPtsUs >= 0L && relPtsUs > maxDurationUs)) {
                                outputDone = true
                            }
                        }
                    }
                }

                drainEncoder(true)
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }

                val sourceWindowDurUs = (lastRenderedRelPtsUs.coerceAtLeast(0L) + (1_000_000L / targetFps))
                    .coerceAtMost(maxDurationUs)
                val finalDurationUs = ((lastRenderedRelPtsUs.coerceAtLeast(0L).toDouble() / speedMult.toDouble()).toLong() +
                    (1_000_000L / targetFps)).coerceAtLeast(500_000L)
                val smoothEnough = isTranscodeMotionSmooth(renderedFrames, sourceWindowDurUs)
                val fileValid = tempVideoOutFile.exists() && tempVideoOutFile.length() > 2048L
                val ok = smoothEnough && fileValid
                val failWhy = when {
                    ok -> null
                    !fileValid -> "Empty video output file"
                    else -> "Low motion frame count ($renderedFrames frames over ${sourceWindowDurUs / 1000L}ms)"
                }
                if (!ok) {
                    Log.w(TAG, "GPU transcode rejected ($failWhy); will retry or keep lossless video")
                    runCatching { tempVideoOutFile.delete() }
                } else {
                    Log.i(
                        TAG,
                        "GPU transcode complete (sw=$preferSoftwareCodecs): $renderedFrames frames @ ${targetFps}fps (${speedMult}x, layout=${renderOptions.framingLayout.name}), " +
                            "effectiveStartPtsUs=${firstRenderedPtsUs.coerceAtLeast(0L)}, outDurMs=${finalDurationUs / 1000L}, srcDurMs=${sourceWindowDurUs / 1000L}"
                    )
                }
                TranscodeResult(
                    success = ok,
                    effectiveStartPtsUs = firstRenderedPtsUs.coerceAtLeast(0L),
                    renderedDurationUs = finalDurationUs,
                    sourceWindowDurationUs = sourceWindowDurUs,
                    renderedFrames = renderedFrames,
                    failureReason = failWhy,
                )
            } catch (e: CancellationException) {
                runCatching { tempVideoOutFile.delete() }
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "GPU transcode (sw=$preferSoftwareCodecs) failed: ${t.message}", t)
                runCatching { tempVideoOutFile.delete() }
                TranscodeResult(false, failureReason = t.message ?: t.javaClass.simpleName)
            } finally {
                overlayBitmap?.recycle()
                runCatching { decoder?.stop() }
                runCatching { decoder?.release() }
                runCatching { decoderSurface?.release() }
                runCatching { surfaceTexture?.release() }
                runCatching { frameThread?.quitSafely() }
                runCatching { eglHelper?.release() }
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                runCatching { muxer?.release() }
                runCatching { extractor.release() }
            }
        }
        } ?: TranscodeResult(false, failureReason = "GPU transcode timed out")
    }

    private fun readFrameRateSafely(format: MediaFormat): Int {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return 30
        val asInt = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
        if (asInt != null && asInt > 0) return asInt.coerceIn(15, 120)
        val asFloat = runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE).roundToInt() }.getOrNull()
        if (asFloat != null && asFloat > 0) return asFloat.coerceIn(15, 120)
        return 30
    }

    private fun isSoftwareCodecInfo(info: MediaCodecInfo): Boolean {
        val lower = info.name.lowercase()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (info.isSoftwareOnly || !info.isHardwareAccelerated) return true
        }
        return lower.startsWith("c2.android.") ||
            lower.startsWith("omx.google.") ||
            lower.contains(".sw.")
    }

    private fun createVideoDecoder(mime: String, preferSoftware: Boolean): MediaCodec {
        if (preferSoftware) {
            val swName = runCatching {
                MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { info ->
                    !info.isEncoder &&
                        isSoftwareCodecInfo(info) &&
                        info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                }?.name
            }.getOrNull()
            if (!swName.isNullOrBlank()) {
                Log.i(TAG, "Using software video decoder: $swName for $mime")
                return MediaCodec.createByCodecName(swName)
            }
        }
        return MediaCodec.createDecoderByType(mime)
    }

    private fun createVideoEncoder(mime: String, preferSoftware: Boolean): MediaCodec {
        if (preferSoftware) {
            val swName = runCatching {
                MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { info ->
                    info.isEncoder &&
                        isSoftwareCodecInfo(info) &&
                        info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                        runCatching {
                            info.getCapabilitiesForType(mime).colorFormats
                                .contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        }.getOrDefault(false)
                }?.name
            }.getOrNull()
            if (!swName.isNullOrBlank()) {
                Log.i(TAG, "Using software video encoder: $swName for $mime")
                return MediaCodec.createByCodecName(swName)
            }
        }
        return MediaCodec.createEncoderByType(mime)
    }

    private fun buildOverlayStateKey(
        clip: GeneratedClip,
        cues: List<CaptionCue>,
        elapsedSec: Float,
        renderOptions: StudioRenderOptions,
    ): String {
        // Progress bar is now rendered directly in the GPU shader (zero CPU/texture cost!),
        // so we ONLY re-render the overlay bitmap when caption/word/hook visibility actually changes!
        val showHook = renderOptions.showHookBanner && clip.openingHook.isNotBlank() && elapsedSec <= 3.2f
        val wm = renderOptions.watermarkText.orEmpty()
        val posSize = "${renderOptions.captionPosition.name}:${renderOptions.captionSize.name}"
        if (!clip.captionsEnabled) {
            return "h:$showHook|c:off|w:$wm|$posSize"
        }
        val activeIdx = cues.indexOfLast { elapsedSec >= it.startSec }.let { if (it < 0) 0 else it }
        val activeCue = cues.getOrNull(activeIdx)
        val nextStart = cues.getOrNull(activeIdx + 1)?.startSec ?: clip.durationSec.toFloat()
        val cueSpan = (nextStart - (activeCue?.startSec ?: 0f)).coerceAtLeast(0.8f)
        val wordProgress = ((elapsedSec - (activeCue?.startSec ?: 0f)) / cueSpan).coerceIn(0f, 1f)
        val wordBucket = if (clip.resolvedCaptionStyle.isWordSynced) {
            val words = activeCue?.text?.split(Regex("\\s+"))?.filter { it.isNotBlank() }?.size ?: 1
            ((words - 1).coerceAtLeast(0) * wordProgress).toInt()
        } else {
            0
        }
        return "h:$showHook|c:$activeIdx|wb:$wordBucket|w:$wm|$posSize"
    }

    companion object {
        internal const val VIDEO_VERTEX_SHADER = """
            precision mediump float;
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            uniform mat4 uSTMatrix;
            uniform vec2 uCropOrigin;
            uniform vec2 uCropSize;
            varying vec2 vTextureCoord;
            varying float vScreenX;
            varying float vScreenY;
            void main() {
                gl_Position = aPosition;
                vec2 cropped = uCropOrigin + aTextureCoord * uCropSize;
                vTextureCoord = (uSTMatrix * vec4(cropped, 0.0, 1.0)).xy;
                vScreenX = aTextureCoord.x;
                vScreenY = aTextureCoord.y;
            }
        """

        internal const val VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            varying float vScreenX;
            varying float vScreenY;
            uniform samplerExternalOES sTexture;
            uniform mat4 uSTMatrix;
            uniform vec2 uCropOrigin;
            uniform vec2 uCropSize;
            uniform int uLayoutMode;
            uniform float uSourceAspect;
            uniform float uTargetAspect;
            uniform int uFilterMode;
            uniform int uVignetteEnabled;
            uniform int uShowProgressBar;
            uniform float uFadeAlpha;
            uniform float uFlashAmount;
            uniform float uProgress;

            vec2 mapST(vec2 uv) {
                vec2 c = clamp(uv, vec2(0.002), vec2(0.998));
                return (uSTMatrix * vec4(c, 0.0, 1.0)).xy;
            }

            vec3 sampleBlurBg(vec2 baseUv) {
                vec2 d = vec2(0.022, 0.028);
                vec3 acc = texture2D(sTexture, mapST(baseUv)).rgb * 0.20;
                acc += texture2D(sTexture, mapST(baseUv + vec2( d.x,  0.0))).rgb * 0.12;
                acc += texture2D(sTexture, mapST(baseUv + vec2(-d.x,  0.0))).rgb * 0.12;
                acc += texture2D(sTexture, mapST(baseUv + vec2( 0.0,  d.y))).rgb * 0.12;
                acc += texture2D(sTexture, mapST(baseUv + vec2( 0.0, -d.y))).rgb * 0.12;
                acc += texture2D(sTexture, mapST(baseUv + vec2( d.x,  d.y))).rgb * 0.08;
                acc += texture2D(sTexture, mapST(baseUv + vec2(-d.x,  d.y))).rgb * 0.08;
                acc += texture2D(sTexture, mapST(baseUv + vec2( d.x, -d.y))).rgb * 0.08;
                acc += texture2D(sTexture, mapST(baseUv + vec2(-d.x, -d.y))).rgb * 0.08;
                return acc * 0.48;
            }

            void main() {
                vec3 rgb;
                if (uLayoutMode == 1 && uSourceAspect > uTargetAspect) {
                    float fitH = clamp(uTargetAspect / max(uSourceAspect, 0.25), 0.28, 0.94);
                    float bandBot = clamp(0.54 - fitH * 0.5, 0.04, 1.0 - fitH);
                    float bandTop = min(bandBot + fitH, 0.98);
                    if (vScreenY >= bandBot && vScreenY <= bandTop) {
                        float localY = (vScreenY - bandBot) / max(fitH, 0.01);
                        rgb = texture2D(sTexture, mapST(vec2(vScreenX, localY))).rgb;
                        if (abs(vScreenY - bandBot) < 0.0024 || abs(vScreenY - bandTop) < 0.0024) {
                            rgb = mix(rgb, vec3(1.0, 1.0, 1.0), 0.28);
                        }
                    } else {
                        vec2 bgUv = uCropOrigin + vec2(vScreenX, vScreenY) * uCropSize;
                        rgb = sampleBlurBg(bgUv);
                    }
                } else if (uLayoutMode == 2) {
                    if (abs(vScreenY - 0.5) < 0.004) {
                        rgb = mix(vec3(1.0, 0.34, 0.42), vec3(0.18, 0.92, 0.86), vScreenX);
                    } else {
                        float panelAspect = uTargetAspect * 2.0;
                        float hNorm = 0.92;
                        float wNorm = clamp(hNorm * (panelAspect / max(uSourceAspect, 0.25)), 0.36, 0.62);
                        float leftStart = 0.02;
                        float rightStart = max(0.0, 1.0 - wNorm - 0.02);
                        if (vScreenY > 0.5) {
                            float localY = (vScreenY - 0.504) / 0.496;
                            vec2 uv = vec2(leftStart + vScreenX * wNorm, 0.04 + localY * hNorm);
                            rgb = texture2D(sTexture, mapST(uv)).rgb;
                        } else {
                            float localY = vScreenY / 0.496;
                            vec2 uv = vec2(rightStart + vScreenX * wNorm, 0.04 + localY * hNorm);
                            rgb = texture2D(sTexture, mapST(uv)).rgb;
                        }
                    }
                } else {
                    rgb = texture2D(sTexture, vTextureCoord).rgb;
                }

                if (uFilterMode == 1) {
                    rgb = (rgb - 0.5) * 1.14 + 0.5;
                    rgb.r = min(1.0, rgb.r * 1.08);
                    rgb.g = rgb.g * 1.01;
                    rgb.b = min(1.0, rgb.b * 0.96 + (1.0 - rgb.r) * 0.08);
                } else if (uFilterMode == 2) {
                    float luma = dot(rgb, vec3(0.299, 0.587, 0.114));
                    rgb = mix(vec3(luma), rgb, 1.32);
                    rgb = (rgb - 0.5) * 1.10 + 0.52;
                } else if (uFilterMode == 3) {
                    rgb.r = min(1.0, rgb.r * 1.12 + 0.03);
                    rgb.g = min(1.0, rgb.g * 1.04 + 0.01);
                    rgb.b = rgb.b * 0.88;
                } else if (uFilterMode == 4) {
                    float g = dot(rgb, vec3(0.299, 0.587, 0.114));
                    g = clamp((g - 0.5) * 1.28 + 0.5, 0.0, 1.0);
                    rgb = vec3(g);
                }
                if (uVignetteEnabled == 1) {
                    float vig = smoothstep(0.0, 0.42, vScreenY);
                    rgb = mix(rgb * 0.42, rgb, vig);
                }
                rgb = mix(rgb, vec3(1.0), clamp(uFlashAmount, 0.0, 0.85));
                rgb = rgb * clamp(uFadeAlpha, 0.0, 1.0);
                if (uShowProgressBar == 1 && vScreenY < 0.0085) {
                    vec3 barBg = mix(rgb, vec3(0.12, 0.14, 0.18), 0.72);
                    vec3 barFg = mix(vec3(1.0, 0.34, 0.42), vec3(0.18, 0.92, 0.86), vScreenX);
                    rgb = (vScreenX <= uProgress) ? barFg : barBg;
                }
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
            }
        """

        internal const val SIMPLE_VIDEO_VERTEX_SHADER = """
            precision mediump float;
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            uniform mat4 uSTMatrix;
            uniform vec2 uCropOrigin;
            uniform vec2 uCropSize;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vec2 cropped = uCropOrigin + aTextureCoord * uCropSize;
                vTextureCoord = (uSTMatrix * vec4(cropped, 0.0, 1.0)).xy;
            }
        """

        internal const val SIMPLE_VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTextureCoord);
            }
        """

        internal const val OVERLAY_VERTEX_SHADER = """
            precision mediump float;
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = vec2(aTextureCoord.x, 1.0 - aTextureCoord.y);
            }
        """

        internal const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTextureCoord);
            }
        """
    }
}

/**
 * Self-contained EGL14 + OpenGL ES 2.0 session rendering External OES video frames with
 * face-tracked UV cropping, GPU color-grading filters, subtle readability vignette,
 * and alpha-blended 2D caption/hook overlays directly onto the MediaCodec encoder Surface.
 */
private class EglRenderSession(
    encoderSurface: Surface,
    private val width: Int,
    private val height: Int,
    useLightweightShader: Boolean = false,
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    val oesTextureId: Int
    private val overlayTextureId: Int

    private val videoProgram: Int
    private val overlayProgram: Int

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    // Video shader locations
    private val vPosLoc: Int
    private val vTexLoc: Int
    private val vSamplerLoc: Int
    private val vStMatrixLoc: Int
    private val vCropOriginLoc: Int
    private val vCropSizeLoc: Int
    private val vLayoutModeLoc: Int
    private val vSourceAspectLoc: Int
    private val vTargetAspectLoc: Int
    private val vFilterModeLoc: Int
    private val vVignetteLoc: Int
    private val vShowProgressBarLoc: Int
    private val vFadeAlphaLoc: Int
    private val vFlashAmountLoc: Int
    private val vProgressLoc: Int

    // Overlay shader locations
    private val oPosLoc: Int
    private val oTexLoc: Int
    private val oSamplerLoc: Int

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        require(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        require(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to init EGL14" }

        val config = chooseEglConfig(eglDisplay)
        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        require(eglContext != EGL14.EGL_NO_CONTEXT) { "Failed to create EGL2 context" }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, encoderSurface, surfaceAttribs, 0)
        require(eglSurface != EGL14.EGL_NO_SURFACE) { "Failed to create EGL window surface" }

        makeCurrent()

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        oesTextureId = textures[0]
        overlayTextureId = textures[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        videoProgram = if (useLightweightShader) {
            // Fast single-pass HD face-crop shader for budget/low-end GPUs (zero 9-tap blur overhead!)
            createProgram(
                HardwareFaceTrackTranscoder.SIMPLE_VIDEO_VERTEX_SHADER,
                HardwareFaceTrackTranscoder.SIMPLE_VIDEO_FRAGMENT_SHADER,
            )
        } else {
            runCatching {
                createProgram(
                    HardwareFaceTrackTranscoder.VIDEO_VERTEX_SHADER,
                    HardwareFaceTrackTranscoder.VIDEO_FRAGMENT_SHADER,
                )
            }.getOrElse { err ->
                Log.w(TAG, "Full video shader failed (${err.message}); falling back to safe minimal OES shader")
                createProgram(
                    HardwareFaceTrackTranscoder.SIMPLE_VIDEO_VERTEX_SHADER,
                    HardwareFaceTrackTranscoder.SIMPLE_VIDEO_FRAGMENT_SHADER,
                )
            }
        }
        vPosLoc = GLES20.glGetAttribLocation(videoProgram, "aPosition")
        vTexLoc = GLES20.glGetAttribLocation(videoProgram, "aTextureCoord")
        vSamplerLoc = GLES20.glGetUniformLocation(videoProgram, "sTexture")
        vStMatrixLoc = GLES20.glGetUniformLocation(videoProgram, "uSTMatrix")
        vCropOriginLoc = GLES20.glGetUniformLocation(videoProgram, "uCropOrigin")
        vCropSizeLoc = GLES20.glGetUniformLocation(videoProgram, "uCropSize")
        vLayoutModeLoc = GLES20.glGetUniformLocation(videoProgram, "uLayoutMode")
        vSourceAspectLoc = GLES20.glGetUniformLocation(videoProgram, "uSourceAspect")
        vTargetAspectLoc = GLES20.glGetUniformLocation(videoProgram, "uTargetAspect")
        vFilterModeLoc = GLES20.glGetUniformLocation(videoProgram, "uFilterMode")
        vVignetteLoc = GLES20.glGetUniformLocation(videoProgram, "uVignetteEnabled")
        vShowProgressBarLoc = GLES20.glGetUniformLocation(videoProgram, "uShowProgressBar")
        vFadeAlphaLoc = GLES20.glGetUniformLocation(videoProgram, "uFadeAlpha")
        vFlashAmountLoc = GLES20.glGetUniformLocation(videoProgram, "uFlashAmount")
        vProgressLoc = GLES20.glGetUniformLocation(videoProgram, "uProgress")

        overlayProgram = createProgram(
            HardwareFaceTrackTranscoder.OVERLAY_VERTEX_SHADER,
            HardwareFaceTrackTranscoder.OVERLAY_FRAGMENT_SHADER,
        )
        oPosLoc = GLES20.glGetAttribLocation(overlayProgram, "aPosition")
        oTexLoc = GLES20.glGetAttribLocation(overlayProgram, "aTextureCoord")
        oSamplerLoc = GLES20.glGetUniformLocation(overlayProgram, "sTexture")
    }

    fun makeCurrent() {
        require(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            "eglMakeCurrent failed"
        }
    }

    fun uploadOverlayBitmap(bitmap: Bitmap) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    fun drawFrame(
        stMatrix: FloatArray,
        crop: NormalizedCropWindow,
        layoutMode: Int = 0,
        sourceAspect: Float = 1.7778f,
        targetAspect: Float = 0.5625f,
        filterMode: Int,
        vignetteEnabled: Boolean = true,
        showProgressBar: Boolean = true,
        fadeAlpha: Float = 1.0f,
        flashAmount: Float = 0.0f,
        progress: Float = 0.0f,
        drawOverlay: Boolean,
    ) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0.05f, 0.06f, 0.08f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        // Pass 1: Hardware decoded video with per-frame layout (Face Crop / Blur Cinema / Dual Split) & color filter
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(videoProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        if (vSamplerLoc >= 0) GLES20.glUniform1i(vSamplerLoc, 0)

        quadVertices.position(0)
        GLES20.glVertexAttribPointer(vPosLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(vPosLoc)

        quadVertices.position(2)
        GLES20.glVertexAttribPointer(vTexLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(vTexLoc)

        if (vStMatrixLoc >= 0) GLES20.glUniformMatrix4fv(vStMatrixLoc, 1, false, stMatrix, 0)
        if (vCropOriginLoc >= 0) GLES20.glUniform2f(vCropOriginLoc, crop.glLeft, crop.glBottom)
        if (vCropSizeLoc >= 0) GLES20.glUniform2f(vCropSizeLoc, crop.glWidth, crop.glHeight)
        if (vLayoutModeLoc >= 0) GLES20.glUniform1i(vLayoutModeLoc, layoutMode)
        if (vSourceAspectLoc >= 0) GLES20.glUniform1f(vSourceAspectLoc, sourceAspect.coerceAtLeast(0.25f))
        if (vTargetAspectLoc >= 0) GLES20.glUniform1f(vTargetAspectLoc, targetAspect.coerceAtLeast(0.25f))
        if (vFilterModeLoc >= 0) GLES20.glUniform1i(vFilterModeLoc, filterMode)
        if (vVignetteLoc >= 0) GLES20.glUniform1i(vVignetteLoc, if (vignetteEnabled) 1 else 0)
        if (vShowProgressBarLoc >= 0) GLES20.glUniform1i(vShowProgressBarLoc, if (showProgressBar) 1 else 0)
        if (vFadeAlphaLoc >= 0) GLES20.glUniform1f(vFadeAlphaLoc, fadeAlpha.coerceIn(0f, 1f))
        if (vFlashAmountLoc >= 0) GLES20.glUniform1f(vFlashAmountLoc, flashAmount.coerceIn(0f, 0.85f))
        if (vProgressLoc >= 0) GLES20.glUniform1f(vProgressLoc, progress.coerceIn(0f, 1f))

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // Pass 2: Alpha-blended Opening Hook, Captions & Watermark Overlay
        if (drawOverlay) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(overlayProgram)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
            if (oSamplerLoc >= 0) GLES20.glUniform1i(oSamplerLoc, 0)

            quadVertices.position(0)
            GLES20.glVertexAttribPointer(oPosLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
            GLES20.glEnableVertexAttribArray(oPosLoc)

            quadVertices.position(2)
            GLES20.glVertexAttribPointer(oTexLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
            GLES20.glEnableVertexAttribArray(oTexLoc)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    fun setPresentationTime(nsecs: Long) {
        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, nsecs)
    }

    fun swapBuffers() {
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun chooseEglConfig(display: EGLDisplay): EGLConfig {
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        val primaryAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        if (EGL14.eglChooseConfig(display, primaryAttribs, 0, configs, 0, 1, numConfigs, 0) &&
            numConfigs[0] > 0 && configs[0] != null
        ) {
            return configs[0]!!
        }
        val fallbackAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        require(
            EGL14.eglChooseConfig(display, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0) &&
                numConfigs[0] > 0 && configs[0] != null
        ) { "Unable to find compatible EGL2 config" }
        return configs[0]!!
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        require(linkStatus[0] == GLES20.GL_TRUE) {
            "GL link failed: ${GLES20.glGetProgramInfoLog(program)}"
        }
        return program
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        require(compiled[0] == GLES20.GL_TRUE) {
            "GL shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}"
        }
        return shader
    }

    companion object {
        private val QUAD_COORDS = floatArrayOf(
            // X, Y, U, V
            -1f, -1f, 0f, 0f,
             1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
             1f,  1f, 1f, 1f,
        )
    }
}

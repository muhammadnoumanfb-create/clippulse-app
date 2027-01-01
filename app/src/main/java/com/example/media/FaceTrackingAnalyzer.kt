package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.MotionPanMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.hypot

private const val TAG = "FaceTrackingAnalyzer"
private const val GRID_W = 16
private const val GRID_H = 12

data class FaceMotionPoint(
    val timeOffsetSec: Float,
    val centerX: Float,
    val centerY: Float,
    val faceScale: Float,
    val detected: Boolean,
    val isSceneCut: Boolean = false,
)

data class FaceFrameSample(
    val centerX: Float,
    val centerY: Float,
    val faceScale: Float,
)

data class FaceMotionTrack(
    val points: List<FaceMotionPoint>,
    val avgCenterX: Double,
    val avgCenterY: Double,
    val maxFacesDetected: Int,
    val motionSpanX: Float,
) {
    /**
     * Smoothstep-interpolates the speaker's (x, y) focus point at [elapsedSec].
     * Respects hard camera scene cuts (`isSceneCut = true`) so the virtual gimbal snaps cleanly
     * between speakers instead of sliding lazily across empty background.
     */
    fun sampleAt(elapsedSec: Float, fallbackX: Float, fallbackY: Float): Pair<Float, Float> {
        val sample = sampleFrameAt(elapsedSec, fallbackX, fallbackY, fallbackScale = 0.18f)
        return sample.centerX to sample.centerY
    }

    /**
     * Full dynamic framing sample returning (centerX, centerY, faceScale) tailored to the selected
     * [MotionPanMode] (Smart Follow, Cinema Glide, Fast Lock, or Manual Lock).
     */
    fun sampleFrameAt(
        elapsedSec: Float,
        fallbackX: Float,
        fallbackY: Float,
        fallbackScale: Float = 0.18f,
        panMode: MotionPanMode = MotionPanMode.SMART_FOLLOW,
    ): FaceFrameSample {
        if (panMode == MotionPanMode.LOCKED_CENTER) {
            return FaceFrameSample(
                centerX = fallbackX.coerceIn(0.06f, 0.94f),
                centerY = fallbackY.coerceIn(0.12f, 0.78f),
                faceScale = fallbackScale.coerceIn(0.08f, 0.55f),
            )
        }
        if (points.isEmpty()) {
            return FaceFrameSample(
                centerX = fallbackX.coerceIn(0.06f, 0.94f),
                centerY = fallbackY.coerceIn(0.12f, 0.78f),
                faceScale = fallbackScale.coerceIn(0.08f, 0.55f),
            )
        }
        if (points.size == 1) {
            val p = points[0]
            return FaceFrameSample(p.centerX, p.centerY, p.faceScale)
        }

        val first = points.first()
        if (elapsedSec <= first.timeOffsetSec) {
            return FaceFrameSample(first.centerX, first.centerY, first.faceScale)
        }

        val last = points.last()
        if (elapsedSec >= last.timeOffsetSec) {
            return FaceFrameSample(last.centerX, last.centerY, last.faceScale)
        }

        var idx = 0
        while (idx < points.lastIndex && points[idx + 1].timeOffsetSec < elapsedSec) {
            idx++
        }
        val a = points[idx]
        val b = points[(idx + 1).coerceAtMost(points.lastIndex)]
        val span = (b.timeOffsetSec - a.timeOffsetSec).coerceAtLeast(0.001f)
        val rawT = ((elapsedSec - a.timeOffsetSec) / span).coerceIn(0f, 1f)

        // Hard camera cut / speaker switch: hold shot A cleanly, then snap directly to shot B
        if (b.isSceneCut && panMode.allowSceneSnap) {
            return if (rawT < 0.85f) {
                FaceFrameSample(a.centerX, a.centerY, a.faceScale)
            } else {
                FaceFrameSample(b.centerX, b.centerY, b.faceScale)
            }
        }

        // Easing profile tailored to selected motion pan mode
        val t = when (panMode) {
            MotionPanMode.CINEMA_GLIDE -> {
                // Quintic smootherstep for ultra-cinematic glide inertia
                rawT * rawT * rawT * (rawT * (rawT * 6f - 15f) + 10f)
            }
            MotionPanMode.FAST_LOCK -> {
                // Snappy ease-out locks onto speaker quickly
                1f - (1f - rawT) * (1f - rawT)
            }
            else -> {
                // Smoothstep easing for natural virtual gimbal motion
                rawT * rawT * (3f - 2f * rawT)
            }
        }

        val baseX = (a.centerX + (b.centerX - a.centerX) * t)
        val baseY = (a.centerY + (b.centerY - a.centerY) * t)
        // Cinema Glide dampens extreme horizontal swings slightly toward average center for steadicam stability
        val finalX = if (panMode == MotionPanMode.CINEMA_GLIDE) {
            (baseX * 0.84f + avgCenterX.toFloat() * 0.16f).coerceIn(0.06f, 0.94f)
        } else {
            baseX.coerceIn(0.06f, 0.94f)
        }
        val finalY = baseY.coerceIn(0.12f, 0.78f)
        val s = (a.faceScale + (b.faceScale - a.faceScale) * t).coerceIn(0.08f, 0.55f)
        return FaceFrameSample(finalX, finalY, s)
    }

    fun toJsonString(): String {
        val arr = JSONArray()
        points.forEach { pt ->
            arr.put(
                JSONObject().apply {
                    put("t", pt.timeOffsetSec.toDouble())
                    put("x", pt.centerX.toDouble())
                    put("y", pt.centerY.toDouble())
                    put("s", pt.faceScale.toDouble())
                    put("d", pt.detected)
                    if (pt.isSceneCut) put("cut", true)
                }
            )
        }
        return JSONObject().apply {
            put("avgX", avgCenterX)
            put("avgY", avgCenterY)
            put("maxFaces", maxFacesDetected)
            put("motionSpanX", motionSpanX.toDouble())
            put("points", arr)
        }.toString()
    }

    companion object {
        fun fromJsonString(raw: String): FaceMotionTrack? = runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("points") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    add(
                        FaceMotionPoint(
                            timeOffsetSec = item.optDouble("t", 0.0).toFloat(),
                            centerX = item.optDouble("x", 0.5).toFloat().coerceIn(0.06f, 0.94f),
                            centerY = item.optDouble("y", 0.36).toFloat().coerceIn(0.12f, 0.78f),
                            faceScale = item.optDouble("s", 0.18).toFloat().coerceIn(0.05f, 0.6f),
                            detected = item.optBoolean("d", false),
                            isSceneCut = item.optBoolean("cut", false),
                        )
                    )
                }
            }
            FaceMotionTrack(
                points = list,
                avgCenterX = obj.optDouble("avgX", 0.5).coerceIn(0.06, 0.94),
                avgCenterY = obj.optDouble("avgY", 0.36).coerceIn(0.12, 0.78),
                maxFacesDetected = obj.optInt("maxFaces", 0).coerceIn(0, 20),
                motionSpanX = obj.optDouble("motionSpanX", 0.0).toFloat().coerceIn(0f, 1f),
            )
        }.getOrNull()

        /**
         * Velocity-adaptive EMA + dead-zone stabilization + scene-cut snap detector.
         * - Stationary speakers stay rock-steady (dead-zone filters micro-jitter).
         * - Moving speakers are tracked swiftly with higher gain when velocity rises.
         * - Hard camera cuts or large speaker jumps reset smoothing immediately so framing snaps cleanly.
         */
        fun buildSmoothed(rawPoints: List<FaceMotionPoint>, maxFacesDetected: Int): FaceMotionTrack {
            if (rawPoints.isEmpty()) {
                return FaceMotionTrack(
                    points = emptyList(),
                    avgCenterX = 0.5,
                    avgCenterY = 0.36,
                    maxFacesDetected = 0,
                    motionSpanX = 0f,
                )
            }

            val firstDetected = rawPoints.firstOrNull { it.detected }
            var currentX = (firstDetected?.centerX ?: 0.5f).coerceIn(0.06f, 0.94f)
            var currentY = (firstDetected?.centerY ?: 0.36f).coerceIn(0.12f, 0.78f)
            var currentScale = (firstDetected?.faceScale ?: 0.18f).coerceIn(0.08f, 0.55f)
            var missedStreak = 0

            val deadZoneX = 0.014f
            val deadZoneY = 0.018f
            val snapJumpThreshold = 0.34f

            val smoothed = rawPoints.mapIndexed { index, pt ->
                var cutFlag = pt.isSceneCut
                if (pt.detected) {
                    missedStreak = 0
                    val dx = pt.centerX - currentX
                    val dy = pt.centerY - currentY
                    val jumpDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()

                    if (index > 0 && (pt.isSceneCut || jumpDist >= snapJumpThreshold)) {
                        // Instant gimbal re-lock on hard camera cut or speaker switch
                        currentX = pt.centerX.coerceIn(0.06f, 0.94f)
                        currentY = pt.centerY.coerceIn(0.12f, 0.78f)
                        currentScale = pt.faceScale.coerceIn(0.08f, 0.55f)
                        cutFlag = true
                    } else {
                        // Velocity-adaptive EMA: responsive for active movement, silky for subtle sway
                        val alphaX = when {
                            abs(dx) > 0.12f -> 0.74f
                            abs(dx) > 0.05f -> 0.58f
                            else -> 0.42f
                        }
                        val alphaY = if (abs(dy) > 0.08f) 0.52f else 0.35f
                        if (abs(dx) > deadZoneX) {
                            currentX = (currentX + dx * alphaX).coerceIn(0.06f, 0.94f)
                        }
                        if (abs(dy) > deadZoneY) {
                            currentY = (currentY + dy * alphaY).coerceIn(0.12f, 0.78f)
                        }
                        currentScale = (currentScale + (pt.faceScale - currentScale) * 0.35f)
                            .coerceIn(0.08f, 0.55f)
                    }
                } else {
                    missedStreak++
                    // Hold locked speaker position across brief turns/blinks; gently drift toward center only if gone long
                    if (missedStreak >= 4) {
                        currentX += (0.5f - currentX) * 0.12f
                        currentY += (0.36f - currentY) * 0.12f
                    }
                }
                pt.copy(
                    centerX = currentX,
                    centerY = currentY,
                    faceScale = currentScale,
                    isSceneCut = cutFlag,
                )
            }

            val detectedOnly = smoothed.filter { it.detected }
            val avgBasis = if (detectedOnly.isNotEmpty()) detectedOnly else smoothed
            val avgX = avgBasis.map { it.centerX.toDouble() }.average().coerceIn(0.06, 0.94)
            val avgY = avgBasis.map { it.centerY.toDouble() }.average().coerceIn(0.12, 0.78)
            val minX = smoothed.minOf { it.centerX }
            val maxX = smoothed.maxOf { it.centerX }

            return FaceMotionTrack(
                points = smoothed,
                avgCenterX = avgX,
                avgCenterY = avgY,
                maxFacesDetected = maxFacesDetected.coerceIn(0, 20),
                motionSpanX = (maxX - minX).coerceIn(0f, 1f),
            )
        }
    }
}

data class FaceTrackingResult(
    val faceCenterX: Double,
    val faceCenterY: Double,
    val facesDetected: Int,
)

data class LocalVideoAnalysis(
    val displayName: String,
    val durationSec: Long,
    val width: Int,
    val height: Int,
    val sampledFrames: List<Bitmap>,
    val faceTracking: FaceTrackingResult,
)

class FaceTrackingAnalyzer {

    suspend fun analyzeLocalVideo(
        context: Context,
        videoUri: Uri,
        enableFaceTracking: Boolean,
        sampleCount: Int = 5,
        onSampleProgress: (Int, Int) -> Unit = { _, _ -> },
    ): LocalVideoAnalysis = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(context, videoUri)
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<Bitmap>()
        var durationSec = 30L
        var width = 1080
        var height = 1920

        try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 30_000L
            durationSec = (durationMs / 1000L).coerceAtLeast(3L)
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 1080
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 1920

            val safeCount = sampleCount.coerceIn(1, 6)
            for (i in 0 until safeCount) {
                coroutineContext.ensureActive()
                val fraction = (i + 0.5) / safeCount.toDouble()
                val timeUs = (durationMs * fraction).toLong() * 1000L
                val frame = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        440,
                        440,
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (frame != null) {
                    val scaled = scaleForAnalysis(frame, 440)
                    if (scaled !== frame) frame.recycle()
                    frames.add(scaled)
                }
                onSampleProgress(i + 1, safeCount)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Failed to extract video metadata/frames", e)
        } finally {
            runCatching { retriever.release() }
        }

        val tracking = if (enableFaceTracking && frames.isNotEmpty()) {
            detectFacesAcrossBitmaps(frames)
        } else {
            FaceTrackingResult(faceCenterX = 0.5, faceCenterY = 0.36, facesDetected = 0)
        }

        LocalVideoAnalysis(
            displayName = displayName,
            durationSec = durationSec,
            width = width,
            height = height,
            sampledFrames = frames,
            faceTracking = tracking,
        )
    }

    /**
     * Dynamically tracks the active speaker across a clip segment:
     * - Scales sample density to clip length (up to 26 frames, ~1 sample every 1–1.5s)
     * - Computes frame-to-frame luma grids to detect hard camera cuts AND active-speaker lip/head motion
     * - Prioritizes the speaking person in multi-person/podcast frames with continuity hysteresis
     * - Uses motion-weighted skin saliency when speakers turn sideways
     * - Bounded by an 11s safety ceiling so it can never hang on any mobile device
     */
    suspend fun analyzeClipSegmentFaces(
        sourceFile: File,
        durationSec: Long,
        enableFaceTracking: Boolean,
        sampleCount: Int = 0, // 0 = auto-scale by duration for dense, responsive tracking
        onSampleProgress: (Int, Int) -> Unit = { _, _ -> },
    ): FaceMotionTrack = withTimeoutOrNull(12_000L) {
        withContext(Dispatchers.IO) {
            if (!enableFaceTracking || !sourceFile.exists()) {
                return@withContext FaceMotionTrack(
                    points = emptyList(),
                    avgCenterX = 0.5,
                    avgCenterY = 0.36,
                    maxFacesDetected = 0,
                    motionSpanX = 0f,
                )
            }

            val retriever = MediaMetadataRetriever()
            val rawPoints = mutableListOf<FaceMotionPoint>()
            var maxFacesInAnyFrame = 0

            try {
                retriever.setDataSource(sourceFile.absolutePath)
                val fileDurationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(1_000L)
                    ?: (durationSec.coerceAtLeast(3L) * 1_000L)

                val effectiveSec = (fileDurationMs / 1000f).coerceIn(3f, 60f)
                val autoCount = (effectiveSec * 1.15f).toInt().coerceIn(10, 26)
                val safeSamples = if (sampleCount > 0) sampleCount.coerceIn(6, 26) else autoCount
                val startWallMs = System.currentTimeMillis()

                var prevGrid: FloatArray? = null
                var prevTrackedX: Float? = null
                var prevTrackedY: Float? = null
                var reusableRgb: Bitmap? = null
                var reusableCanvas: Canvas? = null
                var reusableDetector: FaceDetector? = null
                var reusableW = 0
                var reusableH = 0

                try {
                    for (i in 0 until safeSamples) {
                        coroutineContext.ensureActive()
                        if (System.currentTimeMillis() - startWallMs > 9_000L) break

                        val frac = if (safeSamples == 1) 0.5f else i.toFloat() / (safeSamples - 1).toFloat()
                        val timeMs = (fileDurationMs * frac).toLong().coerceIn(0L, (fileDurationMs - 80L).coerceAtLeast(0L))

                        // OPTION_CLOSEST_SYNC is 5-10x faster on mobile decoders so we get a dense, smooth track
                        val frame = runCatching {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                                retriever.getScaledFrameAtTime(
                                    timeMs * 1000L,
                                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                    280,
                                    280,
                                )
                            } else {
                                retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            }
                        }.getOrNull()

                        if (frame != null) {
                            val scaled = scaleForAnalysis(frame, 280)
                            val curGrid = computeLumaGrid(scaled)
                            val sceneDiff = prevGrid?.let { computeGridDiff(it, curGrid) } ?: 0f
                            val isSceneCut = i > 0 && sceneDiff >= 0.22f

                            val evenW = (scaled.width and 1.inv()).coerceAtLeast(2)
                            val evenH = scaled.height.coerceAtLeast(2)
                            if (reusableRgb == null || reusableW != evenW || reusableH != evenH) {
                                reusableRgb?.recycle()
                                reusableRgb = Bitmap.createBitmap(evenW, evenH, Bitmap.Config.RGB_565)
                                reusableCanvas = Canvas(reusableRgb!!)
                                reusableDetector = FaceDetector(evenW, evenH, 5)
                                reusableW = evenW
                                reusableH = evenH
                            }

                            val detection = detectActiveSpeakerInBitmap(
                                src = scaled,
                                prevGrid = if (isSceneCut) null else prevGrid,
                                curGrid = curGrid,
                                prevTrackedX = if (isSceneCut) null else prevTrackedX,
                                prevTrackedY = if (isSceneCut) null else prevTrackedY,
                                sharedRgb = reusableRgb,
                                sharedCanvas = reusableCanvas,
                                sharedDetector = reusableDetector,
                            )

                            prevGrid = curGrid
                            if (scaled !== frame) scaled.recycle()
                            frame.recycle()

                            if (detection.facesFound > maxFacesInAnyFrame) {
                                maxFacesInAnyFrame = detection.facesFound
                            }
                            if (detection.facesFound > 0 || detection.saliencyTracked) {
                                prevTrackedX = detection.centerX
                                prevTrackedY = detection.centerY
                            }

                            rawPoints.add(
                                FaceMotionPoint(
                                    timeOffsetSec = timeMs / 1000f,
                                    centerX = detection.centerX,
                                    centerY = detection.centerY,
                                    faceScale = detection.faceScale,
                                    detected = detection.facesFound > 0 || detection.saliencyTracked,
                                    isSceneCut = isSceneCut,
                                )
                            )
                        }
                        onSampleProgress(i + 1, safeSamples)
                    }
                } finally {
                    reusableRgb?.recycle()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Segment face motion tracking failed", e)
            } finally {
                runCatching { retriever.release() }
            }

            FaceMotionTrack.buildSmoothed(rawPoints, maxFacesInAnyFrame)
        }
    } ?: FaceMotionTrack(
        points = emptyList(),
        avgCenterX = 0.5,
        avgCenterY = 0.36,
        maxFacesDetected = 0,
        motionSpanX = 0f,
    )

    suspend fun detectFacesInBitmap(bitmap: Bitmap?): FaceTrackingResult = withContext(Dispatchers.IO) {
        if (bitmap == null) {
            return@withContext FaceTrackingResult(0.5, 0.36, 0)
        }
        detectFacesAcrossBitmaps(listOf(scaleForAnalysis(bitmap, 440)))
    }

    private data class SingleFrameFace(
        val centerX: Float,
        val centerY: Float,
        val faceScale: Float,
        val facesFound: Int,
        val saliencyTracked: Boolean = false,
    )

    private fun detectActiveSpeakerInBitmap(
        src: Bitmap,
        prevGrid: FloatArray?,
        curGrid: FloatArray?,
        prevTrackedX: Float?,
        prevTrackedY: Float?,
        sharedRgb: Bitmap? = null,
        sharedCanvas: Canvas? = null,
        sharedDetector: FaceDetector? = null,
    ): SingleFrameFace {
        val evenW = (src.width and 1.inv()).coerceAtLeast(2)
        val evenH = src.height.coerceAtLeast(2)
        val ownsRgb = sharedRgb == null || sharedCanvas == null || sharedDetector == null
        val rgb565 = if (ownsRgb) Bitmap.createBitmap(evenW, evenH, Bitmap.Config.RGB_565) else sharedRgb!!
        val canvas = if (ownsRgb) Canvas(rgb565) else sharedCanvas!!
        canvas.drawBitmap(src, 0f, 0f, null)

        val maxFaces = 5
        val faces = arrayOfNulls<FaceDetector.Face>(maxFaces)
        val detector = if (ownsRgb) FaceDetector(evenW, evenH, maxFaces) else sharedDetector!!
        val count = detector.findFaces(rgb565, faces)

        // Score every candidate face by:
        // 1) Confidence & prominence (size in frame)
        // 2) Active-speaker motion energy in the face/mouth/head region (crucial for podcasts!)
        // 3) Smooth continuity bias toward previously tracked speaker (prevents jittery ping-pong)
        var bestFace: FaceDetector.Face? = null
        var bestScore = 0f
        val mid = PointF()

        for (i in 0 until count) {
            val f = faces[i] ?: continue
            val conf = f.confidence()
            if (conf < 0.24f) continue

            f.getMidPoint(mid)
            val nx = (mid.x / evenW.toFloat()).coerceIn(0.06f, 0.94f)
            val ny = (mid.y / evenH.toFloat()).coerceIn(0.12f, 0.78f)
            val faceW = ((f.eyesDistance() * 2.5f) / evenW.toFloat()).coerceIn(0.06f, 0.6f)

            val prominenceScore = 0.55f + faceW * 2.2f
            val localMotion = if (prevGrid != null && curGrid != null) {
                computeRegionMotion(
                    prevGrid = prevGrid,
                    curGrid = curGrid,
                    centerX = nx,
                    centerY = (ny + 0.05f).coerceAtMost(0.92f), // bias slightly lower to capture mouth/jaw motion
                    radiusX = (faceW * 0.75f).coerceIn(0.08f, 0.25f),
                    radiusY = (faceW * 0.95f).coerceIn(0.10f, 0.28f),
                )
            } else 0f

            // Active speaker boost when lip/head movement is detected
            val activeSpeakerBoost = 1.0f + (localMotion * 3.5f).coerceAtMost(1.4f)

            // Continuity bonus keeps camera locked onto the current speaker unless another speaker clearly takes over
            val continuityBoost = if (prevTrackedX != null && prevTrackedY != null) {
                val dist = hypot((nx - prevTrackedX).toDouble(), (ny - prevTrackedY).toDouble()).toFloat()
                if (dist < 0.18f) 1.28f else if (dist < 0.30f) 1.08f else 0.95f
            } else {
                // Slight center-frame preference on the very first frame
                1.0f - abs(nx - 0.5f) * 0.15f
            }

            val score = conf * prominenceScore * activeSpeakerBoost * continuityBoost
            if (score > bestScore) {
                bestScore = score
                bestFace = f
            }
        }

        val result = if (bestFace != null) {
            bestFace.getMidPoint(mid)
            SingleFrameFace(
                centerX = (mid.x / evenW.toFloat()).coerceIn(0.06f, 0.94f),
                centerY = (mid.y / evenH.toFloat()).coerceIn(0.12f, 0.78f),
                faceScale = ((bestFace.eyesDistance() * 2.5f) / evenW.toFloat()).coerceIn(0.08f, 0.55f),
                facesFound = count,
                saliencyTracked = false,
            )
        } else {
            // Side-profile / angled speaker fallback: motion-weighted skin saliency in upper 75% of frame
            estimateMotionSkinSubject(src, prevGrid, curGrid)
                ?: SingleFrameFace(
                    centerX = prevTrackedX ?: 0.5f,
                    centerY = prevTrackedY ?: 0.36f,
                    faceScale = 0.18f,
                    facesFound = 0,
                )
        }

        if (ownsRgb) rgb565.recycle()
        return result
    }

    private fun computeLumaGrid(bmp: Bitmap): FloatArray {
        val grid = FloatArray(GRID_W * GRID_H)
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        for (gy in 0 until GRID_H) {
            val py = ((gy + 0.5f) / GRID_H * h).toInt().coerceIn(0, h - 1)
            val rowOff = py * w
            for (gx in 0 until GRID_W) {
                val px = ((gx + 0.5f) / GRID_W * w).toInt().coerceIn(0, w - 1)
                val c = pixels[rowOff + px]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                grid[gy * GRID_W + gx] = ((0.299f * r + 0.587f * g + 0.114f * b) / 255f)
            }
        }
        return grid
    }

    private fun computeGridDiff(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var sum = 0f
        for (i in a.indices) {
            sum += abs(a[i] - b[i])
        }
        return sum / a.size.toFloat()
    }

    private fun computeRegionMotion(
        prevGrid: FloatArray,
        curGrid: FloatArray,
        centerX: Float,
        centerY: Float,
        radiusX: Float,
        radiusY: Float,
    ): Float {
        val minGx = ((centerX - radiusX) * GRID_W).toInt().coerceIn(0, GRID_W - 1)
        val maxGx = ((centerX + radiusX) * GRID_W).toInt().coerceIn(0, GRID_W - 1)
        val minGy = ((centerY - radiusY) * GRID_H).toInt().coerceIn(0, GRID_H - 1)
        val maxGy = ((centerY + radiusY) * GRID_H).toInt().coerceIn(0, GRID_H - 1)
        var sum = 0f
        var count = 0
        for (gy in minGy..maxGy) {
            for (gx in minGx..maxGx) {
                val idx = gy * GRID_W + gx
                sum += abs(curGrid[idx] - prevGrid[idx])
                count++
            }
        }
        return if (count > 0) sum / count.toFloat() else 0f
    }

    private fun estimateMotionSkinSubject(
        bmp: Bitmap,
        prevGrid: FloatArray?,
        curGrid: FloatArray?,
    ): SingleFrameFace? {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return null
        val stepX = (w / 24).coerceAtLeast(1)
        val stepY = (h / 20).coerceAtLeast(1)
        val maxY = (h * 0.74f).toInt().coerceAtLeast(stepY)

        var weightedSumX = 0.0
        var weightedSumY = 0.0
        var totalWeight = 0.0
        var skinHits = 0
        var totalSamples = 0

        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        var y = stepY
        while (y < maxY) {
            val gy = ((y.toFloat() / h.toFloat()) * GRID_H).toInt().coerceIn(0, GRID_H - 1)
            val rowOff = y * w
            var x = stepX
            while (x < w - stepX) {
                totalSamples++
                val px = pixels[rowOff + x]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
                val cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                val isSkin = luma > 42.0 && cb in 77.0..127.0 && cr in 133.0..173.0

                val gx = ((x.toFloat() / w.toFloat()) * GRID_W).toInt().coerceIn(0, GRID_W - 1)
                val cellMotion = if (prevGrid != null && curGrid != null) {
                    abs(curGrid[gy * GRID_W + gx] - prevGrid[gy * GRID_W + gx]).toDouble()
                } else 0.0

                if (isSkin) {
                    skinHits++
                    // Moving skin regions (gesturing/turning speaker) get up to 4x weight over static background wood/walls
                    val weight = 1.0 + (cellMotion * 16.0).coerceAtMost(3.2)
                    weightedSumX += x * weight
                    weightedSumY += y * weight
                    totalWeight += weight
                } else if (cellMotion > 0.08) {
                    // Pure motion fallback when subject wears dark lighting / mask / helmet
                    val weight = (cellMotion * 4.5).coerceAtMost(1.4)
                    weightedSumX += x * weight
                    weightedSumY += y * weight
                    totalWeight += weight
                }
                x += stepX
            }
            y += stepY
        }

        val hitRatio = if (totalSamples > 0) skinHits.toFloat() / totalSamples.toFloat() else 0f
        if (totalWeight < 8.0 || hitRatio > 0.68f) return null

        return SingleFrameFace(
            centerX = (weightedSumX / totalWeight / w.toDouble()).toFloat().coerceIn(0.10f, 0.90f),
            centerY = (weightedSumY / totalWeight / h.toDouble()).toFloat().coerceIn(0.16f, 0.68f),
            faceScale = 0.20f,
            facesFound = 0,
            saliencyTracked = true,
        )
    }

    private fun detectFacesAcrossBitmaps(bitmaps: List<Bitmap>): FaceTrackingResult {
        var sumX = 0.0
        var sumY = 0.0
        var totalDetections = 0
        var maxFacesInSingleFrame = 0

        for (src in bitmaps) {
            val res = detectActiveSpeakerInBitmap(src, null, null, null, null)
            if (res.facesFound > maxFacesInSingleFrame) {
                maxFacesInSingleFrame = res.facesFound
            }
            if (res.facesFound > 0) {
                sumX += res.centerX.toDouble()
                sumY += res.centerY.toDouble()
                totalDetections++
            }
        }

        return if (totalDetections > 0) {
            FaceTrackingResult(
                faceCenterX = (sumX / totalDetections).coerceIn(0.08, 0.92),
                faceCenterY = (sumY / totalDetections).coerceIn(0.14, 0.74),
                facesDetected = maxFacesInSingleFrame.coerceIn(1, 20),
            )
        } else {
            FaceTrackingResult(faceCenterX = 0.5, faceCenterY = 0.36, facesDetected = 0)
        }
    }

    private fun scaleForAnalysis(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * ratio).toInt().coerceAtLeast(2)
        val newH = (h * ratio).toInt().coerceAtLeast(2)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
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
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Uploaded Video"
    }
}

package com.example.media

import com.example.data.AspectRatioOption
import com.example.data.CaptionCue
import com.example.data.CaptionStyle
import com.example.data.ClipSpeedOption
import com.example.data.ContentPreset
import com.example.data.FramingLayoutMode
import com.example.data.IntroTransition
import com.example.data.MotionPanMode
import com.example.data.SfxPackPreset
import com.example.data.StudioRenderOptions
import com.example.data.VideoFilterPreset
import com.example.data.parseCaptionCues

data class AutoBestEditResult(
    val renderOptions: StudioRenderOptions,
    val recommendedCaptionStyle: CaptionStyle,
    val summary: String,
    val editReasons: List<String>,
    val wordsPerSec: Float,
)

/**
 * Deterministic, per-clip Auto Best Edit Engine that inspects real face motion tracks,
 * speaker count, aspect ratio, spoken word cadence, and cue inflection timestamps to craft
 * tailored framing, pitch-locked pacing, GPU color/motion FX, and broadcast DSP audio edits.
 */
object AutoBestEditEngine {

    private val emphasisKeywords = listOf(
        "never", "secret", "truth", "why", "stop", "watch", "mistake",
        "always", "hack", "trick", "proven", "crazy", "insane", "money",
    )

    fun optimizeForClip(
        baseOptions: StudioRenderOptions,
        motionTrack: FaceMotionTrack?,
        facesDetected: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        targetAspect: AspectRatioOption,
        durationSec: Long,
        captionText: String,
        openingHook: String,
        currentCaptionStyle: CaptionStyle = CaptionStyle.BOLD_POP,
    ): AutoBestEditResult {
        val safeDur = durationSec.coerceIn(5L, 180L)
        val cues = parseCaptionCues(captionText, safeDur)
        val spokenText = if (cues.isNotEmpty()) {
            cues.joinToString(" ") { it.text }
        } else {
            openingHook
        }
        val words = spokenText.split(Regex("\\s+")).filter { it.isNotBlank() }
        val wordsPerSec = words.size.toFloat() / safeDur.toFloat()

        val maxFaces = maxOf(motionTrack?.maxFacesDetected ?: 0, facesDetected)
        val motionSpanX = motionTrack?.motionSpanX ?: 0f
        val avgFaceScale = motionTrack?.points
            ?.takeIf { it.isNotEmpty() }
            ?.map { it.faceScale }
            ?.average()
            ?.toFloat()
            ?: 0.18f
        val srcW = sourceWidth.coerceAtLeast(2).toFloat()
        val srcH = sourceHeight.coerceAtLeast(2).toFloat()
        val sourceAspect = srcW / srcH

        val preset = baseOptions.contentPreset
        val lowGpu = baseOptions.lowEndDeviceMode
        val reasons = mutableListOf<String>()

        // 1. Optimal Framing Layout & Motion Pan Mode
        val isDualHostConversation = !lowGpu &&
            maxFaces >= 2 &&
            motionSpanX >= 0.22f &&
            (preset == ContentPreset.PODCAST || preset == ContentPreset.AUTO_VIRAL || preset == ContentPreset.TUTORIAL)

        val isWideScenicShot = !lowGpu &&
            sourceAspect > 1.25f &&
            targetAspect != AspectRatioOption.SQUARE_1_1 &&
            (preset == ContentPreset.NATURE || (maxFaces == 0 && preset != ContentPreset.PODCAST))

        val (chosenLayout, chosenPanMode, chosenAutoZoom) = when {
            isDualHostConversation -> {
                reasons.add("Dual Split screen for $maxFaces speakers")
                Triple(FramingLayoutMode.DUAL_SPLIT_PODCAST, MotionPanMode.FAST_LOCK, false)
            }
            isWideScenicShot -> {
                reasons.add("Blur Cinema wide fit + Steadicam glide")
                Triple(FramingLayoutMode.BLUR_CINEMA, MotionPanMode.CINEMA_GLIDE, false)
            }
            else -> {
                val pan = when {
                    motionSpanX >= 0.18f -> MotionPanMode.FAST_LOCK
                    preset == ContentPreset.DOCUMENTARY -> MotionPanMode.CINEMA_GLIDE
                    else -> preset.recommendedPanMode
                }
                val zoom = avgFaceScale < 0.25f && preset != ContentPreset.NATURE
                reasons.add(
                    if (zoom) "${pan.label} speaker crop + adaptive punch-in"
                    else "${pan.label} tight portrait framing"
                )
                Triple(FramingLayoutMode.FACE_CROP, pan, zoom)
            }
        }

        // 2. Speech Pacing (Pitch-Locked WSOLA 1.15x only when dialogue is slow/deliberate)
        val chosenSpeed = when {
            preset == ContentPreset.NATURE -> ClipSpeedOption.NORMAL_1_0X
            wordsPerSec in 0.40f..2.15f && safeDur >= 18L -> {
                reasons.add("1.15x pitch-locked retention pace")
                ClipSpeedOption.SNAP_1_15X
            }
            else -> ClipSpeedOption.NORMAL_1_0X
        }

        // 3. Inflection-Synced Zoom Punch Timestamps
        val punchTimes = computeSmartZoomPunchTimes(
            cues = cues,
            durationSec = safeDur,
            preset = preset,
        )
        val zoomPunchesEnabled = preset != ContentPreset.NATURE && punchTimes.isNotEmpty()
        if (zoomPunchesEnabled) {
            reasons.add("${punchTimes.size} cue-synced zoom punches")
        }

        // 4. Intro Transition, Filter Grade, SFX Pack & Voice DSP
        val hasHighEnergyHook = openingHook.contains('!') ||
            openingHook.contains('?') ||
            emphasisKeywords.any { openingHook.contains(it, ignoreCase = true) }

        val chosenIntro = when (preset) {
            ContentPreset.NATURE -> IntroTransition.FADE_IN
            ContentPreset.DOCUMENTARY -> IntroTransition.FADE_IN
            ContentPreset.GAMING_ACTION -> IntroTransition.FLASH_WHITE
            ContentPreset.TUTORIAL -> IntroTransition.SLIDE_UP
            ContentPreset.PODCAST -> if (hasHighEnergyHook) IntroTransition.ZOOM_IN_PUNCH else IntroTransition.FADE_IN
            ContentPreset.AUTO_VIRAL -> if (hasHighEnergyHook) IntroTransition.ZOOM_IN_PUNCH else IntroTransition.SLIDE_UP
        }

        val chosenFilter = when (preset) {
            ContentPreset.PODCAST -> VideoFilterPreset.WARM_GLOW
            ContentPreset.NATURE -> VideoFilterPreset.VIVID
            ContentPreset.DOCUMENTARY -> VideoFilterPreset.CINEMATIC
            ContentPreset.GAMING_ACTION -> VideoFilterPreset.VIVID
            ContentPreset.TUTORIAL -> VideoFilterPreset.ORIGINAL
            ContentPreset.AUTO_VIRAL -> if (isWideScenicShot) VideoFilterPreset.VIVID else VideoFilterPreset.CINEMATIC
        }

        val chosenSfx = when (preset) {
            ContentPreset.NATURE -> SfxPackPreset.NONE
            ContentPreset.PODCAST -> SfxPackPreset.PODCAST_CRISP
            ContentPreset.DOCUMENTARY -> SfxPackPreset.CINEMA_BOOM
            ContentPreset.GAMING_ACTION -> SfxPackPreset.GAMING_HYPE
            ContentPreset.TUTORIAL -> SfxPackPreset.PODCAST_CRISP
            ContentPreset.AUTO_VIRAL -> SfxPackPreset.VIRAL_POP
        }

        val voiceClarity = preset != ContentPreset.NATURE && (maxFaces > 0 || words.isNotEmpty())
        if (voiceClarity) {
            reasons.add("Studio voice clarity & broadcast leveling")
        }
        if (chosenSfx != SfxPackPreset.NONE) {
            reasons.add("${chosenSfx.label} SFX")
        }

        // 5. Caption Style Recommendation (respects explicit stylized user choices when non-default)
        val recommendedStyle = when (preset) {
            ContentPreset.PODCAST -> CaptionStyle.CAPCUT_BOUNCE
            ContentPreset.NATURE -> CaptionStyle.MINIMAL
            ContentPreset.DOCUMENTARY -> CaptionStyle.CLEAN_BOX
            ContentPreset.GAMING_ACTION -> CaptionStyle.CAPCUT_GREEN_POP
            ContentPreset.TUTORIAL -> CaptionStyle.CAPCUT_BLUE_BOX
            ContentPreset.AUTO_VIRAL -> if (hasHighEnergyHook) CaptionStyle.HORMOZI_IMPACT else CaptionStyle.CAPCUT_BOUNCE
        }
        val finalCaptionStyle = if (currentCaptionStyle == CaptionStyle.BOLD_POP || currentCaptionStyle == preset.recommendedCaptionStyle) {
            recommendedStyle
        } else {
            currentCaptionStyle
        }

        val showHookBanner = preset != ContentPreset.NATURE
        val vignette = preset != ContentPreset.NATURE
        val cameraShake = preset == ContentPreset.GAMING_ACTION
        val summary = reasons.joinToString(" • ")

        val tunedOptions = baseOptions.copy(
            framingLayout = chosenLayout,
            motionPanMode = chosenPanMode,
            autoZoomEnabled = chosenAutoZoom,
            clipSpeed = chosenSpeed,
            filterPreset = chosenFilter,
            introTransition = chosenIntro,
            sfxPack = chosenSfx,
            zoomPunchesEnabled = zoomPunchesEnabled,
            zoomPunchTimesSec = punchTimes,
            cameraShakeEnabled = cameraShake,
            voiceClarityBoost = voiceClarity,
            showHookBanner = showHookBanner,
            cinematicVignette = vignette,
            showProgressBar = true,
            autoBestEdit = true,
            directorSummary = summary,
        )

        return AutoBestEditResult(
            renderOptions = tunedOptions,
            recommendedCaptionStyle = finalCaptionStyle,
            summary = summary,
            editReasons = reasons,
            wordsPerSec = wordsPerSec,
        )
    }

    internal fun computeSmartZoomPunchTimes(
        cues: List<CaptionCue>,
        durationSec: Long,
        preset: ContentPreset,
    ): List<Float> {
        if (preset == ContentPreset.NATURE || durationSec < 6L) return emptyList()
        val maxEnd = (durationSec.toFloat() - 1.4f).coerceAtLeast(3.0f)
        val scoredCandidates = cues
            .filter { it.startSec in 2.4f..maxEnd }
            .map { cue ->
                val text = cue.text
                var score = 1
                if ('!' in text || '?' in text) score += 3
                if (Regex("\\d").containsMatchIn(text)) score += 2
                if (emphasisKeywords.any { text.contains(it, ignoreCase = true) }) score += 2
                cue.startSec to score
            }
            .sortedWith(compareByDescending<Pair<Float, Int>> { it.second }.thenBy { it.first })

        val chosen = mutableListOf<Float>()
        for ((t, _) in scoredCandidates) {
            if (chosen.size >= 5) break
            if (chosen.none { kotlin.math.abs(it - t) < 2.6f }) {
                chosen.add(t)
            }
        }

        if (chosen.isEmpty()) {
            var pt = 3.5f
            while (pt <= maxEnd && chosen.size < 4) {
                chosen.add(pt)
                pt += 4.5f
            }
        }
        return chosen.sorted()
    }
}

package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class CaptionStyle(
    val label: String,
    val badge: String,
    val isWordSynced: Boolean = false,
) {
    CAPCUT_BOUNCE("CapCut Classic", "CapCut", isWordSynced = true),
    CAPCUT_GREEN_POP("CapCut Green Pop", "Green", isWordSynced = true),
    CAPCUT_RED_HIGHLIGHT("CapCut Red Box", "Red Box", isWordSynced = true),
    CAPCUT_BLUE_BOX("CapCut Blue Pill", "Blue Pill", isWordSynced = true),
    CAPCUT_YELLOW_STROKE("CapCut Yellow", "Yellow", isWordSynced = false),
    CAPCUT_GLOW_WAVE("CapCut Soft Glow", "Glow", isWordSynced = true),
    BOLD_POP("Pulse Bold", "Bold"),
    KARAOKE_HIGHLIGHT("Karaoke Word", "Karaoke", isWordSynced = true),
    HORMOZI_IMPACT("Viral Impact", "Impact"),
    NEON_GLOW("Neon Cyber", "Neon"),
    GRADIENT_PILL("Coral Pop", "Pop"),
    CLEAN_BOX("Studio Box", "Box"),
    MINIMAL("Cinema Clean", "Clean");

    companion object {
        fun fromRaw(raw: String?): CaptionStyle =
            entries.firstOrNull { it.name == raw } ?: BOLD_POP
    }
}

enum class CaptionLanguage(
    val code: String,
    val nativeLabel: String,
    val englishName: String,
    val isRtl: Boolean = false,
) {
    AUTO("AUTO", "Auto (Spoken)", "Original spoken language"),
    EN("EN", "English", "English"),
    ES("ES", "Español", "Spanish"),
    UR("UR", "اردو", "Urdu", isRtl = true),
    HI("HI", "हिन्दी", "Hindi"),
    AR("AR", "العربية", "Arabic", isRtl = true),
    FA("FA", "فارسی", "Persian", isRtl = true),
    PA("PA", "پنجابی", "Punjabi", isRtl = true),
    BN("BN", "বাংলা", "Bengali"),
    FR("FR", "Français", "French"),
    DE("DE", "Deutsch", "German"),
    PT("PT", "Português", "Portuguese"),
    TR("TR", "Türkçe", "Turkish"),
    JA("JA", "日本語", "Japanese"),
    KO("KO", "한국어", "Korean"),
    ZH("ZH", "中文", "Chinese");

    companion object {
        fun fromCode(raw: String?): CaptionLanguage =
            entries.firstOrNull { it.code.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: AUTO
    }
}

enum class ClipSourceType(val label: String) {
    UPLOAD("Upload"),
    YOUTUBE("YouTube"),
    TIKTOK("TikTok"),
    INSTAGRAM("Reels"),
    WEB("Link");

    companion object {
        fun fromRaw(raw: String?): ClipSourceType =
            entries.firstOrNull { it.name == raw } ?: WEB

        fun detectFromUrl(url: String): ClipSourceType {
            val lower = url.lowercase()
            return when {
                "youtube.com" in lower || "youtu.be" in lower -> YOUTUBE
                "tiktok.com" in lower -> TIKTOK
                "instagram.com" in lower || "instagr.am" in lower -> INSTAGRAM
                else -> WEB
            }
        }
    }
}

enum class AspectRatioOption(
    val wireValue: String,
    val label: String,
    val ratio: Float,
    val renderWidth: Int,
    val renderHeight: Int,
) {
    VERTICAL_9_16("9:16", "9:16 Reels/TikTok", 9f / 16f, 720, 1280),
    PORTRAIT_4_5("4:5", "4:5 Feed", 4f / 5f, 720, 896),
    SQUARE_1_1("1:1", "1:1 Square", 1f, 720, 720);

    companion object {
        fun fromWire(raw: String?): AspectRatioOption =
            entries.firstOrNull { it.wireValue == raw } ?: VERTICAL_9_16
    }
}

enum class ExportQualityOption(
    val label: String,
    val shortLabel: String,
    val subtitle: String,
    val bitrate24Fps: Int,
    val bitrate30Fps: Int,
    val bitrate60Fps: Int,
) {
    HD_720P(
        label = "720p HD",
        shortLabel = "720p HD",
        subtitle = "Crisp HD • Fast & reliable on all phones",
        bitrate24Fps = 5_200_000,
        bitrate30Fps = 6_500_000,
        bitrate60Fps = 8_500_000,
    ),
    FULL_HD_1080P(
        label = "1080p Full HD",
        shortLabel = "1080p FHD",
        subtitle = "Ultra-sharp Full HD • Best for modern phones",
        bitrate24Fps = 8_500_000,
        bitrate30Fps = 10_500_000,
        bitrate60Fps = 13_000_000,
    );

    fun resolveDimensions(aspectRatio: AspectRatioOption): Pair<Int, Int> = when (this) {
        HD_720P -> when (aspectRatio) {
            AspectRatioOption.VERTICAL_9_16 -> 720 to 1280
            AspectRatioOption.PORTRAIT_4_5 -> 720 to 896
            AspectRatioOption.SQUARE_1_1 -> 720 to 720
        }
        FULL_HD_1080P -> when (aspectRatio) {
            AspectRatioOption.VERTICAL_9_16 -> 1080 to 1920
            AspectRatioOption.PORTRAIT_4_5 -> 864 to 1080
            AspectRatioOption.SQUARE_1_1 -> 1080 to 1080
        }
    }

    fun resolveBitrate(targetFps: Int, lowEndDeviceMode: Boolean = false): Int {
        if (lowEndDeviceMode) {
            // Keeps crisp 720p HD clarity while staying light on budget phone encoders
            return 4_800_000
        }
        return when {
            targetFps >= 50 -> bitrate60Fps
            targetFps >= 30 -> bitrate30Fps
            else -> bitrate24Fps
        }
    }

    companion object {
        fun fromRaw(raw: String?): ExportQualityOption =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: HD_720P
    }
}

enum class ClipDurationOption(
    val shortLabel: String,
    val description: String,
    val minSec: Long,
    val maxSec: Long,
) {
    AUTO("Auto", "AI picks varied 15–60s", 12L, 60L),
    SHORT_15("15s", "10–20s punchy hooks", 10L, 20L),
    MEDIUM_30("30s", "25–40s story clips", 25L, 40L),
    LONG_60("60s", "45–60s deep dives", 45L, 60L);

    companion object {
        fun fromRaw(raw: String?): ClipDurationOption =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

enum class RenderFpsOption(val fps: Int, val label: String) {
    ULTRA_60(60, "60 FPS"),
    SMOOTH_30(30, "30 FPS"),
    CINEMA_24(24, "24 FPS");

    companion object {
        fun fromRaw(raw: String?): RenderFpsOption =
            entries.firstOrNull { it.name == raw } ?: SMOOTH_30
    }
}

enum class VideoFilterPreset(val label: String, val shaderMode: Int) {
    ORIGINAL("Original", 0),
    CINEMATIC("Cinematic", 1),
    VIVID("Vivid Pop", 2),
    WARM_GLOW("Warm Glow", 3),
    NOIR("Noir B&W", 4);

    companion object {
        fun fromRaw(raw: String?): VideoFilterPreset =
            entries.firstOrNull { it.name == raw } ?: ORIGINAL
    }
}

enum class BackgroundBeatPreset(val label: String) {
    LOFI_CHILL("Lo-Fi Chill"),
    HYPE_PULSE("Hype Beat"),
    AMBIENT_CLEAN("Soft Ambient"),
    NONE("No Music");

    companion object {
        fun fromRaw(raw: String?): BackgroundBeatPreset =
            entries.firstOrNull { it.name == raw } ?: LOFI_CHILL
    }
}

enum class ClipCountOption(
    val shortLabel: String,
    val description: String,
    val fixedCount: Int?, // null = AUTO maximum quality clips based on video length
) {
    AUTO("Auto (Max)", "AI picks max quality clips (up to 10)", null),
    THREE("3", "3 top hooks", 3),
    FIVE("5", "5 viral clips", 5),
    EIGHT("8", "8 deep-cut clips", 8);

    companion object {
        fun fromRaw(raw: String?): ClipCountOption =
            entries.firstOrNull { it.name == raw } ?: AUTO

        /**
         * Computes optimal maximum quality clip target for AUTO mode from real video duration & clip length.
         */
        fun resolveTargetCount(
            option: ClipCountOption,
            videoDurationSec: Long,
            durationOption: ClipDurationOption,
        ): Int {
            option.fixedCount?.let { return it.coerceIn(1, 10) }
            val safeDur = videoDurationSec.coerceAtLeast(15L)
            val avgClipLen = when (durationOption) {
                ClipDurationOption.SHORT_15 -> 16L
                ClipDurationOption.MEDIUM_30 -> 30L
                ClipDurationOption.LONG_60 -> 50L
                ClipDurationOption.AUTO -> 26L
            }
            val theoreticalMax = (safeDur / avgClipLen).toInt().coerceAtLeast(1)
            return when {
                safeDur < 40L -> 2
                safeDur < 95L -> theoreticalMax.coerceIn(2, 4)
                safeDur < 240L -> theoreticalMax.coerceIn(4, 6)
                safeDur < 600L -> theoreticalMax.coerceIn(6, 8)
                else -> theoreticalMax.coerceIn(7, 10)
            }
        }
    }
}

enum class MotionPanMode(
    val label: String,
    val description: String,
    val dampingAlpha: Float,
    val deadZone: Float,
    val allowSceneSnap: Boolean,
) {
    SMART_FOLLOW("Smart Follow", "Adaptive speaker tracking + cut snaps", 0.58f, 0.014f, true),
    CINEMA_GLIDE("Cinema Glide", "Ultra-smooth steadicam pan inertia", 0.28f, 0.022f, false),
    FAST_LOCK("Fast Lock", "Snappy high-speed speaker lock", 0.82f, 0.008f, true),
    LOCKED_CENTER("Manual Lock", "Locks framing to your chosen point", 0.0f, 1.0f, false);

    companion object {
        fun fromRaw(raw: String?): MotionPanMode =
            entries.firstOrNull { it.name == raw } ?: SMART_FOLLOW
    }
}

enum class ContentPreset(
    val label: String,
    val subtitle: String,
    val recommendedPanMode: MotionPanMode,
    val recommendedCaptionStyle: CaptionStyle,
    val recommendedFilter: VideoFilterPreset,
    val recommendedDuration: ClipDurationOption,
    val recommendedAutoZoom: Boolean,
    val recommendedFaceTracking: Boolean,
    val recommendedHookBanner: Boolean,
    val recommendedVignette: Boolean,
    val aiEditingPrompt: String,
) {
    AUTO_VIRAL(
        label = "Auto Viral",
        subtitle = "Smart hooks & dynamic speaker framing",
        recommendedPanMode = MotionPanMode.SMART_FOLLOW,
        recommendedCaptionStyle = CaptionStyle.CAPCUT_BOUNCE,
        recommendedFilter = VideoFilterPreset.ORIGINAL,
        recommendedDuration = ClipDurationOption.AUTO,
        recommendedAutoZoom = true,
        recommendedFaceTracking = true,
        recommendedHookBanner = true,
        recommendedVignette = true,
        aiEditingPrompt = "CONTENT STYLE: AUTO VIRAL — prioritize scroll-stopping hooks, curiosity gaps, and high-retention pacing.",
    ),
    PODCAST(
        label = "Podcast",
        subtitle = "Fast speaker lock, punchy debates & CapCut captions",
        recommendedPanMode = MotionPanMode.FAST_LOCK,
        recommendedCaptionStyle = CaptionStyle.CAPCUT_BOUNCE,
        recommendedFilter = VideoFilterPreset.WARM_GLOW,
        recommendedDuration = ClipDurationOption.MEDIUM_30,
        recommendedAutoZoom = true,
        recommendedFaceTracking = true,
        recommendedHookBanner = true,
        recommendedVignette = true,
        aiEditingPrompt = "CONTENT STYLE: PODCAST & INTERVIEWS — isolate complete thought-provoking answers, fiery debates, bold takes, or emotional stories where the speaker starts strong and lands a clear punchline. Keep verbatim spoken captions super tight.",
    ),
    NATURE(
        label = "Nature",
        subtitle = "Steadicam glide, vivid landscape color & clean screen",
        recommendedPanMode = MotionPanMode.CINEMA_GLIDE,
        recommendedCaptionStyle = CaptionStyle.MINIMAL,
        recommendedFilter = VideoFilterPreset.VIVID,
        recommendedDuration = ClipDurationOption.SHORT_15,
        recommendedAutoZoom = false,
        recommendedFaceTracking = false,
        recommendedHookBanner = false,
        recommendedVignette = false,
        aiEditingPrompt = "CONTENT STYLE: NATURE & WILDLIFE — pick visually breathtaking scenic sweeps, wildlife action, waterfalls, sunsets, or calm atmospheric reveals. Write poetic, concise captions that never clutter the scenery.",
    ),
    DOCUMENTARY(
        label = "Documentary",
        subtitle = "Story arcs, cinematic teal-orange grade & studio box",
        recommendedPanMode = MotionPanMode.CINEMA_GLIDE,
        recommendedCaptionStyle = CaptionStyle.CLEAN_BOX,
        recommendedFilter = VideoFilterPreset.CINEMATIC,
        recommendedDuration = ClipDurationOption.LONG_60,
        recommendedAutoZoom = false,
        recommendedFaceTracking = true,
        recommendedHookBanner = true,
        recommendedVignette = true,
        aiEditingPrompt = "CONTENT STYLE: DOCUMENTARY & STORYTELLING — select gripping narrative mini-chapters (setup -> mystery/tension -> surprising fact or reveal) with dramatic 40-60s pacing and authoritative documentary hooks.",
    ),
    GAMING_ACTION(
        label = "Gaming",
        subtitle = "Clutch moments, green pop captions & fast pan",
        recommendedPanMode = MotionPanMode.FAST_LOCK,
        recommendedCaptionStyle = CaptionStyle.CAPCUT_GREEN_POP,
        recommendedFilter = VideoFilterPreset.VIVID,
        recommendedDuration = ClipDurationOption.SHORT_15,
        recommendedAutoZoom = true,
        recommendedFaceTracking = true,
        recommendedHookBanner = true,
        recommendedVignette = true,
        aiEditingPrompt = "CONTENT STYLE: GAMING & SPORTS ACTION — capture intense clutch plays, hilarious fails, hype reactions, and high-energy callouts with punchy 12-22s pacing.",
    ),
    TUTORIAL(
        label = "Tutorial",
        subtitle = "Clear step-by-step tips & CapCut blue pill captions",
        recommendedPanMode = MotionPanMode.SMART_FOLLOW,
        recommendedCaptionStyle = CaptionStyle.CAPCUT_BLUE_BOX,
        recommendedFilter = VideoFilterPreset.ORIGINAL,
        recommendedDuration = ClipDurationOption.MEDIUM_30,
        recommendedAutoZoom = false,
        recommendedFaceTracking = true,
        recommendedHookBanner = true,
        recommendedVignette = true,
        aiEditingPrompt = "CONTENT STYLE: TUTORIAL & TECH HOW-TO — extract self-contained actionable tips, 'How to...' breakthroughs, and clear before/after demonstrations with crisp instructional captions.",
    );

    companion object {
        fun fromRaw(raw: String?): ContentPreset =
            entries.firstOrNull { it.name == raw } ?: AUTO_VIRAL
    }
}

enum class CaptionPosition(val label: String, val verticalRatio: Float) {
    TOP("Top", 0.22f),
    MIDDLE("Middle", 0.52f),
    BOTTOM("Bottom", 0.76f);

    companion object {
        fun fromRaw(raw: String?): CaptionPosition =
            entries.firstOrNull { it.name == raw } ?: BOTTOM
    }
}

enum class CaptionSizeOption(val label: String, val scale: Float) {
    COMPACT("Compact", 0.84f),
    STANDARD("Standard", 1.00f),
    LARGE("Large", 1.18f);

    companion object {
        fun fromRaw(raw: String?): CaptionSizeOption =
            entries.firstOrNull { it.name == raw } ?: STANDARD
    }
}

enum class IntroTransition(val label: String) {
    NONE("None"),
    FADE_IN("Fade In"),
    ZOOM_IN_PUNCH("Zoom Punch"),
    FLASH_WHITE("Flash Hit"),
    SLIDE_UP("Slide Up");

    companion object {
        fun fromRaw(raw: String?): IntroTransition =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

enum class ClipSfxType(val label: String) {
    WHOOSH("Whoosh"),
    BASS_DROP("Bass Drop"),
    POP("Pop"),
    CHIME("Chime"),
    WHIP("Whip Pan");

    companion object {
        fun fromRaw(raw: String?): ClipSfxType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: POP
    }
}

data class ClipSfxEvent(
    val timeSec: Float,
    val type: ClipSfxType,
    val gain: Float = 0.62f,
)

enum class SfxPackPreset(val label: String, val subtitle: String) {
    NONE("No SFX", "Clean original audio only"),
    VIRAL_POP("Viral Pop", "Hook whoosh + crisp CapCut pops"),
    CINEMA_BOOM("Cinema Boom", "Deep bass hit + subtle risers"),
    PODCAST_CRISP("Podcast Crisp", "Subtle hook chime + clean pop cues"),
    GAMING_HYPE("Gaming Hype", "Impact bass drop + whip snaps + pops");

    fun buildSfxTimeline(
        durationSec: Float,
        captionCueTimes: List<Float> = emptyList(),
        punchTimes: List<Float> = emptyList(),
    ): List<ClipSfxEvent> {
        if (this == NONE || durationSec <= 1f) return emptyList()
        val events = mutableListOf<ClipSfxEvent>()
        val safeDur = durationSec.coerceAtLeast(3f)

        // Opening 0.05s hook accent
        when (this) {
            VIRAL_POP -> events.add(ClipSfxEvent(0.05f, ClipSfxType.WHOOSH, 0.52f))
            CINEMA_BOOM -> events.add(ClipSfxEvent(0.04f, ClipSfxType.BASS_DROP, 0.62f))
            PODCAST_CRISP -> events.add(ClipSfxEvent(0.06f, ClipSfxType.CHIME, 0.42f))
            GAMING_HYPE -> {
                events.add(ClipSfxEvent(0.03f, ClipSfxType.BASS_DROP, 0.65f))
                events.add(ClipSfxEvent(0.20f, ClipSfxType.WHIP, 0.48f))
            }
            NONE -> return emptyList()
        }

        // Emphasis hits synced to zoom punch timestamps or evenly spaced caption beats
        val beatCandidates = if (punchTimes.isNotEmpty()) {
            punchTimes
        } else {
            captionCueTimes.filter { it in 2.0f..(safeDur - 1.5f) }
        }

        var lastTime = 1.2f
        val maxExtraHits = when (this) {
            PODCAST_CRISP -> 3
            CINEMA_BOOM -> 3
            VIRAL_POP -> 5
            GAMING_HYPE -> 6
            NONE -> 0
        }
        var added = 0
        for (t in beatCandidates.sorted()) {
            if (added >= maxExtraHits) break
            if (t >= lastTime + 2.4f && t <= safeDur - 1.0f) {
                val type = when (this) {
                    VIRAL_POP -> if (added % 2 == 0) ClipSfxType.POP else ClipSfxType.WHOOSH
                    CINEMA_BOOM -> if (added % 2 == 0) ClipSfxType.WHOOSH else ClipSfxType.BASS_DROP
                    PODCAST_CRISP -> if (added % 2 == 0) ClipSfxType.POP else ClipSfxType.CHIME
                    GAMING_HYPE -> when (added % 3) {
                        0 -> ClipSfxType.WHIP
                        1 -> ClipSfxType.POP
                        else -> ClipSfxType.BASS_DROP
                    }
                    NONE -> ClipSfxType.POP
                }
                val gain = when (this) {
                    PODCAST_CRISP -> 0.34f
                    CINEMA_BOOM -> 0.46f
                    VIRAL_POP -> 0.44f
                    GAMING_HYPE -> 0.52f
                    NONE -> 0f
                }
                events.add(ClipSfxEvent(t, type, gain))
                lastTime = t
                added++
            }
        }
        return events.sortedBy { it.timeSec }
    }

    companion object {
        fun fromRaw(raw: String?): SfxPackPreset =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

val ContentPreset.recommendedIntroTransition: IntroTransition
    get() = when (this) {
        ContentPreset.AUTO_VIRAL -> IntroTransition.ZOOM_IN_PUNCH
        ContentPreset.PODCAST -> IntroTransition.FADE_IN
        ContentPreset.NATURE -> IntroTransition.FADE_IN
        ContentPreset.DOCUMENTARY -> IntroTransition.FADE_IN
        ContentPreset.GAMING_ACTION -> IntroTransition.FLASH_WHITE
        ContentPreset.TUTORIAL -> IntroTransition.SLIDE_UP
    }

val ContentPreset.recommendedSfxPack: SfxPackPreset
    get() = when (this) {
        ContentPreset.AUTO_VIRAL -> SfxPackPreset.VIRAL_POP
        ContentPreset.PODCAST -> SfxPackPreset.PODCAST_CRISP
        ContentPreset.NATURE -> SfxPackPreset.NONE
        ContentPreset.DOCUMENTARY -> SfxPackPreset.CINEMA_BOOM
        ContentPreset.GAMING_ACTION -> SfxPackPreset.GAMING_HYPE
        ContentPreset.TUTORIAL -> SfxPackPreset.PODCAST_CRISP
    }

val ContentPreset.recommendedVoiceBoost: Boolean
    get() = this == ContentPreset.PODCAST || this == ContentPreset.TUTORIAL || this == ContentPreset.DOCUMENTARY

data class AiDirectorBlueprint(
    val directorSummary: String,
    val introTransition: IntroTransition,
    val sfxPack: SfxPackPreset,
    val filterPreset: VideoFilterPreset,
    val motionPanMode: MotionPanMode,
    val captionStyle: CaptionStyle,
    val backgroundBeat: BackgroundBeatPreset,
    val zoomPunchesEnabled: Boolean,
    val zoomPunchTimesSec: List<Float>,
    val cameraShakeEnabled: Boolean,
    val voiceClarityBoost: Boolean,
    val showHookBanner: Boolean,
    val cinematicVignette: Boolean,
)

enum class FramingLayoutMode(
    val shaderMode: Int,
    val label: String,
    val description: String,
) {
    FACE_CROP(
        shaderMode = 0,
        label = "Face Crop",
        description = "Full-screen vertical crop actively tracking speaker faces",
    ),
    BLUR_CINEMA(
        shaderMode = 1,
        label = "Blur Cinema",
        description = "Full widescreen video centered over live GPU-blurred backdrop",
    ),
    DUAL_SPLIT_PODCAST(
        shaderMode = 2,
        label = "Dual Split",
        description = "Top & bottom split-screen locking two podcast hosts at once",
    );

    val shortLabel: String get() = label

    companion object {
        fun fromRaw(raw: String?): FramingLayoutMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FACE_CROP
    }
}

enum class ClipSpeedOption(
    val multiplier: Float,
    val label: String,
    val description: String,
) {
    NORMAL_1_0X(1.0f, "1.0x", "Original natural pace"),
    SNAP_1_15X(1.15f, "1.15x", "Snappy viral retention boost (pitch-locked)"),
    FAST_1_25X(1.25f, "1.25x", "High-energy Shorts/TikTok pace (pitch-locked)");

    val shortLabel: String get() = label
    val subtitle: String get() = description

    companion object {
        fun fromRaw(raw: String?): ClipSpeedOption =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NORMAL_1_0X
    }
}

data class StudioRenderOptions(
    val contentPreset: ContentPreset = ContentPreset.AUTO_VIRAL,
    val framingLayout: FramingLayoutMode = FramingLayoutMode.FACE_CROP,
    val clipSpeed: ClipSpeedOption = ClipSpeedOption.NORMAL_1_0X,
    val exportQuality: ExportQualityOption = ExportQualityOption.HD_720P,
    val lowEndDeviceMode: Boolean = false,
    val focusTopic: String = "",
    val fpsOption: RenderFpsOption = RenderFpsOption.SMOOTH_30,
    val filterPreset: VideoFilterPreset = VideoFilterPreset.ORIGINAL,
    val motionPanMode: MotionPanMode = MotionPanMode.SMART_FOLLOW,
    val autoZoomEnabled: Boolean = true,
    val manualZoomOverride: Float? = null, // null = automatic adaptive zoom, else 1.00f..1.35f
    val verticalHeadroom: Float? = null,   // null = auto upper-third (0.35), else 0.22f..0.52f
    val captionPosition: CaptionPosition = CaptionPosition.BOTTOM,
    val captionSize: CaptionSizeOption = CaptionSizeOption.STANDARD,
    val showHookBanner: Boolean = true,
    val cinematicVignette: Boolean = true,
    val introTransition: IntroTransition = IntroTransition.NONE,
    val sfxPack: SfxPackPreset = SfxPackPreset.NONE,
    val zoomPunchesEnabled: Boolean = false,
    val zoomPunchTimesSec: List<Float> = emptyList(),
    val cameraShakeEnabled: Boolean = false,
    val voiceClarityBoost: Boolean = false,
    val audioSyncOffsetMs: Int = 0, // Fine-tune lip-sync (-500..+500 ms)
    val directorSummary: String? = null,
    val voiceoverForLinks: Boolean = false,
    val backgroundBeat: BackgroundBeatPreset = BackgroundBeatPreset.NONE,
    val watermarkText: String? = null,
    val showProgressBar: Boolean = true,
    val autoBestEdit: Boolean = false,
) {
    val effectiveFpsOption: RenderFpsOption
        get() = if (lowEndDeviceMode) RenderFpsOption.CINEMA_24 else fpsOption

    val effectiveExportQuality: ExportQualityOption
        get() = if (lowEndDeviceMode) ExportQualityOption.HD_720P else exportQuality

    val needsAudioDspMix: Boolean
        get() = sfxPack != SfxPackPreset.NONE ||
            backgroundBeat != BackgroundBeatPreset.NONE ||
            voiceClarityBoost ||
            clipSpeed != ClipSpeedOption.NORMAL_1_0X
}

@Keep
@IgnoreExtraProperties
data class UserSettings(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Creator",
    val notificationsEnabled: Boolean = true,
    val defaultCaptionsEnabled: Boolean = true,
    val defaultFaceTrackingEnabled: Boolean = true,
    val defaultCaptionStyle: String = CaptionStyle.BOLD_POP.name,
    val defaultCaptionLanguage: String = CaptionLanguage.AUTO.code,
    val totalClipsGenerated: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class GeneratedClip(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val openingHook: String = "",
    val hookSummary: String = "",
    val sourceType: String = ClipSourceType.UPLOAD.name,
    val sourceLabel: String = "",
    val sourceUrl: String? = null,
    val localFilePath: String? = null,
    val thumbnailUrl: String? = null,
    val startTimeSec: Long = 0L,
    val endTimeSec: Long = 15L,
    val durationSec: Long = 15L,
    val aspectRatio: String = AspectRatioOption.VERTICAL_9_16.wireValue,
    val viralScore: Long = 85L,
    val captionsEnabled: Boolean = true,
    val captionStyle: String = CaptionStyle.BOLD_POP.name,
    val captionLanguage: String = CaptionLanguage.AUTO.code,
    val captionText: String = "",
    val faceTrackingEnabled: Boolean = true,
    val faceCenterX: Double = 0.5,
    val faceCenterY: Double = 0.38,
    val faceDetectedCount: Long = 0L,
    val hashtags: List<String> = emptyList(),
    val exportedCount: Long = 0L,
    val favorite: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val resolvedSourceType: ClipSourceType
        get() = ClipSourceType.fromRaw(sourceType)

    val resolvedCaptionStyle: CaptionStyle
        get() = CaptionStyle.fromRaw(captionStyle)

    val resolvedCaptionLanguage: CaptionLanguage
        get() = CaptionLanguage.fromCode(captionLanguage)

    val resolvedAspectRatio: AspectRatioOption
        get() = AspectRatioOption.fromWire(aspectRatio)
}

data class CaptionCue(
    val startSec: Float,
    val text: String,
)

fun parseCaptionCues(captionText: String, totalDurationSec: Long): List<CaptionCue> {
    val lines = captionText.lines().map { it.trim() }.filter { it.isNotBlank() }
    if (lines.isEmpty()) return emptyList()

    // Supports: "00:01 text", "0:01.5 text", "[00:01,500] text", "00:01: text", "00:01 - text", "00:01:05 text"
    val timeRegex = Regex("^\\[?(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})(?:[.,](\\d{1,3}))?\\]?\\s*[-–:|]?\\s*(.+)$")
    val parsed = lines.mapIndexedNotNull { index, line ->
        val match = timeRegex.matchEntire(line)
        if (match != null) {
            val hrs = match.groupValues[1].toIntOrNull() ?: 0
            val mins = match.groupValues[2].toIntOrNull() ?: 0
            val secs = match.groupValues[3].toIntOrNull() ?: 0
            val fracRaw = match.groupValues[4]
            val frac = when (fracRaw.length) {
                0 -> 0f
                1 -> (fracRaw.toFloatOrNull() ?: 0f) / 10f
                2 -> (fracRaw.toFloatOrNull() ?: 0f) / 100f
                else -> (fracRaw.take(3).toFloatOrNull() ?: 0f) / 1000f
            }
            val text = match.groupValues[5].trim()
            if (text.isEmpty()) null
            else CaptionCue(startSec = (hrs * 3600 + mins * 60 + secs).toFloat() + frac, text = text)
        } else {
            val spacing = (totalDurationSec.coerceAtLeast(3L).toFloat()) / lines.size.coerceAtLeast(1)
            CaptionCue(startSec = index * spacing, text = line)
        }
    }
    return parsed.sortedBy { it.startSec }
}

fun formatTimecode(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val mins = safe / 60
    val secs = safe % 60
    return "%02d:%02d".format(mins, secs)
}

package com.example

import com.example.data.AspectRatioOption
import com.example.data.CaptionStyle
import com.example.data.ClipDurationOption
import com.example.data.ClipSourceType
import com.example.data.GeneratedClip
import com.example.data.UserSettings
import com.example.data.formatTimecode
import com.example.data.parseCaptionCues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipPulseUnitTest {

    @Test
    fun `aspect ratio options support 9_16 default plus 4_5 and 1_1 with 16px macroblock-aligned HD encoder dimensions`() {
        assertEquals(AspectRatioOption.VERTICAL_9_16, AspectRatioOption.fromWire(null))
        assertEquals(AspectRatioOption.VERTICAL_9_16, AspectRatioOption.fromWire("9:16"))
        assertEquals(720, AspectRatioOption.VERTICAL_9_16.renderWidth)
        assertEquals(1280, AspectRatioOption.VERTICAL_9_16.renderHeight)

        assertEquals(AspectRatioOption.PORTRAIT_4_5, AspectRatioOption.fromWire("4:5"))
        assertEquals(720, AspectRatioOption.PORTRAIT_4_5.renderWidth)
        assertEquals(896, AspectRatioOption.PORTRAIT_4_5.renderHeight)

        assertEquals(AspectRatioOption.SQUARE_1_1, AspectRatioOption.fromWire("1:1"))
        assertEquals(720, AspectRatioOption.SQUARE_1_1.renderWidth)
        assertEquals(720, AspectRatioOption.SQUARE_1_1.renderHeight)

        // All H.264 encoder dimensions must be 16-pixel macroblock aligned and match aspect ratio closely
        AspectRatioOption.entries.forEach { opt ->
            assertEquals("Width must be divisible by 16 for ${opt.name}", 0, opt.renderWidth % 16)
            assertEquals("Height must be divisible by 16 for ${opt.name}", 0, opt.renderHeight % 16)
            val actualRatio = opt.renderWidth.toFloat() / opt.renderHeight.toFloat()
            assertEquals(opt.ratio, actualRatio, 0.015f)
        }
    }

    @Test
    fun `duration variation options cover Auto and fixed presets with valid ranges`() {
        assertEquals(ClipDurationOption.AUTO, ClipDurationOption.fromRaw("INVALID"))
        assertEquals(12L, ClipDurationOption.AUTO.minSec)
        assertEquals(60L, ClipDurationOption.AUTO.maxSec)

        assertEquals(10L, ClipDurationOption.SHORT_15.minSec)
        assertEquals(20L, ClipDurationOption.SHORT_15.maxSec)

        assertEquals(25L, ClipDurationOption.MEDIUM_30.minSec)
        assertEquals(40L, ClipDurationOption.MEDIUM_30.maxSec)

        assertEquals(45L, ClipDurationOption.LONG_60.minSec)
        assertEquals(60L, ClipDurationOption.LONG_60.maxSec)

        ClipDurationOption.entries.forEach { option ->
            assertTrue(option.minSec < option.maxSec)
            assertTrue(option.shortLabel.isNotBlank())
        }
    }

    @Test
    fun `platform URL detection identifies YouTube, TikTok, Instagram Reels, and Web links`() {
        assertEquals(ClipSourceType.YOUTUBE, ClipSourceType.detectFromUrl("https://www.youtube.com/watch?v=abc"))
        assertEquals(ClipSourceType.YOUTUBE, ClipSourceType.detectFromUrl("https://youtu.be/abc"))
        assertEquals(ClipSourceType.TIKTOK, ClipSourceType.detectFromUrl("https://www.tiktok.com/@user/video/123"))
        assertEquals(ClipSourceType.INSTAGRAM, ClipSourceType.detectFromUrl("https://www.instagram.com/reel/abc/"))
        assertEquals(ClipSourceType.WEB, ClipSourceType.detectFromUrl("https://vimeo.com/987654"))
    }

    @Test
    fun `caption cue parser handles timed cues and auto-spaced fallback lines`() {
        val timed = parseCaptionCues(
            "00:00 Watch this editing trick\n00:05 Face tracking locks on\n00:12 Export to Reels",
            totalDurationSec = 18L
        )
        assertEquals(3, timed.size)
        assertEquals(0f, timed[0].startSec, 0.01f)
        assertEquals("Watch this editing trick", timed[0].text)
        assertEquals(5f, timed[1].startSec, 0.01f)
        assertEquals(12f, timed[2].startSec, 0.01f)

        val plain = parseCaptionCues("Line one\nLine two\nLine three", totalDurationSec = 15L)
        assertEquals(3, plain.size)
        assertEquals(0f, plain[0].startSec, 0.01f)
        assertEquals(5f, plain[1].startSec, 0.01f)
        assertEquals(10f, plain[2].startSec, 0.01f)
    }

    @Test
    fun `timecode formatting and Firestore model defaults remain crash-safe`() {
        assertEquals("00:00", formatTimecode(0L))
        assertEquals("00:09", formatTimecode(9L))
        assertEquals("01:05", formatTimecode(65L))
        assertEquals("00:00", formatTimecode(-5L))

        val defaultClip = GeneratedClip()
        assertEquals("", defaultClip.id)
        assertEquals("", defaultClip.openingHook)
        assertEquals(AspectRatioOption.VERTICAL_9_16, defaultClip.resolvedAspectRatio)
        assertEquals(CaptionStyle.BOLD_POP, defaultClip.resolvedCaptionStyle)
        assertEquals(com.example.data.CaptionLanguage.AUTO, defaultClip.resolvedCaptionLanguage)
        assertTrue(defaultClip.captionsEnabled)
        assertTrue(defaultClip.faceTrackingEnabled)
        assertFalse(defaultClip.favorite)

        val defaultSettings = UserSettings()
        assertTrue(defaultSettings.notificationsEnabled)
        assertTrue(defaultSettings.defaultCaptionsEnabled)
        assertTrue(defaultSettings.defaultFaceTrackingEnabled)
        assertEquals("AUTO", defaultSettings.defaultCaptionLanguage)
    }

    @Test
    fun `caption styles and multi-language options resolve accurately including CapCut styles and RTL scripts`() {
        assertEquals(13, CaptionStyle.entries.size)
        assertEquals(CaptionStyle.CAPCUT_BOUNCE, CaptionStyle.fromRaw("CAPCUT_BOUNCE"))
        assertEquals(CaptionStyle.CAPCUT_GREEN_POP, CaptionStyle.fromRaw("CAPCUT_GREEN_POP"))
        assertEquals(CaptionStyle.CAPCUT_RED_HIGHLIGHT, CaptionStyle.fromRaw("CAPCUT_RED_HIGHLIGHT"))
        assertEquals(CaptionStyle.CAPCUT_BLUE_BOX, CaptionStyle.fromRaw("CAPCUT_BLUE_BOX"))
        assertEquals(CaptionStyle.CAPCUT_YELLOW_STROKE, CaptionStyle.fromRaw("CAPCUT_YELLOW_STROKE"))
        assertEquals(CaptionStyle.CAPCUT_GLOW_WAVE, CaptionStyle.fromRaw("CAPCUT_GLOW_WAVE"))
        assertTrue(CaptionStyle.CAPCUT_BOUNCE.isWordSynced)
        assertTrue(CaptionStyle.CAPCUT_GREEN_POP.isWordSynced)
        assertTrue(CaptionStyle.CAPCUT_RED_HIGHLIGHT.isWordSynced)
        assertTrue(CaptionStyle.CAPCUT_BLUE_BOX.isWordSynced)
        assertTrue(CaptionStyle.CAPCUT_GLOW_WAVE.isWordSynced)
        assertEquals(CaptionStyle.KARAOKE_HIGHLIGHT, CaptionStyle.fromRaw("KARAOKE_HIGHLIGHT"))
        assertEquals(CaptionStyle.HORMOZI_IMPACT, CaptionStyle.fromRaw("HORMOZI_IMPACT"))
        assertEquals(CaptionStyle.GRADIENT_PILL, CaptionStyle.fromRaw("GRADIENT_PILL"))
        assertEquals(CaptionStyle.BOLD_POP, CaptionStyle.fromRaw("UNKNOWN"))

        assertEquals(13, com.example.data.CaptionLanguage.entries.size)
        val urdu = com.example.data.CaptionLanguage.fromCode("UR")
        assertTrue(urdu.isRtl)
        assertEquals("Urdu", urdu.englishName)

        val arabic = com.example.data.CaptionLanguage.fromCode("ar")
        assertTrue(arabic.isRtl)

        val spanish = com.example.data.CaptionLanguage.fromCode("ES")
        assertFalse(spanish.isRtl)
        assertEquals("Español", spanish.nativeLabel)

        assertEquals(com.example.data.CaptionLanguage.AUTO, com.example.data.CaptionLanguage.fromCode("ZZ"))
    }

    @Test
    fun `user Gemini API key masking and live model selection work safely`() {
        val masked = com.example.auth.GeminiKeyStore.maskKey("AIzaSyDUMMYTESTKEY1234567890ABCD")
        assertTrue(masked.startsWith("AIza"))
        assertTrue(masked.endsWith("ABCD"))
        assertFalse(masked.contains("DUMMYTESTKEY"))
        assertEquals("••••••••", com.example.auth.GeminiKeyStore.maskKey("short"))
        assertEquals("••••••••", com.example.auth.GeminiKeyStore.maskKey(null))

        val service = com.example.ai.ClipAiService()
        assertEquals(
            "gemini-2.5-flash",
            service.selectBestModel(listOf("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.5-flash-lite"))
        )
        assertEquals(
            "gemini-2.5-flash",
            service.selectBestModel(listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash"))
        )
        assertEquals(
            "gemini-2.5-flash",
            service.selectBestModel(emptyList())
        )
    }

    @Test
    fun `face motion track smooths speaker movement and interpolates pan coordinates`() {
        val raw = listOf(
            com.example.media.FaceMotionPoint(0f, 0.28f, 0.36f, 0.2f, detected = true),
            com.example.media.FaceMotionPoint(3f, 0.29f, 0.36f, 0.2f, detected = true), // inside dead-zone
            com.example.media.FaceMotionPoint(6f, 0.72f, 0.42f, 0.2f, detected = true), // speaker moves right
            com.example.media.FaceMotionPoint(9f, 0.50f, 0.38f, 0.2f, detected = false), // brief turn away holds track
            com.example.media.FaceMotionPoint(12f, 0.74f, 0.40f, 0.2f, detected = true),
        )
        val track = com.example.media.FaceMotionTrack.buildSmoothed(raw, maxFacesDetected = 2)
        assertEquals(5, track.points.size)
        assertEquals(2, track.maxFacesDetected)
        assertTrue(track.motionSpanX > 0.15f)

        val (startX, _) = track.sampleAt(0f, 0.5f, 0.38f)
        val (midX, _) = track.sampleAt(4.5f, 0.5f, 0.38f)
        val (endX, _) = track.sampleAt(12f, 0.5f, 0.38f)
        assertTrue(startX < endX)
        assertTrue(midX in 0.06f..0.94f)
        assertTrue(endX in 0.06f..0.94f)

        // Verify hard scene-cut snaps cleanly between left & right podcast speakers without sliding across mid-frame
        val cutPoints = listOf(
            com.example.media.FaceMotionPoint(0f, 0.22f, 0.34f, 0.16f, detected = true, isSceneCut = false),
            com.example.media.FaceMotionPoint(4f, 0.80f, 0.34f, 0.16f, detected = true, isSceneCut = true),
        )
        val cutTrack = com.example.media.FaceMotionTrack.buildSmoothed(cutPoints, maxFacesDetected = 2)
        val beforeCut = cutTrack.sampleFrameAt(2.0f, 0.5f, 0.36f)
        val afterCut = cutTrack.sampleFrameAt(3.8f, 0.5f, 0.36f)
        assertEquals(0.22f, beforeCut.centerX, 0.02f)
        assertEquals(0.80f, afterCut.centerX, 0.02f)
    }

    @Test
    fun `generation status computes exact clamped percentage and coordinator diagnoses errors cleanly`() {
        val running = com.example.ui.GenerationStatus.Running(
            stepIndex = 3,
            totalSteps = 4,
            stageLabel = "Reframing 9:16 clip 2/3",
            detail = "Encoding video",
            progress = 0.736f,
            currentClipIndex = 2,
            totalClips = 3,
        )
        assertEquals(74, running.percent)

        val clampedHigh = running.copy(progress = 1.4f)
        assertEquals(100, clampedHigh.percent)
        val clampedLow = running.copy(progress = -0.2f)
        assertEquals(0, clampedLow.percent)

        val (offlineMsg, offlineTech) = com.example.service.ClipGenerationCoordinator.diagnoseError(
            java.net.UnknownHostException("generativelanguage.googleapis.com"),
            "AI analyzing hooks"
        )
        assertTrue(offlineMsg.contains("No internet", ignoreCase = true))
        assertTrue(offlineTech.contains("UnknownHostException"))

        val (quotaMsg, _) = com.example.service.ClipGenerationCoordinator.diagnoseError(
            IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded"),
            "AI analyzing hooks"
        )
        assertTrue(quotaMsg.contains("quota", ignoreCase = true))

        val (keyMsg, _) = com.example.service.ClipGenerationCoordinator.diagnoseError(
            IllegalStateException("HTTP 403 API key not valid"),
            "AI analyzing hooks"
        )
        assertTrue(keyMsg.contains("API key", ignoreCase = true))
    }

    @Test
    fun `GPU normalized face crop window tracks speaker horizontally and respects zoom and bounds`() {
        // 16:9 landscape source -> 9:16 vertical clip
        val leftFocus = com.example.media.computeNormalizedFaceCrop(
            displayWidth = 1920,
            displayHeight = 1080,
            targetWidth = 576,
            targetHeight = 1024,
            focusX = 0.25f,
            focusY = 0.36f,
            zoom = 1.0f,
        )
        val rightFocus = com.example.media.computeNormalizedFaceCrop(
            displayWidth = 1920,
            displayHeight = 1080,
            targetWidth = 576,
            targetHeight = 1024,
            focusX = 0.78f,
            focusY = 0.36f,
            zoom = 1.0f,
        )
        assertTrue("Crop width should be narrow vertical slice of 16:9", leftFocus.glWidth in 0.25f..0.40f)
        assertEquals(1.0f, leftFocus.glHeight, 0.01f)
        assertTrue("Right focus should pan crop window rightward", rightFocus.glLeft > leftFocus.glLeft + 0.35f)
        assertTrue(leftFocus.glLeft >= 0f && leftFocus.glLeft + leftFocus.glWidth <= 1.001f)
        assertTrue(rightFocus.glLeft >= 0f && rightFocus.glLeft + rightFocus.glWidth <= 1.001f)

        // Zoomed crop should narrow both width & height
        val zoomed = com.example.media.computeNormalizedFaceCrop(
            displayWidth = 1920,
            displayHeight = 1080,
            targetWidth = 576,
            targetHeight = 1024,
            focusX = 0.5f,
            focusY = 0.35f,
            zoom = 1.2f,
        )
        assertTrue(zoomed.glWidth < leftFocus.glWidth)
        assertTrue(zoomed.glHeight < leftFocus.glHeight)

        // Verify upper-third headroom vertical framing vs center framing and adaptive zoom scaling
        val wideZoom = com.example.media.computeAdaptiveFramingZoom(faceScale = 0.10f, progress = 0.5f, faceTrackingEnabled = true)
        val closeupZoom = com.example.media.computeAdaptiveFramingZoom(faceScale = 0.34f, progress = 0.5f, faceTrackingEnabled = true)
        assertTrue("Wide shot should punch in more than tight close-up", wideZoom > closeupZoom + 0.10f)
        assertEquals(1.0f, closeupZoom, 0.01f)
    }

    @Test
    fun `studio render presets and procedural beat synthesizer produce non-silent stereo PCM and waveform envelope`() {
        assertEquals(60, com.example.data.RenderFpsOption.ULTRA_60.fps)
        assertEquals(30, com.example.data.RenderFpsOption.SMOOTH_30.fps)
        assertEquals(24, com.example.data.RenderFpsOption.CINEMA_24.fps)
        assertEquals(5, com.example.data.VideoFilterPreset.entries.size)
        assertEquals(4, com.example.data.BackgroundBeatPreset.entries.size)
        assertEquals(
            com.example.data.VideoFilterPreset.CINEMATIC,
            com.example.data.VideoFilterPreset.fromRaw("CINEMATIC")
        )
        assertEquals(
            com.example.data.BackgroundBeatPreset.HYPE_PULSE,
            com.example.data.BackgroundBeatPreset.fromRaw("HYPE_PULSE")
        )

        // Verify procedural stereo PCM output is non-silent and populates energy envelope for every active beat
        listOf(
            com.example.data.BackgroundBeatPreset.LOFI_CHILL,
            com.example.data.BackgroundBeatPreset.HYPE_PULSE,
            com.example.data.BackgroundBeatPreset.AMBIENT_CLEAN,
        ).forEach { preset ->
            val envelope = FloatArray(32)
            val pcm = com.example.media.ClipAudioSynthesizer.generateMixedStereoPcm(
                totalFrames = 44100, // 1 full second
                beatPreset = preset,
                voiceMono = null,
                envelopeOut = envelope,
            )
            assertEquals(44100 * 4, pcm.size)
            val hasAudioSignal = pcm.any { it.toInt() != 0 }
            assertTrue("Beat $preset must synthesize audible PCM signal", hasAudioSignal)
            assertTrue("Beat $preset must populate waveform envelope", envelope.maxOrNull()!! > 0.02f)
        }
    }

    @Test
    fun `Auto clip count scales dynamically up to 10 clips based on video duration`() {
        val autoShort = com.example.data.ClipCountOption.resolveTargetCount(
            com.example.data.ClipCountOption.AUTO, 35L, ClipDurationOption.AUTO
        )
        val autoMedium = com.example.data.ClipCountOption.resolveTargetCount(
            com.example.data.ClipCountOption.AUTO, 200L, ClipDurationOption.AUTO
        )
        val autoLong = com.example.data.ClipCountOption.resolveTargetCount(
            com.example.data.ClipCountOption.AUTO, 1200L, ClipDurationOption.AUTO
        )
        assertEquals(2, autoShort)
        assertTrue("3-min video should target 4-6 Auto clips", autoMedium in 4..6)
        assertEquals(10, autoLong)

        assertEquals(
            3,
            com.example.data.ClipCountOption.resolveTargetCount(
                com.example.data.ClipCountOption.THREE, 900L, ClipDurationOption.AUTO
            )
        )
        assertEquals(
            5,
            com.example.data.ClipCountOption.resolveTargetCount(
                com.example.data.ClipCountOption.FIVE, 900L, ClipDurationOption.AUTO
            )
        )
        assertEquals(
            8,
            com.example.data.ClipCountOption.resolveTargetCount(
                com.example.data.ClipCountOption.EIGHT, 900L, ClipDurationOption.AUTO
            )
        )
    }

    @Test
    fun `MotionPanMode controls locked framing, smooth cinema glide, and fast cut snapping`() {
        val cutPoints = listOf(
            com.example.media.FaceMotionPoint(0f, 0.20f, 0.35f, 0.16f, detected = true, isSceneCut = false),
            com.example.media.FaceMotionPoint(4f, 0.80f, 0.35f, 0.16f, detected = true, isSceneCut = true),
        )
        val track = com.example.media.FaceMotionTrack.buildSmoothed(cutPoints, maxFacesDetected = 2)

        // Manual Lock ignores motion path and holds exact user point
        val locked = track.sampleFrameAt(
            elapsedSec = 3.9f,
            fallbackX = 0.42f,
            fallbackY = 0.33f,
            panMode = com.example.data.MotionPanMode.LOCKED_CENTER,
        )
        assertEquals(0.42f, locked.centerX, 0.001f)
        assertEquals(0.33f, locked.centerY, 0.001f)

        // Smart Follow snaps cleanly across scene cuts
        val smartAfterCut = track.sampleFrameAt(
            elapsedSec = 3.8f,
            fallbackX = 0.5f,
            fallbackY = 0.35f,
            panMode = com.example.data.MotionPanMode.SMART_FOLLOW,
        )
        assertEquals(0.80f, smartAfterCut.centerX, 0.02f)

        // Cinema Glide glides continuously without hard-snapping at mid-transition
        val cinemaMid = track.sampleFrameAt(
            elapsedSec = 2.0f,
            fallbackX = 0.5f,
            fallbackY = 0.35f,
            panMode = com.example.data.MotionPanMode.CINEMA_GLIDE,
        )
        assertTrue("Cinema Glide should be smoothly interpolating near center", cinemaMid.centerX in 0.40f..0.60f)
    }

    @Test
    fun `LinkMetadataFetcher validates safe public URLs and extracts YouTube IDs across link formats`() {
        val fetcher = com.example.media.LinkMetadataFetcher()

        assertTrue(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("https://www.tiktok.com/@creator/video/71234567890"))
        assertTrue(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("https://vimeo.com/123456789"))

        // Block unsafe schemes and private/loopback/link-local hosts
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("file:///etc/passwd"))
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("javascript:alert(1)"))
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("http://localhost:8080/video.mp4"))
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("http://127.0.0.1/video.mp4"))
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("http://192.168.1.10/video.mp4"))
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("http://10.0.0.5/video.mp4"))
        assertFalse(com.example.media.LinkMetadataFetcher.isSafePublicHttpUrl("http://169.254.169.254/latest/meta-data"))

        assertEquals("dQw4w9WgXcQ", fetcher.extractYouTubeId("https://youtu.be/dQw4w9WgXcQ?t=10"))
        assertEquals("dQw4w9WgXcQ", fetcher.extractYouTubeId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", fetcher.extractYouTubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&feature=share"))
    }

    @Test
    fun `ClipAiService auto-repairs truncated JSON responses from large Auto clip batches`() {
        val aiService = com.example.ai.ClipAiService()
        val truncatedJson = """
            ```json
            {"clips": [
              {"title": "Hook One", "openingHook": "Stop scrolling!", "hookSummary": "Fast opener", "startTimeSec": 4, "endTimeSec": 26, "viralScore": 94, "detectedLanguage": "EN", "captionLines": ["00:00 Stop scrolling!"], "hashtags": ["#shorts"]},
              {"title": "Hook Two", "openingHook": "Here is the \"secret\"", "hookSummary": "Big reveal", "startTimeSec": 40, "endTimeSec": 65, "viralScore": 91, "detectedLanguage": "EN", "captionLines": ["00:00 Here is the secret"], "hashtags": ["#viral"]},
              {"title": "Hook Three Cut Off", "openingHook": "This got trunca
        """.trimIndent()

        val recoveredSlices = aiService.extractCompleteClipJsonSlices(truncatedJson)
        assertEquals(2, recoveredSlices.size)
        assertTrue(recoveredSlices[0].contains("Hook One"))
        assertTrue(recoveredSlices[1].contains("Hook Two"))
    }

    @Test
    fun `WebViewStreamResolver strips player range parameters and classifies video, audio, progressive, and HLS streams`() {
        val rawChunked = "https://rr3---sn-test.googlevideo.com/videoplayback?expire=199999&itag=136&mime=video%2Fmp4&range=0-65535&rn=2&rbuf=1200&ump=1&srfvp=1&alr=yes&cver=2.2026&sig=ABC123"
        val stripped = com.example.media.WebViewStreamResolver.stripRangeParams(rawChunked)
        assertFalse(stripped.contains("range="))
        assertFalse(stripped.contains("rn="))
        assertFalse(stripped.contains("rbuf="))
        assertFalse(stripped.contains("ump="))
        assertFalse(stripped.contains("srfvp="))
        assertFalse(stripped.contains("alr="))
        assertFalse(stripped.contains("cver="))
        assertTrue(stripped.contains("itag=136"))
        assertTrue(stripped.contains("sig=ABC123"))

        assertEquals(
            com.example.media.WebViewStreamResolver.CapturedTrackKind.PROGRESSIVE_MP4,
            com.example.media.WebViewStreamResolver.classifyCapturedUrl(
                "https://rr1---sn-test.googlevideo.com/videoplayback?itag=18&mime=video%2Fmp4"
            )
        )
        assertEquals(
            com.example.media.WebViewStreamResolver.CapturedTrackKind.VIDEO_MP4,
            com.example.media.WebViewStreamResolver.classifyCapturedUrl(rawChunked)
        )
        assertEquals(
            com.example.media.WebViewStreamResolver.CapturedTrackKind.AUDIO_MP4,
            com.example.media.WebViewStreamResolver.classifyCapturedUrl(
                "https://rr2---sn-test.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4"
            )
        )
        assertEquals(
            com.example.media.WebViewStreamResolver.CapturedTrackKind.HLS,
            com.example.media.WebViewStreamResolver.classifyCapturedUrl(
                "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1999/playlist/index.m3u8"
            )
        )
    }

    @Test
    fun `ContentPreset studio presets configure Podcast, Nature, and Documentary settings cleanly`() {
        assertEquals(6, com.example.data.ContentPreset.entries.size)

        val podcast = com.example.data.ContentPreset.PODCAST
        assertEquals(com.example.data.MotionPanMode.FAST_LOCK, podcast.recommendedPanMode)
        assertEquals(CaptionStyle.CAPCUT_BOUNCE, podcast.recommendedCaptionStyle)
        assertTrue(podcast.recommendedFaceTracking)

        val nature = com.example.data.ContentPreset.NATURE
        assertEquals(com.example.data.MotionPanMode.CINEMA_GLIDE, nature.recommendedPanMode)
        assertEquals(com.example.data.VideoFilterPreset.VIVID, nature.recommendedFilter)
        assertFalse(nature.recommendedFaceTracking)
        assertFalse(nature.recommendedHookBanner)

        val doc = com.example.data.ContentPreset.DOCUMENTARY
        assertEquals(com.example.data.VideoFilterPreset.CINEMATIC, doc.recommendedFilter)
        assertEquals(ClipDurationOption.LONG_60, doc.recommendedDuration)
        assertTrue(doc.recommendedVignette)

        assertEquals(com.example.data.CaptionPosition.TOP, com.example.data.CaptionPosition.fromRaw("TOP"))
        assertEquals(com.example.data.CaptionPosition.BOTTOM, com.example.data.CaptionPosition.fromRaw("BAD"))
        assertEquals(com.example.data.CaptionSizeOption.LARGE, com.example.data.CaptionSizeOption.fromRaw("LARGE"))
        assertEquals(com.example.data.CaptionSizeOption.STANDARD, com.example.data.CaptionSizeOption.fromRaw(null))
    }

    @Test
    fun `SocialPublishPackage formats platform-specific post copy for YouTube Shorts, Facebook Reels, and TikTok`() {
        val pkg = com.example.media.SocialPublishPackage(
            title = "Why 90% of Creators Miss This",
            description = "Watch the exact camera trick that doubles retention.",
            hashtags = listOf("#viral", "#editing"),
            tags = listOf("creator tips", "video editing", "viral shorts"),
        )

        val ytCopy = com.example.media.ClipExportManager.formatPostCopy(pkg, com.example.media.SocialTarget.YOUTUBE_SHORTS)
        assertTrue(ytCopy.contains("Why 90% of Creators Miss This"))
        assertTrue(ytCopy.contains("#Shorts"))
        assertTrue(ytCopy.contains("Tags: creator tips, video editing, viral shorts"))

        val fbCopy = com.example.media.ClipExportManager.formatPostCopy(pkg, com.example.media.SocialTarget.FACEBOOK_REELS)
        assertTrue(fbCopy.contains("#Reels"))
        assertTrue(fbCopy.contains("Tags: creator tips"))

        val ttCopy = com.example.media.ClipExportManager.formatPostCopy(pkg, com.example.media.SocialTarget.TIKTOK)
        assertTrue(ttCopy.contains("#fyp"))
        assertFalse(ttCopy.contains("Tags:"))
    }

    @Test
    fun `SFX pack presets build timestamped SFX timelines and native audio mixer blends voice clarity, SFX, and ducked beats`() {
        assertTrue(com.example.data.SfxPackPreset.NONE.buildSfxTimeline(15f).isEmpty())

        val viralTimeline = com.example.data.SfxPackPreset.VIRAL_POP.buildSfxTimeline(
            durationSec = 18f,
            captionCueTimes = listOf(0f, 3.2f, 6.8f, 11.4f, 15.0f),
        )
        assertTrue("VIRAL_POP should emit opening whoosh + caption pop accents", viralTimeline.size >= 3)
        assertEquals(com.example.data.ClipSfxType.WHOOSH, viralTimeline.first().type)
        assertTrue(viralTimeline.all { it.timeSec in 0f..18f })

        val gamingTimeline = com.example.data.SfxPackPreset.GAMING_HYPE.buildSfxTimeline(
            durationSec = 15f,
            punchTimes = listOf(3.0f, 7.0f, 11.0f),
        )
        assertEquals(com.example.data.ClipSfxType.BASS_DROP, gamingTimeline.first().type)
        assertTrue(gamingTimeline.any { it.type == com.example.data.ClipSfxType.WHIP })

        // Verify pure-Kotlin DSP mixer outputs non-silent 16-bit stereo PCM for voice boost + SFX + ducked beat
        val totalFrames = 44100 // 1 second
        val quietVoiceL = FloatArray(totalFrames) { i ->
            (0.05 * kotlin.math.sin(2.0 * kotlin.math.PI * 300.0 * i / 44100.0)).toFloat()
        }
        val quietVoiceR = quietVoiceL.copyOf()

        val rawPcm = com.example.media.ClipAudioMixer.mixAudioTimelineToStereoPcm(
            srcLeft = quietVoiceL,
            srcRight = quietVoiceR,
            totalFrames = totalFrames,
            voiceClarityBoost = false,
            sfxEvents = emptyList(),
            beatPreset = com.example.data.BackgroundBeatPreset.NONE,
        )
        val boostedWithSfxPcm = com.example.media.ClipAudioMixer.mixAudioTimelineToStereoPcm(
            srcLeft = quietVoiceL,
            srcRight = quietVoiceR,
            totalFrames = totalFrames,
            voiceClarityBoost = true,
            sfxEvents = listOf(
                com.example.data.ClipSfxEvent(0.05f, com.example.data.ClipSfxType.WHOOSH, 0.5f),
                com.example.data.ClipSfxEvent(0.45f, com.example.data.ClipSfxType.POP, 0.5f),
                com.example.data.ClipSfxEvent(0.60f, com.example.data.ClipSfxType.BASS_DROP, 0.55f),
            ),
            beatPreset = com.example.data.BackgroundBeatPreset.LOFI_CHILL,
        )
        assertEquals(totalFrames * 4, rawPcm.size)
        assertEquals(totalFrames * 4, boostedWithSfxPcm.size)

        fun meanAbsAmplitude(pcm: ByteArray): Double {
            var acc = 0.0
            var count = 0
            var i = 0
            while (i + 1 < pcm.size) {
                val sample = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort()
                acc += kotlin.math.abs(sample.toInt())
                count++
                i += 2
            }
            return acc / count.coerceAtLeast(1)
        }
        assertTrue(
            "Voice clarity + SFX + beat mix should increase signal level cleanly",
            meanAbsAmplitude(boostedWithSfxPcm) > meanAbsAmplitude(rawPcm) * 1.4
        )
    }

    @Test
    fun `GPU motion FX computes intro transitions, dynamic zoom punches, and camera shake envelopes accurately`() {
        val fadeStart = com.example.media.computeFrameMotionFx(
            elapsedSec = 0.02f,
            durationSec = 15f,
            introTransition = com.example.data.IntroTransition.FADE_IN,
            zoomPunchesEnabled = false,
            zoomPunchTimesSec = emptyList(),
            cameraShakeEnabled = false,
        )
        val fadeMid = com.example.media.computeFrameMotionFx(
            elapsedSec = 2.0f,
            durationSec = 15f,
            introTransition = com.example.data.IntroTransition.FADE_IN,
            zoomPunchesEnabled = false,
            zoomPunchTimesSec = emptyList(),
            cameraShakeEnabled = false,
        )
        assertTrue("FADE_IN must start dimmed", fadeStart.fadeAlpha < 0.25f)
        assertEquals(1.0f, fadeMid.fadeAlpha, 0.01f)

        val flashHit = com.example.media.computeFrameMotionFx(
            elapsedSec = 0.05f,
            durationSec = 15f,
            introTransition = com.example.data.IntroTransition.FLASH_WHITE,
            zoomPunchesEnabled = false,
            zoomPunchTimesSec = emptyList(),
            cameraShakeEnabled = false,
        )
        assertTrue("FLASH_WHITE must spike flashAmount at start", flashHit.flashAmount > 0.35f)

        val slideUp = com.example.media.computeFrameMotionFx(
            elapsedSec = 0.05f,
            durationSec = 15f,
            introTransition = com.example.data.IntroTransition.SLIDE_UP,
            zoomPunchesEnabled = false,
            zoomPunchTimesSec = emptyList(),
            cameraShakeEnabled = false,
        )
        assertTrue("SLIDE_UP must offset vertically during intro", slideUp.slideOffsetY > 0.03f)

        val punchPeak = com.example.media.computeFrameMotionFx(
            elapsedSec = 4.15f,
            durationSec = 15f,
            introTransition = com.example.data.IntroTransition.NONE,
            zoomPunchesEnabled = true,
            zoomPunchTimesSec = listOf(4.0f),
            cameraShakeEnabled = true,
        )
        val afterPunch = com.example.media.computeFrameMotionFx(
            elapsedSec = 6.0f,
            durationSec = 15f,
            introTransition = com.example.data.IntroTransition.NONE,
            zoomPunchesEnabled = true,
            zoomPunchTimesSec = listOf(4.0f),
            cameraShakeEnabled = true,
        )
        assertTrue("Zoom punch must boost zoom at punch timestamp", punchPeak.zoomBoost > 0.03f)
        assertEquals(0f, afterPunch.zoomBoost, 0.001f)
        assertEquals(0f, afterPunch.shakeX, 0.001f)
    }

    @Test
    fun `GPU framing layouts, Blur Cinema band geometry, and Viral Pace WSOLA audio speed scaling work cleanly`() {
        // 1. FramingLayoutMode resolution & shader codes
        assertEquals(3, com.example.data.FramingLayoutMode.entries.size)
        assertEquals(0, com.example.data.FramingLayoutMode.FACE_CROP.shaderMode)
        assertEquals(1, com.example.data.FramingLayoutMode.BLUR_CINEMA.shaderMode)
        assertEquals(2, com.example.data.FramingLayoutMode.DUAL_SPLIT_PODCAST.shaderMode)
        assertEquals(
            com.example.data.FramingLayoutMode.DUAL_SPLIT_PODCAST,
            com.example.data.FramingLayoutMode.fromRaw("DUAL_SPLIT_PODCAST")
        )
        assertEquals(
            com.example.data.FramingLayoutMode.FACE_CROP,
            com.example.data.FramingLayoutMode.fromRaw("UNKNOWN")
        )

        // 2. Blur Cinema vertical band fits 16:9 widescreen cleanly above bottom captions on 9:16 canvas
        val (bandBot, bandTop) = com.example.media.computeBlurCinemaVerticalBand(
            sourceAspect = 16f / 9f,
            targetAspect = 9f / 16f,
        )
        val bandHeight = bandTop - bandBot
        assertTrue("16:9 fit inside 9:16 should occupy ~31% height, got $bandHeight", bandHeight in 0.28f..0.36f)
        assertTrue("Band should sit cleanly above bottom caption region", bandBot > 0.30f && bandTop < 0.78f)

        // Already vertical source fills entire canvas
        val (vertBot, vertTop) = com.example.media.computeBlurCinemaVerticalBand(
            sourceAspect = 9f / 16f,
            targetAspect = 9f / 16f,
        )
        assertEquals(0f, vertBot, 0.001f)
        assertEquals(1f, vertTop, 0.001f)

        // 3. Viral Retention Pace options & DSP mixer activation
        assertEquals(3, com.example.data.ClipSpeedOption.entries.size)
        assertEquals(1.0f, com.example.data.ClipSpeedOption.NORMAL_1_0X.multiplier, 0.001f)
        assertEquals(1.15f, com.example.data.ClipSpeedOption.SNAP_1_15X.multiplier, 0.001f)
        assertEquals(1.25f, com.example.data.ClipSpeedOption.FAST_1_25X.multiplier, 0.001f)

        val defaultOpts = com.example.data.StudioRenderOptions(
            sfxPack = com.example.data.SfxPackPreset.NONE,
            backgroundBeat = com.example.data.BackgroundBeatPreset.NONE,
            voiceClarityBoost = false,
            clipSpeed = com.example.data.ClipSpeedOption.NORMAL_1_0X,
        )
        assertFalse(defaultOpts.needsAudioDspMix)
        assertTrue(defaultOpts.copy(clipSpeed = com.example.data.ClipSpeedOption.SNAP_1_15X).needsAudioDspMix)
        assertTrue(defaultOpts.copy(clipSpeed = com.example.data.ClipSpeedOption.FAST_1_25X).needsAudioDspMix)

        // 4. Pitch-preserving WSOLA/OLA audio speed compression at 1.25x
        val sr = 44100
        val speech2Sec = FloatArray(sr * 2) { i ->
            (0.40 * kotlin.math.sin(2.0 * kotlin.math.PI * 190.0 * i / sr)).toFloat()
        }
        val unchanged = com.example.media.ClipAudioMixer.timeScaleChannelOla(speech2Sec, 1.0f, sr)
        assertEquals(speech2Sec.size, unchanged.size)

        val fast125 = com.example.media.ClipAudioMixer.timeScaleChannelOla(speech2Sec, 1.25f, sr)
        val expectedLen = (speech2Sec.size / 1.25f).toInt()
        assertEquals(expectedLen, fast125.size)
        val peak = fast125.maxOf { kotlin.math.abs(it) }
        assertTrue("1.25x WSOLA audio must preserve strong audible amplitude, got $peak", peak in 0.20f..1.20f)
    }

    @Test
    fun `GPU shaders declare matching GLES 2_0 precision across vertex and fragment stages to prevent link failures`() {
        val videoVs = com.example.media.HardwareFaceTrackTranscoder.VIDEO_VERTEX_SHADER
        val videoFs = com.example.media.HardwareFaceTrackTranscoder.VIDEO_FRAGMENT_SHADER
        val simpleVs = com.example.media.HardwareFaceTrackTranscoder.SIMPLE_VIDEO_VERTEX_SHADER
        val simpleFs = com.example.media.HardwareFaceTrackTranscoder.SIMPLE_VIDEO_FRAGMENT_SHADER
        val overlayVs = com.example.media.HardwareFaceTrackTranscoder.OVERLAY_VERTEX_SHADER
        val overlayFs = com.example.media.HardwareFaceTrackTranscoder.OVERLAY_FRAGMENT_SHADER

        assertTrue("VIDEO_VERTEX_SHADER must declare precision mediump float", videoVs.contains("precision mediump float;"))
        assertTrue("VIDEO_FRAGMENT_SHADER must declare precision mediump float", videoFs.contains("precision mediump float;"))
        assertTrue("SIMPLE_VIDEO_VERTEX_SHADER must declare precision mediump float", simpleVs.contains("precision mediump float;"))
        assertTrue("SIMPLE_VIDEO_FRAGMENT_SHADER must declare precision mediump float", simpleFs.contains("precision mediump float;"))
        assertTrue("OVERLAY_VERTEX_SHADER must declare precision mediump float", overlayVs.contains("precision mediump float;"))
        assertTrue("OVERLAY_FRAGMENT_SHADER must declare precision mediump float", overlayFs.contains("precision mediump float;"))
        assertTrue("VIDEO_FRAGMENT_SHADER must require OES external extension", videoFs.contains("GL_OES_EGL_image_external"))
        assertTrue("SIMPLE_VIDEO_FRAGMENT_SHADER must require OES external extension", simpleFs.contains("GL_OES_EGL_image_external"))
    }

    @Test
    fun `Surface-mode MediaCodec accepts real decoded frames when size is 0 and smoothness gate rejects slideshow renders`() {
        assertTrue(
            "Surface-mode MediaCodec frame with size=0 and non-EOS must be rendered",
            com.example.media.shouldAcceptDecodedSurfaceFrame(
                bufferSize = 0,
                isEndOfStream = false,
                ptsUs = 2_000_000L,
                targetRenderStartUs = 1_500_000L,
            )
        )
        assertFalse(
            com.example.media.shouldAcceptDecodedSurfaceFrame(
                bufferSize = 0,
                isEndOfStream = true,
                ptsUs = 2_000_000L,
                targetRenderStartUs = 1_500_000L,
            )
        )
        assertFalse(
            com.example.media.shouldAcceptDecodedSurfaceFrame(
                bufferSize = 0,
                isEndOfStream = false,
                ptsUs = 500_000L,
                targetRenderStartUs = 1_500_000L,
            )
        )

        assertFalse(
            "4 frames over 15s (0.26 fps) must be rejected",
            com.example.media.isTranscodeMotionSmooth(renderedFrames = 4, sourceWindowDurationUs = 15_000_000L)
        )
        assertFalse(
            "32 frames over 30s (1.06 fps slideshow) must be rejected",
            com.example.media.isTranscodeMotionSmooth(renderedFrames = 32, sourceWindowDurationUs = 30_000_000L)
        )
        assertTrue(
            "360 frames over 15s (24 fps real video) must pass",
            com.example.media.isTranscodeMotionSmooth(renderedFrames = 360, sourceWindowDurationUs = 15_000_000L)
        )
        assertTrue(
            "900 frames over 30s (30 fps real video) must pass",
            com.example.media.isTranscodeMotionSmooth(renderedFrames = 900, sourceWindowDurationUs = 30_000_000L)
        )
    }

    @Test
    fun `ExportQualityOption resolves crisp 720p HD and 1080p Full HD dimensions and Low-End Safe Mode keeps HD quality`() {
        val hd = com.example.data.ExportQualityOption.HD_720P
        val fhd = com.example.data.ExportQualityOption.FULL_HD_1080P

        assertEquals(720 to 1280, hd.resolveDimensions(AspectRatioOption.VERTICAL_9_16))
        assertEquals(720 to 896, hd.resolveDimensions(AspectRatioOption.PORTRAIT_4_5))
        assertEquals(720 to 720, hd.resolveDimensions(AspectRatioOption.SQUARE_1_1))

        assertEquals(1080 to 1920, fhd.resolveDimensions(AspectRatioOption.VERTICAL_9_16))
        assertEquals(864 to 1080, fhd.resolveDimensions(AspectRatioOption.PORTRAIT_4_5))
        assertEquals(1080 to 1080, fhd.resolveDimensions(AspectRatioOption.SQUARE_1_1))

        // Every quality x aspect combination must be 8px-aligned for hardware H.264 encoders
        com.example.data.ExportQualityOption.entries.forEach { q ->
            AspectRatioOption.entries.forEach { aspect ->
                val (w, h) = q.resolveDimensions(aspect)
                assertEquals("Width must be divisible by 8 for $q/$aspect", 0, w % 8)
                assertEquals("Height must be divisible by 8 for $q/$aspect", 0, h % 8)
            }
        }

        // Crisp HD bitrates even in Low-End Safe Mode (>= 4.8 Mbps)
        assertTrue(hd.resolveBitrate(targetFps = 24, lowEndDeviceMode = true) >= 4_800_000)
        assertTrue(hd.resolveBitrate(targetFps = 30, lowEndDeviceMode = false) >= 6_000_000)
        assertTrue(fhd.resolveBitrate(targetFps = 30, lowEndDeviceMode = false) >= 10_000_000)

        // Low-End Safe Phone Mode automatically locks to crisp 720p HD @ 24fps regardless of prior 1080p/60fps pick
        val lowEndOpts = com.example.data.StudioRenderOptions(
            fpsOption = com.example.data.RenderFpsOption.ULTRA_60,
            exportQuality = com.example.data.ExportQualityOption.FULL_HD_1080P,
            lowEndDeviceMode = true,
        )
        assertEquals(com.example.data.ExportQualityOption.HD_720P, lowEndOpts.effectiveExportQuality)
        assertEquals(com.example.data.RenderFpsOption.CINEMA_24, lowEndOpts.effectiveFpsOption)

        // Standard mode preserves user's 1080p Full HD and 60fps choice
        val flagshipOpts = lowEndOpts.copy(lowEndDeviceMode = false)
        assertEquals(com.example.data.ExportQualityOption.FULL_HD_1080P, flagshipOpts.effectiveExportQuality)
        assertEquals(com.example.data.RenderFpsOption.ULTRA_60, flagshipOpts.effectiveFpsOption)
    }

    @Test
    fun `AutoBestEditEngine optimizes Dual Split podcasts, Blur Cinema nature, slow speech 1_15x pace, and Low-End Safe limits`() {
        val twoHostTrack = com.example.media.FaceMotionTrack(
            points = listOf(
                com.example.media.FaceMotionPoint(0f, 0.22f, 0.35f, 0.16f, detected = true),
                com.example.media.FaceMotionPoint(6f, 0.78f, 0.34f, 0.17f, detected = true, isSceneCut = true),
            ),
            avgCenterX = 0.50,
            avgCenterY = 0.35,
            maxFacesDetected = 2,
            motionSpanX = 0.56f,
        )

        // 1. Podcast dual-host slow dialogue -> Dual Split + Fast Lock + 1.15x WSOLA + Voice Clarity + Synced Punches
        val podcastResult = com.example.media.AutoBestEditEngine.optimizeForClip(
            baseOptions = com.example.data.StudioRenderOptions(
                contentPreset = com.example.data.ContentPreset.PODCAST,
                lowEndDeviceMode = false,
            ),
            motionTrack = twoHostTrack,
            facesDetected = 2,
            sourceWidth = 1920,
            sourceHeight = 1080,
            targetAspect = AspectRatioOption.VERTICAL_9_16,
            durationSec = 24L,
            captionText = "00:00 Most founders miss why growth stalls.\n00:08 Never ignore retention in the first 3 seconds!\n00:16 That secret changed everything.",
            openingHook = "Never ignore this retention rule!",
        )
        assertEquals(com.example.data.FramingLayoutMode.DUAL_SPLIT_PODCAST, podcastResult.renderOptions.framingLayout)
        assertEquals(com.example.data.MotionPanMode.FAST_LOCK, podcastResult.renderOptions.motionPanMode)
        assertEquals(com.example.data.ClipSpeedOption.SNAP_1_15X, podcastResult.renderOptions.clipSpeed)
        assertTrue(podcastResult.renderOptions.voiceClarityBoost)
        assertTrue(podcastResult.renderOptions.zoomPunchesEnabled)
        assertTrue(podcastResult.renderOptions.zoomPunchTimesSec.isNotEmpty())
        assertEquals(com.example.data.SfxPackPreset.PODCAST_CRISP, podcastResult.renderOptions.sfxPack)
        assertEquals(CaptionStyle.CAPCUT_BOUNCE, podcastResult.recommendedCaptionStyle)

        // 2. Scenic Nature widescreen (0 faces) -> Blur Cinema + Cinema Glide + Vivid + clean screen
        val natureResult = com.example.media.AutoBestEditEngine.optimizeForClip(
            baseOptions = com.example.data.StudioRenderOptions(
                contentPreset = com.example.data.ContentPreset.NATURE,
                lowEndDeviceMode = false,
            ),
            motionTrack = null,
            facesDetected = 0,
            sourceWidth = 1920,
            sourceHeight = 1080,
            targetAspect = AspectRatioOption.VERTICAL_9_16,
            durationSec = 18L,
            captionText = "00:00 Sunrise over alpine peaks",
            openingHook = "Morning mist in the valley",
        )
        assertEquals(com.example.data.FramingLayoutMode.BLUR_CINEMA, natureResult.renderOptions.framingLayout)
        assertEquals(com.example.data.MotionPanMode.CINEMA_GLIDE, natureResult.renderOptions.motionPanMode)
        assertEquals(com.example.data.ClipSpeedOption.NORMAL_1_0X, natureResult.renderOptions.clipSpeed)
        assertEquals(com.example.data.VideoFilterPreset.VIVID, natureResult.renderOptions.filterPreset)
        assertFalse(natureResult.renderOptions.showHookBanner)
        assertFalse(natureResult.renderOptions.voiceClarityBoost)
        assertEquals(CaptionStyle.MINIMAL, natureResult.recommendedCaptionStyle)

        // 3. Low-End Safe Mode preserves 720p HD @ 24fps and avoids heavy dual-split shader
        val lowEndResult = com.example.media.AutoBestEditEngine.optimizeForClip(
            baseOptions = com.example.data.StudioRenderOptions(
                contentPreset = com.example.data.ContentPreset.AUTO_VIRAL,
                exportQuality = com.example.data.ExportQualityOption.FULL_HD_1080P,
                fpsOption = com.example.data.RenderFpsOption.ULTRA_60,
                lowEndDeviceMode = true,
            ),
            motionTrack = twoHostTrack,
            facesDetected = 2,
            sourceWidth = 1920,
            sourceHeight = 1080,
            targetAspect = AspectRatioOption.VERTICAL_9_16,
            durationSec = 15L,
            captionText = "00:00 Watch how fast this works in HD!",
            openingHook = "Watch this!",
        )
        assertEquals(com.example.data.ExportQualityOption.HD_720P, lowEndResult.renderOptions.effectiveExportQuality)
        assertEquals(com.example.data.RenderFpsOption.CINEMA_24, lowEndResult.renderOptions.effectiveFpsOption)
        assertEquals(com.example.data.FramingLayoutMode.FACE_CROP, lowEndResult.renderOptions.framingLayout)
    }

    @Test
    fun `ClipAudioMixer soft-knee compressor tames loud peaks while preserving quiet speech clarity`() {
        assertEquals(0.20f, com.example.media.ClipAudioMixer.compressSoftKnee(0.20f, 0.42f), 0.0001f)
        val peakCompressed = com.example.media.ClipAudioMixer.compressSoftKnee(1.10f, 0.42f)
        assertTrue("Expected compressed peak < 0.75, got $peakCompressed", peakCompressed in 0.42f..0.75f)
        val negCompressed = com.example.media.ClipAudioMixer.compressSoftKnee(-1.10f, 0.42f)
        assertEquals(-peakCompressed, negCompressed, 0.0001f)
    }
}




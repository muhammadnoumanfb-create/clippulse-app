package com.example

import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.AspectRatioOption
import com.example.data.CaptionStyle
import com.example.data.ClipDurationOption
import com.example.data.ClipSourceType
import com.example.data.GeneratedClip
import com.example.data.formatTimecode
import com.example.data.parseCaptionCues
import com.example.media.ClipExportManager
import com.example.media.FaceTrackingAnalyzer
import com.example.media.SocialTarget
import com.example.notifications.ClipNotificationHelper
import com.example.ui.ClipsUiState
import com.example.ui.GenerationStatus
import com.example.ui.screens.ClipHistoryScreen
import com.example.ui.screens.ClipPreviewScreen
import com.example.ui.screens.CreateStudioScreen
import com.example.ui.theme.ClipPulseTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ClipPulseFeatureTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleClip(
        id: String = "clip_test_1",
        aspect: String = AspectRatioOption.VERTICAL_9_16.wireValue,
        durationSec: Long = 28L,
    ) = GeneratedClip(
        id = id,
        userId = "user_test_1",
        title = "The 3-Second Hook That Triples Watch Time",
        hookSummary = "Strong visual pattern interrupt in the first two seconds.",
        sourceType = ClipSourceType.YOUTUBE.name,
        sourceLabel = "Creator Growth Podcast Ep. 42",
        sourceUrl = "https://www.youtube.com/watch?v=abc123xyz",
        startTimeSec = 10L,
        endTimeSec = 10L + durationSec,
        durationSec = durationSec,
        aspectRatio = aspect,
        viralScore = 95L,
        captionsEnabled = true,
        captionStyle = CaptionStyle.BOLD_POP.name,
        captionText = "00:00 Stop losing viewers in second one\n00:04 Frame the face tightly in 9:16",
        faceTrackingEnabled = true,
        faceCenterX = 0.52,
        faceCenterY = 0.36,
        faceDetectedCount = 1L,
        hashtags = listOf("#shorts", "#tiktok", "#reels"),
        exportedCount = 0L,
        favorite = false,
    )

    @Test
    fun `aspect ratio, HD quality presets, and duration variation models resolve accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exporter = ClipExportManager(context)

        assertEquals(720 to 1280, exporter.resolveRenderDimensions(AspectRatioOption.VERTICAL_9_16))
        assertEquals(720 to 896, exporter.resolveRenderDimensions(AspectRatioOption.PORTRAIT_4_5))
        assertEquals(720 to 720, exporter.resolveRenderDimensions(AspectRatioOption.SQUARE_1_1))

        val fhdOpts = com.example.data.StudioRenderOptions(
            exportQuality = com.example.data.ExportQualityOption.FULL_HD_1080P,
            lowEndDeviceMode = false,
        )
        assertEquals(1080 to 1920, exporter.resolveRenderDimensions(AspectRatioOption.VERTICAL_9_16, fhdOpts))
        assertEquals(864 to 1080, exporter.resolveRenderDimensions(AspectRatioOption.PORTRAIT_4_5, fhdOpts))
        assertEquals(1080 to 1080, exporter.resolveRenderDimensions(AspectRatioOption.SQUARE_1_1, fhdOpts))

        assertEquals(ClipDurationOption.AUTO, ClipDurationOption.fromRaw("UNKNOWN"))
        assertEquals(10L, ClipDurationOption.SHORT_15.minSec)
        assertEquals(20L, ClipDurationOption.SHORT_15.maxSec)
        assertEquals(25L, ClipDurationOption.MEDIUM_30.minSec)
        assertEquals(40L, ClipDurationOption.MEDIUM_30.maxSec)
        assertEquals(45L, ClipDurationOption.LONG_60.minSec)
        assertEquals(60L, ClipDurationOption.LONG_60.maxSec)
    }

    @Test
    fun `platform detection and timed caption parsing work across sources`() {
        assertEquals(ClipSourceType.YOUTUBE, ClipSourceType.detectFromUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(ClipSourceType.TIKTOK, ClipSourceType.detectFromUrl("https://www.tiktok.com/@creator/video/123"))
        assertEquals(ClipSourceType.INSTAGRAM, ClipSourceType.detectFromUrl("https://www.instagram.com/reel/XYZ/"))
        assertEquals(ClipSourceType.WEB, ClipSourceType.detectFromUrl("https://vimeo.com/123456"))

        val cues = parseCaptionCues("00:00 Hook line one\n00:05 Punchline two", 20L)
        assertEquals(2, cues.size)
        assertEquals(0f, cues[0].startSec, 0.01f)
        assertEquals("Hook line one", cues[0].text)
        assertEquals(5f, cues[1].startSec, 0.01f)
        assertEquals("01:05", formatTimecode(65L))
    }

    @Test
    fun `face tracking analyzer handles bitmaps safely`() = runBlocking {
        val analyzer = FaceTrackingAnalyzer()
        val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val result = analyzer.detectFacesInBitmap(bmp)
        assertTrue(result.faceCenterX in 0.0..1.0)
        assertTrue(result.faceCenterY in 0.0..1.0)
        assertTrue(result.facesDetected >= 0)
    }

    @Test
    fun `exporting to TikTok, Instagram Reels, and Share copies hashtags and launches share intent`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val exporter = ClipExportManager(app)
        val clipsDir = File(app.filesDir, "clips").apply { mkdirs() }
        val dummyMp4 = File(clipsDir, "clip_export_test.mp4").apply {
            writeBytes(ByteArray(2048) { 1 })
        }
        val clip = sampleClip()

        val tiktokMsg = exporter.shareClipToSocial(clip, dummyMp4, SocialTarget.TIKTOK)
        assertTrue(tiktokMsg.contains("TikTok"))

        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains(clip.title))
        assertTrue(copied.contains("#tiktok"))

        val launchedIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(launchedIntent)
        assertEquals(Intent.ACTION_CHOOSER, launchedIntent.action)

        val reelsMsg = exporter.shareClipToSocial(clip, dummyMp4, SocialTarget.INSTAGRAM_REELS)
        assertTrue(reelsMsg.contains("Instagram Reels"))
        assertNotNull(Shadows.shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `notification channels are registered for clip ready alerts and always-on live progress`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ClipNotificationHelper.createNotificationChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val readyChannel = nm.getNotificationChannel(ClipNotificationHelper.CHANNEL_ID)
        assertNotNull(readyChannel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, readyChannel.importance)

        val progressChannel = nm.getNotificationChannel(ClipNotificationHelper.CHANNEL_PROGRESS_ID)
        assertNotNull(progressChannel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, progressChannel.importance)
    }

    @Test
    fun `CreateStudioScreen lets user paste link, choose duration variation and aspect ratio, and generate`() {
        var capturedUrl: String? = null
        var capturedCountOpt: com.example.data.ClipCountOption? = null
        var capturedDuration: ClipDurationOption? = null
        var capturedAspect: AspectRatioOption? = null
        var capturedCaptions: Boolean? = null
        var capturedFaceTracking: Boolean? = null

        composeTestRule.setContent {
            ClipPulseTheme {
                CreateStudioScreen(
                    settings = null,
                    recentClips = emptyList(),
                    generationStatus = GenerationStatus.Idle,
                    onGenerateFromUpload = { _, _, _, _, _, _, _, _, _ -> },
                    onGenerateFromLink = { url, countOpt, duration, capOn, _, _, faceOn, aspect, _ ->
                        capturedUrl = url
                        capturedCountOpt = countOpt
                        capturedDuration = duration
                        capturedCaptions = capOn
                        capturedFaceTracking = faceOn
                        capturedAspect = aspect
                    },
                    onOpenClip = {},
                    onDismissStatus = {},
                    onCancelGeneration = {},
                    onViewHistory = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        // Switch to Paste Link tab & enter YouTube link
        composeTestRule.onNodeWithTag("mode_link_tab").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_url_input").performTextInput("https://youtu.be/test123")
        composeTestRule.waitForIdle()

        // Select 30s duration variation and 4:5 aspect ratio
        composeTestRule.onNodeWithTag("duration_chip_MEDIUM_30").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("aspect_chip_PORTRAIT_4_5").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Tap Generate Short Clips
        composeTestRule.onNodeWithTag("generate_clips_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals("https://youtu.be/test123", capturedUrl)
        assertEquals(com.example.data.ClipCountOption.AUTO, capturedCountOpt)
        assertEquals(ClipDurationOption.MEDIUM_30, capturedDuration)
        assertEquals(AspectRatioOption.PORTRAIT_4_5, capturedAspect)
        assertEquals(true, capturedCaptions)
        assertEquals(true, capturedFaceTracking)
    }

    @Test
    fun `ClipPreviewScreen editing, downloading, and TikTok and Reels export actions work`() {
        val clip = sampleClip()
        var savedAspect: AspectRatioOption? = null
        var savedDuration: Long? = null
        var downloadCalled = false
        val sharedTargets = mutableListOf<SocialTarget>()

        composeTestRule.setContent {
            ClipPulseTheme {
                ClipPreviewScreen(
                    clip = clip,
                    exportBusy = false,
                    onBack = {},
                    onToggleFavorite = {},
                    onSaveEdits = { _, _, _, _, _, _, _, _, aspect, duration ->
                        savedAspect = aspect
                        savedDuration = duration
                    },
                    onDownload = { downloadCalled = true },
                    onShare = { target -> sharedTargets.add(target) },
                )
            }
        }
        composeTestRule.waitForIdle()

        // Test export buttons: TikTok, Reels, Download, Share
        composeTestRule.onNodeWithTag("export_tiktok_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("export_reels_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("export_download_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("export_share_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertTrue(downloadCalled)
        assertEquals(
            listOf(SocialTarget.TIKTOK, SocialTarget.INSTAGRAM_REELS, SocialTarget.SHARE_SHEET),
            sharedTargets
        )

        // Switch aspect ratio to 1:1 and save edits
        composeTestRule.onNodeWithTag("preview_aspect_SQUARE_1_1").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("save_clip_edits_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(AspectRatioOption.SQUARE_1_1, savedAspect)
        assertEquals(28L, savedDuration)
    }

    @Test
    fun `ClipHistoryScreen displays synced clips and opens clip on tap`() {
        val clip = sampleClip(id = "history_clip_99")
        var openedClipId: String? = null

        composeTestRule.setContent {
            ClipPulseTheme {
                ClipHistoryScreen(
                    clipsState = ClipsUiState.Success(listOf(clip)),
                    onOpenClip = { openedClipId = it.id },
                    onToggleFavorite = {},
                    onDownloadClip = {},
                    onShareClip = { _, _ -> },
                    onDeleteClip = {},
                    onCreateFirst = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("history_clip_card_history_clip_99").performClick()
        composeTestRule.waitForIdle()

        assertEquals("history_clip_99", openedClipId)
    }

    @Test
    fun `CreateStudioScreen exposes Auto Best Edit, Low-End Safe Mode, and 1080p HD options to generation pipeline`() {
        var capturedOptions: com.example.data.StudioRenderOptions? = null

        composeTestRule.setContent {
            ClipPulseTheme {
                CreateStudioScreen(
                    settings = null,
                    recentClips = emptyList(),
                    generationStatus = GenerationStatus.Idle,
                    onGenerateFromUpload = { _, _, _, _, _, _, _, _, _ -> },
                    onGenerateFromLink = { _, _, _, _, _, _, _, _, opts ->
                        capturedOptions = opts
                    },
                    onOpenClip = {},
                    onDismissStatus = {},
                    onCancelGeneration = {},
                    onViewHistory = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("mode_link_tab").performClick()
        composeTestRule.onNodeWithTag("video_url_input").performTextInput("https://youtu.be/autoEditCheck")
        composeTestRule.waitForIdle()

        // Enable 1080p Full HD, then enable Low-End Safe Phone Mode (which safely enforces 720p HD @ 24fps)
        composeTestRule.onNodeWithTag("quality_chip_FULL_HD_1080P").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("toggle_low_end_mode_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("generate_clips_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        val opts = capturedOptions
        assertNotNull(opts)
        assertEquals(true, opts!!.autoBestEdit)
        assertEquals(true, opts.lowEndDeviceMode)
        assertEquals(com.example.data.ExportQualityOption.HD_720P, opts.effectiveExportQuality)
        assertEquals(com.example.data.RenderFpsOption.CINEMA_24, opts.effectiveFpsOption)
    }

    @Test
    fun `ClipPreviewScreen 1-tap Instant Auto Best Edit and Progress Bar toggle update live render options`() {
        val clip = sampleClip()
        var latestOptions = com.example.data.StudioRenderOptions()

        composeTestRule.setContent {
            ClipPulseTheme {
                ClipPreviewScreen(
                    clip = clip,
                    exportBusy = false,
                    renderOptions = latestOptions,
                    onBack = {},
                    onToggleFavorite = {},
                    onUpdateRenderOptions = { latestOptions = it },
                    onSaveEdits = { _, _, _, _, _, _, _, _, _, _ -> },
                    onDownload = {},
                    onShare = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("preview_auto_best_edit_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertTrue(latestOptions.autoBestEdit)
        assertTrue(latestOptions.voiceClarityBoost)
        assertTrue(latestOptions.zoomPunchesEnabled)
        assertTrue(!latestOptions.directorSummary.isNullOrBlank())

        composeTestRule.onNodeWithTag("preview_progress_bar_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(false, latestOptions.showProgressBar)
    }

    @Test
    fun `ClipHistoryScreen batch gallery save exports all filtered clips`() {
        val clips = listOf(
            sampleClip(id = "batch_1"),
            sampleClip(id = "batch_2"),
        )
        var batchExportedIds: List<String> = emptyList()

        composeTestRule.setContent {
            ClipPulseTheme {
                ClipHistoryScreen(
                    clipsState = ClipsUiState.Success(clips),
                    onOpenClip = {},
                    onToggleFavorite = {},
                    onDownloadClip = {},
                    onBatchDownload = { list -> batchExportedIds = list.map { it.id } },
                    onShareClip = { _, _ -> },
                    onDeleteClip = {},
                    onCreateFirst = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("history_batch_save_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("batch_1", "batch_2"), batchExportedIds)
    }
}

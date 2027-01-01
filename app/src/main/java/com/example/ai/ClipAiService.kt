package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.AiDirectorBlueprint
import com.example.data.BackgroundBeatPreset
import com.example.data.CaptionLanguage
import com.example.data.CaptionStyle
import com.example.data.ClipDurationOption
import com.example.data.ClipSourceType
import com.example.data.ContentPreset
import com.example.data.IntroTransition
import com.example.data.MotionPanMode
import com.example.data.SfxPackPreset
import com.example.data.VideoFilterPreset
import com.example.media.ExtractedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

private const val TAG = "ClipAiService"
private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

data class AiClipSuggestion(
    val title: String,
    val openingHook: String,
    val hookSummary: String,
    val startTimeSec: Long,
    val endTimeSec: Long,
    val viralScore: Long,
    val detectedLanguage: String,
    val captionLines: List<String>,
    val hashtags: List<String>,
)

data class TranslatedCaptionResult(
    val openingHook: String,
    val captionLines: List<String>,
)

data class SeoPostKit(
    val title: String,
    val description: String,
    val hashtags: List<String>,
    val seoTags: List<String>,
)

/**
 * Calls the Gemini Developer API directly using the end user's own Gemini API key
 * (passed via HTTPS header `x-goog-api-key`, never hardcoded and never embedded in URLs).
 */
class ClipAiService(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(50, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(70, TimeUnit.SECONDS)
        .build()
) {

    private val systemPrompt =
        "You are ClipPulse AI, an elite short-form viral video editor and speech transcriber for TikTok, YouTube Shorts, and Instagram Reels. " +
            "Your #1 priority is finding the highest-retention OPENING HOOKS (curiosity gaps, bold statements, emotional peaks, surprising reveals, or punchy takeaways) so every clip starts with an instant scroll-stopper. " +
            "When audio is attached, listen closely to the actual audio and transcribe the EXACT SPOKEN WORDS verbatim into tight 3-to-7 word timed caption chunks ('MM:SS text' starting from 00:00 relative to each clip's startTimeSec). " +
            "Do NOT paraphrase or fabricate speech when audio is provided. Always respect the requested caption language (supporting native scripts like Urdu, Arabic, Hindi, Spanish, Japanese, Korean, Chinese, etc.) and keep clip timestamps strictly within the source duration."

    /**
     * Verifies a user-supplied Gemini API key against the Gemini `/v1beta/models` endpoint
     * and returns the best active Flash model ID available to that key.
     */
    suspend fun validateApiKey(rawApiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = rawApiKey.trim()
        if (apiKey.length < 20 || apiKey.any { it.isWhitespace() }) {
            return@withContext Result.failure(
                IllegalArgumentException("Please enter a valid Gemini API key from Google AI Studio.")
            )
        }
        try {
            val models = fetchAvailableGenerateModels(apiKey)
            val bestModel = selectBestModel(models)
            Result.success(bestModel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini API key verification failed: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun generateClipsPlan(
        apiKey: String,
        preferredModel: String? = null,
        sourceType: ClipSourceType,
        sourceTitle: String,
        sourceUrl: String?,
        author: String?,
        description: String?,
        totalDurationSec: Long,
        requestedClipCount: Int,
        autoMaxMode: Boolean = false,
        durationOption: ClipDurationOption = ClipDurationOption.AUTO,
        contentPreset: ContentPreset = ContentPreset.AUTO_VIRAL,
        focusTopic: String? = null,
        captionsEnabled: Boolean,
        captionLanguage: CaptionLanguage = CaptionLanguage.AUTO,
        faceTrackingEnabled: Boolean,
        facesDetected: Int,
        keyframes: List<Bitmap>,
        audioPayload: ExtractedAudio? = null,
        onAutoFix: (String) -> Unit = {},
    ): List<AiClipSuggestion> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Please add your Gemini API key in Settings first." }

        val safeDuration = totalDurationSec.coerceAtLeast(10L)
        val count = requestedClipCount.coerceIn(1, 10)
        val targetMin = durationOption.minSec.coerceAtMost((safeDuration - 1L).coerceAtLeast(3L))
        val targetMax = durationOption.maxSec.coerceAtMost(safeDuration).coerceAtLeast(targetMin + 1L)

        val durationInstruction = if (durationOption == ClipDurationOption.AUTO) {
            "Duration variation mode: AUTO — pick varied optimal clip durations between ${targetMin}s and ${targetMax}s depending on where each hook peaks and pays off."
        } else {
            "Duration variation mode: ${durationOption.shortLabel} (${durationOption.description}) — keep each clip duration between ${targetMin}s and ${targetMax}s."
        }

        val languageInstruction = if (captionLanguage == CaptionLanguage.AUTO) {
            "Caption language: AUTO-DETECT — transcribe the EXACT spoken language heard in the audio (or the source language if no audio is attached) in its authentic native script (Urdu in اردو script, Arabic in العربية, Hindi in देवनागरी, etc. — never transliterate into Roman/English letters unless spoken in English)."
        } else {
            "Caption language: ${captionLanguage.englishName} (${captionLanguage.nativeLabel}) — write ALL captionLines and openingHook strictly in ${captionLanguage.englishName} using native script. When audio is attached, faithfully match/translate the exact spoken words phrase-by-phrase keeping exact spoken timing."
        }

        val countInstruction = if (autoMaxMode) {
            "AUTO MAX QUALITY MODE: Extract ALL genuinely high-retention, non-overlapping viral clips from across the full video timeline — up to $count distinct clips (minimum ${count.coerceAtMost(3)} if the video allows). Spread startTimeSec across the entire video rather than clustering in one section, and skip low-energy filler."
        } else {
            "Analyze this video source and generate exactly $count distinct, non-overlapping, highly engaging short-form clips ranked by strongest hook first."
        }

        fun buildRequestBody(includeAudio: Boolean): JSONObject {
            val activeAudio = if (includeAudio) audioPayload else null
            val audioInstruction = if (activeAudio != null) {
                "AUDIO TRACK ATTACHED (${activeAudio.coveredDurationSec}s of real speech audio starting from 00:00): " +
                    "LISTEN CAREFULLY to the spoken audio. Select clip startTimeSec and endTimeSec specifically from the best spoken HOOK moments within 0s..${activeAudio.coveredDurationSec}s, " +
                    "and transcribe EVERY spoken word inside each selected clip segment STRICTLY VERBATIM (do NOT paraphrase, summarize, or invent words) into rapid-fire timed captionLines (3-5 words per chunk) with EXACT speech-onset timestamps relative to clip start (e.g. '00:00.0 ...', '00:01.6 ...', '00:03.2 ...')!"
            } else {
                "No raw audio stream attached for this request. Analyze the title, description, and visuals to select distinct high-retention timestamp windows across 0..${safeDuration}s and craft 5 to 8 crisp timed spoken-style captionLines starting at 00:00."
            }

            val promptText = buildString {
                appendLine(countInstruction)
                if (!focusTopic.isNullOrBlank()) {
                    appendLine("USER FOCUS TOPIC / MOMENT FILTER (HIGHEST PRIORITY): Hunt specifically for moments matching \"${focusTopic.trim().take(120)}\" and rank matching moments first!")
                }
                appendLine("Source platform: ${sourceType.label}")
                appendLine("Video title/filename: $sourceTitle")
                if (!author.isNullOrBlank()) appendLine("Creator/Channel: $author")
                if (!sourceUrl.isNullOrBlank()) appendLine("Source URL: $sourceUrl")
                if (!description.isNullOrBlank()) appendLine("Context description: ${description.take(400)}")
                appendLine("Source video duration: $safeDuration seconds (all clip startTimeSec and endTimeSec MUST satisfy 0 <= startTimeSec < endTimeSec <= $safeDuration).")
                appendLine(durationInstruction)
                appendLine(contentPreset.aiEditingPrompt)
                appendLine(audioInstruction)
                appendLine(languageInstruction)
                appendLine("Hook requirement: Every clip MUST begin with an unmistakable 0-3 second scroll-stopping openingHook (curiosity gap, bold claim, conflict, or punchy reveal) and a clear hookSummary explaining why viewers will watch to the end.")
                appendLine("Face tracking requested: $faceTrackingEnabled (faces detected in sampled frames: $facesDetected).")
                appendLine("Auto-captions requested: $captionsEnabled. Always provide timed captionLines so the user can toggle captions on or off anytime.")
            }

            val parts = JSONArray()
            keyframes.take(if (count > 5) 2 else 3).forEach { frame ->
                bitmapToJpegBase64(frame)?.let { base64 ->
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", base64)
                        )
                    )
                }
            }
            if (activeAudio != null) {
                parts.put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", activeAudio.mimeType)
                            .put("data", Base64.encodeToString(activeAudio.bytes, Base64.NO_WRAP))
                    )
                )
            }
            parts.put(JSONObject().put("text", promptText))

            return JSONObject()
                .put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", parts)
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("responseSchema", buildClipResponseSchema())
                        .put("maxOutputTokens", 12288)
                )
        }

        // Auto Error Fix: if the audio payload causes a payload-too-large/bad-request/timeout error,
        // automatically retry cleanly using keyframes + metadata instead of failing the user's job.
        val jsonString = try {
            callGeminiWithFailover(
                apiKey = cleanKey,
                preferredModel = preferredModel,
                requestBody = buildRequestBody(includeAudio = true),
                onAutoFix = onAutoFix,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (firstErr: Exception) {
            val msg = firstErr.message.orEmpty()
            val isKeyAuthFailure = msg.contains("API key", ignoreCase = true) ||
                msg.contains("401") ||
                msg.contains("403") ||
                msg.contains("PERMISSION_DENIED", ignoreCase = true)
            if (audioPayload != null && !isKeyAuthFailure) {
                Log.w(TAG, "Gemini call with inline audio failed (${firstErr.message}); auto-fixing without audio payload")
                onAutoFix("Audio upload rejected or timed out — auto-switching to fast keyframe analysis…")
                callGeminiWithFailover(
                    apiKey = cleanKey,
                    preferredModel = preferredModel,
                    requestBody = buildRequestBody(includeAudio = false),
                    onAutoFix = onAutoFix,
                )
            } else {
                throw firstErr
            }
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI returned an empty clipping plan. Please try again.")
        }

        val root = repairTruncatedClipsJson(jsonString, onAutoFix)
        val clipsArray = root.optJSONArray("clips")
            ?: throw IllegalStateException("AI response did not include a clips list.")

        val results = mutableListOf<AiClipSuggestion>()
        for (i in 0 until clipsArray.length()) {
            val item = clipsArray.optJSONObject(i) ?: continue
            val rawStart = item.optLong("startTimeSec", (i * targetMin) % safeDuration)
            val start = rawStart.coerceIn(0L, (safeDuration - 3L).coerceAtLeast(0L))
            val defaultLen = ((targetMin + targetMax) / 2L).coerceIn(3L, safeDuration)
            val rawEnd = item.optLong("endTimeSec", (start + defaultLen).coerceAtMost(safeDuration))
            val desiredMaxEnd = (start + targetMax).coerceAtMost(safeDuration)
            val desiredMinEnd = (start + targetMin).coerceAtMost(safeDuration)
            val end = rawEnd.coerceIn(
                desiredMinEnd.coerceAtLeast(start + 2L),
                desiredMaxEnd.coerceAtLeast(start + 2L)
            )

            val captionsJson = item.optJSONArray("captionLines")
            val captionLines = mutableListOf<String>()
            if (captionsJson != null) {
                for (c in 0 until captionsJson.length()) {
                    val line = captionsJson.optString(c).trim()
                    if (line.isNotBlank()) captionLines.add(line)
                }
            }

            val tagsJson = item.optJSONArray("hashtags")
            val tags = mutableListOf<String>()
            if (tagsJson != null) {
                for (t in 0 until tagsJson.length()) {
                    val rawTag = tagsJson.optString(t).trim()
                    if (rawTag.isNotBlank()) {
                        tags.add(if (rawTag.startsWith("#")) rawTag else "#$rawTag")
                    }
                }
            }

            val title = item.optString("title", "Highlight Clip #${i + 1}").trim().take(120)
            val openingHook = item.optString("openingHook", "").trim()
                .ifBlank { captionLines.firstOrNull()?.replace(Regex("^\\d{1,2}:\\d{2}\\s+"), "") ?: title }
                .take(160)

            val detectedLang = if (captionLanguage != CaptionLanguage.AUTO) {
                captionLanguage.code
            } else {
                CaptionLanguage.fromCode(item.optString("detectedLanguage")).code
            }

            results.add(
                AiClipSuggestion(
                    title = title,
                    openingHook = openingHook,
                    hookSummary = item.optString("hookSummary", "High-retention opening hook tailored for short-form feeds.").trim().take(300),
                    startTimeSec = start,
                    endTimeSec = end,
                    viralScore = item.optLong("viralScore", 88L).coerceIn(60L, 99L),
                    detectedLanguage = detectedLang,
                    captionLines = captionLines,
                    hashtags = tags.take(6),
                )
            )
        }
        results.sortedByDescending { it.viralScore }.take(count)
    }

    suspend fun translateCaptions(
        apiKey: String,
        preferredModel: String? = null,
        openingHook: String,
        captionText: String,
        targetLanguage: CaptionLanguage,
    ): TranslatedCaptionResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Please add your Gemini API key in Settings first." }

        val target = if (targetLanguage == CaptionLanguage.AUTO) CaptionLanguage.EN else targetLanguage
        val promptText = buildString {
            appendLine("Translate the following short-form video opening hook and timed captions into ${target.englishName} (${target.nativeLabel}) using natural native script.")
            appendLine("CRITICAL: Keep every MM:SS timestamp prefix exact and unchanged. Keep each caption line punchy and synced to the original phrasing.")
            appendLine("Opening Hook: $openingHook")
            appendLine("Timed Captions:")
            appendLine(captionText)
        }

        val requestBody = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            "You are a precise short-form video subtitle translator. Translate spoken captions naturally " +
                                "and accurately into the requested target language using native script, keeping every MM:SS timestamp identical."
                        )
                    )
                )
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", buildTranslationResponseSchema())
                    .put("maxOutputTokens", 4096)
            )

        val jsonString = callGeminiWithFailover(
            apiKey = cleanKey,
            preferredModel = preferredModel,
            requestBody = requestBody
        )

        if (jsonString.isBlank()) {
            throw IllegalStateException("Translation returned empty content.")
        }

        val root = safeParseJsonObject(jsonString)
        val translatedHook = root.optString("openingHook", openingHook).trim().take(160)
        val arr = root.optJSONArray("captionLines")
        val lines = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val line = arr.optString(i).trim()
                if (line.isNotBlank()) lines.add(line)
            }
        }
        TranslatedCaptionResult(
            openingHook = translatedHook,
            captionLines = lines.ifEmpty { captionText.lines().filter { it.isNotBlank() } },
        )
    }

    /**
     * Generates a high-CTR social publishing kit (Title, Description, Platform Hashtags & SEO Tags)
     * ready to upload directly to YouTube Shorts, Facebook Reels, TikTok, or Instagram Reels.
     */
    suspend fun generateSeoPostKit(
        apiKey: String,
        preferredModel: String? = null,
        clipTitle: String,
        openingHook: String,
        captionText: String,
        contentPreset: ContentPreset = ContentPreset.AUTO_VIRAL,
    ): SeoPostKit = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Please add your Gemini API key in Settings first." }

        val promptText = buildString {
            appendLine("Create a viral social media publishing kit for this short-form clip (YouTube Shorts, Facebook Reels, TikTok, Instagram Reels).")
            appendLine("Content Style: ${contentPreset.label} (${contentPreset.subtitle})")
            appendLine("Current Clip Title: $clipTitle")
            appendLine("Opening Hook: $openingHook")
            if (captionText.isNotBlank()) {
                appendLine("Spoken Captions: ${captionText.take(600)}")
            }
            appendLine("Generate:")
            appendLine("1) title: punchy, high-CTR title under 75 chars")
            appendLine("2) description: 2-sentence engaging social post caption with a comment-driving question")
            appendLine("3) hashtags: 6 to 8 relevant hashtags starting with #")
            appendLine("4) seoTags: 6 to 10 comma-ready search keyword phrases (without #) for YouTube & Facebook discovery")
        }

        val requestBody = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            "You are a viral social media SEO strategist for YouTube Shorts, Facebook Reels, and TikTok. Output clean, high-retention metadata."
                        )
                    )
                )
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", buildSeoKitResponseSchema())
                    .put("maxOutputTokens", 1536)
            )

        val jsonString = callGeminiWithFailover(
            apiKey = cleanKey,
            preferredModel = preferredModel,
            requestBody = requestBody,
        )
        val root = safeParseJsonObject(jsonString)
        val hashtags = mutableListOf<String>()
        root.optJSONArray("hashtags")?.let { arr ->
            for (i in 0 until arr.length()) {
                val raw = arr.optString(i).trim()
                if (raw.isNotBlank()) hashtags.add(if (raw.startsWith("#")) raw else "#$raw")
            }
        }
        val seoTags = mutableListOf<String>()
        root.optJSONArray("seoTags")?.let { arr ->
            for (i in 0 until arr.length()) {
                val raw = arr.optString(i).trim().removePrefix("#")
                if (raw.isNotBlank()) seoTags.add(raw)
            }
        }
        SeoPostKit(
            title = root.optString("title", clipTitle).trim().ifBlank { clipTitle }.take(100),
            description = root.optString("description", openingHook).trim().take(420),
            hashtags = hashtags.distinct().take(8),
            seoTags = seoTags.distinct().take(10),
        )
    }

    /**
     * AI Auto-Edit Director: analyzes the specific clip's title, opening hook, transcript,
     * duration, and content style to orchestrate our native GPU motion FX, intro transition,
     * color grade, CapCut caption style, zoom punch timestamps, SFX pack, and voice clarity DSP.
     */
    suspend fun generateDirectorBlueprint(
        apiKey: String,
        preferredModel: String? = null,
        clipTitle: String,
        openingHook: String,
        captionText: String,
        durationSec: Long,
        contentPreset: ContentPreset = ContentPreset.AUTO_VIRAL,
    ): AiDirectorBlueprint = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Missing Gemini API key." }

        val safeDur = durationSec.coerceIn(5L, 120L)
        val promptText = buildString {
            appendLine("Act as an elite short-form video editor and audio/FX director (CapCut / Premiere / DaVinci style).")
            appendLine("Design a tailored editing blueprint for this specific vertical clip using ONLY the allowed enum values below:")
            appendLine()
            appendLine("Clip Title: $clipTitle")
            appendLine("Opening Hook: $openingHook")
            appendLine("Clip Duration: ${safeDur}s")
            appendLine("Content Style Preset: ${contentPreset.label} (${contentPreset.subtitle})")
            appendLine("Timed Transcript / Captions:")
            appendLine(captionText.ifBlank { openingHook }.take(1500))
            appendLine()
            appendLine("Allowed enum values (return EXACT uppercase enum names):")
            appendLine("- introTransition: ${IntroTransition.entries.joinToString(", ") { it.name }}")
            appendLine("- sfxPack: ${SfxPackPreset.entries.joinToString(", ") { it.name }}")
            appendLine("- filterPreset: ${VideoFilterPreset.entries.joinToString(", ") { it.name }}")
            appendLine("- motionPanMode: ${MotionPanMode.entries.joinToString(", ") { it.name }}")
            appendLine("- captionStyle: ${CaptionStyle.entries.joinToString(", ") { it.name }}")
            appendLine("- backgroundBeat: ${BackgroundBeatPreset.entries.joinToString(", ") { it.name }}")
            appendLine()
            appendLine("Editing Rules:")
            appendLine("- Match the energy & genre of THIS clip (e.g., Podcast -> PODCAST_CRISP + voiceClarityBoost=true + clean pan + CAPCUT_BOUNCE; Nature -> NONE SFX + CINEMA_GLIDE + VIVID + no camera shake + MINIMAL; Gaming/Action -> GAMING_HYPE + FLASH_WHITE + zoomPunchesEnabled=true + cameraShakeEnabled=true; Documentary -> CINEMA_BOOM + CINEMATIC + voiceClarityBoost=true).")
            appendLine("- Pick 2 to 4 impactful 'zoomPunchTimesSec' (in float seconds strictly between 1.5 and ${(safeDur - 1.2).coerceAtLeast(2.0)}) aligned with punchlines or key moments in the captions when zoomPunchesEnabled=true.")
            appendLine("- Keep backgroundBeat=NONE unless the clip clearly benefits from a subtle ducked music bed.")
            appendLine("- Write a crisp 1-2 sentence 'directorSummary' (under 180 chars) explaining the exact editing choices for this clip.")
        }

        val requestBody = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            "You are ClipPulse AI Director, an expert vertical video editor controlling native GPU transitions, motion pan, dynamic zoom punches, SFX packs, color grading, and studio voice DSP."
                        )
                    )
                )
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", buildDirectorBlueprintSchema())
                    .put("maxOutputTokens", 1024)
            )

        val jsonString = callGeminiWithFailover(
            apiKey = cleanKey,
            preferredModel = preferredModel,
            requestBody = requestBody,
        )
        val root = safeParseJsonObject(jsonString)

        val punchTimes = mutableListOf<Float>()
        val maxPunchSec = (safeDur.toFloat() - 1.0f).coerceAtLeast(2.0f)
        root.optJSONArray("zoomPunchTimesSec")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optDouble(i, -1.0).toFloat()
                if (t in 1.2f..maxPunchSec) {
                    punchTimes.add(t)
                }
            }
        }
        val cleanPunchTimes = punchTimes.sorted().distinct().take(5)

        AiDirectorBlueprint(
            directorSummary = root.optString("directorSummary", "Applied AI Director motion FX, SFX, and voice polish.")
                .trim()
                .ifBlank { "Applied AI Director motion FX, SFX, and voice polish." }
                .take(220),
            introTransition = IntroTransition.fromRaw(root.optString("introTransition")),
            sfxPack = SfxPackPreset.fromRaw(root.optString("sfxPack")),
            filterPreset = VideoFilterPreset.fromRaw(root.optString("filterPreset")),
            motionPanMode = MotionPanMode.fromRaw(root.optString("motionPanMode")),
            captionStyle = CaptionStyle.fromRaw(root.optString("captionStyle")),
            backgroundBeat = BackgroundBeatPreset.fromRaw(root.optString("backgroundBeat")),
            zoomPunchesEnabled = root.optBoolean("zoomPunchesEnabled", cleanPunchTimes.isNotEmpty()),
            zoomPunchTimesSec = cleanPunchTimes,
            cameraShakeEnabled = root.optBoolean("cameraShakeEnabled", false),
            voiceClarityBoost = root.optBoolean("voiceClarityBoost", true),
            showHookBanner = root.optBoolean("showHookBanner", true),
            cinematicVignette = root.optBoolean("cinematicVignette", true),
        )
    }

    internal fun extractCompleteClipJsonSlices(rawJson: String): List<String> {
        val cleaned = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val clipsKeyIdx = cleaned.indexOf("\"clips\"")
        val arrayStart = if (clipsKeyIdx >= 0) cleaned.indexOf('[', clipsKeyIdx) else cleaned.indexOf('[')
        if (arrayStart < 0) return emptyList()

        val slices = mutableListOf<String>()
        var i = arrayStart + 1
        var depth = 0
        var objStart = -1
        var inString = false
        var escaped = false

        while (i < cleaned.length) {
            val ch = cleaned[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> {
                        if (depth == 0) objStart = i
                        depth++
                    }
                    '}' -> {
                        if (depth > 0) {
                            depth--
                            if (depth == 0 && objStart >= 0) {
                                val slice = cleaned.substring(objStart, i + 1)
                                if (slice.contains("\"title\"") || slice.contains("\"startTimeSec\"")) {
                                    slices.add(slice)
                                }
                                objStart = -1
                            }
                        }
                    }
                }
            }
            i++
        }
        return slices
    }

    internal fun repairTruncatedClipsJson(
        rawJson: String,
        onAutoFix: (String) -> Unit = {},
    ): JSONObject {
        val cleaned = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        // Fast path: valid JSON
        runCatching { return JSONObject(cleaned) }

        val slices = extractCompleteClipJsonSlices(cleaned)
        if (slices.isEmpty()) {
            throw IllegalStateException("AI response was cut off before completing any clips. Please retry.")
        }

        val recovered = JSONArray()
        slices.forEach { slice ->
            runCatching { JSONObject(slice) }.getOrNull()?.let { obj ->
                if (obj.has("title") || obj.has("startTimeSec")) {
                    recovered.put(obj)
                }
            }
        }

        if (recovered.length() == 0) {
            throw IllegalStateException("AI response was cut off before completing any clips. Please retry.")
        }

        Log.w(TAG, "Auto-repaired truncated Gemini JSON and recovered ${recovered.length()} clip(s)")
        onAutoFix("AI response was truncated — auto-repaired and recovered ${recovered.length()} clips")
        return JSONObject().put("clips", recovered)
    }

    private fun safeParseJsonObject(raw: String): JSONObject {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        runCatching { return JSONObject(cleaned) }
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val slice = cleaned.substring(start, end + 1)
                .replace(Regex(",\\s*([}\\]])"), "$1")
            runCatching { return JSONObject(slice) }
        }
        throw IllegalStateException("AI returned malformed JSON — auto-retrying fallback model…")
    }

    /** Tracks recently failed/rate-limited models so subsequent calls skip them instantly. */
    private val modelCooldowns = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile
    private var cachedLiveModels: Pair<Long, List<String>>? = null

    private fun isCoolingDown(modelId: String): Boolean {
        val until = modelCooldowns[modelId] ?: return false
        return if (System.currentTimeMillis() < until) true else {
            modelCooldowns.remove(modelId)
            false
        }
    }

    private fun markCooldown(modelId: String, minutes: Long = 5L) {
        modelCooldowns[modelId] = System.currentTimeMillis() + minutes * 60_000L
    }

    private suspend fun callGeminiWithFailover(
        apiKey: String,
        preferredModel: String?,
        requestBody: JSONObject,
        onAutoFix: (String) -> Unit = {},
    ): String {
        val allCandidates = buildModelCandidates(preferredModel).toMutableList()
        // Prioritize healthy models (not currently in cooldown) first for instant speed
        val candidates = (allCandidates.filterNot { isCoolingDown(it) } + allCandidates.filter { isCoolingDown(it) }).toMutableList()
        var discoveredFallbackChecked = false
        var lastError: Exception? = null
        var activeBody = requestBody
        var schemaStripped = false

        var index = 0
        while (index < candidates.size) {
            val modelId = candidates[index]
            val attemptNum = index
            index++

            val url = "$GEMINI_API_BASE/models/$modelId:generateContent"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .post(activeBody.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val extracted = extractCandidateText(rawBody)
                        if (extracted.isNotBlank()) return extracted
                        Log.w(TAG, "Empty candidate response from $modelId; auto-trying next model")
                        onAutoFix("$modelId returned empty — auto-switching to next Gemini model…")
                        lastError = IllegalStateException("Gemini returned an empty response on $modelId.")
                        return@use
                    }

                    val apiMsg = parseApiErrorMessage(rawBody)
                    when (response.code) {
                        401, 403 -> {
                            throw IllegalStateException(
                                apiMsg ?: "Your Gemini API key was rejected (${response.code}). Update your key in Settings."
                            )
                        }
                        400 -> {
                            val isKeyError = apiMsg?.contains("API key", ignoreCase = true) == true ||
                                apiMsg?.contains("API_KEY_INVALID", ignoreCase = true) == true
                            if (!isKeyError && !schemaStripped && activeBody.has("generationConfig")) {
                                schemaStripped = true
                                val genCfg = activeBody.optJSONObject("generationConfig")
                                if (genCfg != null && genCfg.has("responseSchema")) {
                                    Log.w(TAG, "Schema rejected (400) on $modelId; retrying cleanly without responseSchema")
                                    onAutoFix("Auto-fixing JSON schema compatibility on $modelId…")
                                    val copy = JSONObject(activeBody.toString())
                                    copy.optJSONObject("generationConfig")?.remove("responseSchema")
                                    activeBody = copy
                                    index-- // retry same model once without responseSchema
                                    lastError = IllegalStateException(apiMsg ?: "Schema compatibility error.")
                                    return@use
                                }
                            }
                            if (isKeyError) {
                                throw IllegalStateException(apiMsg ?: "Invalid Gemini API key. Check your key in Settings.")
                            }
                            Log.w(TAG, "400 on $modelId ($apiMsg); trying next model")
                            onAutoFix("Auto-fixing request on fallback model…")
                            lastError = IllegalStateException(apiMsg ?: "Gemini request rejected (400).")
                        }
                        404 -> {
                            Log.w(TAG, "Model $modelId not available on this key (404); cooling down & trying next model")
                            markCooldown(modelId, minutes = 15L)
                            onAutoFix("Model $modelId unavailable — auto-switching to active Gemini model…")
                            if (!discoveredFallbackChecked) {
                                discoveredFallbackChecked = true
                                getCachedOrFetchLiveModels(apiKey).forEach { liveModel ->
                                    if (liveModel !in candidates && "flash" in liveModel.lowercase() && "tts" !in liveModel.lowercase() && "image" !in liveModel.lowercase()) {
                                        candidates.add(liveModel)
                                    }
                                }
                            }
                            lastError = IllegalStateException(apiMsg ?: "Model $modelId unavailable.")
                        }
                        429, 500, 503, 504 -> {
                            Log.w(TAG, "Transient Gemini error (${response.code}) on $modelId; cooling down & auto-retrying fallback")
                            markCooldown(modelId, minutes = if (response.code == 429) 5L else 2L)
                            onAutoFix("Gemini busy (${response.code}) — auto-switching to backup model…")
                            lastError = IllegalStateException(apiMsg ?: "Gemini temporarily busy (${response.code}).")
                            val backoffMs = if (attemptNum == 0) 900L else 1800L
                            delay(backoffMs)
                        }
                        else -> {
                            throw IllegalStateException(apiMsg ?: "Gemini request failed (HTTP ${response.code}).")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                if (e != lastError) throw e
            } catch (e: Exception) {
                Log.w(TAG, "Network/timeout error on $modelId: ${e.message}")
                markCooldown(modelId, minutes = 1L)
                onAutoFix("Network hiccup on $modelId — auto-retrying fallback model…")
                lastError = e
                delay(900L)
            }
        }
        throw lastError ?: IllegalStateException("Could not reach Gemini API. Check your internet connection and API key.")
    }

    private fun getCachedOrFetchLiveModels(apiKey: String): List<String> {
        val cached = cachedLiveModels
        if (cached != null && (System.currentTimeMillis() - cached.first) < 15L * 60_000L) {
            return cached.second
        }
        val live = runCatching { fetchAvailableGenerateModels(apiKey) }.getOrDefault(emptyList())
        if (live.isNotEmpty()) {
            cachedLiveModels = System.currentTimeMillis() to live
        }
        return live
    }

    private fun fetchAvailableGenerateModels(apiKey: String): List<String> {
        val request = Request.Builder()
            .url("$GEMINI_API_BASE/models")
            .header("x-goog-api-key", apiKey)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = parseApiErrorMessage(rawBody)
                throw IllegalStateException(
                    msg ?: when (response.code) {
                        400, 401, 403 -> "Invalid Gemini API key. Please check your key in Google AI Studio."
                        429 -> "Gemini API quota exceeded for this key."
                        else -> "Could not verify Gemini API key (HTTP ${response.code})."
                    }
                )
            }

            val root = JSONObject(rawBody)
            val modelsArr = root.optJSONArray("models") ?: return emptyList()
            val supported = mutableListOf<String>()
            for (i in 0 until modelsArr.length()) {
                val obj = modelsArr.optJSONObject(i) ?: continue
                val methods = obj.optJSONArray("supportedGenerationMethods") ?: continue
                var supportsGenerate = false
                for (m in 0 until methods.length()) {
                    if (methods.optString(m) == "generateContent") {
                        supportsGenerate = true
                        break
                    }
                }
                if (supportsGenerate) {
                    val id = obj.optString("name").removePrefix("models/").trim()
                    if (id.startsWith("gemini-")) supported.add(id)
                }
            }
            return supported
        }
    }

    internal fun selectBestModel(availableModels: List<String>): String {
        val priorityOrder = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-1.5-flash",
            "gemini-2.5-pro",
        )
        for (preferred in priorityOrder) {
            if (availableModels.any { it.equals(preferred, ignoreCase = true) }) {
                return preferred
            }
        }
        return availableModels.firstOrNull {
            "flash" in it.lowercase() && "tts" !in it.lowercase() && "image" !in it.lowercase() && "audio" !in it.lowercase()
        } ?: availableModels.firstOrNull {
            "tts" !in it.lowercase() && "image" !in it.lowercase() && "embedding" !in it.lowercase()
        } ?: "gemini-2.5-flash"
    }

    private fun buildModelCandidates(preferredModel: String?): List<String> = buildList {
        if (!preferredModel.isNullOrBlank()) add(preferredModel.trim())
        val defaults = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-1.5-flash",
            "gemini-2.5-pro",
        )
        defaults.forEach { if (it !in this) add(it) }
    }

    private fun extractCandidateText(rawResponse: String): String {
        val root = JSONObject(rawResponse)
        val candidates = root.optJSONArray("candidates") ?: return ""
        val first = candidates.optJSONObject(0) ?: return ""
        val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val text = parts.optJSONObject(i)?.optString("text").orEmpty()
            sb.append(text)
        }
        return sb.toString()
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun parseApiErrorMessage(rawBody: String): String? = runCatching {
        JSONObject(rawBody).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun bitmapToJpegBase64(bitmap: Bitmap): String? = runCatching {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 76, stream)
        Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()

    private fun buildClipResponseSchema(): JSONObject {
        val clipItemProps = JSONObject()
            .put("title", JSONObject().put("type", "STRING").put("description", "Punchy scroll-stopping clip title under 70 chars"))
            .put("openingHook", JSONObject().put("type", "STRING").put("description", "Exact 0-3 second scroll-stopping opening hook line under 110 chars"))
            .put("hookSummary", JSONObject().put("type", "STRING").put("description", "1-sentence explanation of why this hook drives watch time"))
            .put("startTimeSec", JSONObject().put("type", "INTEGER").put("description", "Start second in source video"))
            .put("endTimeSec", JSONObject().put("type", "INTEGER").put("description", "End second in source video"))
            .put("viralScore", JSONObject().put("type", "INTEGER").put("description", "Estimated viral hook score 65..99"))
            .put("detectedLanguage", JSONObject().put("type", "STRING").put("description", "Short language code e.g. EN, ES, UR, HI, AR, FR, DE, PT, TR, JA, KO, ZH"))
            .put(
                "captionLines",
                JSONObject()
                    .put("type", "ARRAY")
                    .put("items", JSONObject().put("type", "STRING"))
                    .put("description", "Verbatim timed spoken caption lines formatted 'MM:SS text' starting at 00:00")
            )
            .put(
                "hashtags",
                JSONObject()
                    .put("type", "ARRAY")
                    .put("items", JSONObject().put("type", "STRING"))
                    .put("description", "3 to 5 social hashtags starting with #")
            )

        val clipItem = JSONObject()
            .put("type", "OBJECT")
            .put("properties", clipItemProps)
            .put(
                "required",
                JSONArray(
                    listOf(
                        "title", "openingHook", "hookSummary", "startTimeSec", "endTimeSec",
                        "viralScore", "detectedLanguage", "captionLines", "hashtags"
                    )
                )
            )

        return JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject().put(
                    "clips",
                    JSONObject()
                        .put("type", "ARRAY")
                        .put("items", clipItem)
                )
            )
            .put("required", JSONArray(listOf("clips")))
    }

    private fun buildTranslationResponseSchema(): JSONObject = JSONObject()
        .put("type", "OBJECT")
        .put(
            "properties",
            JSONObject()
                .put("openingHook", JSONObject().put("type", "STRING"))
                .put(
                    "captionLines",
                    JSONObject()
                        .put("type", "ARRAY")
                        .put("items", JSONObject().put("type", "STRING"))
                )
        )
        .put("required", JSONArray(listOf("openingHook", "captionLines")))

    private fun buildSeoKitResponseSchema(): JSONObject = JSONObject()
        .put("type", "OBJECT")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "STRING"))
                .put("description", JSONObject().put("type", "STRING"))
                .put("hashtags", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING")))
                .put("seoTags", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING")))
        )
        .put("required", JSONArray(listOf("title", "description", "hashtags", "seoTags")))

    private fun buildDirectorBlueprintSchema(): JSONObject = JSONObject()
        .put("type", "OBJECT")
        .put(
            "properties",
            JSONObject()
                .put("directorSummary", JSONObject().put("type", "STRING"))
                .put("introTransition", JSONObject().put("type", "STRING"))
                .put("sfxPack", JSONObject().put("type", "STRING"))
                .put("filterPreset", JSONObject().put("type", "STRING"))
                .put("motionPanMode", JSONObject().put("type", "STRING"))
                .put("captionStyle", JSONObject().put("type", "STRING"))
                .put("backgroundBeat", JSONObject().put("type", "STRING"))
                .put("zoomPunchesEnabled", JSONObject().put("type", "BOOLEAN"))
                .put(
                    "zoomPunchTimesSec",
                    JSONObject()
                        .put("type", "ARRAY")
                        .put("items", JSONObject().put("type", "NUMBER"))
                )
                .put("cameraShakeEnabled", JSONObject().put("type", "BOOLEAN"))
                .put("voiceClarityBoost", JSONObject().put("type", "BOOLEAN"))
                .put("showHookBanner", JSONObject().put("type", "BOOLEAN"))
                .put("cinematicVignette", JSONObject().put("type", "BOOLEAN"))
        )
        .put(
            "required",
            JSONArray(
                listOf(
                    "directorSummary",
                    "introTransition",
                    "sfxPack",
                    "filterPreset",
                    "motionPanMode",
                    "captionStyle",
                    "backgroundBeat",
                    "zoomPunchesEnabled",
                    "zoomPunchTimesSec",
                    "cameraShakeEnabled",
                    "voiceClarityBoost",
                    "showHookBanner",
                    "cinematicVignette",
                )
            )
        )
}

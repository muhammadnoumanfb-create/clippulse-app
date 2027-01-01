package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.BackgroundBeatPreset
import com.example.data.CaptionLanguage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

private const val TAG = "ClipAudioSynthesizer"
private const val SAMPLE_RATE = 44100
private const val CHANNELS = 2

data class SynthesizedAudioTrack(
    val aacMp4File: File,
    val energyEnvelope: FloatArray, // 64 normalized amplitude buckets across the clip for animated waveform bars
)

/**
 * Generates real AAC audio tracks for link-based clips (so they are NEVER muted!):
 * - Synthesizes crisp on-device AI Voiceover Narration in the clip's language using Android TextToSpeech
 * - Synthesizes a procedural stereo studio music bed (Lo-Fi Chill, Hype Beat, or Soft Ambient)
 * - Auto-ducks music whenever speech is playing, encodes to Hardware AAC (audio/mp4a-latm) MP4,
 *   and outputs an amplitude envelope for beat-reactive visualizers.
 */
class ClipAudioSynthesizer(private val context: Context) {

    suspend fun synthesizeClipAudio(
        outputAacMp4: File,
        durationSec: Int,
        narrationText: String,
        language: CaptionLanguage,
        enableVoiceover: Boolean,
        beatPreset: BackgroundBeatPreset,
    ): SynthesizedAudioTrack? = withContext(Dispatchers.IO) {
        if (!enableVoiceover && beatPreset == BackgroundBeatPreset.NONE) {
            return@withContext null
        }

        val safeDurationSec = durationSec.coerceIn(5, 60)
        val totalMonoSamples = safeDurationSec * SAMPLE_RATE

        // 1. Optional on-device TTS voiceover synthesis (clean WAV -> resampled 44.1kHz float mono)
        val voiceMono: FloatArray? = if (enableVoiceover && narrationText.isNotBlank()) {
            synthesizeVoiceoverSamples(narrationText, language, totalMonoSamples)
        } else null

        if (voiceMono == null && beatPreset == BackgroundBeatPreset.NONE) {
            return@withContext null
        }

        coroutineContext.ensureActive()

        // 2. Mix procedural stereo studio beat + voiceover with smooth auto-ducking
        val envelopeBuckets = 64
        val envelope = FloatArray(envelopeBuckets)
        val stereoPcm = generateMixedStereoPcm(
            totalFrames = totalMonoSamples,
            beatPreset = beatPreset,
            voiceMono = voiceMono,
            envelopeOut = envelope,
        )

        coroutineContext.ensureActive()

        // 3. Hardware-encode 44.1kHz Stereo PCM -> AAC MP4 track
        val ok = encodeStereoPcmToAacMp4(
            pcmBytes = stereoPcm,
            outputFile = outputAacMp4,
        )
        if (ok && outputAacMp4.exists() && outputAacMp4.length() > 1024L) {
            SynthesizedAudioTrack(
                aacMp4File = outputAacMp4,
                energyEnvelope = envelope,
            )
        } else {
            runCatching { outputAacMp4.delete() }
            null
        }
    }

    private suspend fun synthesizeVoiceoverSamples(
        rawText: String,
        language: CaptionLanguage,
        maxSamples: Int,
    ): FloatArray? {
        val cleaned = rawText
            .replace(Regex("\\b\\d{1,2}:\\d{2}\\b"), " ")
            .replace(Regex("[#*_`]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(520)
        if (cleaned.isBlank()) return null

        val tempWav = File(context.cacheDir, "tts_${UUID.randomUUID().toString().take(8)}.wav")
        return try {
            val synthesized = runTtsToFile(cleaned, language, tempWav)
            if (!synthesized || !tempWav.exists() || tempWav.length() < 64L) return null
            decodeWavTo44100Mono(tempWav, maxSamples)
        } catch (e: Exception) {
            Log.w(TAG, "Voiceover TTS skipped (falling back to beat): ${e.message}")
            null
        } finally {
            runCatching { tempWav.delete() }
        }
    }

    private suspend fun runTtsToFile(
        text: String,
        language: CaptionLanguage,
        outFile: File,
    ): Boolean = withTimeoutOrNull(7_500L) {
        val initDeferred = CompletableDeferred<Int>()
        var ttsRef: TextToSpeech? = null
        try {
            val tts = TextToSpeech(context.applicationContext) { status ->
                initDeferred.complete(status)
            }
            ttsRef = tts
            val status = initDeferred.await()
            if (status != TextToSpeech.SUCCESS) return@withTimeoutOrNull false

            val locale = mapCaptionLanguageToLocale(language)
            val langResult = tts.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.US)
            }
            tts.setSpeechRate(1.06f)
            tts.setPitch(1.0f)

            val doneDeferred = CompletableDeferred<Boolean>()
            val utteranceId = "clippulse_${UUID.randomUUID()}"
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) {
                    if (id == utteranceId) doneDeferred.complete(true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId) doneDeferred.complete(false)
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId) doneDeferred.complete(false)
                }
            })

            val res = tts.synthesizeToFile(text, Bundle(), outFile, utteranceId)
            if (res != TextToSpeech.SUCCESS) return@withTimeoutOrNull false
            doneDeferred.await()
        } finally {
            runCatching { ttsRef?.stop() }
            runCatching { ttsRef?.shutdown() }
        }
    } ?: false

    private fun decodeWavTo44100Mono(wavFile: File, maxSamples: Int): FloatArray? {
        val bytes = wavFile.readBytes()
        if (bytes.size < 44) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes[0].toInt().toChar() != 'R' || bytes[1].toInt().toChar() != 'I') return null

        var pos = 12
        var srcSampleRate = 22050
        var srcChannels = 1
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(pos + 4).coerceAtLeast(0)
            if (chunkId == "fmt " && pos + 24 <= bytes.size) {
                srcChannels = bb.getShort(pos + 10).toInt().coerceIn(1, 2)
                srcSampleRate = bb.getInt(pos + 12).coerceIn(8000, 96000)
                bitsPerSample = bb.getShort(pos + 22).toInt().coerceIn(8, 16)
            } else if (chunkId == "data") {
                dataOffset = pos + 8
                dataSize = minOf(chunkSize, bytes.size - dataOffset)
                break
            }
            pos += 8 + chunkSize + (chunkSize and 1)
        }
        if (dataOffset < 0 || dataSize <= 0 || bitsPerSample != 16) return null

        val bytesPerFrame = 2 * srcChannels
        val srcFrameCount = dataSize / bytesPerFrame
        if (srcFrameCount <= 0) return null

        val srcMono = FloatArray(srcFrameCount)
        for (i in 0 until srcFrameCount) {
            val offset = dataOffset + i * bytesPerFrame
            val left = bb.getShort(offset).toFloat() / 32768f
            val sample = if (srcChannels == 2 && offset + 2 < bytes.size - 1) {
                (left + bb.getShort(offset + 2).toFloat() / 32768f) * 0.5f
            } else left
            srcMono[i] = sample
        }

        // Resample linearly to 44,100 Hz (leaving 0.25s lead-in so hook visuals settle)
        val leadInSamples = (SAMPLE_RATE * 0.25f).toInt()
        val dstCount = ((srcFrameCount.toLong() * SAMPLE_RATE) / srcSampleRate).toInt()
            .coerceAtMost((maxSamples - leadInSamples).coerceAtLeast(1))
        val out = FloatArray(maxSamples)
        val ratio = srcSampleRate.toDouble() / SAMPLE_RATE.toDouble()
        for (i in 0 until dstCount) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, srcFrameCount - 1)
            val idx1 = (idx0 + 1).coerceAtMost(srcFrameCount - 1)
            val frac = (srcPos - idx0).toFloat()
            out[leadInSamples + i] = srcMono[idx0] * (1f - frac) + srcMono[idx1] * frac
        }
        return out
    }

    private fun encodeStereoPcmToAacMp4(
        pcmBytes: ByteArray,
        outputFile: File,
    ): Boolean {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        return try {
            if (outputFile.exists()) outputFile.delete()
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIdx = -1
            var muxerStarted = false
            val bufInfo = MediaCodec.BufferInfo()

            val bytesPerFrame = CHANNELS * 2 // 16-bit stereo = 4 bytes/sample-frame
            var inputOffset = 0
            var inputEos = false
            var outputEos = false
            var emptyPolls = 0

            while (!outputEos && emptyPolls < 160) {
                if (!inputEos) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val remaining = pcmBytes.size - inputOffset
                            if (remaining <= 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                val chunk = minOf(remaining, inBuf.capacity())
                                val alignedChunk = chunk - (chunk % bytesPerFrame)
                                val ptsUs = ((inputOffset / bytesPerFrame).toLong() * 1_000_000L) / SAMPLE_RATE
                                inBuf.put(pcmBytes, inputOffset, alignedChunk)
                                inputOffset += alignedChunk
                                codec.queueInputBuffer(inIdx, 0, alignedChunk, ptsUs, 0)
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputEos) emptyPolls++
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIdx = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        emptyPolls = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufInfo.size > 0 && muxerStarted) {
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                outBuf.position(bufInfo.offset)
                                outBuf.limit(bufInfo.offset + bufInfo.size)
                                muxer.writeSampleData(trackIdx, outBuf, bufInfo)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                    }
                }
            }

            if (muxerStarted) runCatching { muxer.stop() }
            outputFile.exists() && outputFile.length() > 1024L
        } catch (e: Exception) {
            Log.e(TAG, "AAC encoding failed: ${e.message}", e)
            runCatching { outputFile.delete() }
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.release() }
        }
    }

    companion object {
        fun mapCaptionLanguageToLocale(language: CaptionLanguage): Locale = when (language) {
            CaptionLanguage.AUTO, CaptionLanguage.EN -> Locale.US
            CaptionLanguage.ES -> Locale("es", "ES")
            CaptionLanguage.UR -> Locale("ur", "PK")
            CaptionLanguage.HI -> Locale("hi", "IN")
            CaptionLanguage.AR -> Locale("ar", "SA")
            CaptionLanguage.FA -> Locale("fa", "IR")
            CaptionLanguage.PA -> Locale("pa", "PK")
            CaptionLanguage.BN -> Locale("bn", "BD")
            CaptionLanguage.FR -> Locale.FRENCH
            CaptionLanguage.DE -> Locale.GERMAN
            CaptionLanguage.PT -> Locale("pt", "BR")
            CaptionLanguage.TR -> Locale("tr", "TR")
            CaptionLanguage.JA -> Locale.JAPANESE
            CaptionLanguage.KO -> Locale.KOREAN
            CaptionLanguage.ZH -> Locale.SIMPLIFIED_CHINESE
        }

        /**
         * Pure-math stereo PCM synthesizer & auto-ducking voiceover mixer (unit-testable!).
         * Generates warm studio music beds + crisp voiceover with smooth fade-in/out and limiter.
         */
        fun generateMixedStereoPcm(
            totalFrames: Int,
            beatPreset: BackgroundBeatPreset,
            voiceMono: FloatArray?,
            envelopeOut: FloatArray? = null,
        ): ByteArray {
            val safeFrames = totalFrames.coerceAtLeast(SAMPLE_RATE)
            val pcm = ByteArray(safeFrames * CHANNELS * 2)
            val twoPi = 2.0 * PI

            // Chord progressions (Hz): Am7 -> Fmaj7 -> Cmaj7 -> G6
            val chords = arrayOf(
                doubleArrayOf(220.0, 261.63, 329.63, 392.0),
                doubleArrayOf(174.61, 220.0, 261.63, 329.63),
                doubleArrayOf(261.63, 329.63, 392.0, 493.88),
                doubleArrayOf(196.0, 246.94, 293.66, 329.63),
            )
            val bassNotes = doubleArrayOf(110.0, 87.31, 130.81, 98.0)

            var voiceEnv = 0f
            var noiseSeed = 0x13579BDF
            val bucketSize = (safeFrames / (envelopeOut?.size ?: 1).coerceAtLeast(1)).coerceAtLeast(1)

            for (i in 0 until safeFrames) {
                val t = i.toDouble() / SAMPLE_RATE.toDouble()
                val progress = i.toFloat() / safeFrames.toFloat()

                // Smooth fade in (0.3s) & fade out (0.6s)
                val fadeIn = (t / 0.30).coerceIn(0.0, 1.0)
                val fadeOut = ((safeFrames - i).toDouble() / (SAMPLE_RATE * 0.60)).coerceIn(0.0, 1.0)
                val masterFade = (fadeIn * fadeOut).toFloat()

                // Procedural Beat / Pad Synthesis
                var musicL = 0.0
                var musicR = 0.0
                if (beatPreset != BackgroundBeatPreset.NONE) {
                    val bpm = when (beatPreset) {
                        BackgroundBeatPreset.LOFI_CHILL -> 84.0
                        BackgroundBeatPreset.HYPE_PULSE -> 122.0
                        BackgroundBeatPreset.AMBIENT_CLEAN -> 70.0
                        BackgroundBeatPreset.NONE -> 84.0
                    }
                    val beatDur = 60.0 / bpm
                    val beatNum = (t / beatDur).toInt()
                    val beatPhase = (t % beatDur) / beatDur // 0..1 within beat
                    val barIdx = (beatNum / 4) % chords.size
                    val chord = chords[barIdx]
                    val bassFreq = bassNotes[barIdx]

                    // Warm stereo Rhodes / Pad chords
                    val chordEnv = exp(-beatPhase * 1.4) * 0.35 + 0.65
                    var padL = 0.0
                    var padR = 0.0
                    for (nIdx in chord.indices) {
                        val f = chord[nIdx]
                        val detune = if (nIdx % 2 == 0) 0.4 else -0.4
                        padL += sin(twoPi * (f + detune) * t) * 0.14
                        padR += sin(twoPi * (f - detune) * t) * 0.14
                    }
                    padL *= chordEnv
                    padR *= chordEnv

                    when (beatPreset) {
                        BackgroundBeatPreset.LOFI_CHILL -> {
                            // Deep kick on beats 0 & 2, warm brush snare on 1 & 3
                            val beatInBar = beatNum % 4
                            val kick = if (beatInBar == 0 || beatInBar == 2) {
                                val fKick = 48.0 + 75.0 * exp(-beatPhase * 18.0)
                                sin(twoPi * fKick * beatPhase * beatDur) * exp(-beatPhase * 9.0) * 0.42
                            } else 0.0
                            val snare = if (beatInBar == 1 || beatInBar == 3) {
                                noiseSeed = noiseSeed * 1664525 + 1013904223
                                val white = ((noiseSeed ushr 16) and 0x7FFF) / 16384.0 - 1.0
                                white * exp(-beatPhase * 22.0) * 0.16
                            } else 0.0
                            val bass = sin(twoPi * bassFreq * t) * 0.22
                            musicL = (padL * 0.55 + bass + kick + snare) * 0.55
                            musicR = (padR * 0.55 + bass + kick + snare) * 0.55
                        }

                        BackgroundBeatPreset.HYPE_PULSE -> {
                            // Punchy 4-on-the-floor kick + 8th-note hi-hat + bright pluck
                            val kick = sin(twoPi * (52.0 + 110.0 * exp(-beatPhase * 22.0)) * beatPhase * beatDur) *
                                exp(-beatPhase * 11.0) * 0.48
                            val eighthPhase = (beatPhase * 2.0) % 1.0
                            noiseSeed = noiseSeed * 1664525 + 1013904223
                            val hatNoise = ((noiseSeed ushr 16) and 0x7FFF) / 16384.0 - 1.0
                            val hihat = hatNoise * exp(-eighthPhase * 38.0) * 0.12
                            val pluck = sin(twoPi * chord[beatNum % chord.size] * 2.0 * t) *
                                exp(-beatPhase * 8.0) * 0.18
                            val bass = sin(twoPi * bassFreq * t) * (0.28 + 0.12 * sin(twoPi * 2.0 * beatPhase))
                            musicL = (padL * 0.42 + bass + kick + hihat + pluck) * 0.62
                            musicR = (padR * 0.42 + bass + kick + hihat * 0.85 + pluck * 1.1) * 0.62
                        }

                        BackgroundBeatPreset.AMBIENT_CLEAN -> {
                            val swell = 0.65 + 0.35 * sin(twoPi * 0.18 * t)
                            val sub = sin(twoPi * bassFreq * t) * 0.18
                            musicL = (padL * swell + sub) * 0.52
                            musicR = (padR * swell + sub) * 0.52
                        }

                        BackgroundBeatPreset.NONE -> Unit
                    }
                }

                // Voiceover + Smooth Auto-Ducking
                val voice = if (voiceMono != null && i < voiceMono.size) voiceMono[i] else 0f
                val absVoice = abs(voice)
                voiceEnv = if (absVoice > voiceEnv) {
                    voiceEnv * 0.92f + absVoice * 0.08f
                } else {
                    voiceEnv * 0.9992f + absVoice * 0.0008f
                }
                val duckFactor = (1.0f - (voiceEnv * 4.5f).coerceIn(0f, 0.68f))
                val voiceGain = 1.25f

                val mixedL = tanh(((musicL * duckFactor) + voice * voiceGain) * masterFade).toFloat()
                val mixedR = tanh(((musicR * duckFactor) + voice * voiceGain) * masterFade).toFloat()

                val sampleL = (mixedL * 32000f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val sampleR = (mixedR * 32000f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

                val byteIdx = i * 4
                pcm[byteIdx] = (sampleL and 0xFF).toByte()
                pcm[byteIdx + 1] = ((sampleL ushr 8) and 0xFF).toByte()
                pcm[byteIdx + 2] = (sampleR and 0xFF).toByte()
                pcm[byteIdx + 3] = ((sampleR ushr 8) and 0xFF).toByte()

                if (envelopeOut != null) {
                    val bucket = (i / bucketSize).coerceIn(0, envelopeOut.lastIndex)
                    val energy = (abs(mixedL) + abs(mixedR)) * 0.5f
                    if (energy > envelopeOut[bucket]) {
                        envelopeOut[bucket] = energy
                    }
                }
            }
            return pcm
        }
    }
}

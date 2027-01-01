package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import com.example.data.BackgroundBeatPreset
import com.example.data.ClipSfxEvent
import com.example.data.ClipSfxType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

private const val MIXER_TAG = "ClipAudioMixer"
private const val MIX_SAMPLE_RATE = 44100
private const val MIX_CHANNELS = 2

/**
 * Sample-accurate native Android DSP Audio Mixer & Procedural SFX Engine:
 * - Decodes the clip's REAL original audio track starting at exact `audioStartPtsUs + syncOffsetUs`
 *   so lip-sync stays locked within < 15ms of the video track.
 * - Optional Studio Voice Clarity DSP (90Hz high-pass rumble removal + smooth RMS loudness leveling).
 * - Synthesizes & mixes studio-grade SFX (`WHOOSH`, `BASS_DROP`, `POP`, `CHIME`, `WHIP`) at exact timestamps.
 * - Optional sidechain-ducked Background Music Bed (`LOFI_CHILL`, `HYPE_PULSE`, `AMBIENT_CLEAN`).
 * - Hardware-encodes final stereo 44.1kHz PCM -> clean AAC MP4 track ready for 1:1 muxing.
 */
class ClipAudioMixer {

    suspend fun mixOriginalAudioWithEffects(
        audioSourceFile: File?,
        outputAacMp4: File,
        audioStartPtsUs: Long,
        durationUs: Long,
        sourceAudioDurationUs: Long = durationUs,
        speedFactor: Float = 1.0f,
        syncOffsetMs: Int = 0,
        voiceClarityBoost: Boolean = false,
        sfxEvents: List<ClipSfxEvent> = emptyList(),
        beatPreset: BackgroundBeatPreset = BackgroundBeatPreset.NONE,
        sourceContext: Context? = null,
        sourceUri: Uri? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val hasFile = audioSourceFile != null && audioSourceFile.exists()
        val hasUri = sourceContext != null && sourceUri != null
        if ((!hasFile && !hasUri) || durationUs <= 250_000L) return@withContext false

        val safeSpeed = speedFactor.coerceIn(1.0f, 1.5f)
        val clampedOutDurUs = durationUs.coerceIn(500_000L, 240_000_000L)
        val clampedSrcDurUs = sourceAudioDurationUs.coerceIn(500_000L, 240_000_000L)
        val outFrames = ((clampedOutDurUs / 1_000_000.0) * MIX_SAMPLE_RATE).toInt()
            .coerceIn(MIX_SAMPLE_RATE / 2, MIX_SAMPLE_RATE * 240)
        val srcFrames = ((clampedSrcDurUs / 1_000_000.0) * MIX_SAMPLE_RATE).toInt()
            .coerceIn(MIX_SAMPLE_RATE / 2, MIX_SAMPLE_RATE * 240)

        val decoded = decodeSourceAudioWindowTo44100Stereo(
            sourceFile = audioSourceFile,
            sourceContext = sourceContext,
            sourceUri = sourceUri,
            targetStartUs = (audioStartPtsUs + syncOffsetMs * 1_000L).coerceAtLeast(0L),
            targetDurationUs = clampedSrcDurUs,
            totalOutFrames = srcFrames,
        ) ?: return@withContext false

        coroutineContext.ensureActive()

        val (alignedLeft, alignedRight) = if (safeSpeed > 1.01f) {
            timeScaleChannelOla(decoded.first, safeSpeed, MIX_SAMPLE_RATE) to
                timeScaleChannelOla(decoded.second, safeSpeed, MIX_SAMPLE_RATE)
        } else {
            decoded
        }

        coroutineContext.ensureActive()

        val pcmBytes = mixAudioTimelineToStereoPcm(
            srcLeft = alignedLeft,
            srcRight = alignedRight,
            totalFrames = outFrames,
            voiceClarityBoost = voiceClarityBoost,
            sfxEvents = sfxEvents,
            beatPreset = beatPreset,
        )

        coroutineContext.ensureActive()

        encodeStereoPcmToAacMp4(pcmBytes, outputAacMp4)
    }

    /**
     * Decodes [targetStartUs .. targetStartUs + targetDurationUs] from the source audio track
     * using Android's MediaCodec decoder and linearly resamples into 44.1kHz stereo float arrays
     * with exact sample-level alignment to `targetStartUs`.
     */
    internal suspend fun decodeSourceAudioWindowTo44100Stereo(
        sourceFile: File?,
        targetStartUs: Long,
        targetDurationUs: Long,
        totalOutFrames: Int,
        sourceContext: Context? = null,
        sourceUri: Uri? = null,
    ): Pair<FloatArray, FloatArray>? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        return try {
            if (sourceFile != null && sourceFile.exists()) {
                extractor.setDataSource(sourceFile.absolutePath)
            } else if (sourceContext != null && sourceUri != null) {
                extractor.setDataSource(sourceContext, sourceUri, null)
            } else {
                return null
            }
            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || audioFormat == null) return null

            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var srcSampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8000, 96000)
            } else 44100
            var srcChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 6)
            } else 2

            extractor.selectTrack(audioTrackIdx)
            val seekUs = (targetStartUs - 200_000L).coerceAtLeast(0L)
            extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(audioFormat, null, null, 0)
            decoder.start()

            val outL = FloatArray(totalOutFrames)
            val outR = FloatArray(totalOutFrames)
            val endLimitUs = targetStartUs + targetDurationUs

            val bufInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var idleSpins = 0
            var anySamplesWritten = false
            val wallStart = System.currentTimeMillis()

            while (!outputDone && idleSpins < 240) {
                coroutineContext.ensureActive()
                if (System.currentTimeMillis() - wallStart > 50_000L) {
                    Log.w(MIXER_TAG, "Audio decode hit 50s budget; finalizing decoded audio")
                    break
                }

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            val pts = extractor.sampleTime
                            if (size < 0 || pts > endLimitUs + 350_000L) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, pts.coerceAtLeast(0L), extractor.sampleFlags)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufInfo, 6_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) idleSpins++
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8000, 96000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 6)
                        }
                    }
                    outIdx >= 0 -> {
                        idleSpins = 0
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && bufInfo.size > 0) {
                            outBuf.position(bufInfo.offset)
                            outBuf.limit(bufInfo.offset + bufInfo.size)
                            val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val srcFrames = totalShorts / srcChannels
                            if (srcFrames > 0) {
                                val chunkStartPtsUs = bufInfo.presentationTimeUs
                                val chunkDurUs = (srcFrames.toLong() * 1_000_000L) / srcSampleRate
                                val chunkEndPtsUs = chunkStartPtsUs + chunkDurUs

                                if (chunkEndPtsUs >= targetStartUs && chunkStartPtsUs < endLimitUs) {
                                    // Map each target 44.1kHz sample index that overlaps this decoded PCM buffer
                                    val overlapStartUs = maxOf(chunkStartPtsUs, targetStartUs)
                                    val overlapEndUs = minOf(chunkEndPtsUs, endLimitUs)
                                    val dstStartIdx = (((overlapStartUs - targetStartUs) * MIX_SAMPLE_RATE) / 1_000_000L)
                                        .toInt().coerceIn(0, totalOutFrames - 1)
                                    val dstEndIdx = (((overlapEndUs - targetStartUs) * MIX_SAMPLE_RATE) / 1_000_000L)
                                        .toInt().coerceIn(dstStartIdx, totalOutFrames)

                                    val stepSrcPerDst = srcSampleRate.toDouble() / MIX_SAMPLE_RATE.toDouble()
                                    val srcOffsetBase = ((overlapStartUs - chunkStartPtsUs).toDouble() * srcSampleRate) / 1_000_000.0

                                    for (dstIdx in dstStartIdx until dstEndIdx) {
                                        val srcPos = srcOffsetBase + (dstIdx - dstStartIdx) * stepSrcPerDst
                                        val idx0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
                                        val idx1 = (idx0 + 1).coerceAtMost(srcFrames - 1)
                                        val frac = (srcPos - idx0).toFloat().coerceIn(0f, 1f)

                                        val base0 = idx0 * srcChannels
                                        val base1 = idx1 * srcChannels
                                        val l0 = shortBuf.get(base0) / 32768f
                                        val l1 = shortBuf.get(base1) / 32768f
                                        val r0 = if (srcChannels >= 2) shortBuf.get(base0 + 1) / 32768f else l0
                                        val r1 = if (srcChannels >= 2) shortBuf.get(base1 + 1) / 32768f else l1

                                        outL[dstIdx] = l0 * (1f - frac) + l1 * frac
                                        outR[dstIdx] = r0 * (1f - frac) + r1 * frac
                                    }
                                    anySamplesWritten = true
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            if (anySamplesWritten) outL to outR else null
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(MIXER_TAG, "Failed to decode source audio window: ${t.message}")
            null
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    internal fun encodeStereoPcmToAacMp4(
        pcmBytes: ByteArray,
        outputFile: File,
    ): Boolean {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        return try {
            if (outputFile.exists()) outputFile.delete()
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, MIX_SAMPLE_RATE, MIX_CHANNELS).apply {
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

            val bytesPerFrame = MIX_CHANNELS * 2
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
                                val ptsUs = ((inputOffset / bytesPerFrame).toLong() * 1_000_000L) / MIX_SAMPLE_RATE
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
            Log.e(MIXER_TAG, "Mixed AAC encode failed: ${e.message}", e)
            runCatching { outputFile.delete() }
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.release() }
        }
    }

    companion object {
        /**
         * Pitch-preserving WSOLA (Waveform Similarity Overlap-Add) time-compression for 1.15x / 1.25x
         * Viral Retention Pace: speeds up spoken audio cleanly without chipmunk pitch-shift!
         * Pure Kotlin for direct JVM unit testing.
         */
        fun timeScaleChannelOla(
            samples: FloatArray,
            speedFactor: Float,
            sampleRate: Int = MIX_SAMPLE_RATE,
        ): FloatArray {
            if (samples.isEmpty()) return samples
            val safeSpeed = speedFactor.coerceIn(1.0f, 1.5f)
            if (safeSpeed <= 1.005f) return samples.copyOf()

            val outLen = (samples.size / safeSpeed).roundToInt().coerceAtLeast(1)
            val winLen = ((sampleRate * 0.024f).toInt() and 0xFFFE).coerceIn(256, 1536) // ~24ms speech frame
            if (samples.size <= winLen * 2) {
                // Ultra-short buffer fallback: linear resample
                return FloatArray(outLen) { idx ->
                    val srcPos = (idx * safeSpeed).coerceIn(0f, (samples.size - 1).toFloat())
                    val i0 = srcPos.toInt()
                    val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
                    val f = srcPos - i0
                    samples[i0] * (1f - f) + samples[i1] * f
                }
            }

            val synHop = winLen / 2
            val searchRadius = (synHop / 4).coerceIn(16, 128)
            val hann = FloatArray(winLen) { n ->
                (0.5 * (1.0 - cos(2.0 * PI * n / (winLen - 1)))).toFloat()
            }

            val out = FloatArray(outLen)
            val norm = FloatArray(outLen)
            var outPos = 0
            var frameIndex = 0

            while (outPos < outLen) {
                val nominalSrc = (outPos.toDouble() * safeSpeed).roundToInt()
                var bestSrc = nominalSrc.coerceIn(0, (samples.size - winLen).coerceAtLeast(0))

                // Waveform-similarity search on overlap half for crisp, phase-locked speech
                if (frameIndex > 0 && outPos >= synHop) {
                    val minCandidate = (nominalSrc - searchRadius).coerceAtLeast(0)
                    val maxCandidate = (nominalSrc + searchRadius).coerceAtMost((samples.size - winLen).coerceAtLeast(0))
                    var bestScore = Float.NEGATIVE_INFINITY
                    val step = 4
                    for (cand in minCandidate..maxCandidate step step) {
                        var corr = 0f
                        var j = 0
                        while (j < synHop) {
                            corr += out[outPos + j] * samples[cand + j]
                            j += 4
                        }
                        if (corr > bestScore) {
                            bestScore = corr
                            bestSrc = cand
                        }
                    }
                }

                val maxCopy = minOf(winLen, outLen - outPos, samples.size - bestSrc)
                for (k in 0 until maxCopy) {
                    val w = hann[k]
                    out[outPos + k] += samples[bestSrc + k] * w
                    norm[outPos + k] += w
                }
                outPos += synHop
                frameIndex++
            }

            for (i in 0 until outLen) {
                if (norm[i] > 1e-4f) {
                    out[i] = (out[i] / norm[i]).coerceIn(-1.2f, 1.2f)
                }
            }
            return out
        }

        /**
         * Pure-Kotlin studio DSP mixer (unit-testable on the JVM without Android stubs!):
         * 1. Optional Voice Clarity (90Hz high-pass rumble removal + automatic broadcast loudness boost)
         * 2. Timestamped Procedural Stereo SFX (`WHOOSH`, `BASS_DROP`, `POP`, `CHIME`, `WHIP`)
         * 3. Optional Sidechain-Ducked Background Music Bed
         * 4. Smooth anti-click fades & tanh brickwall limiter -> 16-bit stereo PCM bytes.
         */
        fun mixAudioTimelineToStereoPcm(
            srcLeft: FloatArray,
            srcRight: FloatArray,
            totalFrames: Int,
            voiceClarityBoost: Boolean,
            sfxEvents: List<ClipSfxEvent>,
            beatPreset: BackgroundBeatPreset,
        ): ByteArray {
            val safeFrames = totalFrames.coerceAtLeast(1)
            val mixL = FloatArray(safeFrames)
            val mixR = FloatArray(safeFrames)

            // 1. Copy original audio + optional Studio Voice Clarity (90Hz high-pass + RMS leveling)
            var hpPrevInL = 0f
            var hpPrevOutL = 0f
            var hpPrevInR = 0f
            var hpPrevOutR = 0f
            val hpAlpha = 0.987f // ~90Hz 1-pole high-pass at 44.1kHz removes wind/mic rumble

            var sumSq = 0.0
            for (i in 0 until safeFrames) {
                val rawL = if (i < srcLeft.size) srcLeft[i] else 0f
                val rawR = if (i < srcRight.size) srcRight[i] else rawL
                if (voiceClarityBoost) {
                    val outL = hpAlpha * (hpPrevOutL + rawL - hpPrevInL)
                    val outR = hpAlpha * (hpPrevOutR + rawR - hpPrevInR)
                    hpPrevInL = rawL
                    hpPrevOutL = outL
                    hpPrevInR = rawR
                    hpPrevOutR = outR
                    mixL[i] = outL
                    mixR[i] = outR
                } else {
                    mixL[i] = rawL
                    mixR[i] = rawR
                }
                val mono = (mixL[i] + mixR[i]) * 0.5f
                sumSq += mono * mono
            }

            if (voiceClarityBoost) {
                val rms = sqrt(sumSq / safeFrames.toDouble()).toFloat()
                if (rms > 0.008f) {
                    val targetRms = 0.22f
                    val gain = (targetRms / rms).coerceIn(0.85f, 2.35f)
                    val threshold = 0.42f
                    for (i in 0 until safeFrames) {
                        val sL = mixL[i] * gain
                        val sR = mixR[i] * gain
                        // Soft-knee broadcast vocal compressor keeps quiet speech crisp & loud peaks smooth
                        mixL[i] = compressSoftKnee(sL, threshold)
                        mixR[i] = compressSoftKnee(sR, threshold)
                    }
                }
            }

            // 2. Optional sidechain-ducked background music bed
            if (beatPreset != BackgroundBeatPreset.NONE) {
                val musicPcm = ClipAudioSynthesizer.generateMixedStereoPcm(
                    totalFrames = safeFrames,
                    beatPreset = beatPreset,
                    voiceMono = null,
                    envelopeOut = null,
                )
                var speechEnv = 0f
                for (i in 0 until safeFrames) {
                    val speechAbs = (abs(mixL[i]) + abs(mixR[i])) * 0.5f
                    speechEnv = if (speechAbs > speechEnv) {
                        speechEnv * 0.94f + speechAbs * 0.06f
                    } else {
                        speechEnv * 0.9993f + speechAbs * 0.0007f
                    }
                    // Duck background music cleanly whenever original speaker talks
                    val duck = (1.0f - (speechEnv * 4.8f).coerceIn(0f, 0.78f)) * 0.28f
                    val byteIdx = i * 4
                    if (byteIdx + 3 < musicPcm.size) {
                        val mL = ((musicPcm[byteIdx].toInt() and 0xFF) or (musicPcm[byteIdx + 1].toInt() shl 8)).toShort() / 32768f
                        val mR = ((musicPcm[byteIdx + 2].toInt() and 0xFF) or (musicPcm[byteIdx + 3].toInt() shl 8)).toShort() / 32768f
                        mixL[i] += mL * duck
                        mixR[i] += mR * duck
                    }
                }
            }

            // 3. Layer Procedural Studio SFX events at exact timestamps
            for (event in sfxEvents) {
                renderSfxIntoBuffers(mixL, mixR, event)
            }

            // 4. Anti-click fades (25ms) + warm tanh limiter -> 16-bit stereo PCM
            val fadeInSamples = (MIX_SAMPLE_RATE * 0.025f).toInt().coerceAtLeast(1)
            val fadeOutSamples = (MIX_SAMPLE_RATE * 0.040f).toInt().coerceAtLeast(1)
            val pcm = ByteArray(safeFrames * 4)

            for (i in 0 until safeFrames) {
                val fIn = if (i < fadeInSamples) i.toFloat() / fadeInSamples else 1f
                val fOut = if (i > safeFrames - fadeOutSamples) {
                    (safeFrames - i).coerceAtLeast(0).toFloat() / fadeOutSamples
                } else 1f
                val env = fIn * fOut

                val l = tanh((mixL[i] * env).toDouble()).toFloat()
                val r = tanh((mixR[i] * env).toDouble()).toFloat()

                val sL = (l * 32200f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val sR = (r * 32200f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val b = i * 4
                pcm[b] = (sL and 0xFF).toByte()
                pcm[b + 1] = ((sL ushr 8) and 0xFF).toByte()
                pcm[b + 2] = (sR and 0xFF).toByte()
                pcm[b + 3] = ((sR ushr 8) and 0xFF).toByte()
            }
            return pcm
        }

        internal fun compressSoftKnee(sample: Float, threshold: Float = 0.42f): Float {
            val mag = abs(sample)
            if (mag <= threshold) return sample
            val sign = if (sample >= 0f) 1f else -1f
            val excess = mag - threshold
            val compressed = threshold + (excess / (1f + excess * 2.2f))
            return sign * compressed
        }

        /**
         * Synthesizes a single studio SFX event directly into stereo mix buffers.
         */
        fun renderSfxIntoBuffers(
            mixL: FloatArray,
            mixR: FloatArray,
            event: ClipSfxEvent,
        ) {
            val startIdx = (event.timeSec.coerceAtLeast(0f) * MIX_SAMPLE_RATE).toInt()
            if (startIdx >= mixL.size) return
            val gain = event.gain.coerceIn(0.05f, 0.95f)
            val twoPi = 2.0 * PI

            when (event.type) {
                ClipSfxType.WHOOSH -> {
                    // Filtered stereo sweeping noise whoosh (0.42s)
                    val len = (MIX_SAMPLE_RATE * 0.42f).toInt()
                    var seed = 0x51A7F3 + startIdx
                    var lp = 0.0
                    for (k in 0 until len) {
                        val dst = startIdx + k
                        if (dst >= mixL.size) break
                        val p = k.toDouble() / len.toDouble() // 0..1
                        val env = sin(PI * p) * sin(PI * p) // smooth bell
                        seed = seed * 1664525 + 1013904223
                        val white = ((seed ushr 16) and 0x7FFF) / 16384.0 - 1.0
                        // Sweep low-pass cutoff up then down for authentic air-whoosh feel
                        val cutoffAlpha = 0.04 + 0.34 * sin(PI * p)
                        lp += cutoffAlpha * (white - lp)
                        val panL = (1.0 - p * 0.45).toFloat()
                        val panR = (0.55 + p * 0.45).toFloat()
                        val sample = (lp * env * gain * 0.72).toFloat()
                        mixL[dst] += sample * panL
                        mixR[dst] += sample * panR
                    }
                }

                ClipSfxType.BASS_DROP -> {
                    // Cinema sub-bass pitch drop (145Hz -> 38Hz over 0.65s) + punch transient
                    val len = (MIX_SAMPLE_RATE * 0.65f).toInt()
                    var phase = 0.0
                    for (k in 0 until len) {
                        val dst = startIdx + k
                        if (dst >= mixL.size) break
                        val t = k.toDouble() / MIX_SAMPLE_RATE.toDouble()
                        val freq = 38.0 + 107.0 * exp(-t * 9.5)
                        phase += twoPi * freq / MIX_SAMPLE_RATE.toDouble()
                        val env = (1.0 - exp(-t * 140.0)) * exp(-t * 4.8)
                        val punch = sin(twoPi * 260.0 * t) * exp(-t * 48.0) * 0.25
                        val sample = ((sin(phase) * 0.85 + punch) * env * gain * 0.78).toFloat()
                        mixL[dst] += sample
                        mixR[dst] += sample
                    }
                }

                ClipSfxType.POP -> {
                    // Crisp CapCut-style bubble/caption pop (0.11s rising pitch blip)
                    val len = (MIX_SAMPLE_RATE * 0.11f).toInt()
                    var phase = 0.0
                    for (k in 0 until len) {
                        val dst = startIdx + k
                        if (dst >= mixL.size) break
                        val t = k.toDouble() / MIX_SAMPLE_RATE.toDouble()
                        val freq = 340.0 + 520.0 * (k.toDouble() / len.toDouble())
                        phase += twoPi * freq / MIX_SAMPLE_RATE.toDouble()
                        val env = (1.0 - exp(-t * 320.0)) * exp(-t * 34.0)
                        val sample = (sin(phase) * env * gain * 0.52).toFloat()
                        mixL[dst] += sample
                        mixR[dst] += sample
                    }
                }

                ClipSfxType.CHIME -> {
                    // Warm harmonic bell ding (0.48s)
                    val len = (MIX_SAMPLE_RATE * 0.48f).toInt()
                    for (k in 0 until len) {
                        val dst = startIdx + k
                        if (dst >= mixL.size) break
                        val t = k.toDouble() / MIX_SAMPLE_RATE.toDouble()
                        val env = (1.0 - exp(-t * 240.0)) * exp(-t * 7.5)
                        val tone = sin(twoPi * 880.0 * t) * 0.65 +
                            sin(twoPi * 1318.5 * t) * 0.25 +
                            sin(twoPi * 1760.0 * t) * 0.10
                        val sample = (tone * env * gain * 0.45).toFloat()
                        mixL[dst] += sample * 0.92f
                        mixR[dst] += sample * 1.05f
                    }
                }

                ClipSfxType.WHIP -> {
                    // High-energy whip-pan swish (0.22s fast pitch sweep + air snap)
                    val len = (MIX_SAMPLE_RATE * 0.22f).toInt()
                    var seed = 0x2B9D11 + startIdx
                    var lp = 0.0
                    var phase = 0.0
                    for (k in 0 until len) {
                        val dst = startIdx + k
                        if (dst >= mixL.size) break
                        val p = k.toDouble() / len.toDouble()
                        val env = sin(PI * p)
                        val freq = 160.0 + 980.0 * (p * p)
                        phase += twoPi * freq / MIX_SAMPLE_RATE.toDouble()
                        seed = seed * 1664525 + 1013904223
                        val white = ((seed ushr 16) and 0x7FFF) / 16384.0 - 1.0
                        lp += (0.12 + 0.40 * p) * (white - lp)
                        val sample = ((sin(phase) * 0.35 + lp * 0.65) * env * gain * 0.62).toFloat()
                        mixL[dst] += sample * (1.1f - p.toFloat() * 0.5f)
                        mixR[dst] += sample * (0.6f + p.toFloat() * 0.5f)
                    }
                }
            }
        }
    }
}

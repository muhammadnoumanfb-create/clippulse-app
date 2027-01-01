package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.coroutines.coroutineContext

private const val TAG = "AudioTrackExtractor"
private const val MAX_INLINE_AUDIO_BYTES = 10L * 1024L * 1024L // 10 MB cap (< 20 MB Gemini inline limit)

data class ExtractedAudio(
    val bytes: ByteArray,
    val mimeType: String,
    val coveredDurationSec: Long,
)

/**
 * Extracts the compressed audio track from a local video URI into an audio-only MP4 (.m4a)
 * payload capped under 10 MB so Gemini can listen directly to spoken dialogue for verbatim
 * word-accurate transcription, hook detection, and multi-language captions.
 */
class AudioTrackExtractor {

    suspend fun extractAudioForAi(
        context: Context,
        videoUri: Uri,
        startSec: Long = 0L,
        endSec: Long? = null,
    ): ExtractedAudio? = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "ai_audio_${UUID.randomUUID().toString().take(10)}.m4a")
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            extractor.setDataSource(context, videoUri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                Log.i(TAG, "No audio track found in local video; proceeding with visual analysis.")
                return@withContext null
            }

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val startUs = startSec.coerceAtLeast(0L) * 1_000_000L
            val endUs = endSec?.let { it.coerceAtLeast(startSec + 1L) * 1_000_000L } ?: Long.MAX_VALUE
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val maxInputSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(64 * 1024, 1024 * 1024)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()

            var baseTimeUs = -1L
            var lastSampleTimeUs = startUs
            var writtenBytes = 0L
            val startedWallMs = System.currentTimeMillis()

            while (true) {
                coroutineContext.ensureActive()
                if (System.currentTimeMillis() - startedWallMs > 12_000L) {
                    Log.w(TAG, "Audio extraction reached 12s time budget; finalizing extracted audio")
                    break
                }
                bufferInfo.offset = 0
                bufferInfo.size = extractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) break

                if (writtenBytes + bufferInfo.size > MAX_INLINE_AUDIO_BYTES) {
                    Log.i(TAG, "Reached 10MB audio cap at ${sampleTimeUs / 1_000_000L}s")
                    break
                }

                if (sampleTimeUs >= startUs) {
                    if (baseTimeUs < 0L) baseTimeUs = sampleTimeUs
                    bufferInfo.presentationTimeUs = (sampleTimeUs - baseTimeUs).coerceAtLeast(0L)
                    bufferInfo.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                    writtenBytes += bufferInfo.size
                    lastSampleTimeUs = sampleTimeUs
                }
                extractor.advance()
            }

            muxer.stop()
            muxerStarted = false

            if (!tempFile.exists() || tempFile.length() < 512L || tempFile.length() > 14L * 1024L * 1024L) {
                return@withContext null
            }

            val bytes = tempFile.readBytes()
            val coveredSec = ((lastSampleTimeUs - startUs) / 1_000_000L).coerceAtLeast(1L)
            ExtractedAudio(
                bytes = bytes,
                mimeType = "audio/mp4",
                coveredDurationSec = coveredSec,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Audio track extraction skipped (codec or container unsupported for MP4 mux): ${e.message}")
            null
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            runCatching { tempFile.delete() }
        }
    }
}

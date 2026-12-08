package com.dmsdev.gameclipper

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class HighlightSegment(
    val startMs: Long,
    val endMs: Long,
    val score: Int,
    val title: String,
    val reason: String,
    val caption: String
)

class AudioHighlightDetector(private val context: Context) {

    suspend fun detect(
        uri: Uri,
        clipDurationSec: Int,
        maxClips: Int = 5,
        onProgress: (Int) -> Unit = {}
    ): List<HighlightSegment> = withContext(Dispatchers.Default) {
        val durationMs = readDurationMs(uri)
        require(durationMs > 0L) { "Durasi video tidak terbaca" }
        val clipMs = min(clipDurationSec * 1000L, durationMs)
        val rms = try {
            readRms(uri, durationMs, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DoubleArray(0)
        }
        val result = if (rms.any { it > 0.0 }) {
            pickSpikes(rms, durationMs, clipMs, maxClips)
        } else {
            emptyList()
        }
        onProgress(100)
        result.ifEmpty { evenFallback(durationMs, clipMs, maxClips) }
    }

    fun readDurationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            retriever.release()
        }
    }

    private suspend fun readRms(uri: Uri, durationMs: Long, onProgress: (Int) -> Unit): DoubleArray =
        withContext(Dispatchers.Default) {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(context, uri, null)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return@withContext DoubleArray(0)
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                codec = decoder
                decoder.configure(format, null, null, 0)
                decoder.start()

                val seconds = (durationMs / 1000L).toInt() + 1
                val sums = DoubleArray(seconds)
                val counts = LongArray(seconds)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var isFloat = false
                var lastPercent = -1
                var idle = 0

                while (!outputDone && idle < 500) {
                    ensureActive()
                    if (!inputDone) {
                        val inIndex = decoder.dequeueInputBuffer(10_000L)
                        if (inIndex >= 0) {
                            val buffer = decoder.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = decoder.dequeueOutputBuffer(info, 10_000L)
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val out = decoder.outputFormat
                        isFloat = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (outIndex >= 0) {
                        idle = 0
                        val buffer = decoder.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val data = buffer.slice().order(ByteOrder.nativeOrder())
                            val second = (info.presentationTimeUs / 1_000_000L).toInt().coerceIn(0, seconds - 1)
                            if (isFloat) {
                                val floats = data.asFloatBuffer()
                                while (floats.hasRemaining()) {
                                    val v = floats.get().toDouble()
                                    sums[second] += v * v
                                    counts[second]++
                                }
                            } else {
                                val shorts = data.asShortBuffer()
                                while (shorts.hasRemaining()) {
                                    val v = shorts.get() / 32768.0
                                    sums[second] += v * v
                                    counts[second]++
                                }
                            }
                            val percent = (info.presentationTimeUs / 10L / durationMs).toInt().coerceIn(0, 99)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    } else if (inputDone) {
                        idle++
                    }
                }
                DoubleArray(seconds) { if (counts[it] > 0) sqrt(sums[it] / counts[it]) else 0.0 }
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                extractor.release()
            }
        }

    private fun pickSpikes(rms: DoubleArray, durationMs: Long, clipMs: Long, maxClips: Int): List<HighlightSegment> {
        val mean = rms.average()
        val raw = DoubleArray(rms.size)
        for (i in 1 until rms.size) {
            val from = max(0, i - 5)
            var total = 0.0
            for (j in from until i) total += rms[j]
            val previous = total / (i - from)
            val delta = max(0.0, rms[i] - previous)
            if (delta > mean * 0.1) {
                val ratio = delta / (previous + mean * 0.25 + 1e-6)
                raw[i] = delta * (1.0 + ratio * 2.0) + rms[i] * 0.05
            }
        }
        val top = raw.maxOrNull() ?: 0.0
        if (top <= 0.0) return emptyList()
        val chosen = mutableListOf<HighlightSegment>()
        for (i in raw.indices.sortedByDescending { raw[it] }) {
            if (chosen.size >= maxClips || raw[i] <= 0.0) break
            val peakMs = i * 1000L
            val start = (peakMs - 4000L).coerceIn(0L, max(0L, durationMs - clipMs))
            val end = min(durationMs, start + clipMs)
            if (chosen.any { start < it.endMs && end > it.startMs }) continue
            val score = (40 + (raw[i] / top) * 60).toInt().coerceIn(1, 100)
            chosen.add(
                HighlightSegment(start, end, score, "Momen Panas ${chosen.size + 1}", "Lonjakan suara di detik $i", "")
            )
        }
        return chosen.sortedByDescending { it.score }
    }

    private fun evenFallback(durationMs: Long, clipMs: Long, maxClips: Int): List<HighlightSegment> {
        val count = (durationMs / clipMs).toInt().coerceIn(1, maxClips)
        val gap = max(0L, (durationMs - count * clipMs) / (count + 1))
        return List(count) {
            val start = gap * (it + 1) + clipMs * it
            HighlightSegment(
                start,
                min(durationMs, start + clipMs),
                50,
                "Momen Pilihan ${it + 1}",
                "Dibagi merata karena lonjakan audio tidak ditemukan",
                ""
            )
        }
    }
}

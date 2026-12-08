package com.dmsdev.gameclipper

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class HighlightSegment(val startMs: Long, val endMs: Long, val score: Int, val title: String, val reason: String, val caption: String)

enum class ClipMode { GAME, PODCAST, MEME_EXE }

class AudioHighlightDetector(private val context: Context) {

    suspend fun detect(
        uri: Uri,
        clipDurationSec: Int,
        maxClips: Int = 3,
        mode: ClipMode = ClipMode.GAME,
        onProgress: (Int) -> Unit = {}
    ): List<HighlightSegment> = withContext(Dispatchers.Default) {
        val duration = readDurationMs(uri)
        require(duration > 0) { "Durasi video tidak terbaca" }
        val clip = min(clipDurationSec * 1000L, duration)
        val count = maxClips.coerceIn(2, 5)
        val rms = try {
            readRms(uri, duration, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DoubleArray(0)
        }
        val found = when {
            rms.none { it > 0 } -> emptyList()
            mode == ClipMode.GAME -> select(gameScores(rms), duration, clip, count, "Momen Panas", "Lonjakan suara") {
                it * 1000L - 4000L
            }
            mode == ClipMode.MEME_EXE -> {
                val mean = rms.average()
                val chaos = DoubleArray(rms.size) { i ->
                    if (i == 0) return@DoubleArray 0.0
                    val jump = rms[i] - rms.copyOfRange(max(0, i - 2), i).minOf { it }
                    if (rms[i] < mean * 1.2 || jump <= mean * 0.3) 0.0 else jump * jump * rms[i]
                }
                select(chaos, duration, clip, count, "PANIK GAK TUH", "Ledakan suara mendadak") { it * 1000L - 2000L }
            }
            else -> podcast(rms, duration, clip, count)
        }
        onProgress(100)
        found.ifEmpty { fallback(duration, clip, count) }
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

    private fun gameScores(rms: DoubleArray): DoubleArray {
        val mean = rms.average()
        return DoubleArray(rms.size) { i ->
            if (i == 0) return@DoubleArray 0.0
            val previous = rms.copyOfRange(max(0, i - 5), i).average()
            val delta = rms[i] - previous
            if (delta <= mean * 0.1) 0.0 else delta * (1 + 2 * delta / (previous + mean * 0.25))
        }
    }

    private fun podcast(rms: DoubleArray, duration: Long, clip: Long, count: Int): List<HighlightSegment> {
        val sorted = rms.sorted()
        val floor = sorted[sorted.size / 10]
        val threshold = floor + (sorted[sorted.size * 7 / 10] - floor) * 0.35
        val length = max(1, (clip / 1000).toInt())
        val scores = DoubleArray(rms.size) { i ->
            val starts = rms[i] > threshold && (i == 0 || rms[i - 1] <= threshold || rms[i - 1] < rms[i] * 0.6)
            if (!starts) return@DoubleArray 0.0
            val window = rms.copyOfRange(i, min(rms.size, i + length))
            val mean = window.average()
            val voiced = window.count { it > threshold }.toDouble() / length
            val stability = 1.0 / (1.0 + window.sumOf { abs(it - mean) } / window.size / (mean + 1e-6))
            voiced * stability
        }
        return select(scores, duration, clip, count, "Obrolan Pilihan", "Awal bicara yang stabil") { i ->
            i * 1000L - 1500L
        }
    }

    private fun select(
        scores: DoubleArray,
        duration: Long,
        clip: Long,
        count: Int,
        title: String,
        reason: String,
        startOf: (Int) -> Long
    ): List<HighlightSegment> {
        val top = scores.maxOrNull() ?: 0.0
        val chosen = mutableListOf<HighlightSegment>()
        if (top <= 0) return chosen
        for (i in scores.indices.sortedByDescending { scores[it] }) {
            if (chosen.size >= count || scores[i] <= 0) break
            val start = startOf(i).coerceIn(0L, max(0L, duration - clip))
            val end = min(duration, start + clip)
            if (chosen.any { start < it.endMs && end > it.startMs }) continue
            val score = (40 + 60 * scores[i] / top).toInt().coerceIn(1, 100)
            chosen.add(HighlightSegment(start, end, score, "$title ${chosen.size + 1}", "$reason di detik $i", ""))
        }
        return chosen
    }

    private fun fallback(duration: Long, clip: Long, count: Int): List<HighlightSegment> {
        val total = (duration / clip).toInt().coerceIn(1, count)
        val gap = max(0L, (duration - total * clip) / (total + 1))
        return List(total) {
            val start = gap * (it + 1) + clip * it
            HighlightSegment(start, min(duration, start + clip), 50, "Momen Pilihan ${it + 1}", "Dibagi merata", "")
        }
    }

    private suspend fun readRms(uri: Uri, duration: Long, onProgress: (Int) -> Unit) = withContext(Dispatchers.Default) {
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
            val seconds = (duration / 1000).toInt() + 1
            val sums = DoubleArray(seconds)
            val counts = LongArray(seconds)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var isFloat = false
            var idle = 0
            var last = -1
            while (idle < 500) {
                ensureActive()
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = decoder.dequeueOutputBuffer(info, 10_000)
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val output = decoder.outputFormat
                    isFloat = output.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (out >= 0) {
                    idle = 0
                    val buffer = decoder.getOutputBuffer(out)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val data = buffer.slice().order(ByteOrder.nativeOrder())
                        val second = (info.presentationTimeUs / 1_000_000).toInt().coerceIn(0, seconds - 1)
                        val width = if (isFloat) 4 else 2
                        while (data.remaining() >= width) {
                            val v = if (isFloat) data.float.toDouble() else data.short / 32768.0
                            sums[second] += v * v
                            counts[second]++
                        }
                        val percent = (info.presentationTimeUs / 10 / duration).toInt().coerceIn(0, 99)
                        if (percent != last) {
                            last = percent
                            onProgress(percent)
                        }
                    }
                    decoder.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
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
}

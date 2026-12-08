package com.dmsdev.gameclipper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class HighlightSegment(
    val startMs: Long,
    val endMs: Long,
    val score: Int,
    val title: String,
    val reason: String
)

object AudioHighlightDetector {

    fun detectHighlights(
        context: Context,
        videoUri: Uri,
        clipDurationSec: Int = 30,
        maxClips: Int = 4
    ): List<HighlightSegment> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, videoUri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            var durationUs = 0L

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationUs = format.getLong(MediaFormat.KEY_DURATION)
                    }
                    break
                } else if (mime.startsWith("video/") && durationUs == 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                    durationUs = format.getLong(MediaFormat.KEY_DURATION)
                }
            }

            val totalDurationMs = max(durationUs / 1000L, 1000L)
            if (audioTrackIndex == -1 || audioFormat == null) {
                return buildFallbackEvenSegments(totalDurationMs, clipDurationSec, maxClips)
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
            val sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            val channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var isInputDone = false
            var isOutputDone = false

            val secondEnergies = mutableListOf<Double>()
            var sumSquares = 0.0
            var sampleCount = 0L
            val samplesPerSecond = max(sampleRate * channelCount, 1)

            while (!isOutputDone) {
                if (!isInputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex)!!
                        val readSize = extractor.readSampleData(inBuffer, 0)
                        if (readSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isInputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, readSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outIndex >= 0) {
                    val outBuffer = codec.getOutputBuffer(outIndex)
                    if (outBuffer != null && bufferInfo.size > 0) {
                        outBuffer.position(bufferInfo.offset)
                        outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuffer = outBuffer.asShortBuffer()
                        while (shortBuffer.hasRemaining()) {
                            val s = shortBuffer.get().toDouble()
                            sumSquares += s * s
                            sampleCount++
                            if (sampleCount >= samplesPerSecond) {
                                secondEnergies.add(sqrt(sumSquares / sampleCount))
                                sumSquares = 0.0
                                sampleCount = 0L
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isOutputDone = true
                    }
                }
            }

            if (sampleCount > 0) {
                secondEnergies.add(sqrt(sumSquares / sampleCount))
            }

            if (secondEnergies.isEmpty()) {
                return buildFallbackEvenSegments(totalDurationMs, clipDurationSec, maxClips)
            }

            val maxRms = secondEnergies.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
            val clipMs = clipDurationSec * 1000L
            val halfClipMs = clipMs / 2L

            val rankedSeconds = secondEnergies.mapIndexed { sec, rms -> sec to rms }
                .sortedByDescending { it.second }

            val selected = mutableListOf<HighlightSegment>()
            for ((peakSec, rms) in rankedSeconds) {
                if (selected.size >= maxClips) break
                val peakMs = peakSec * 1000L
                val startMs = max(0L, min(peakMs - halfClipMs, totalDurationMs - clipMs))
                val endMs = min(totalDurationMs, startMs + clipMs)
                if (endMs - startMs < 5000L) continue

                val overlaps = selected.any { existing ->
                    startMs < existing.endMs - 3000L && endMs > existing.startMs + 3000L
                }
                if (!overlaps) {
                    val normScore = ((rms / maxRms) * 100.0).toInt().coerceIn(50, 99)
                    selected.add(
                        HighlightSegment(
                            startMs = startMs,
                            endMs = endMs,
                            score = normScore,
                            title = "Momen Ramai #${selected.size + 1}",
                            reason = "Lonjakan intensitas audio gameplay terdeteksi"
                        )
                    )
                }
            }

            return if (selected.isEmpty()) {
                buildFallbackEvenSegments(totalDurationMs, clipDurationSec, maxClips)
            } else {
                selected.sortedBy { it.startMs }
            }
        } finally {
            try { codec?.stop(); codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun buildFallbackEvenSegments(totalMs: Long, clipSec: Int, maxClips: Int): List<HighlightSegment> {
        val clipMs = clipSec * 1000L
        if (totalMs <= clipMs) {
            return listOf(HighlightSegment(0L, totalMs, 80, "Highlight Utama", "Klip penuh durasi video"))
        }
        val step = max((totalMs - clipMs) / max(maxClips, 1), clipMs)
        val list = mutableListOf<HighlightSegment>()
        var cursor = 0L
        while (cursor + 5000L < totalMs && list.size < maxClips) {
            val end = min(totalMs, cursor + clipMs)
            list.add(HighlightSegment(cursor, end, 75, "Segmen Gameplay #${list.size + 1}", "Potongan otomatis"))
            cursor += step
        }
        return list
    }
}

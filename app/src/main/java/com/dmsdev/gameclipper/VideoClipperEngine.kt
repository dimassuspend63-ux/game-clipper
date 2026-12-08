package com.dmsdev.gameclipper

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class VideoClipperEngine(private val context: Context) {

    suspend fun render(
        source: Uri,
        segment: HighlightSegment,
        watermark: String,
        fillZoom: Boolean,
        onProgress: (Int) -> Unit
    ): Uri {
        val temp = File(context.cacheDir, "clip_${System.currentTimeMillis()}.mp4")
        try {
            onProgress(0)
            export(source, segment, watermark, fillZoom, temp, onProgress)
            val saved = withContext(Dispatchers.IO) { save(temp) }
            onProgress(100)
            return saved
        } finally {
            temp.delete()
        }
    }

    private suspend fun export(
        source: Uri,
        segment: HighlightSegment,
        watermark: String,
        fillZoom: Boolean,
        output: File,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.Main) {
        val overlays = mutableListOf<TextureOverlay>()
        if (segment.title.isNotBlank()) overlays.add(overlay(segment.title, 64f, 0.78f))
        if (watermark.isNotBlank()) overlays.add(overlay(watermark, 42f, -0.82f))

        val videoEffects = mutableListOf<Effect>(
            Presentation.createForAspectRatio(
                9f / 16f,
                if (fillZoom) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
            ),
            Presentation.createForHeight(1920)
        )
        if (overlays.isNotEmpty()) videoEffects.add(OverlayEffect(overlays))

        val mediaItem = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(segment.startMs)
                    .setEndPositionMs(segment.endMs)
                    .build()
            )
            .build()
        val edited = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        var transformer: Transformer? = null
        val poller = launch {
            val holder = ProgressHolder()
            while (isActive) {
                delay(300)
                val current = transformer ?: continue
                if (current.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress.coerceIn(0, 99))
                }
            }
        }
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                val built = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (continuation.isActive) continuation.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformer = built
                continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { built.cancel() } }
                built.start(edited, output.absolutePath)
            }
        } finally {
            poller.cancel()
        }
    }

    private fun overlay(text: String, size: Float, anchorY: Float): BitmapOverlay {
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, anchorY)
            .setOverlayFrameAnchor(0f, 0f)
            .build()
        return BitmapOverlay.createStaticBitmapOverlay(textBitmap(text, size), settings)
    }

    private fun textBitmap(text: String, size: Float): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = size
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val maxWidth = 900
        val textWidth = ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceIn(1, maxWidth)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3)
            .build()
        val padX = 40
        val padY = 24
        val bitmap = Bitmap.createBitmap(textWidth + padX * 2, layout.height + padY * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 5, 7, 11) }
        canvas.drawRoundRect(RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), 44f, 44f, background)
        canvas.translate(padX.toFloat(), padY.toFloat())
        layout.draw(canvas)
        return bitmap
    }

    private fun save(file: File): Uri {
        val resolver = context.contentResolver
        val name = "GameClip_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/GameClipper")
            values.put(MediaStore.Video.Media.IS_PENDING, 1)
        } else {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "GameClipper")
            check(folder.exists() || folder.mkdirs()) { "Folder galeri tidak bisa dibuat" }
            @Suppress("DEPRECATION")
            values.put(MediaStore.Video.Media.DATA, File(folder, name).absolutePath)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Gagal membuat file di galeri")
        try {
            val stream = resolver.openOutputStream(uri) ?: error("Gagal menulis ke galeri")
            stream.use { out -> file.inputStream().use { it.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } else {
                @Suppress("DEPRECATION")
                val path = values.getAsString(MediaStore.Video.Media.DATA)
                MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("video/mp4"), null)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}

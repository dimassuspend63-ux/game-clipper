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
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class VideoClipperEngine(private val context: Context) {

    suspend fun render(
        source: Uri,
        segment: HighlightSegment,
        watermark: String,
        fillZoom: Boolean = true,
        mode: ClipMode = ClipMode.GAME,
        onProgress: (Int) -> Unit
    ): Uri {
        val temp = File(context.cacheDir, "clip_${System.currentTimeMillis()}.mp4")
        try {
            onProgress(0)
            export(source, segment, watermark, fillZoom, mode, temp, onProgress)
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
        mode: ClipMode,
        output: File,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.Main) {
        val podcast = mode == ClipMode.PODCAST
        val meme = mode == ClipMode.MEME_EXE
        val overlays = mutableListOf<TextureOverlay>()
        if (segment.title.isNotBlank()) overlays.add(if (meme) memeOverlay(segment.title.uppercase(), 72f, 0.76f, Color.YELLOW) else overlay(segment.title, if (podcast) 52f else 64f, if (podcast) 0.72f else 0.78f, podcast))
        if (watermark.isNotBlank()) overlays.add(if (meme) memeOverlay("$watermark.exe", 44f, -0.82f, Color.WHITE) else overlay(watermark, 42f, if (podcast) -0.80f else -0.82f, false))
        val layout = if (fillZoom) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
        val effects = mutableListOf<Effect>(
            Presentation.createForAspectRatio(9f / 16f, layout),
            Presentation.createForHeight(1920)
        )
        if (overlays.isNotEmpty()) effects.add(OverlayEffect(overlays))
        if (meme) effects.add(0, androidx.media3.effect.Crop(-0.893f, 0.893f, -0.893f, 0.893f))
        if (!fillZoom && mode == ClipMode.GAME) effects.add(0, androidx.media3.effect.Crop(-0.625f, 0.625f, -1f, 1f))
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(segment.startMs)
            .setEndPositionMs(segment.endMs)
            .build()
        val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(source).setClippingConfiguration(clipping).build())
            .setEffects(Effects(emptyList(), effects))
            .build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .build()
        val poller = launch {
            val holder = ProgressHolder()
            while (true) {
                delay(300)
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress.coerceIn(0, 99))
                }
            }
        }
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                transformer.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (continuation.isActive) continuation.resumeWithException(exportException)
                    }
                })
                continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { transformer.cancel() } }
                transformer.start(item, output.absolutePath)
            }
        } finally {
            poller.cancel()
        }
    }

    private fun memeOverlay(text: String, size: Float, anchorY: Float, textColor: Int): BitmapOverlay {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
        }
        val width = ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceIn(1, 920)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3)
            .build()
        val bitmap = Bitmap.createBitmap(width + 64, layout.height + 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(200, 16, 46))
        canvas.translate(32f, 24f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = size / 6
        paint.color = Color.BLACK
        layout.draw(canvas)
        paint.style = Paint.Style.FILL
        paint.color = textColor
        layout.draw(canvas)
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, anchorY)
            .setOverlayFrameAnchor(0f, 0f)
            .build()
        return BitmapOverlay.createStaticBitmapOverlay(bitmap, settings)
    }

    private fun overlay(text: String, size: Float, anchorY: Float, card: Boolean): BitmapOverlay {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
        }
        val width = if (card) 920 else ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceIn(1, 900)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3)
            .build()
        val bitmap = Bitmap.createBitmap(width + 80, layout.height + 56, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 5, 7, 11) }
        val radius = if (card) 24f else 48f
        canvas.drawRoundRect(RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), radius, radius, fill)
        if (card) {
            fill.color = Color.parseColor("#22D3EE")
            canvas.drawRect(40f, bitmap.height - 14f, bitmap.width - 40f, bitmap.height - 6f, fill)
        }
        canvas.translate(40f, 28f)
        layout.draw(canvas)
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, anchorY)
            .setOverlayFrameAnchor(0f, 0f)
            .build()
        return BitmapOverlay.createStaticBitmapOverlay(bitmap, settings)
    }

    private fun save(file: File): Uri {
        val resolver = context.contentResolver
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val name = "GameClip_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        }
        var path = ""
        if (modern) {
            values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/GameClipper")
            values.put(MediaStore.Video.Media.IS_PENDING, 1)
        } else {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "GameClipper")
            check(folder.exists() || folder.mkdirs()) { "Folder galeri gagal dibuat" }
            path = File(folder, name).absolutePath
            @Suppress("DEPRECATION")
            values.put(MediaStore.Video.Media.DATA, path)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("Gagal membuat file")
        try {
            val stream = resolver.openOutputStream(uri) ?: error("Gagal menulis file")
            stream.use { out -> file.inputStream().use { it.copyTo(out) } }
            if (modern) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            } else {
                MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("video/mp4"), null)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}

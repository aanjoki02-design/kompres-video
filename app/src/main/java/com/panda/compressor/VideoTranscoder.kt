package com.panda.compressor

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File

/**
 * Transcode video SUNGGUHAN memakai AndroidX Media3 Transformer
 * (decode -> skala/rotasi lewat OpenGL -> encode ulang H.264/H.265 pada bitrate target -> mux MP4).
 *
 * Harus dipanggil dari main thread. Semua callback juga dikirim di main thread.
 * Satu instance = satu proses transcode pada satu waktu.
 */
class VideoTranscoder(private val context: Context) {

    interface Callback {
        fun onProgress(percent: Int)
        fun onSuccess()
        fun onError(error: Throwable)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val progressHolder = ProgressHolder()
    private var transformer: Transformer? = null
    private var callback: Callback? = null
    private var finished = true

    private val pollProgress = object : Runnable {
        override fun run() {
            val current = transformer ?: return
            if (finished) return
            val state = current.getProgress(progressHolder)
            if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                callback?.onProgress(progressHolder.progress.coerceIn(0, 100))
            }
            handler.postDelayed(this, 250)
        }
    }

    fun start(input: Uri, output: File, plan: CompressionPlan, callback: Callback) {
        check(Looper.myLooper() == Looper.getMainLooper()) { "VideoTranscoder harus dijalankan di main thread." }
        check(finished) { "Transcode sebelumnya masih berjalan." }

        if (output.exists()) output.delete()
        output.parentFile?.mkdirs()

        this.callback = callback
        finished = false

        val encoderSettings = VideoEncoderSettings.Builder()
            .setBitrate(plan.videoBitrate)
            .build()
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(encoderSettings)
            .build()

        val mediaItemBuilder = MediaItem.Builder().setUri(input)
        if (plan.trimStartMs > 0L || plan.trimEndMs > 0L) {
            val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(plan.trimStartMs)
            if (plan.trimEndMs > 0L) clipping.setEndPositionMs(plan.trimEndMs)
            mediaItemBuilder.setClippingConfiguration(clipping.build())
        }

        val videoEffects = mutableListOf<Effect>()
        if (plan.needsResize) {
            // Dimensi output selalu genap (dijamin oleh Planner.even) agar MediaCodec tidak crash.
            videoEffects.add(
                Presentation.createForWidthAndHeight(
                    plan.outWidth,
                    plan.outHeight,
                    if (plan.stretch) Presentation.LAYOUT_STRETCH_TO_FIT else Presentation.LAYOUT_SCALE_TO_FIT
                )
            )
        }
        val editedItem = EditedMediaItem.Builder(mediaItemBuilder.build())
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        val built = Transformer.Builder(context)
            .setVideoMimeType(plan.mimeType)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    complete(null)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    complete(exportException)
                }
            })
            .build()

        transformer = built
        try {
            built.start(editedItem, output.absolutePath)
            handler.postDelayed(pollProgress, 250)
        } catch (e: Exception) {
            complete(e)
        }
    }

    fun cancel() {
        if (finished) return
        finished = true
        handler.removeCallbacks(pollProgress)
        try { transformer?.cancel() } catch (_: Exception) { }
        transformer = null
        callback = null
    }

    private fun complete(error: Throwable?) {
        if (finished) return
        finished = true
        handler.removeCallbacks(pollProgress)
        val cb = callback
        callback = null
        transformer = null
        if (error == null) {
            cb?.onProgress(100)
            cb?.onSuccess()
        } else {
            cb?.onError(error)
        }
    }

    companion object {
        /** Pesan error lengkap (kode Media3, rantai penyebab, info perangkat) untuk debugging. */
        fun describe(error: Throwable): String {
            val sb = StringBuilder()
            if (error is ExportException) sb.append("Kode error Media3: ").append(error.errorCode).append('\n')
            var cause: Throwable? = error
            var depth = 0
            while (cause != null && depth < 5) {
                sb.append(cause.javaClass.simpleName).append(": ").append(cause.message ?: "(tanpa pesan)").append('\n')
                cause = cause.cause
                depth++
            }
            sb.append("Perangkat: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(')')
            return sb.toString()
        }
    }
}

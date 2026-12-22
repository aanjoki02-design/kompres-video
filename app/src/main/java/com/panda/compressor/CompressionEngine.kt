package com.panda.compressor

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Orkestrator kompresi: menjalankan VideoTranscoder, memverifikasi file hasil, dan
 * mencoba ulang dengan bitrate lebih rendah bila hasil belum lebih kecil dari batas
 * (file asli, atau target MB yang diminta). Tidak pernah menyalin file asli sebagai "hasil".
 *
 * Harus dipanggil dari main thread; semua callback dikirim di main thread.
 */
class CompressionEngine(private val context: Context) {

    interface Listener {
        fun onProgress(percent: Int, attempt: Int)
        fun onSuccess(result: Result)
        fun onFailure(message: String)
    }

    data class Result(
        val file: File,
        val bytes: Long,
        val width: Int,
        val height: Int,
        val attempts: Int,
        val warning: String?
    )

    private val transcoder = VideoTranscoder(context)
    private val handler = Handler(Looper.getMainLooper())
    private var cancelled = false

    fun start(input: Uri, info: VideoInfo, plan: CompressionPlan, output: File, listener: Listener) {
        cancelled = false
        runAttempt(input, info, plan, output, listener, 1)
    }

    fun cancel() {
        cancelled = true
        transcoder.cancel()
    }

    private fun runAttempt(
        input: Uri,
        info: VideoInfo,
        plan: CompressionPlan,
        output: File,
        listener: Listener,
        attempt: Int
    ) {
        transcoder.start(input, output, plan, object : VideoTranscoder.Callback {
            override fun onProgress(percent: Int) {
                if (!cancelled) listener.onProgress(percent, attempt)
            }

            override fun onSuccess() {
                if (cancelled) return
                val bytes = if (output.exists()) output.length() else 0L
                if (bytes <= 0L) {
                    listener.onFailure("Transcode selesai tetapi file hasil kosong / tidak dibuat.")
                    return
                }

                val limit = Planner.sizeLimit(info, plan)
                if (attempt < MAX_ATTEMPTS && limit != null && bytes > limit) {
                    val next = Planner.lowerBitrate(plan, bytes, limit)
                    if (next != null) {
                        output.delete()
                        // Dipost agar callback Transformer selesai dulu sebelum Transformer baru dibuat.
                        handler.post {
                            if (!cancelled) {
                                try {
                                    runAttempt(input, info, next, output, listener, attempt + 1)
                                } catch (e: Exception) {
                                    listener.onFailure(VideoTranscoder.describe(e))
                                }
                            }
                        }
                        return
                    }
                }
                finish(info, plan, output, bytes, attempt, listener)
            }

            override fun onError(error: Throwable) {
                if (cancelled) return
                output.delete()
                listener.onFailure(VideoTranscoder.describe(error))
            }
        })
    }

    private fun finish(
        info: VideoInfo,
        plan: CompressionPlan,
        output: File,
        bytes: Long,
        attempts: Int,
        listener: Listener
    ) {
        // Baca resolusi dari FILE HASIL (bukan dari rencana) agar yang ditampilkan benar-benar apa adanya.
        var width = plan.outWidth
        var height = plan.outHeight
        try {
            val probed = VideoProbe.probe(context, Uri.fromFile(output), bytes)
            width = probed.displayWidth
            height = probed.displayHeight
        } catch (_: Exception) { }

        val originalForSameRange = if (info.fileSizeBytes > 0L && info.durationMs > 0L) {
            (info.fileSizeBytes.toDouble() * plan.durationMs / info.durationMs).toLong()
        } else 0L

        var warning: String? = null
        if (originalForSameRange > 0L && bytes >= originalForSameRange) {
            warning = "Hasil (${humanSize(bytes)}) tidak lebih kecil dari file asli (${humanSize(originalForSameRange)}). " +
                "Video ini kemungkinan sudah sangat terkompresi. Coba preset \"File kecil\" atau resolusi lebih rendah."
        } else if (plan.targetBytes != null && bytes > plan.targetBytes * 1.05) {
            warning = "Hasil (${humanSize(bytes)}) masih sedikit di atas target (${humanSize(plan.targetBytes)}) " +
                "karena bitrate minimum encoder tercapai. Pilih target lebih besar atau pangkas durasi."
        }

        listener.onSuccess(Result(output, bytes, width, height, attempts, warning))
    }

    companion object {
        private const val MAX_ATTEMPTS = 2
    }
}

package com.panda.compressor

import android.media.MediaFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Perencana kompresi (murni Kotlin, tanpa akses file) — menghitung resolusi & bitrate target.
 * Mesin transcode yang sebenarnya ada di VideoTranscoder.kt (AndroidX Media3 Transformer).
 */

enum class EasyLevel(val label: String, val maxShortSide: Int?, val bitsPerPixel: Double) {
    SMALL("File kecil", 480, 0.05),
    MEDIUM("File sedang", 720, 0.07),
    LARGE("File besar", null, 0.10)
}

sealed class SizeMode {
    /** Mode Mudah: Kecil / Sedang / Besar. */
    data class Easy(val level: EasyLevel) : SizeMode()

    /** Target ukuran file (MB): Perpesanan, Email, atau ukuran custom. */
    data class TargetSize(val megabytes: Double, val label: String) : SizeMode()

    /** Resolusi siap pakai 240p–1440p (sisi pendek video). */
    data class ResolutionPreset(val shortSide: Int) : SizeMode()

    /** Resolusi custom. width/height = 0 berarti "bebas" (dihitung dari rasio aspek). */
    data class ResolutionCustom(val width: Int, val height: Int, val keepAspect: Boolean) : SizeMode()

    fun describe(): String = when (this) {
        is Easy -> level.label
        is TargetSize -> "$label — ${formatMb(megabytes)} MB"
        is ResolutionPreset -> "Resolusi ${shortSide}p"
        is ResolutionCustom -> {
            val w = if (width > 0) width.toString() else "auto"
            val h = if (height > 0) height.toString() else "auto"
            "Resolusi custom ${w}×${h}"
        }
    }

    private fun formatMb(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else String.format("%.1f", value)
}

/** Informasi video hasil pembacaan metadata (lihat VideoProbe). */
data class VideoInfo(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val frameRate: Float,
    val hasAudio: Boolean,
    val audioBitrate: Int?,
    val mime: String?
) {
    /** Lebar setelah rotasi diterapkan (yang dilihat pengguna). */
    val displayWidth: Int get() = if (rotation == 90 || rotation == 270) height else width
    val displayHeight: Int get() = if (rotation == 90 || rotation == 270) width else height
}

/** Hasil perencanaan, siap diberikan ke VideoTranscoder. */
data class CompressionPlan(
    val outWidth: Int,
    val outHeight: Int,
    val needsResize: Boolean,
    val stretch: Boolean,
    val videoBitrate: Int,
    val audioBitrate: Int,
    val trimStartMs: Long,
    val trimEndMs: Long,      // 0 = sampai akhir video
    val durationMs: Long,     // durasi efektif setelah pangkas
    val mimeType: String,
    val targetBytes: Long?    // hanya untuk mode target ukuran
) {
    val estimatedBytes: Long
        get() = (((videoBitrate + audioBitrate) * (durationMs / 1000.0) / 8.0) * 1.02).toLong()
}

class PlanException(message: String) : Exception(message)

object Planner {
    const val DEFAULT_AUDIO_BPS = 128_000
    const val MIN_VIDEO_BPS = 100_000
    private const val MAX_VIDEO_BPS = 40_000_000
    private const val SIZE_SAFETY = 0.95          // sisakan 5% untuk container & fluktuasi encoder
    private const val MIN_BPP_AUTO = 0.045        // batas bawah bit-per-piksel untuk pilih resolusi otomatis
    private const val ORIGINAL_CAP = 0.85         // bitrate video maksimal = 85% bitrate asli
    private const val HEVC_FACTOR = 0.7
    private val AUTO_TIERS = intArrayOf(1440, 1080, 720, 480, 360, 240)

    /** Dimensi video harus genap agar encoder (MediaCodec) tidak crash. */
    fun even(value: Int): Int = max(2, value - (value % 2))

    /** Skalakan agar SISI PENDEK = side (tanpa upscale), hasil selalu genap. */
    fun fitShortSide(w: Int, h: Int, side: Int): Pair<Int, Int> {
        val short = min(w, h)
        if (side >= short) return even(w) to even(h)
        val scale = side.toDouble() / short
        return even((w * scale).roundToInt()) to even((h * scale).roundToInt())
    }

    private data class Draft(val w: Int, val h: Int, val stretch: Boolean, val videoBps: Double, val targetBytes: Long?)

    fun plan(
        info: VideoInfo,
        mode: SizeMode,
        trimStartMs: Long,
        trimEndMs: Long,
        useHevc: Boolean
    ): CompressionPlan {
        val fullMs = info.durationMs
        if (fullMs <= 0L) throw PlanException("Durasi video tidak terbaca.")

        // --- Pangkas (trim) ---
        val start = if (trimStartMs < 200L) 0L else trimStartMs.coerceAtMost(fullMs)
        val end = if (trimEndMs <= 0L || trimEndMs >= fullMs - 500L) 0L else trimEndMs
        val effectiveEnd = if (end > 0L) end else fullMs
        val durMs = effectiveEnd - start
        if (durMs < 1000L) throw PlanException("Rentang pangkas terlalu pendek (minimal 1 detik).")
        val durSec = durMs / 1000.0

        val dw = info.displayWidth
        val dh = info.displayHeight
        if (dw <= 0 || dh <= 0) throw PlanException("Resolusi video tidak terbaca.")
        val fps = (info.frameRate.takeIf { it > 0f } ?: 30f).coerceIn(15f, 60f)
        val audioBps = if (info.hasAudio) (info.audioBitrate ?: DEFAULT_AUDIO_BPS).coerceIn(32_000, 320_000) else 0

        // Bitrate video asli (perkiraan) untuk memastikan hasil selalu lebih kecil dari aslinya.
        val origVideoBps: Double? =
            if (info.fileSizeBytes > 0L) info.fileSizeBytes * 8.0 / (fullMs / 1000.0) - audioBps else null

        val draft: Draft = when (mode) {
            is SizeMode.Easy -> {
                val side = mode.level.maxShortSide
                val dims = if (side == null) even(dw) to even(dh) else fitShortSide(dw, dh, side)
                Draft(dims.first, dims.second, false,
                    dims.first.toDouble() * dims.second * fps * mode.level.bitsPerPixel, null)
            }

            is SizeMode.ResolutionPreset -> {
                val dims = fitShortSide(dw, dh, mode.shortSide)
                Draft(dims.first, dims.second, false, dims.first.toDouble() * dims.second * fps * 0.08, null)
            }

            is SizeMode.ResolutionCustom -> {
                if (mode.width <= 0 && mode.height <= 0) throw PlanException("Isi lebar dan/atau tinggi resolusi.")
                if (mode.keepAspect) {
                    val sw = if (mode.width > 0) mode.width.toDouble() / dw else Double.MAX_VALUE
                    val sh = if (mode.height > 0) mode.height.toDouble() / dh else Double.MAX_VALUE
                    val s = min(min(sw, sh), 1.0) // tanpa upscale
                    val w = even((dw * s).roundToInt())
                    val h = even((dh * s).roundToInt())
                    Draft(w, h, false, w.toDouble() * h * fps * 0.08, null)
                } else {
                    val w = even(min(if (mode.width > 0) mode.width else dw, dw))
                    val h = even(min(if (mode.height > 0) mode.height else dh, dh))
                    Draft(w, h, true, w.toDouble() * h * fps * 0.08, null)
                }
            }

            is SizeMode.TargetSize -> {
                if (mode.megabytes <= 0.0) throw PlanException("Ukuran target harus lebih dari 0 MB.")
                val targetBytes = (mode.megabytes * 1024 * 1024).toLong()
                // targetBitrate = (targetMB * 8 * 1024 * 1024 / durasiDetik) - bitrateAudio  (+ margin keamanan)
                val totalBps = targetBytes * 8.0 / durSec * SIZE_SAFETY
                val videoBps = totalBps - audioBps
                if (videoBps < MIN_VIDEO_BPS) {
                    throw PlanException(
                        "Target ${mode.describe()} terlalu kecil untuk durasi ${formatDuration(durMs)}. " +
                            "Naikkan ukuran target, pangkas durasi video, atau pilih mode lain."
                    )
                }
                val side = autoShortSide(dw, dh, videoBps, fps)
                val dims = fitShortSide(dw, dh, side)
                Draft(dims.first, dims.second, false, videoBps, targetBytes)
            }
        }

        var video = draft.videoBps
        if (useHevc && mode !is SizeMode.TargetSize) video *= HEVC_FACTOR
        if (origVideoBps != null) {
            video = min(video, max(origVideoBps * ORIGINAL_CAP, MIN_VIDEO_BPS.toDouble()))
        }
        video = video.coerceIn(MIN_VIDEO_BPS.toDouble(), MAX_VIDEO_BPS.toDouble())

        return CompressionPlan(
            outWidth = draft.w,
            outHeight = draft.h,
            needsResize = draft.w != dw || draft.h != dh,
            stretch = draft.stretch,
            videoBitrate = video.toInt(),
            audioBitrate = audioBps,
            trimStartMs = start,
            trimEndMs = end,
            durationMs = durMs,
            mimeType = if (useHevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC,
            targetBytes = draft.targetBytes
        )
    }

    /** Batas ukuran yang dianggap "berhasil"; kalau hasil melebihi ini, dicoba ulang dengan bitrate lebih rendah. */
    fun sizeLimit(info: VideoInfo, plan: CompressionPlan): Long? {
        val original = if (info.fileSizeBytes > 0L && info.durationMs > 0L) {
            (info.fileSizeBytes.toDouble() * plan.durationMs / info.durationMs * 0.95).toLong()
        } else null
        val target = plan.targetBytes?.let { (it * 1.03).toLong() }
        return listOfNotNull(original, target).minOrNull()
    }

    /** Hitung bitrate baru supaya ukuran hasil turun ke bawah [limitBytes]. null = tidak bisa diturunkan lagi. */
    fun lowerBitrate(plan: CompressionPlan, producedBytes: Long, limitBytes: Long): CompressionPlan? {
        val audioBytes = plan.audioBitrate * (plan.durationMs / 1000.0) / 8.0
        val videoBytes = max(producedBytes - audioBytes, producedBytes * 0.1)
        val wantedVideoBytes = limitBytes * 0.92 - audioBytes
        if (wantedVideoBytes <= 0.0) return null
        val ratio = wantedVideoBytes / videoBytes
        val newBps = (plan.videoBitrate * ratio).toInt()
        if (newBps < MIN_VIDEO_BPS || newBps >= plan.videoBitrate) return null
        return plan.copy(videoBitrate = newBps)
    }

    private fun autoShortSide(dw: Int, dh: Int, videoBps: Double, fps: Float): Int {
        val short = min(dw, dh)
        if (bpp(dw, dh, videoBps, fps) >= MIN_BPP_AUTO) return short
        for (tier in AUTO_TIERS) {
            if (tier >= short) continue
            val (w, h) = fitShortSide(dw, dh, tier)
            if (bpp(w, h, videoBps, fps) >= MIN_BPP_AUTO) return tier
        }
        return AUTO_TIERS.last()
    }

    private fun bpp(w: Int, h: Int, videoBps: Double, fps: Float): Double =
        videoBps / (w.toDouble() * h * fps)
}

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

fun humanSize(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return String.format("%.1f %s", value, units[unit])
}

/** Preset untuk BatchActivity. */
data class BatchPreset(val label: String, val mode: SizeMode)

val BATCH_PRESETS: List<BatchPreset> = listOf(
    BatchPreset("Kecil (480p)", SizeMode.Easy(EasyLevel.SMALL)),
    BatchPreset("Sedang (720p)", SizeMode.Easy(EasyLevel.MEDIUM)),
    BatchPreset("Besar (resolusi asli)", SizeMode.Easy(EasyLevel.LARGE)),
    BatchPreset("Email — 25 MB", SizeMode.TargetSize(25.0, "Email")),
    BatchPreset("WhatsApp — 16 MB", SizeMode.TargetSize(16.0, "WhatsApp")),
    BatchPreset("Instagram — 25 MB", SizeMode.TargetSize(25.0, "Instagram")),
    BatchPreset("Discord — 10 MB", SizeMode.TargetSize(10.0, "Discord"))
)

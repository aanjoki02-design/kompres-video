package com.panda.compressor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns

/** Membaca metadata video (resolusi, rotasi, durasi, fps, audio) dari Content URI atau file. */
object VideoProbe {

    fun probe(context: Context, uri: Uri, knownSize: Long? = null): VideoInfo {
        var width = 0
        var height = 0
        var rotation = 0
        var durationMs = 0L
        var hasAudio = false

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }

        if (width <= 0 || height <= 0 || durationMs <= 0L) {
            throw IllegalArgumentException(
                "Video tidak valid atau formatnya tidak didukung perangkat ini " +
                    "(lebar=$width, tinggi=$height, durasi=${durationMs}ms)."
            )
        }

        var fps = 0f
        var audioBitrate: Int? = null
        var mime: String? = null
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("video/") && fps == 0f) {
                    fps = format.numberOrNull(MediaFormat.KEY_FRAME_RATE)?.toFloat() ?: 0f
                    mime = trackMime
                } else if (trackMime.startsWith("audio/") && audioBitrate == null) {
                    audioBitrate = format.numberOrNull(MediaFormat.KEY_BIT_RATE)?.toInt()
                    hasAudio = true
                }
            }
        } catch (_: Exception) {
            // fps / bitrate audio hanya pelengkap; perencana punya nilai default.
        } finally {
            try { extractor.release() } catch (_: Exception) { }
        }

        return VideoInfo(
            width = width,
            height = height,
            rotation = ((rotation % 360) + 360) % 360,
            durationMs = durationMs,
            fileSizeBytes = knownSize ?: querySize(context, uri),
            frameRate = fps,
            hasAudio = hasAudio,
            audioBitrate = audioBitrate,
            mime = mime
        )
    }

    fun querySize(context: Context, uri: Uri): Long {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    val size = cursor.getLong(index)
                    if (size > 0L) return size
                }
            }
        } catch (_: Exception) { }
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    fun queryName(context: Context, uri: Uri): String? {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) return cursor.getString(index)
            }
        } catch (_: Exception) { }
        return uri.lastPathSegment
    }

    /** Frame pratinjau video (null kalau gagal). Panggil dari thread latar belakang. */
    fun thumbnail(context: Context, uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
            if (frame != null && frame.width > 720) {
                val ratio = 720f / frame.width
                Bitmap.createScaledBitmap(frame, 720, (frame.height * ratio).toInt().coerceAtLeast(1), true)
            } else frame
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun MediaFormat.numberOrNull(key: String): Number? {
        if (!containsKey(key)) return null
        try {
            return getInteger(key)
        } catch (_: Exception) { }
        try {
            return getFloat(key)
        } catch (_: Exception) { }
        return null
    }
}

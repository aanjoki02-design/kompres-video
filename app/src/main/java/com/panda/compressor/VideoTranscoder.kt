package com.panda.compressor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File

class VideoTranscoder(private val context: Context) {
    data class Result(val output: File)

    fun transcode(
        uri: Uri,
        output: File,
        targetWidth: Int,
        targetHeight: Int,
        targetBitrateBps: Int,
        trimStartUs: Long,
        trimEndUs: Long,
        onProgress: (Int) -> Unit
    ): Result {
        val videoExtractor = MediaExtractor()
        context.contentResolver.openFileDescriptor(uri, "r")?.use { videoExtractor.setDataSource(it.fileDescriptor) }
            ?: throw IllegalStateException("Tidak dapat membuka input video")

        val videoIndex = (0 until videoExtractor.trackCount).firstOrNull {
            videoExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: throw IllegalStateException("Track video tidak ditemukan")
        val videoFormat = videoExtractor.getTrackFormat(videoIndex)
        val durationUs = if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) videoFormat.getLong(MediaFormat.KEY_DURATION) else 0L
        val endUs = if (trimEndUs > 0L) trimEndUs else durationUs
        val mime = videoFormat.getString(MediaFormat.KEY_MIME) ?: "video/avc"
        videoExtractor.selectTrack(videoIndex)

        val audioExtractor = MediaExtractor()
        context.contentResolver.openFileDescriptor(uri, "r")?.use { audioExtractor.setDataSource(it.fileDescriptor) }
        val audioIndex = (0 until audioExtractor.trackCount).firstOrNull {
            audioExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        var audioFormat: MediaFormat? = null
        if (audioIndex != null) {
            audioFormat = audioExtractor.getTrackFormat(audioIndex)
            audioExtractor.selectTrack(audioIndex)
        }

        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var audioTrack = -1
        if (audioFormat != null) audioTrack = muxer.addTrack(audioFormat)
        val encoderFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, even(targetWidth), even(targetHeight)).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, targetBitrateBps.coerceAtLeast(100_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()
        val decoder = MediaCodec.createDecoderByType(mime)
        decoder.configure(videoFormat, inputSurface, null, 0)
        decoder.start()

        val muxInfo = MediaCodec.BufferInfo()
        var muxStarted = false
        var videoTrack = -1
        var decoderDone = false
        var encoderDone = false
        var signaledEncoderEos = false

        if (trimStartUs > 0) videoExtractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        while (!encoderDone) {
            if (!decoderDone) {
                val inputIndex = decoder.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val buffer = decoder.getInputBuffer(inputIndex)!!
                    val sampleSize = videoExtractor.readSampleData(buffer, 0)
                    val pts = videoExtractor.sampleTime
                    if (sampleSize < 0 || (endUs > 0 && pts > endUs)) {
                        decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        decoderDone = true
                    } else {
                        decoder.queueInputBuffer(inputIndex, 0, sampleSize, pts, 0)
                        videoExtractor.advance()
                        val base = if (endUs > trimStartUs) endUs - trimStartUs else 1L
                        val progress = (((pts - trimStartUs).coerceAtLeast(0) * 70) / base).toInt().coerceIn(0, 70)
                        onProgress(progress)
                    }
                }
            }

            val decoderInfo = MediaCodec.BufferInfo()
            val outputIndex = decoder.dequeueOutputBuffer(decoderInfo, 10_000)
            if (outputIndex >= 0) {
                val eos = decoderInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                decoder.releaseOutputBuffer(outputIndex, true)
                if (eos && !signaledEncoderEos) {
                    signaledEncoderEos = true
                    encoder.signalEndOfInputSurface()
                }
            }

            val encoderStatus = encoder.dequeueOutputBuffer(muxInfo, 10_000)
            when {
                encoderStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxStarted) {
                        videoTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxStarted = true
                    }
                }
                encoderStatus >= 0 -> {
                    if (muxInfo.size > 0 && muxStarted) {
                        val encoded = encoder.getOutputBuffer(encoderStatus)!!
                        encoded.position(muxInfo.offset)
                        encoded.limit(muxInfo.offset + muxInfo.size)
                        muxer.writeSampleData(videoTrack, encoded, muxInfo)
                        onProgress((70 + (muxInfo.presentationTimeUs * 25 / (endUs.coerceAtLeast(1L))).coerceIn(0, 25)).toInt())
                    }
                    encoder.releaseOutputBuffer(encoderStatus, false)
                    if (muxInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                }
            }
        }

        if (muxStarted && audioIndex != null) {
            if (trimStartUs > 0) audioExtractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val buffer = java.nio.ByteBuffer.allocateDirect(256 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buffer.clear()
                val size = audioExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                val pts = audioExtractor.sampleTime
                if (endUs > 0 && pts > endUs) break
                if (pts >= trimStartUs) {
                    info.set(0, size, (pts - trimStartUs).coerceAtLeast(0), audioExtractor.sampleFlags)
                    muxer.writeSampleData(audioTrack, buffer, info)
                }
                audioExtractor.advance()
            }
        }

        muxer.stop()
        muxer.release()
        decoder.stop(); decoder.release()
        encoder.stop(); encoder.release()
        inputSurface.release()
        videoExtractor.release()
        audioExtractor.release()
        onProgress(100)
        return Result(output)
    }

    private fun even(value: Int): Int = (value.coerceAtLeast(2) / 2) * 2
}

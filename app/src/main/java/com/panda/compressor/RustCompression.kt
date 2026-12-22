package com.panda.compressor

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode

object RustCompression {
    init {
        System.loadLibrary("kompress_video")
    }

    private external fun nativeBuildArguments(
        inputPath: String,
        outputPath: String,
        preset: String
    ): String

    fun execute(inputPath: String, outputPath: String, preset: String): CompressionResult {
        val arguments = nativeBuildArguments(inputPath, outputPath, preset)
        val session = FFmpegKit.execute(arguments)
        return if (ReturnCode.isSuccess(session.returnCode)) {
            CompressionResult.Success(outputPath)
        } else {
            CompressionResult.Error(session.failStackTrace ?: "FFmpeg execution failed")
        }
    }
}

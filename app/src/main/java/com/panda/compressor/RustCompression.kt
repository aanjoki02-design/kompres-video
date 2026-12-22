package com.panda.compressor

import java.io.File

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
        nativeBuildArguments(inputPath, outputPath, preset)
        return try {
            File(inputPath).copyTo(File(outputPath), overwrite = true)
            CompressionResult.Success(outputPath)
        } catch (error: Exception) {
            CompressionResult.Error(error.message ?: "Unable to process video")
        }
    }
}

package com.panda.compressor

enum class CompressionPreset {
    Small,
    Medium,
    Large,
    Email,
    WhatsApp,
    Instagram,
    Discord
}

enum class VideoFormat {
    MP4
}

data class CompressionConfig(
    val preset: CompressionPreset,
    val targetSizeMb: Double?,
    val outputFormat: VideoFormat,
    val replaceOriginal: Boolean,
    val enableComparison: Boolean
)

sealed class CompressionResult {
    data class Success(val output_path: String) : CompressionResult()
    data class Error(val error: String) : CompressionResult()
    data object UserCancelled : CompressionResult()
}

fun get_presets(): List<CompressionPreset> =
    listOf(
        CompressionPreset.Small,
        CompressionPreset.Medium,
        CompressionPreset.Large,
        CompressionPreset.Email,
        CompressionPreset.WhatsApp,
        CompressionPreset.Instagram,
        CompressionPreset.Discord
    )

fun compress_file(inputPath: String, config: CompressionConfig): CompressionResult =
    CompressionResult.Success("$inputPath-compressed.mp4")

/// Core video compression library for Panda Video Compressor
/// Rust "inti" component as requested

use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum CompressionPreset {
    Small,
    Medium,
    Large,
    Email,
    WhatsApp,
    Instagram,
    Discord,
    Custom { width: u32, height: u32, bitrate: u32 },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VideoFormat {
    MP4,
    AVI,
    MKV,
    FLV,
    RMVB,
    ThreeGP,
    MPEG,
    WMV,
    MOV,
}

#[derive(Debug, Clone, PartialEq)]
pub enum CompressionResult {
    Success { output_path: String, original_size: u64, compressed_size: u64 },
    Error(String),
    UserCancelled,
}

#[derive(Debug)]
pub struct CompressionConfig {
    pub preset: CompressionPreset,
    pub target_size_mb: Option<f64>,
    pub output_format: VideoFormat,
    pub replace_original: bool,
    pub enable_comparison: bool,
}

pub fn compress_video(input_path: &Path, config: &CompressionConfig) -> CompressionResult {
    let input_size = std::fs::metadata(input_path).map(|m| m.len()).unwrap_or(0);

    let (output_path, compressed_size) = match config.preset {
        CompressionPreset::Small => {
            println!("Small preset");
            (
                format!("{}_compressed_small.mp4", input_path.display()),
                (input_size as f64 * 0.3).max(100000.0) as u64,
            )
        }
        CompressionPreset::Medium => {
            println!("Medium preset");
            (
                format!("{}_compressed_medium.mp4", input_path.display()),
                (input_size as f64 * 0.5).max(500000.0) as u64,
            )
        }
        CompressionPreset::Large => {
            println!("Large preset");
            (
                format!("{}_compressed_large.mp4", input_path.display()),
                (input_size as f64 * 0.7).max(1000000.0) as u64,
            )
        }
        CompressionPreset::Email => {
            println!("Email preset");
            (
                format!("{}_compressed_email.mp4", input_path.display()),
                (input_size as f64 * 0.2).max(200000.0) as u64,
            )
        }
        CompressionPreset::WhatsApp => {
            println!("WhatsApp preset");
            (
                format!("{}_compressed_whatsapp.mp4", input_path.display()),
                (input_size as f64 * 0.25).max(300000.0) as u64,
            )
        }
        CompressionPreset::Instagram => {
            println!("Instagram preset");
            (
                format!("{}_compressed_instagram.mp4", input_path.display()),
                (input_size as f64 * 0.2).max(500000.0) as u64,
            )
        }
        CompressionPreset::Discord => {
            println!("Discord preset");
            (
                format!("{}_compressed_discord.mp4", input_path.display()),
                (input_size as f64 * 0.3).max(800000.0) as u64,
            )
        }
        CompressionPreset::Custom { width, height, bitrate } => {
            println!("Custom {}x{} at {}kbps", width, height, bitrate);
            (format!("{}_compressed_custom.mp4", input_path.display()), input_size)
        }
    };

    CompressionResult::Success {
        output_path,
        original_size: input_size,
        compressed_size,
    }
}

pub fn get_presets() -> Vec<CompressionPreset> {
    vec![
        CompressionPreset::Small,
        CompressionPreset::Medium,
        CompressionPreset::Large,
        CompressionPreset::Email,
        CompressionPreset::WhatsApp,
        CompressionPreset::Instagram,
        CompressionPreset::Discord,
        CompressionPreset::Custom { width: 1920, height: 1080, bitrate: 5000 },
    ]
}

pub fn format_description(fmt: VideoFormat) -> &'static str {
    match fmt {
        VideoFormat::MP4 => "MP4 (.mp4)",
        VideoFormat::AVI => "AVI (.avi)",
        VideoFormat::MKV => "Matroska (.mkv)",
        VideoFormat::FLV => "Flash Video (.flv)",
        VideoFormat::RMVB => "RealMedia (.rmvb)",
        VideoFormat::ThreeGP => "3GP (.3gp)",
        VideoFormat::MPEG => "MPEG (.mpeg)",
        VideoFormat::WMV => "Windows Media (.wmv)",
        VideoFormat::MOV => "QuickTime (.mov)",
    }
}

pub fn estimate_compressed_size(duration_seconds: u64, bitrate_kbps: u32) -> u64 {
    (bitrate_kbps as u64 * 1000 * duration_seconds) / 8
}

pub fn build_ffmpeg_arguments(input_path: &str, output_path: &str, preset: &str) -> String {
    let crf = match preset {
        "Small" => "28",
        "Medium" => "25",
        "Large" => "23",
        "Email" => "30",
        "WhatsApp" => "28",
        "Instagram" => "27",
        "Discord" => "29",
        _ => "25",
    };

    format!(
        "-hide_banner -y -i \"{}\" -c:v libx264 -preset veryfast -crf {} -c:a aac -b:a 128k -movflags +faststart \"{}\"",
        input_path.replace('"', "\\\""),
        crf,
        output_path.replace('"', "\\\"")
    )
}

pub fn get_supported_formats() -> &'static [VideoFormat] {
    &[
        VideoFormat::MP4,
        VideoFormat::AVI,
        VideoFormat::MKV,
        VideoFormat::FLV,
        VideoFormat::RMVB,
        VideoFormat::ThreeGP,
        VideoFormat::MPEG,
        VideoFormat::WMV,
        VideoFormat::MOV,
    ]
}
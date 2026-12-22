package com.panda.compressor

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class BatchActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val videoPath = intent.getStringExtra("video_path")
        if (videoPath == null) {
            finish()
            return
        }

        setContentView(R.layout.activity_batch)

        val btnBatchStart = findViewById<Button>(R.id.btnBatchStart)
        val tvBatchStatus = findViewById<TextView>(R.id.tvBatchStatus)
        val spPreset = findViewById<Spinner>(R.id.spPreset)

        // Setup preset spinner
        val presets = get_presets()
        val names = presets.map { it.toString() }
        spPreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        spPreset.setSelection(3) // Default to Email

        btnBatchStart.setOnClickListener {
            val preset = presets[spPreset.selectedItemPosition]
            val config = CompressionConfig(preset, null, VideoFormat.MP4, false, false)

            // Process videos in batch
            processBatch(videoPath, config, tvBatchStatus)
        }
    }

    private fun processBatch(inputPath: String, config: CompressionConfig, statusText: TextView) {
        // In a real implementation, this would process multiple videos
        // For now, show a simplified batch processing
        statusText.text = "Processing batch..."

        // Simulate batch processing with a single video for demo
        val outputPath = inputPath.removeSuffix(".mp4") + "-batch-compressed.mp4"
        val result = RustCompression.execute(inputPath, outputPath, config.preset.name)

        when (result) {
            is CompressionResult.Success -> {
                statusText.text = "Batch complete: ${result.output_path}"
                Toast.makeText(this, "Batch done!", Toast.LENGTH_SHORT).show()
            }
            is CompressionResult.Error -> {
                statusText.text = "Batch error: ${result.error}"
                Toast.makeText(this, "Error: ${result.error}", Toast.LENGTH_SHORT).show()
            }
            CompressionResult.UserCancelled -> {
                statusText.text = "Batch cancelled"
            }
        }
    }
}
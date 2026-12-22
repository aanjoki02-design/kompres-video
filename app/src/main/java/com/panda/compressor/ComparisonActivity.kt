package com.panda.compressor

import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class ComparisonActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comparison)

        val originalPath = intent.getStringExtra("original")
        val compressedPath = intent.getStringExtra("compressed")

        // Setup comparison UI
        ivOriginal = findViewById(R.id.ivOriginal)
        ivCompressed = findViewById(R.id.ivCompressed)
        tvOriginalQuality = findViewById(R.id.tvOriginalQuality)
        tvCompressedQuality = findViewById(R.id.tvCompressedQuality)

        // Load and display videos side-by-side
        if (originalPath != null) {
            // Load original video thumbnail/frame
            // loadVideoThumb(ivOriginal, originalPath)
            tvOriginalQuality.text = "Original"
        }
        if (compressedPath != null) {
            // loadVideoThumb(ivCompressed, compressedPath)
            tvCompressedQuality.text = "Compressed"
        }

        // Side-by-side comparison layout
        // Implementation would use a custom view or picture-in-picture
    }

    private lateinit var ivOriginal: ImageView
    private lateinit var ivCompressed: ImageView
    private lateinit var tvOriginalQuality: TextView
    private lateinit var tvCompressedQuality: TextView
}
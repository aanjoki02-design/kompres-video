package com.panda.compressor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var mainVideoPath: String? = null
    private lateinit var tvOriginalPath: TextView
    private lateinit var tvCompressedPath: TextView
    private lateinit var btnSelectVideo: Button
    private lateinit var btnCompress: Button
    private lateinit var btnBatch: Button
    private lateinit var tvFormat: TextView
    private lateinit var spPreset: Spinner
    private lateinit var cbReplaceOriginal: CheckBox
    private lateinit var cbComparison: CheckBox
    private lateinit var tvStatus: TextView

    private val REQUEST_STORAGE = 1001
    private val REQUEST_VIDEO = 1002
    private val REQUEST_BATCH = 1003

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOriginalPath = findViewById(R.id.tvOriginalPath)
        tvCompressedPath = findViewById(R.id.tvCompressedPath)
        btnSelectVideo = findViewById(R.id.btnSelectVideo)
        btnCompress = findViewById(R.id.btnCompress)
        btnBatch = findViewById(R.id.btnBatch)
        tvFormat = findViewById(R.id.tvFormat)
        spPreset = findViewById(R.id.spPreset)
        cbReplaceOriginal = findViewById(R.id.cbReplaceOriginal)
        cbComparison = findViewById(R.id.cbComparison)
        tvStatus = findViewById(R.id.tvStatus)

        checkPermissions()
        setupPresetSpinner()
        setupListeners()
    }

    private fun checkPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_STORAGE)
        }
    }

    private fun setupPresetSpinner() {
        val presets = get_presets()
        val names = presets.map { it.toString() }
        spPreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        spPreset.setSelection(0)
    }

    private fun setupListeners() {
        btnSelectVideo.setOnClickListener { selectVideo() }
        btnCompress.setOnClickListener { compressVideo() }
        btnBatch.setOnClickListener { startBatch() }
    }

    private fun selectVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "video/mp4", "video/avi", "video/mkv", "video/flv", "video/rmvb"))
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivityForResult(intent, REQUEST_VIDEO)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_VIDEO -> {
                if (resultCode == RESULT_OK && data != null) {
                    val uri = data.data
                    val selectedPath = uri?.path ?: uri?.toString()
                    if (selectedPath != null) {
                        mainVideoPath = selectedPath
                        tvOriginalPath.text = "File: ${selectedPath.substring(0, Math.min(40, selectedPath.length))}..."
                        btnCompress.isEnabled = true
                        btnBatch.isEnabled = true
                    }
                }
            }
            REQUEST_BATCH -> {
                if (resultCode == RESULT_OK) {
                    tvStatus.text = "Batch completed"
                }
            }
        }
    }

    private fun compressVideo() {
        if (mainVideoPath == null) return
        val preset = get_presets()[spPreset.selectedItemPosition]
        val config = CompressionConfig(preset, null, VideoFormat.MP4, cbReplaceOriginal.isChecked, cbComparison.isChecked)
        val inputPath = mainVideoPath ?: return
        val outputPath = inputPath.removeSuffix(".mp4") + "-compressed.mp4"
        val result = RustCompression.execute(inputPath, outputPath, preset.name)

        when (result) {
            is CompressionResult.Success -> {
                tvCompressedPath.text = "Saved: ${result.output_path.replace("\\", "/")}"
                if (cbReplaceOriginal.isChecked) {
                    mainVideoPath?.let { java.io.File(it).delete() }
                }
                if (cbComparison.isChecked) { showComparison(result.output_path) }
                tvStatus.text = "Done!"
                Toast.makeText(this, "Compressed!", Toast.LENGTH_SHORT).show()
            }
            is CompressionResult.Error -> {
                tvCompressedPath.text = "Error: ${result.error}"
                tvStatus.text = "Failed"
                Toast.makeText(this, "Error: ${result.error}", Toast.LENGTH_SHORT).show()
            }
            CompressionResult.UserCancelled -> {
                tvStatus.text = "Cancelled"
            }
        }
    }

    private fun startBatch() {
        val intent = Intent(this, BatchActivity::class.java).apply {
            putExtra("video_path", mainVideoPath)
        }
        startActivityForResult(intent, REQUEST_BATCH)
    }

    fun showComparison(compPath: String) {
        startActivity(Intent(this, ComparisonActivity::class.java).apply {
            putExtra("original", mainVideoPath)
            putExtra("compressed", compPath)
        })
    }
}
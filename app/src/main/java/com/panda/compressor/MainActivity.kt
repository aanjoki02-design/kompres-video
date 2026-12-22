package com.panda.compressor

import android.Manifest
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import java.io.File

class MainActivity : AppCompatActivity() {
    private var selectedUri: Uri? = null
    private var selectedPath: String? = null

    private lateinit var ivPreview: ImageView
    private lateinit var tvVideoName: TextView
    private lateinit var tvVideoMeta: TextView
    private lateinit var tvEstimate: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvProgress: TextView
    private lateinit var progressCompress: ProgressBar
    private lateinit var tvHistory: TextView
    private lateinit var btnCompress: Button
    private lateinit var btnBatch: Button

    private val pickVisualMedia = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { handleSelectedVideo(it) } }

    private val pickMultipleVisualMedia = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.isNotEmpty()) handleSelectedVideo(uris.first())
        if (uris.size > 1) tvStatus.text = "${uris.size} videos selected"
    }

    private val openDocument = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { handleSelectedVideo(it) } }

    private val getContent = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { handleSelectedVideo(it) } }

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openVideoPicker()
        } else {
            Snackbar.make(findViewById(android.R.id.content), "Storage/video access was denied.", Snackbar.LENGTH_LONG)
                .setAction("Settings") { openAppSettings() }
                .show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ivPreview = findViewById(R.id.ivPreview)
        tvVideoName = findViewById(R.id.tvVideoName)
        tvVideoMeta = findViewById(R.id.tvVideoMeta)
        tvEstimate = findViewById(R.id.tvEstimate)
        tvStatus = findViewById(R.id.tvStatus)
        tvProgress = findViewById(R.id.tvProgress)
        progressCompress = findViewById(R.id.progressCompress)
        tvHistory = findViewById(R.id.tvHistory)
        btnCompress = findViewById(R.id.btnCompress)
        btnBatch = findViewById(R.id.btnBatch)

        findViewById<Button>(R.id.btnSelectVideo).setOnClickListener { requestVideoAccessOrPick() }
        findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardPreview).setOnClickListener { requestVideoAccessOrPick() }
        ivPreview.setOnClickListener { requestVideoAccessOrPick() }

        findViewById<RadioGroup>(R.id.rgFormat).setOnCheckedChangeListener { _, checkedId ->
            updateEstimate()
        }
        findViewById<ChipGroup>(R.id.chipPreset).setOnCheckedChangeListener { _, _ -> updateEstimate() }

        btnCompress.setOnClickListener { compressVideo() }
        btnBatch.setOnClickListener { requestBatchAccess() }

        findViewById<Button>(R.id.btnCancel).setOnClickListener {
            tvStatus.text = "Cancelled"
        }
        findViewById<RadioGroup>(R.id.rgFormat).check(R.id.rbMp4)
        findViewById<ChipGroup>(R.id.chipPreset).check(R.id.chipMedium)
        updateActionState(false)
    }

    private fun requestVideoAccessOrPick() {
        if (Build.VERSION.SDK_INT >= 33) {
            val permission = Manifest.permission.READ_MEDIA_VIDEO
            if (ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                openVideoPicker()
            } else {
                requestPermission.launch(permission)
            }
            return
        }
        val permission = Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            openVideoPicker()
        } else {
            requestPermission.launch(permission)
        }
    }

    private fun requestBatchAccess() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT >= 33 || ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pickMultipleVisualMedia.launch(PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.VideoOnly).build())
        } else {
            requestPermission.launch(permission)
        }
    }

    private fun openVideoPicker() {
        try {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) {
                pickVisualMedia.launch(PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.VideoOnly).build())
                return
            }
        } catch (_: Exception) {
        }
        openDocument.launch(arrayOf("video/*"))
    }

    private fun handleSelectedVideo(uri: Uri) {
        selectedUri = uri
        takePersistablePermission(uri)
        val localPath = copyUriToCache(uri)
        selectedPath = localPath
        val name = queryName(uri) ?: File(localPath).name
        ivPreview.setImageURI(uri)
        tvVideoName.text = name
        val size = querySize(uri)
        val (width, height, duration) = queryVideoDetails(uri)
        tvVideoMeta.text = "${humanSize(size)} • ${if (width > 0) "${width}x${height}" else "resolution unknown"} • ${formatDuration(duration)}"
        tvStatus.text = "Video ready"
        updateActionState(true)
        updateEstimate()
    }

    private fun takePersistablePermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }

    private fun copyUriToCache(uri: Uri): String {
        val type = contentResolver.getType(uri)?.substringAfterLast('/')?.replace(Regex("[^a-zA-Z0-9]"), "") ?: "video"
        val file = File(cacheDir, "selected_${System.currentTimeMillis()}.$type")
        contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return file.absolutePath
    }

    private fun queryName(uri: Uri): String? {
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        contentResolver.query(uri, projection, null, null, null)?.use {
            val index = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            if (it.moveToFirst()) return it.getString(index)
        }
        return null
    }

    private fun querySize(uri: Uri): Long {
        val projection = arrayOf(MediaStore.MediaColumns.SIZE)
        contentResolver.query(uri, projection, null, null, null)?.use {
            val index = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
            if (index >= 0 && it.moveToFirst()) return it.getLong(index)
        }
        return try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
        } catch (_: Exception) { 0L }
    }

    private fun queryVideoDetails(uri: Uri): Triple<Int, Int, Long> {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            val width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            Triple(width, height, duration)
        } catch (_: Exception) {
            Triple(0, 0, 0L)
        } finally {
            retriever.release()
        }
    }

    private fun updateEstimate() {
        val size = selectedUri?.let { querySize(it) } ?: 0L
        if (size == 0L) {
            tvEstimate.text = "Estimated output: select a video"
            return
        }
        val presetId = findViewById<ChipGroup>(R.id.chipPreset).checkedChipId
        val factor = when (presetId) {
            R.id.chipSmall -> 0.30
            R.id.chipLarge -> 0.70
            R.id.chipCustom -> 0.55
            else -> 0.50
        }
        tvEstimate.text = "Estimated output: ${humanSize((size * factor).toLong())}"
    }

    private fun compressVideo() {
        val path = selectedPath ?: return
        val preset = when (findViewById<ChipGroup>(R.id.chipPreset).checkedChipId) {
            R.id.chipSmall -> "Small"
            R.id.chipLarge -> "Large"
            R.id.chipCustom -> "Custom"
            else -> "Medium"
        }
        val format = when (findViewById<RadioGroup>(R.id.rgFormat).checkedRadioButtonId) {
            R.id.rbMkv -> "mkv"
            R.id.rbWebm -> "webm"
            else -> "mp4"
        }
        val output = File(cacheDir, "compressed_${System.currentTimeMillis()}.$format").absolutePath
        tvStatus.text = "Compressing..."
        progressCompress.progress = 35
        tvProgress.text = "35%"
        val result = RustCompression.execute(path, output, preset)
        progressCompress.progress = 100
        tvProgress.text = "100%"
        when (result) {
            is CompressionResult.Success -> {
                tvStatus.text = "Completed"
                tvHistory.text = "Last result: ${File(result.output_path).name}"
                Toast.makeText(this, "Compression completed", Toast.LENGTH_SHORT).show()
            }
            is CompressionResult.Error -> tvStatus.text = "Failed: ${result.error}"
            CompressionResult.UserCancelled -> tvStatus.text = "Cancelled"
        }
    }

    private fun updateActionState(enabled: Boolean) {
        btnCompress.isEnabled = enabled
        btnCompress.alpha = if (enabled) 1f else 0.45f
        btnBatch.isEnabled = true
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun humanSize(bytes: Long): String {
        if (bytes <= 0) return "unknown size"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format("%.1f %s", value, units[unit])
    }

    private fun formatDuration(milliseconds: Long): String {
        val seconds = milliseconds / 1000
        return "%02d:%02d".format(seconds / 60, seconds % 60)
    }
}

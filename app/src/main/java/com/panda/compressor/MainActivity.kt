package com.panda.compressor

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewFlipper
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.snackbar.Snackbar
import java.io.File

class MainActivity : AppCompatActivity() {
    private var selectedUri: Uri? = null
    private var selectedPath: String? = null
    private var savedUri: Uri? = null
    private var originalSize = 0L
    private var width = 0
    private var height = 0
    private var duration = 0L
    private var currentStep = 0

    private lateinit var flipper: ViewFlipper
    private lateinit var ivPreviewA: ImageView
    private lateinit var ivPreviewB: ImageView
    private lateinit var tvNameA: TextView
    private lateinit var tvMetaA: TextView
    private lateinit var tvMetaB: TextView
    private lateinit var tvProgressPercent: TextView
    private lateinit var progressCircular: ProgressBar
    private lateinit var tvProgressStatus: TextView
    private lateinit var tvSaved: TextView
    private lateinit var tvOriginalCompare: TextView
    private lateinit var tvCompressedCompare: TextView
    private lateinit var etOutputName: EditText
    private lateinit var tvOutputLocation: TextView
    private lateinit var btnNext: com.google.android.material.button.MaterialButton

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { handleVideo(it) }
    }
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { handleVideo(it) }
    }
    private val requestPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openVideoPicker() else Snackbar.make(findViewById(android.R.id.content), "Izin video ditolak.", Snackbar.LENGTH_LONG)
            .setAction("Pengaturan") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        flipper = findViewById(R.id.viewFlipper)
        ivPreviewA = findViewById(R.id.ivPreviewA)
        ivPreviewB = findViewById(R.id.ivPreviewB)
        tvNameA = findViewById(R.id.tvVideoNameA)
        tvMetaA = findViewById(R.id.tvVideoMetaA)
        tvMetaB = findViewById(R.id.tvVideoMetaB)
        tvProgressPercent = findViewById(R.id.tvProgressPercent)
        progressCircular = findViewById(R.id.progressCircular)
        tvProgressStatus = findViewById(R.id.tvProgressStatus)
        tvSaved = findViewById(R.id.tvSaved)
        tvOriginalCompare = findViewById(R.id.tvCompareOriginal)
        tvCompressedCompare = findViewById(R.id.tvCompareCompressed)
        etOutputName = findViewById(R.id.etOutputName)
        tvOutputLocation = findViewById(R.id.tvOutputLocation)
        btnNext = findViewById(R.id.btnStepNext)

        findViewById<Spinner>(R.id.spFormat).adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("Pertahankan yang asli (MP4)", "MKV", "WEBM"))
        findViewById<Spinner>(R.id.spCodec).adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("Pertahankan yang asli (H.264 / AVC)", "H.265 (HEVC)", "VP9", "MPEG-4"))

        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSelectVideo).setOnClickListener { requestVideoAccessOrPick() }
        ivPreviewA.setOnClickListener { requestVideoAccessOrPick() }
        findViewById<android.view.View>(R.id.cardPreviewA).setOnClickListener { requestVideoAccessOrPick() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStepBack).setOnClickListener { moveStep(-1) }
        btnNext.setOnClickListener { if (currentStep < 2) moveStep(1) else if (currentStep == 2) startCompression() else moveStep(-1) }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelCompress).setOnClickListener {
            tvProgressStatus.text = "Kompresi dibatalkan"
            moveStep(-1)
        }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSave).setOnClickListener { saveOutput() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnShare).setOnClickListener { shareOutput() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnReplace).setOnClickListener { replaceOriginal() }
        findViewById<android.widget.ImageButton>(R.id.btnRename).setOnClickListener { etOutputName.requestFocus() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelCustomSize).setOnClickListener { findViewById<EditText>(R.id.etCustomSize).text.clear() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnApplyCustomSize).setOnClickListener { Toast.makeText(this, "Ukuran custom diterapkan", Toast.LENGTH_SHORT).show() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelResolution).setOnClickListener { findViewById<EditText>(R.id.etWidth).text.clear(); findViewById<EditText>(R.id.etHeight).text.clear() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnApplyResolution).setOnClickListener { Toast.makeText(this, "Resolusi diterapkan", Toast.LENGTH_SHORT).show() }

        showStep(0)
    }

    private fun requestVideoAccessOrPick() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT >= 33 || ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) openVideoPicker()
        else requestPermission.launch(permission)
    }

    private fun openVideoPicker() {
        try {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) {
                pickVideo.launch(PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.VideoOnly).build())
                return
            }
        } catch (_: Exception) { }
        openDocument.launch(arrayOf("video/*"))
    }

    private fun handleVideo(uri: Uri) {
        selectedUri = uri
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        val file = File(cacheDir, "selected_${System.currentTimeMillis()}.video")
        contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
        selectedPath = file.absolutePath
        ivPreviewA.setImageURI(uri)
        ivPreviewB.setImageURI(uri)
        val name = queryName(uri) ?: file.name
        tvNameA.text = name
        originalSize = querySize(uri)
        val details = queryDetails(uri)
        width = details.first
        height = details.second
        duration = details.third
        val meta = "${humanSize(originalSize)} • ${if (width > 0) "${width}×${height}" else "Resolusi?"} • ${formatDuration(duration)}"
        tvMetaA.text = "1 video • $meta"
        tvMetaB.text = meta
        tvOriginalCompare.text = "Asli: ${humanSize(originalSize)} • ${if (width > 0) "${width}×${height}" else "Resolusi?"}"
        etOutputName.setText(name.substringBeforeLast("."))
    }

    private fun queryName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
            val i = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            if (i >= 0 && it.moveToFirst()) return it.getString(i)
        }
        return null
    }

    private fun querySize(uri: Uri): Long {
        contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use {
            val i = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
            if (i >= 0 && it.moveToFirst()) return it.getLong(i)
        }
        return try { contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L } catch (_: Exception) { 0L }
    }

    private fun queryDetails(uri: Uri): Triple<Int, Int, Long> {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            Triple(
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            )
        } catch (_: Exception) { Triple(0, 0, 0L) } finally { retriever.release() }
    }

    private fun showStep(step: Int) {
        currentStep = step.coerceIn(0, 3)
        flipper.displayedChild = currentStep
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStepBack).isEnabled = currentStep > 0
        btnNext.visibility = if (currentStep == 3) android.view.View.GONE else android.view.View.VISIBLE
        btnNext.text = if (currentStep == 2) "COMPRESS" else "SELANJUTNYA"
    }

    private fun moveStep(delta: Int) {
        if (delta > 0 && selectedPath == null && currentStep == 0) {
            Toast.makeText(this, "Pilih video terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }
        showStep(currentStep + delta)
    }

    private fun startCompression() {
        val input = selectedPath ?: return
        showStep(2)
        tvProgressStatus.text = "Memperkecil file Anda..."
        progressCircular.progress = 10
        tvProgressPercent.text = "10%"
        val format = "mp4"
        val output = File(cacheDir, "processed_${System.currentTimeMillis()}.$format").absolutePath
        val sourceWidth = if (width > 0) width else 1280
        val sourceHeight = if (height > 0) height else 720
        val target = if (findViewById<android.widget.RadioButton>(R.id.rbEasySmall).isChecked) {
            480 to 270
        } else if (findViewById<android.widget.RadioButton>(R.id.rbEasyLarge).isChecked) {
            sourceWidth to sourceHeight
        } else {
            720 to (720 * sourceHeight / sourceWidth.coerceAtLeast(1)).coerceAtLeast(2)
        }
        val targetWidth = (target.first / 2) * 2
        val targetHeight = (target.second / 2) * 2
        val durationSeconds = (duration / 1_000L).coerceAtLeast(1)
        val targetBitrate = ((16.0 * 8 * 1024 * 1024) / durationSeconds - 128_000).toInt().coerceIn(250_000, 8_000_000)
        try {
            val uri = selectedUri ?: throw IllegalStateException("Video tidak dipilih")
            VideoTranscoder(this).transcode(uri, File(output), targetWidth, targetHeight, targetBitrate, 0L, 0L) { progress ->
                runOnUiThread {
                    progressCircular.progress = progress
                    tvProgressPercent.text = "$progress%"
                    tvProgressStatus.text = when {
                        progress < 35 -> "Memperkecil file Anda..."
                        progress < 85 -> "Sedang memproses video..."
                        else -> "Hampir selesai..."
                    }
                }
            }
            val resultFile = File(output)
            if (!resultFile.exists() || resultFile.length() <= 0L) throw IllegalStateException("File hasil tidak dibuat")
            val compressedSize = resultFile.length()
            progressCircular.progress = 100
            tvProgressPercent.text = "100%"
            if (compressedSize >= originalSize && originalSize > 0L) {
                Snackbar.make(findViewById(android.R.id.content), "Hasil belum lebih kecil dari file asli. Coba preset yang lebih kecil.", Snackbar.LENGTH_LONG).show()
            }
            tvSaved.text = "${humanSize((originalSize - compressedSize).coerceAtLeast(0))} DIHEMAT"
            tvCompressedCompare.text = "Sudah dikompres: ${humanSize(compressedSize)} • ${targetWidth}×${targetHeight}"
            tvOutputLocation.text = "Lokasi: DCIM/Kompres Video/${etOutputName.text}.${format}"
            findViewById<ImageView>(R.id.ivResult).setImageURI(selectedUri)
            showStep(3)
        } catch (error: Exception) {
            tvProgressStatus.text = "Gagal: ${error.message ?: error.javaClass.simpleName}"
            Snackbar.make(findViewById(android.R.id.content), "Kompresi gagal: ${error.message ?: error.javaClass.simpleName}", Snackbar.LENGTH_INDEFINITE)
                .setAction("Tutup") { showStep(1) }.show()
        }
    }

    private fun selectedFormatExtension(): String = when (findViewById<Spinner>(R.id.spFormat).selectedItemPosition) {
        1 -> "mkv"
        2 -> "webm"
        else -> "mp4"
    }

    private fun saveOutput() {
        val format = "mp4"
        val source = findLastProcessedFile(format) ?: run {
            Toast.makeText(this, "Tidak ada file hasil", Toast.LENGTH_SHORT).show()
            return
        }
        val name = etOutputName.text.toString().trim().ifEmpty { "kompres_video" }
        val uri = OutputStorageHelper.saveVideo(this, source, name, format)
        if (uri != null) {
            savedUri = uri
            tvOutputLocation.text = "Lokasi: DCIM/Kompres Video/${name}.${format}"
            Toast.makeText(this, "Disimpan ke Galeri", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(this, "Gagal menyimpan", Toast.LENGTH_SHORT).show()
    }

    private fun findLastProcessedFile(format: String): File? = cacheDir.listFiles()?.filter { it.name.startsWith("processed_") && it.name.endsWith(format) }?.maxByOrNull { it.lastModified() }

    private fun shareOutput() {
        val uri = savedUri
        val intent = if (uri != null) Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            val file = findLastProcessedFile("mp4")
            if (file == null) { Toast.makeText(this, "Tidak ada file hasil", Toast.LENGTH_SHORT).show(); return }
            val authority = "$packageName.fileprovider"
            val shareUri = androidx.core.content.FileProvider.getUriForFile(this, authority, file)
            Intent(Intent.ACTION_SEND).apply { type = "video/*"; putExtra(Intent.EXTRA_STREAM, shareUri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        startActivity(Intent.createChooser(intent, "Bagikan video"))
    }

    private fun replaceOriginal() {
        Toast.makeText(this, "Ganti file asli tersedia setelah menyimpan", Toast.LENGTH_SHORT).show()
    }

    private fun humanSize(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
        return String.format("%.1f %s", value, units[unit])
    }

    private fun formatDuration(ms: Long): String {
        val s = ms / 1000
        return "%02d:%02d".format(s / 60, s % 60)
    }
}

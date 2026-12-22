package com.panda.compressor

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewFlipper
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.io.File
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    // ---- state ----
    private var selectedUri: Uri? = null
    private var info: VideoInfo? = null
    private var currentStep = 0
    private var mode: SizeMode = SizeMode.Easy(EasyLevel.MEDIUM)
    private var modeClearing = false

    private var engine: CompressionEngine? = null
    private var processing = false
    private var tempOutput: File? = null
    private var result: CompressionEngine.Result? = null
    private var saved: SavedOutput? = null
    private var pendingDeleteUri: Uri? = null

    // ---- views ----
    private val flipper by lazy { findViewById<ViewFlipper>(R.id.viewFlipper) }
    private val bottomBar by lazy { findViewById<View>(R.id.bottomBar) }
    private val btnBack by lazy { findViewById<MaterialButton>(R.id.btnStepBack) }
    private val btnNext by lazy { findViewById<MaterialButton>(R.id.btnStepNext) }
    private val ivPreviewA by lazy { findViewById<ImageView>(R.id.ivPreviewA) }
    private val ivPreviewB by lazy { findViewById<ImageView>(R.id.ivPreviewB) }
    private val tvNameA by lazy { findViewById<TextView>(R.id.tvVideoNameA) }
    private val tvMetaA by lazy { findViewById<TextView>(R.id.tvVideoMetaA) }
    private val tvMetaB by lazy { findViewById<TextView>(R.id.tvVideoMetaB) }
    private val tvPlanSummary by lazy { findViewById<TextView>(R.id.tvPlanSummary) }
    private val tvTrimInfo by lazy { findViewById<TextView>(R.id.tvTrimInfo) }
    private val sbTrimStart by lazy { findViewById<SeekBar>(R.id.sbTrimStart) }
    private val sbTrimEnd by lazy { findViewById<SeekBar>(R.id.sbTrimEnd) }
    private val spCodec by lazy { findViewById<Spinner>(R.id.spCodec) }
    private val progressCircular by lazy { findViewById<ProgressBar>(R.id.progressCircular) }
    private val tvProgressPercent by lazy { findViewById<TextView>(R.id.tvProgressPercent) }
    private val tvProgressStatus by lazy { findViewById<TextView>(R.id.tvProgressStatus) }
    private val tvSaved by lazy { findViewById<TextView>(R.id.tvSaved) }
    private val tvCompareOriginal by lazy { findViewById<TextView>(R.id.tvCompareOriginal) }
    private val tvCompareCompressed by lazy { findViewById<TextView>(R.id.tvCompareCompressed) }
    private val tvResultNote by lazy { findViewById<TextView>(R.id.tvResultNote) }
    private val etOutputName by lazy { findViewById<EditText>(R.id.etOutputName) }
    private val tvOutputLocation by lazy { findViewById<TextView>(R.id.tvOutputLocation) }
    private val ivResult by lazy { findViewById<ImageView>(R.id.ivResult) }
    private val etCustomSize by lazy { findViewById<EditText>(R.id.etCustomSize) }
    private val etWidth by lazy { findViewById<EditText>(R.id.etWidth) }
    private val etHeight by lazy { findViewById<EditText>(R.id.etHeight) }
    private val cbAspect by lazy { findViewById<CheckBox>(R.id.cbAspect) }
    private val modeGroups by lazy {
        listOf<RadioGroup>(
            findViewById(R.id.rgEasy),
            findViewById(R.id.rgMessaging),
            findViewById(R.id.rgEmail),
            findViewById(R.id.rgResolution)
        )
    }

    // ---- activity result launchers ----
    private val pickVideo = registerForActivityResult(PickVisualMedia()) { uri -> uri?.let { handleVideo(it) } }
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { handleVideo(it) } }
    private val requestReadPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openVideoPicker() else Snackbar.make(findViewById(android.R.id.content), "Izin video ditolak.", Snackbar.LENGTH_LONG)
            .setAction("Pengaturan") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .show()
    }
    private val requestWritePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCompression()
        else showMessage("Izin penyimpanan ditolak", "Android 9 ke bawah memerlukan izin penyimpanan agar hasil bisa disimpan ke $RELATIVE_DIR.")
    }
    private val deleteRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        onDeleteDialogResult(r.resultCode == RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Hanya opsi yang benar-benar didukung mesin kompresi (Media3 menghasilkan MP4 dengan H.264 / H.265).
        findViewById<Spinner>(R.id.spFormat).adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("MP4 (video H.264/H.265 + audio AAC)"))
        spCodec.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            arrayOf("H.264 / AVC — paling kompatibel", "H.265 / HEVC — file lebih kecil")
        )
        spCodec.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refreshPlanSummary()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        setupModeGroups()
        setupTrim()

        findViewById<MaterialButton>(R.id.btnSelectVideo).setOnClickListener { requestVideoAccessOrPick() }
        ivPreviewA.setOnClickListener { requestVideoAccessOrPick() }
        findViewById<View>(R.id.cardPreviewA).setOnClickListener { requestVideoAccessOrPick() }
        btnBack.setOnClickListener { moveStep(-1) }
        btnNext.setOnClickListener { if (currentStep == 0) moveStep(1) else if (currentStep == 1) startCompression() }
        findViewById<MaterialButton>(R.id.btnCancelCompress).setOnClickListener { cancelCompression() }
        findViewById<MaterialButton>(R.id.btnSave).setOnClickListener { saveOutput() }
        findViewById<MaterialButton>(R.id.btnShare).setOnClickListener { shareOutput() }
        findViewById<MaterialButton>(R.id.btnReplace).setOnClickListener { replaceOriginal() }
        findViewById<MaterialButton>(R.id.btnResultBack).setOnClickListener { showStep(1) }
        findViewById<ImageButton>(R.id.btnRename).setOnClickListener { etOutputName.requestFocus(); etOutputName.selectAll() }

        findViewById<MaterialButton>(R.id.btnCancelCustomSize).setOnClickListener {
            etCustomSize.text.clear()
            val m = mode
            if (m is SizeMode.TargetSize && m.label == CUSTOM_LABEL) resetToDefaultMode()
        }
        findViewById<MaterialButton>(R.id.btnApplyCustomSize).setOnClickListener {
            val mb = etCustomSize.text.toString().replace(',', '.').toDoubleOrNull()
            if (mb == null || mb < 0.5) {
                Toast.makeText(this, "Masukkan ukuran target minimal 0,5 MB", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            clearModeGroups()
            mode = SizeMode.TargetSize(mb, CUSTOM_LABEL)
            Toast.makeText(this, "Diterapkan: ${mode.describe()}", Toast.LENGTH_SHORT).show()
            refreshPlanSummary()
        }
        findViewById<MaterialButton>(R.id.btnCancelResolution).setOnClickListener {
            etWidth.text.clear(); etHeight.text.clear()
            if (mode is SizeMode.ResolutionCustom) resetToDefaultMode()
        }
        findViewById<MaterialButton>(R.id.btnApplyResolution).setOnClickListener {
            val w = etWidth.text.toString().toIntOrNull() ?: 0
            val h = etHeight.text.toString().toIntOrNull() ?: 0
            if (w <= 0 && h <= 0) {
                Toast.makeText(this, "Isi lebar dan/atau tinggi", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            clearModeGroups()
            mode = SizeMode.ResolutionCustom(w, h, cbAspect.isChecked)
            Toast.makeText(this, "Diterapkan: ${mode.describe()}", Toast.LENGTH_SHORT).show()
            refreshPlanSummary()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    processing -> cancelCompression()
                    currentStep == 3 -> showStep(1)
                    currentStep > 0 -> showStep(currentStep - 1)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        showStep(0)
    }

    override fun onDestroy() {
        engine?.cancel()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    // =====================================================================
    // Pilih mode (hanya satu mode aktif di semua grup)
    // =====================================================================

    private fun setupModeGroups() {
        modeGroups.forEach { group ->
            group.setOnCheckedChangeListener { g, checkedId ->
                if (modeClearing || checkedId == -1) return@setOnCheckedChangeListener
                modeClearing = true
                modeGroups.filter { it !== g }.forEach { it.clearCheck() }
                modeClearing = false
                val button = g.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
                mode = modeFor(g, button)
                refreshPlanSummary()
            }
        }
    }

    private fun modeFor(group: RadioGroup, button: RadioButton): SizeMode {
        val tag = button.tag?.toString().orEmpty()
        return when (group.id) {
            R.id.rgEasy -> SizeMode.Easy(
                when (tag) {
                    "small" -> EasyLevel.SMALL
                    "large" -> EasyLevel.LARGE
                    else -> EasyLevel.MEDIUM
                }
            )
            R.id.rgMessaging, R.id.rgEmail ->
                SizeMode.TargetSize(tag.toDoubleOrNull() ?: 16.0, button.text.toString().substringBefore(" — ").trim())
            else -> SizeMode.ResolutionPreset(tag.toIntOrNull() ?: 720)
        }
    }

    private fun clearModeGroups() {
        modeClearing = true
        modeGroups.forEach { it.clearCheck() }
        modeClearing = false
    }

    private fun resetToDefaultMode() {
        clearModeGroups()
        findViewById<RadioButton>(R.id.rbEasyMedium).isChecked = true // listener mengatur mode & ringkasan
    }

    // =====================================================================
    // Pangkas (trim)
    // =====================================================================

    private fun setupTrim() {
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) enforceTrimGap(seekBar)
                updateTrimLabel()
                refreshPlanSummary()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        }
        sbTrimStart.setOnSeekBarChangeListener(listener)
        sbTrimEnd.setOnSeekBarChangeListener(listener)
    }

    private fun enforceTrimGap(changed: SeekBar) {
        val duration = info?.durationMs ?: return
        val gap = (1_000_000L / duration).toInt().coerceIn(1, 1000) // 1 detik dalam permil
        if (changed === sbTrimStart && sbTrimStart.progress > sbTrimEnd.progress - gap) {
            sbTrimStart.progress = (sbTrimEnd.progress - gap).coerceAtLeast(0)
        }
        if (changed === sbTrimEnd && sbTrimEnd.progress < sbTrimStart.progress + gap) {
            sbTrimEnd.progress = (sbTrimStart.progress + gap).coerceAtMost(1000)
        }
    }

    private fun trimStartMs(): Long = info?.let { it.durationMs * sbTrimStart.progress / 1000 } ?: 0L
    private fun trimEndMs(): Long = if (sbTrimEnd.progress >= 1000) 0L else info?.let { it.durationMs * sbTrimEnd.progress / 1000 } ?: 0L

    private fun updateTrimLabel() {
        val i = info ?: run { tvTrimInfo.text = "Pilih video terlebih dahulu"; return }
        val start = trimStartMs()
        val end = if (trimEndMs() > 0L) trimEndMs() else i.durationMs
        tvTrimInfo.text = if (start <= 0L && trimEndMs() == 0L) {
            "Seluruh video (${formatDuration(i.durationMs)})"
        } else {
            "${formatDuration(start)} — ${formatDuration(end)}  (${formatDuration(end - start)})"
        }
    }

    // =====================================================================
    // Memilih video
    // =====================================================================

    private fun requestVideoAccessOrPick() {
        if (processing) return
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT >= 33 || ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) openVideoPicker()
        else requestReadPermission.launch(permission)
    }

    private fun openVideoPicker() {
        try {
            if (PickVisualMedia.isPhotoPickerAvailable(this)) {
                pickVideo.launch(PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.VideoOnly).build())
                return
            }
        } catch (_: Exception) { }
        openDocument.launch(arrayOf("video/*"))
    }

    /** Video dibaca langsung lewat Content URI — tidak lagi disalin ke cache (file 200+ MB). */
    private fun handleVideo(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        val probed = try {
            VideoProbe.probe(this, uri)
        } catch (e: Exception) {
            showMessage("Video tidak bisa dibaca", VideoTranscoder.describe(e))
            return
        }
        selectedUri = uri
        info = probed

        val name = VideoProbe.queryName(this, uri) ?: "video"
        tvNameA.text = name
        val meta = "${humanSize(probed.fileSizeBytes)} • ${probed.displayWidth}×${probed.displayHeight} • ${formatDuration(probed.durationMs)}"
        tvMetaA.text = "1 video • $meta"
        tvMetaB.text = meta
        etOutputName.setText(name.substringBeforeLast('.', name) + "_kompres")

        sbTrimStart.progress = 0
        sbTrimEnd.progress = 1000
        updateTrimLabel()
        refreshPlanSummary()

        Thread {
            val bitmap = VideoProbe.thumbnail(this, uri)
            runOnUiThread {
                if (!isFinishing && selectedUri == uri && bitmap != null) {
                    ivPreviewA.setImageBitmap(bitmap)
                    ivPreviewB.setImageBitmap(bitmap)
                }
            }
        }.start()
    }

    // =====================================================================
    // Navigasi tahap
    // =====================================================================

    private fun showStep(step: Int) {
        currentStep = step.coerceIn(0, 3)
        flipper.displayedChild = currentStep
        bottomBar.visibility = if (currentStep <= 1) View.VISIBLE else View.GONE
        btnBack.isEnabled = currentStep > 0
        btnNext.text = if (currentStep == 1) "KOMPRES" else "SELANJUTNYA"
        if (currentStep == 1) refreshPlanSummary()
    }

    private fun moveStep(delta: Int) {
        if (delta > 0 && currentStep == 0 && selectedUri == null) {
            Toast.makeText(this, "Pilih video terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }
        showStep(currentStep + delta)
    }

    private fun buildPlan(video: VideoInfo): CompressionPlan =
        Planner.plan(video, mode, trimStartMs(), trimEndMs(), spCodec.selectedItemPosition == 1)

    private fun refreshPlanSummary() {
        val video = info
        if (video == null) {
            tvPlanSummary.text = "Pilih video terlebih dahulu."
            return
        }
        try {
            val plan = buildPlan(video)
            tvPlanSummary.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            tvPlanSummary.text = "Mode: ${mode.describe()}\n" +
                "Perkiraan hasil: ≈ ${humanSize(plan.estimatedBytes)} • ${plan.outWidth}×${plan.outHeight} • " +
                "${"%.1f".format(plan.videoBitrate / 1_000_000.0)} Mbps"
        } catch (e: PlanException) {
            tvPlanSummary.setTextColor(ContextCompat.getColor(this, R.color.warning))
            tvPlanSummary.text = e.message
        }
    }

    // =====================================================================
    // Kompresi
    // =====================================================================

    private fun startCompression() {
        if (processing) return
        val uri = selectedUri
        val video = info
        if (uri == null || video == null) {
            Toast.makeText(this, "Pilih video terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestWritePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val plan = try {
            buildPlan(video)
        } catch (e: PlanException) {
            showMessage("Pengaturan tidak valid", e.message ?: "")
            return
        }

        cleanupCache()
        val output = File(cacheDir, "processed_${System.currentTimeMillis()}.mp4")
        tempOutput = output
        result = null
        saved = null
        processing = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateProgress(0, 1)
        showStep(2)

        val newEngine = CompressionEngine(this)
        engine = newEngine
        try {
            newEngine.start(uri, video, plan, output, object : CompressionEngine.Listener {
                override fun onProgress(percent: Int, attempt: Int) = updateProgress(percent, attempt)
                override fun onSuccess(result: CompressionEngine.Result) = onCompressionSuccess(result)
                override fun onFailure(message: String) = onCompressionFailed(message)
            })
        } catch (e: Exception) {
            onCompressionFailed(VideoTranscoder.describe(e))
        }
    }

    private fun updateProgress(percent: Int, attempt: Int) {
        progressCircular.progress = percent
        tvProgressPercent.text = "$percent%"
        tvProgressStatus.text = when {
            attempt > 1 -> "Mengoptimalkan ukuran (percobaan $attempt)..."
            percent < 35 -> "Memperkecil file Anda..."
            percent < 85 -> "Sedang memproses video..."
            else -> "Hampir selesai..."
        }
    }

    private fun cancelCompression() {
        engine?.cancel()
        engine = null
        endProcessing()
        tempOutput?.delete()
        showStep(1)
        Toast.makeText(this, "Kompresi dibatalkan", Toast.LENGTH_SHORT).show()
    }

    private fun endProcessing() {
        processing = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Kompresi gagal: JANGAN ke layar Hasil dan JANGAN menyalin file asli — tampilkan error aslinya. */
    private fun onCompressionFailed(message: String) {
        engine = null
        endProcessing()
        tempOutput?.delete()
        showStep(1)
        showMessage("Kompresi gagal", message)
    }

    private fun onCompressionSuccess(compressed: CompressionEngine.Result) {
        engine = null
        endProcessing()
        progressCircular.progress = 100
        tvProgressPercent.text = "100%"
        result = compressed

        // Langsung simpan ke DCIM/Kompres Video dan daftarkan ke galeri.
        val baseName = etOutputName.text.toString().trim().ifEmpty { "kompres_video" }
        var saveError: String? = null
        saved = try {
            OutputStorageHelper.saveVideo(this, compressed.file, baseName)
        } catch (e: Exception) {
            saveError = e.message ?: e.javaClass.simpleName
            null
        }
        showResult(saveError)
    }

    private fun showResult(saveError: String?) {
        val compressed = result ?: return
        val video = info
        // Ukuran dibaca dari FILE HASIL (yang tersimpan di galeri / file hasil), bukan dari file input.
        val finalBytes = saved?.bytes ?: compressed.bytes
        val originalBytes = video?.fileSizeBytes ?: 0L
        val diff = originalBytes - finalBytes

        when {
            originalBytes <= 0L -> {
                tvSaved.text = "SELESAI"
                tvSaved.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            }
            diff > 0L -> {
                val percent = (diff * 100.0 / originalBytes).roundToInt()
                tvSaved.text = "${humanSize(diff)} DIHEMAT (−$percent%)"
                tvSaved.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            }
            else -> {
                tvSaved.text = "TIDAK LEBIH KECIL"
                tvSaved.setTextColor(ContextCompat.getColor(this, R.color.warning))
            }
        }

        if (video != null) {
            tvCompareOriginal.text = "Asli: ${humanSize(originalBytes)} • ${video.displayWidth}×${video.displayHeight}"
        }
        tvCompareCompressed.text = "Sudah dikompres: ${humanSize(finalBytes)} • ${compressed.width}×${compressed.height}"

        val notes = listOfNotNull(compressed.warning, saveError?.let { "Gagal menyimpan ke galeri: $it" })
        tvResultNote.visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
        tvResultNote.text = notes.joinToString("\n")

        updateLocationText()
        ivResult.setImageResource(R.drawable.ic_video_placeholder)
        val file = compressed.file
        Thread {
            val bitmap = VideoProbe.thumbnail(this, Uri.fromFile(file))
            runOnUiThread { if (!isFinishing && bitmap != null && result?.file == file) ivResult.setImageBitmap(bitmap) }
        }.start()

        showStep(3)
        if (originalBytes > 0L && finalBytes >= originalBytes && compressed.warning != null) {
            showMessage("Peringatan", compressed.warning)
        }
    }

    private fun updateLocationText() {
        tvOutputLocation.text = saved?.let { "Lokasi: ${it.location}" } ?: "Belum tersimpan di galeri — ketuk SIMPAN."
    }

    // =====================================================================
    // Simpan / Bagikan / Ganti
    // =====================================================================

    /** SIMPAN: simpan hasil bila belum tersimpan, atau ganti nama sesuai isi kolom nama file. */
    private fun saveOutput() {
        val compressed = result ?: run {
            Toast.makeText(this, "Tidak ada file hasil", Toast.LENGTH_SHORT).show()
            return
        }
        val baseName = etOutputName.text.toString().trim().ifEmpty { "kompres_video" }
        try {
            val current = saved
            saved = if (current == null) OutputStorageHelper.saveVideo(this, compressed.file, baseName)
            else OutputStorageHelper.rename(this, current, baseName)
            updateLocationText()
            tvResultNote.visibility = View.GONE
            Toast.makeText(this, "Tersimpan di ${saved?.location}", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            showMessage("Gagal menyimpan", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun shareOutput() {
        val current = saved
        val shareUri: Uri? = if (current != null && current.uri.scheme == "content") {
            current.uri
        } else {
            tempOutput?.takeIf { it.exists() }?.let { FileProvider.getUriForFile(this, "$packageName.fileprovider", it) }
        }
        if (shareUri == null) {
            Toast.makeText(this, "Tidak ada file hasil", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Bagikan video"))
    }

    /** GANTI: hapus video asli setelah hasil tersimpan (Android meminta konfirmasi sistem). */
    private fun replaceOriginal() {
        val current = saved
        val original = selectedUri
        if (current == null || result == null || original == null) {
            Toast.makeText(this, "Simpan hasil kompresi terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }
        val originalBytes = info?.fileSizeBytes ?: 0L
        if (originalBytes > 0L && current.bytes >= originalBytes) {
            showMessage("Tidak diganti", "Hasil kompresi tidak lebih kecil dari video asli, jadi video asli tidak dihapus.")
            return
        }
        val target = resolveMediaStoreUri(original)
        if (target == null) {
            showMessage(
                "Tidak bisa mengganti otomatis",
                "Video ini dipilih dari sumber yang tidak mengizinkan penghapusan oleh aplikasi. " +
                    "Hasil kompresi sudah aman di ${current.location}; hapus video asli secara manual lewat Galeri."
            )
            return
        }
        if (!looksLikeOriginal(target, originalBytes)) {
            showMessage("Dibatalkan", "Ukuran file yang akan dihapus tidak cocok dengan video asli, jadi tidak dihapus demi keamanan.")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Ganti file asli?")
            .setMessage("Video asli akan dihapus. Hasil kompresi tetap tersimpan di ${current.location}.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Ganti") { _, _ -> deleteOriginal(target) }
            .show()
    }

    /** Ubah URI pilihan (MediaStore / Photo Picker / Documents) menjadi URI MediaStore video bila memungkinkan. */
    private fun resolveMediaStoreUri(uri: Uri): Uri? {
        val videoBase = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        return when (uri.authority) {
            "media" -> {
                val segments = uri.pathSegments
                if (segments.firstOrNull() == "picker") {
                    // content://media/picker/<user>/<provider>/media/<id>
                    if (segments.size >= 5 && segments[2] == "com.android.providers.media.photopicker" &&
                        segments[segments.size - 2] == "media"
                    ) segments.last().toLongOrNull()?.let { ContentUris.withAppendedId(videoBase, it) } else null
                } else uri
            }
            "com.android.providers.media.documents" -> {
                val docId = try { DocumentsContract.getDocumentId(uri) } catch (_: Exception) { "" }
                if (docId.startsWith("video:")) docId.removePrefix("video:").toLongOrNull()?.let { ContentUris.withAppendedId(videoBase, it) } else null
            }
            else -> null
        }
    }

    /** Pengaman: bila baris MediaStore terbaca dan ukurannya berbeda dari video asli, jangan hapus. */
    private fun looksLikeOriginal(target: Uri, originalBytes: Long): Boolean {
        if (originalBytes <= 0L) return true
        return try {
            contentResolver.query(target, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) == originalBytes else true
            } ?: true
        } catch (_: Exception) {
            true
        }
    }

    private fun deleteOriginal(target: Uri) {
        pendingDeleteUri = target
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val request = MediaStore.createDeleteRequest(contentResolver, listOf(target))
                deleteRequest.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                val rows = contentResolver.delete(target, null, null)
                onDeleteDialogResult(rows > 0)
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) launchRecoverable(e)
            else showMessage("Gagal menghapus video asli", e.message ?: e.javaClass.simpleName)
        } catch (e: Exception) {
            showMessage("Gagal menghapus video asli", e.message ?: e.javaClass.simpleName)
        }
    }

    @RequiresApi(29)
    private fun launchRecoverable(e: RecoverableSecurityException) {
        deleteRequest.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
    }

    private fun onDeleteDialogResult(ok: Boolean) {
        val target = pendingDeleteUri
        if (!ok) {
            Toast.makeText(this, "Penghapusan video asli dibatalkan", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < 30 && target != null) {
            try {
                contentResolver.delete(target, null, null)
            } catch (e: Exception) {
                showMessage("Gagal menghapus video asli", e.message ?: e.javaClass.simpleName)
                return
            }
        }
        pendingDeleteUri = null
        Toast.makeText(this, "Video asli diganti. Hasil: ${saved?.location}", Toast.LENGTH_LONG).show()
    }

    // =====================================================================
    // Util
    // =====================================================================

    private fun cleanupCache() {
        cacheDir.listFiles()?.forEach {
            if (it.name.startsWith("processed_") || it.name.startsWith("selected_")) it.delete()
        }
    }

    private fun showMessage(title: String, message: String) {
        if (isFinishing) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    companion object {
        private const val CUSTOM_LABEL = "Custom"
        private const val RELATIVE_DIR = OutputStorageHelper.RELATIVE_DIR
    }
}

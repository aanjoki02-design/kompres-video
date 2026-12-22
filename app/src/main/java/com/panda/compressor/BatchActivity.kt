package com.panda.compressor

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/**
 * Kompresi banyak video berurutan memakai mesin yang sama dengan layar utama
 * (Media3 Transformer) — tidak ada lagi simulasi / salin file.
 * Menerima daftar URI lewat extra "video_uris" (ArrayList<String>).
 */
class BatchActivity : AppCompatActivity() {

    private var queue: List<Uri> = emptyList()
    private var index = 0
    private var okCount = 0
    private var failCount = 0
    private var savedBytes = 0L
    private var running = false
    private var engine: CompressionEngine? = null
    private var preset: BatchPreset = BATCH_PRESETS[1]
    private val handler = Handler(Looper.getMainLooper())
    private val errors = StringBuilder()

    private lateinit var tvStatus: TextView
    private lateinit var tvResult: TextView
    private lateinit var btnStart: Button
    private lateinit var spPreset: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        queue = intent.getStringArrayListExtra("video_uris").orEmpty().map { Uri.parse(it) }
        if (queue.isEmpty()) {
            Toast.makeText(this, "Tidak ada video untuk dikompres", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContentView(R.layout.activity_batch)
        btnStart = findViewById(R.id.btnBatchStart)
        tvStatus = findViewById(R.id.tvBatchStatus)
        tvResult = findViewById(R.id.tvBatchResult)
        spPreset = findViewById(R.id.spPreset)

        spPreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, BATCH_PRESETS.map { it.label })
        spPreset.setSelection(1)
        tvStatus.text = "${queue.size} video siap dikompres"

        btnStart.setOnClickListener {
            if (running) return@setOnClickListener
            preset = BATCH_PRESETS[spPreset.selectedItemPosition]
            index = 0; okCount = 0; failCount = 0; savedBytes = 0L
            errors.setLength(0)
            running = true
            btnStart.isEnabled = false
            processNext()
        }
    }

    override fun onDestroy() {
        engine?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun processNext() {
        if (index >= queue.size) {
            running = false
            btnStart.isEnabled = true
            tvStatus.text = "Selesai: $okCount berhasil, $failCount gagal"
            tvResult.text = "Total dihemat: ${humanSize(savedBytes)}" + if (errors.isNotEmpty()) "\n$errors" else ""
            return
        }

        val position = index + 1
        val uri = queue[index]
        tvStatus.text = "File $position/${queue.size}: menyiapkan..."
        try {
            val info = VideoProbe.probe(this, uri)
            val plan = Planner.plan(info, preset.mode, 0L, 0L, false)
            val baseName = (VideoProbe.queryName(this, uri) ?: "video_$position").substringBeforeLast('.') + "_kompres"
            val output = File(cacheDir, "batch_${System.currentTimeMillis()}_$index.mp4")

            val current = CompressionEngine(this)
            engine = current
            current.start(uri, info, plan, output, object : CompressionEngine.Listener {
                override fun onProgress(percent: Int, attempt: Int) {
                    tvStatus.text = "File $position/${queue.size}: $percent%" + if (attempt > 1) " (optimasi ulang)" else ""
                }

                override fun onSuccess(result: CompressionEngine.Result) {
                    try {
                        val savedOutput = OutputStorageHelper.saveVideo(this@BatchActivity, result.file, baseName)
                        okCount++
                        savedBytes += (info.fileSizeBytes - savedOutput.bytes).coerceAtLeast(0L)
                    } catch (e: Exception) {
                        failCount++
                        errors.append("• $baseName: gagal menyimpan (${e.message})\n")
                    } finally {
                        result.file.delete()
                    }
                    advance()
                }

                override fun onFailure(message: String) {
                    failCount++
                    errors.append("• $baseName: ${message.lineSequence().firstOrNull()}\n")
                    output.delete()
                    advance()
                }
            })
        } catch (e: Exception) {
            failCount++
            errors.append("• File $position: ${e.message ?: e.javaClass.simpleName}\n")
            advance()
        }
    }

    private fun advance() {
        index++
        handler.post { if (!isFinishing) processNext() }
    }
}

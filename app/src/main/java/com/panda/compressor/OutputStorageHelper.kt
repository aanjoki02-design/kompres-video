package com.panda.compressor

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Hasil penyimpanan ke galeri. [bytes] dibaca dari file yang benar-benar tersimpan. */
data class SavedOutput(
    val uri: Uri,
    val displayName: String,
    val bytes: Long,
    val filePath: String?   // hanya terisi pada Android 9 ke bawah
) {
    val location: String get() = "${OutputStorageHelper.RELATIVE_DIR}/$displayName"
}

object OutputStorageHelper {
    const val FOLDER = "Kompres Video"
    const val RELATIVE_DIR = "DCIM/$FOLDER"
    private const val MIME = "video/mp4"

    fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.').ifBlank { "kompres_video" }

    /**
     * Salin file hasil kompresi ke DCIM/Kompres Video dan daftarkan ke galeri:
     *  - Android 10+ : MediaStore (RELATIVE_PATH + IS_PENDING)
     *  - Android 9-  : tulis file langsung + MediaScannerConnection (butuh izin WRITE_EXTERNAL_STORAGE)
     * Melempar IOException bila gagal atau ukuran file tersimpan tidak sama dengan sumber.
     */
    @Throws(IOException::class)
    fun saveVideo(context: Context, source: File, baseName: String): SavedOutput {
        if (!source.exists() || source.length() <= 0L) throw IOException("File hasil kompresi tidak ditemukan.")
        val fileName = "${sanitize(baseName)}.mp4"
        return if (Build.VERSION.SDK_INT >= 29) saveWithMediaStore(context, source, fileName)
        else saveLegacy(context, source, fileName)
    }

    private fun saveWithMediaStore(context: Context, source: File, fileName: String): SavedOutput {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore menolak membuat entri di $RELATIVE_DIR.")
        try {
            val copied = resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IOException("Tidak dapat membuka output stream untuk $RELATIVE_DIR.")
            if (copied != source.length()) {
                throw IOException("Ukuran tersalin ($copied B) berbeda dari sumber (${source.length()} B).")
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw if (e is IOException) e else IOException(e.message ?: e.javaClass.simpleName, e)
        }

        val meta = queryMeta(context, uri)
        val size = meta.second.takeIf { it > 0L } ?: source.length()
        if (size != source.length()) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw IOException("File tersimpan ($size B) tidak sama dengan hasil kompresi (${source.length()} B).")
        }
        return SavedOutput(uri, meta.first ?: fileName, size, null)
    }

    private fun saveLegacy(context: Context, source: File, fileName: String): SavedOutput {
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)
        if (!folder.exists() && !folder.mkdirs()) throw IOException("Tidak dapat membuat folder ${folder.absolutePath}.")
        val destination = uniqueFile(folder, fileName)
        source.inputStream().use { input -> FileOutputStream(destination).use { out -> input.copyTo(out) } }
        if (destination.length() != source.length()) {
            destination.delete()
            throw IOException("File tersimpan tidak sama dengan hasil kompresi.")
        }
        MediaScannerConnection.scanFile(context, arrayOf(destination.absolutePath), arrayOf(MIME), null)
        return SavedOutput(Uri.fromFile(destination), destination.name, destination.length(), destination.absolutePath)
    }

    /** Ganti nama file yang sudah tersimpan. */
    @Throws(IOException::class)
    fun rename(context: Context, saved: SavedOutput, newBaseName: String): SavedOutput {
        val newName = "${sanitize(newBaseName)}.mp4"
        if (newName == saved.displayName) return saved

        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
            val rows = try {
                context.contentResolver.update(saved.uri, values, null, null)
            } catch (e: Exception) {
                throw IOException("Gagal mengganti nama: ${e.message ?: e.javaClass.simpleName}", e)
            }
            if (rows <= 0) throw IOException("Gagal mengganti nama file di galeri.")
            val meta = queryMeta(context, saved.uri)
            return saved.copy(displayName = meta.first ?: newName, bytes = meta.second.takeIf { it > 0L } ?: saved.bytes)
        }

        val oldFile = File(saved.filePath ?: throw IOException("Lokasi file tidak diketahui."))
        val target = uniqueFile(oldFile.parentFile ?: throw IOException("Folder tidak ditemukan."), newName)
        if (!oldFile.renameTo(target)) throw IOException("Gagal mengganti nama file.")
        MediaScannerConnection.scanFile(context, arrayOf(oldFile.absolutePath, target.absolutePath), arrayOf(MIME, MIME), null)
        return SavedOutput(Uri.fromFile(target), target.name, target.length(), target.absolutePath)
    }

    private fun uniqueFile(folder: File, fileName: String): File {
        var candidate = File(folder, fileName)
        if (!candidate.exists()) return candidate
        val base = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "mp4")
        var n = 1
        while (candidate.exists()) {
            candidate = File(folder, "$base ($n).$ext")
            n++
        }
        return candidate
    }

    /** (nama tampilan, ukuran byte) dari MediaStore. */
    private fun queryMeta(context: Context, uri: Uri): Pair<String?, Long> {
        try {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getString(0) to cursor.getLong(1)
                }
            }
        } catch (_: Exception) { }
        return null to 0L
    }
}

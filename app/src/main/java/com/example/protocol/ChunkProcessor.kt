package com.example.protocol

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class PreparedTransferFile(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val sourceUri: Uri,
    val isFolderArchive: Boolean = false,
    val tempZipFile: File? = null
)

object ChunkProcessor {
    const val DEFAULT_CHUNK_SIZE = 131_072 // 128 KB chunks (within 64KB - 256KB window)

    suspend fun computeSha256(inputStream: InputStream): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_CHUNK_SIZE)
        BufferedInputStream(inputStream, DEFAULT_CHUNK_SIZE).use { bis ->
            var read = bis.read(buffer)
            while (read != -1) {
                digest.update(buffer, 0, read)
                read = bis.read(buffer)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun prepareUriForTransfer(context: Context, uri: Uri): PreparedTransferFile? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var fileName = "shared_file_${System.currentTimeMillis()}"
        var sizeBytes = 0L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) fileName = cursor.getString(nameIdx) ?: fileName
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
            }
        }

        val mimeType = resolver.getType(uri) ?: guessMimeType(fileName)
        val sha256 = resolver.openInputStream(uri)?.use { computeSha256(it) } ?: return@withContext null

        if (sizeBytes <= 0L) {
            sizeBytes = resolver.openInputStream(uri)?.use { stream ->
                var total = 0L
                val buf = ByteArray(8192)
                var r = stream.read(buf)
                while (r != -1) {
                    total += r
                    r = stream.read(buf)
                }
                total
            } ?: 0L
        }

        PreparedTransferFile(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            sourceUri = uri
        )
    }

    /**
     * Copies an incoming ACTION_SEND / ACTION_SEND_MULTIPLE content:// stream in 128 KB chunks
     * to app cache while computing SHA-256 in a single pass, ensuring temporary URI permission
     * grants from WhatsApp, Gallery, or Browsers remain valid until transfer completes.
     */
    suspend fun stageIncomingSharedUri(context: Context, uri: Uri): PreparedTransferFile? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var fileName = "shared_${System.currentTimeMillis()}"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) fileName = cursor.getString(nameIdx) ?: fileName
            }
        }
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").ifBlank { "shared_item" }
        val mimeType = resolver.getType(uri) ?: guessMimeType(safeName)
        val stageDir = File(context.cacheDir, "shared_stage").apply { mkdirs() }
        val outFile = File(stageDir, "${UUID.randomUUID().toString().take(8)}_$safeName")

        val input = resolver.openInputStream(uri) ?: return@withContext null
        var totalBytes = 0L
        val sha256 = input.use { src ->
            BufferedOutputStream(FileOutputStream(outFile), DEFAULT_CHUNK_SIZE).use { dst ->
                copyStreamWithSha256(src, dst, -1L) { bytes -> totalBytes += bytes }
            }
        }

        PreparedTransferFile(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            mimeType = mimeType,
            sizeBytes = totalBytes,
            sha256 = sha256,
            sourceUri = Uri.fromFile(outFile),
            tempZipFile = outFile
        )
    }

    /**
     * Streams an entire SAF folder tree into a compressed ZIP archive on disk (never held in RAM)
     * so multi-gigabyte folders can be sent without OOM crashes.
     */
    suspend fun zipFolderTreeToCache(context: Context, treeUri: Uri): PreparedTransferFile? = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext null
        val folderName = (rootDoc.name ?: "folder_${System.currentTimeMillis()}")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val zipDir = File(context.cacheDir, "zips").apply { mkdirs() }
        val outZip = File(zipDir, "${folderName}_${UUID.randomUUID().toString().take(6)}.zip")

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip), DEFAULT_CHUNK_SIZE)).use { zos ->
            fun addDoc(doc: DocumentFile, relativePath: String) {
                if (doc.isDirectory) {
                    val dirPath = if (relativePath.isEmpty()) "" else "$relativePath/"
                    doc.listFiles().forEach { child ->
                        val childName = child.name ?: return@forEach
                        addDoc(child, "$dirPath$childName")
                    }
                } else if (doc.isFile) {
                    val entry = ZipEntry(relativePath)
                    zos.putNextEntry(entry)
                    context.contentResolver.openInputStream(doc.uri)?.use { input ->
                        val buffer = ByteArray(DEFAULT_CHUNK_SIZE)
                        var read = input.read(buffer)
                        while (read != -1) {
                            zos.write(buffer, 0, read)
                            read = input.read(buffer)
                        }
                    }
                    zos.closeEntry()
                }
            }
            addDoc(rootDoc, folderName)
        }

        val sha256 = outZip.inputStream().use { computeSha256(it) }
        PreparedTransferFile(
            id = UUID.randomUUID().toString(),
            fileName = "$folderName.zip",
            mimeType = "application/zip",
            sizeBytes = outZip.length(),
            sha256 = sha256,
            sourceUri = Uri.fromFile(outZip),
            isFolderArchive = true,
            tempZipFile = outZip
        )
    }

    fun copyStreamWithSha256(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        onBytesChunk: (Long) -> Unit
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_CHUNK_SIZE)
        var totalRead = 0L
        while (expectedBytes < 0 || totalRead < expectedBytes) {
            val toRead = if (expectedBytes < 0) buffer.size else minOf(buffer.size.toLong(), expectedBytes - totalRead).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read == -1) break
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            totalRead += read
            onBytesChunk(read.toLong())
        }
        output.flush()
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun guessMimeType(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "txt", "md", "json", "csv" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}

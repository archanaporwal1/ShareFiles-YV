package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

data class SavedDestination(
    val uri: Uri,
    val outputStream: OutputStream,
    val finalizeSave: () -> Unit
)

class ShareFilesRepository(
    private val context: Context,
    private val dao: TransferHistoryDao
) {
    val transferHistory: Flow<List<TransferHistoryEntity>> = dao.observeAllHistory()
    val trustedDevices: Flow<List<TrustedDeviceEntity>> = dao.observeTrustedDevices()

    suspend fun recordTransfer(entry: TransferHistoryEntity) {
        dao.insertHistory(entry)
    }

    suspend fun deleteHistoryItem(id: Long) {
        dao.deleteHistoryById(id)
    }

    suspend fun clearHistory() {
        dao.clearAllHistory()
    }

    suspend fun isTrusted(deviceId: String, fingerprint: String): Boolean {
        return dao.isDeviceTrusted(deviceId, fingerprint)
    }

    suspend fun trustDevice(deviceId: String, alias: String, fingerprint: String) {
        dao.upsertTrustedDevice(
            TrustedDeviceEntity(
                deviceId = deviceId,
                alias = alias,
                fingerprintSha256 = fingerprint
            )
        )
    }

    suspend fun untrustDevice(deviceId: String) {
        dao.removeTrustedDevice(deviceId)
    }

    /**
     * Play-Policy compliant zero-permission destination allocator.
     * Uses MediaStore.Downloads on API 29+ and app-scoped Downloads + FileProvider on API 24-28.
     */
    suspend fun openReceiveDestination(fileName: String, mimeType: String): SavedDestination = withContext(Dispatchers.IO) {
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").ifBlank { "file_${System.currentTimeMillis()}" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ShareFiles-YV")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val stream = resolver.openOutputStream(uri)
                if (stream != null) {
                    return@withContext SavedDestination(
                        uri = uri,
                        outputStream = stream,
                        finalizeSave = {
                            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                            resolver.update(uri, done, null, null)
                        }
                    )
                }
            }
        }

        val dir = File(context.filesDir, "received").apply { mkdirs() }
        var target = File(dir, safeName)
        if (target.exists()) {
            target = File(dir, "${System.currentTimeMillis()}_$safeName")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        SavedDestination(
            uri = uri,
            outputStream = FileOutputStream(target),
            finalizeSave = {}
        )
    }
}

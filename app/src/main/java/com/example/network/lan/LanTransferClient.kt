package com.example.network.lan

import android.content.Context
import android.os.Build
import com.example.protocol.ChunkProcessor
import com.example.protocol.ConnectionTier
import com.example.protocol.FileMetadataDto
import com.example.protocol.FileUploadAckDto
import com.example.protocol.MulticastAnnouncement
import com.example.protocol.PeerDevice
import com.example.protocol.PreparedTransferFile
import com.example.protocol.TransferAcceptDto
import com.example.protocol.TransferOfferDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

class LanTransferClient(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun clientForPeer(fingerprint: String?): OkHttpClient {
        val (sslCtx, tm) = SelfSignedTlsHelper.createPinnedClientSslContext(fingerprint)
        return baseClient.newBuilder()
            .sslSocketFactory(sslCtx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .build()
    }

    suspend fun probePeer(ip: String, port: Int): PeerDevice? = withContext(Dispatchers.IO) {
        val httpsClient = clientForPeer(null)
        val httpsResult = runCatching {
            val req = Request.Builder().url("https://$ip:$port/api/sharefiles/v1/info").get().build()
            httpsClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                json.decodeFromString<MulticastAnnouncement>(body)
            }
        }.getOrNull()

        val info = httpsResult ?: runCatching {
            val req = Request.Builder().url("http://$ip:$port/api/sharefiles/v1/info").get().build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                json.decodeFromString<MulticastAnnouncement>(body)
            }
        }.getOrNull() ?: return@withContext null

        PeerDevice(
            id = info.deviceId,
            alias = info.alias,
            deviceModel = info.deviceModel,
            platform = info.platform,
            ipAddress = ip,
            port = info.port,
            fingerprintSha256 = info.fingerprintSha256,
            tier = ConnectionTier.QR_MANUAL_HOTSPOT
        )
    }

    suspend fun sendFiles(
        peer: PeerDevice,
        senderId: String,
        senderAlias: String,
        senderFingerprint: String,
        files: List<PreparedTransferFile>,
        textSnippet: String? = null,
        onProgress: (fileIndex: Int, fileName: String, bytesSent: Long, totalBytes: Long, speedBps: Long) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sessionId = UUID.randomUUID().toString()
            val totalBatchBytes = files.sumOf { it.sizeBytes }
            val offer = TransferOfferDto(
                sessionId = sessionId,
                senderId = senderId,
                senderAlias = senderAlias,
                senderModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                senderFingerprint = senderFingerprint,
                files = files.map {
                    FileMetadataDto(
                        id = it.id,
                        fileName = it.fileName,
                        mimeType = it.mimeType,
                        sizeBytes = it.sizeBytes,
                        sha256 = it.sha256,
                        isFolderArchive = it.isFolderArchive
                    )
                },
                totalBytes = totalBatchBytes,
                textSnippet = textSnippet
            )

            // Prefer pinned TLS HTTPS; fall back to HTTP only if peer lacks TLS
            val tlsClient = clientForPeer(peer.fingerprintSha256.takeIf { it.isNotBlank() })
            var activeClient = tlsClient
            var baseUrl = "https://${peer.ipAddress}:${peer.port}"

            val offerPayload = json.encodeToString(offer).toRequestBody("application/json".toMediaType())
            val acceptResp = runCatching {
                val req = Request.Builder().url("$baseUrl/api/sharefiles/v1/prepare-upload").post(offerPayload).build()
                tlsClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("Transfer declined by ${peer.alias} (${resp.code})")
                    json.decodeFromString<TransferAcceptDto>(body)
                }
            }.getOrElse { err ->
                if (err.message?.contains("declined", ignoreCase = true) == true) throw err
                activeClient = baseClient
                baseUrl = "http://${peer.ipAddress}:${peer.port}"
                val req = Request.Builder()
                    .url("$baseUrl/api/sharefiles/v1/prepare-upload")
                    .post(json.encodeToString(offer).toRequestBody("application/json".toMediaType()))
                    .build()
                baseClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("Transfer declined by ${peer.alias} (${resp.code})")
                    json.decodeFromString<TransferAcceptDto>(body)
                }
            }
            val client = activeClient

            if (!acceptResp.accepted) {
                error(acceptResp.reason ?: "Declined by receiver")
            }

            var cumulativeSent = 0L
            val batchStart = System.currentTimeMillis()

            files.forEachIndexed { index, file ->
                val encodedName = URLEncoder.encode(file.fileName, "UTF-8")
                val encodedMime = URLEncoder.encode(file.mimeType, "UTF-8")
                val uploadUrl = "$baseUrl/api/sharefiles/v1/upload" +
                    "?sessionId=$sessionId&fileId=${file.id}&fileName=$encodedName&mimeType=$encodedMime&sha256=${file.sha256}"

                val streamingBody = object : RequestBody() {
                    override fun contentType() = file.mimeType.toMediaType()
                    override fun contentLength(): Long = file.sizeBytes

                    override fun writeTo(sink: BufferedSink) {
                        val inputStream = context.contentResolver.openInputStream(file.sourceUri)
                            ?: error("Cannot open ${file.fileName}")
                        inputStream.use { stream ->
                            val buffer = ByteArray(ChunkProcessor.DEFAULT_CHUNK_SIZE)
                            var read = stream.read(buffer)
                            while (read != -1) {
                                sink.write(buffer, 0, read)
                                cumulativeSent += read
                                val elapsedSec = ((System.currentTimeMillis() - batchStart).coerceAtLeast(100L)) / 1000.0
                                val speed = (cumulativeSent / elapsedSec).toLong()
                                onProgress(index + 1, file.fileName, cumulativeSent, totalBatchBytes, speed)
                                read = stream.read(buffer)
                            }
                        }
                    }
                }

                val uploadReq = Request.Builder()
                    .url(uploadUrl)
                    .post(streamingBody)
                    .build()

                client.newCall(uploadReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("Upload failed for ${file.fileName}: HTTP ${resp.code}")
                    val ackBody = resp.body?.string().orEmpty()
                    val ack = runCatching { json.decodeFromString<FileUploadAckDto>(ackBody) }.getOrNull()
                    if (ack != null && !ack.matches) {
                        error("Checksum mismatch for ${file.fileName}")
                    }
                }
            }

            sessionId
        }
    }
}

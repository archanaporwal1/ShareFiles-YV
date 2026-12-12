package com.example.network.lan

import android.net.Uri
import android.os.Build
import com.example.data.local.ShareFilesRepository
import com.example.protocol.ChunkProcessor
import com.example.protocol.ConnectionTier
import com.example.protocol.FileUploadAckDto
import com.example.protocol.MulticastAnnouncement
import com.example.protocol.TransferAcceptDto
import com.example.protocol.TransferOfferDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket

data class IncomingTransferRequest(
    val offer: TransferOfferDto,
    val tier: ConnectionTier,
    val decision: CompletableDeferred<Boolean>
)

class LocalTransferHttpServer(
    private val repository: ShareFilesRepository,
    private val scope: CoroutineScope,
    private val onIncomingRequest: (IncomingTransferRequest) -> Unit,
    private val onProgressUpdate: (sessionId: String, peerAlias: String, fileName: String, bytes: Long, totalBytes: Long, speedBps: Long) -> Unit,
    private val onFileReceived: (sessionId: String, peerAlias: String, fileName: String, mimeType: String, sizeBytes: Long, sha256: String, uri: Uri, textSnippet: String?) -> Unit,
    private val onSessionFinished: (sessionId: String, success: Boolean, error: String?) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private val approvedSessions = ConcurrentHashMap<String, TransferOfferDto>()

    var listeningPort: Int = MulticastDiscoveryManager.DEFAULT_PORT
        private set

    fun start(
        deviceId: String,
        aliasProvider: () -> String,
        fingerprint: String,
        autoAcceptTrustedProvider: () -> Boolean
    ) {
        stop()
        serverJob = scope.launch(Dispatchers.IO) {
            val tlsIdentity = runCatching { SelfSignedTlsHelper.getOrCreateIdentity() }.getOrNull()
            val socket = createServerSocket(MulticastDiscoveryManager.DEFAULT_PORT) ?: return@launch
            serverSocket = socket
            listeningPort = socket.localPort

            while (isActive) {
                try {
                    val client = socket.accept()
                    launch(Dispatchers.IO) {
                        handleClient(client, tlsIdentity, deviceId, aliasProvider, fingerprint, autoAcceptTrustedProvider)
                    }
                } catch (_: Exception) {
                    if (!isActive) break
                }
            }
        }
    }

    private fun createServerSocket(preferredPort: Int): ServerSocket? {
        return try {
            ServerSocket(preferredPort)
        } catch (_: Exception) {
            try {
                ServerSocket(0)
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun handleClient(
        rawSocket: Socket,
        tlsIdentity: TlsIdentity?,
        deviceId: String,
        aliasProvider: () -> String,
        fingerprint: String,
        autoAcceptTrustedProvider: () -> Boolean
    ) {
        rawSocket.soTimeout = 30_000
        val rawIn = rawSocket.getInputStream()
        val firstByte = rawIn.read()
        if (firstByte == -1) {
            rawSocket.close()
            return
        }

        val combined = SequenceInputStream(ByteArrayInputStream(byteArrayOf(firstByte.toByte())), rawIn)
        val activeSocket: Socket
        val input: BufferedInputStream
        if (firstByte == 0x16 && tlsIdentity != null) {
            // TLS ClientHello detected on same port -> upgrade via self-signed TLS
            val wrappedSocket = PeekedSocket(rawSocket, combined)
            val sslSock = tlsIdentity.sslContext.socketFactory.createSocket(
                wrappedSocket,
                rawSocket.inetAddress?.hostAddress ?: "localhost",
                rawSocket.port,
                true
            ) as SSLSocket
            sslSock.useClientMode = false
            sslSock.startHandshake()
            activeSocket = sslSock
            input = BufferedInputStream(sslSock.getInputStream(), ChunkProcessor.DEFAULT_CHUNK_SIZE)
        } else {
            activeSocket = rawSocket
            input = BufferedInputStream(combined, ChunkProcessor.DEFAULT_CHUNK_SIZE)
        }

        activeSocket.use { sock ->
            val output = BufferedOutputStream(sock.getOutputStream())

            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerText = headerBytes.toString(Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            if (lines.isEmpty()) return

            val requestLine = lines[0].split(" ")
            if (requestLine.size < 2) return
            val method = requestLine[0].uppercase()
            val fullTarget = requestLine[1]
            val path = fullTarget.substringBefore("?")
            val queryMap = parseQuery(fullTarget.substringAfter("?", ""))

            val headers = mutableMapOf<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L

            when {
                method == "GET" && path == "/api/sharefiles/v1/info" -> {
                    val info = MulticastAnnouncement(
                        deviceId = deviceId,
                        alias = aliasProvider(),
                        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                        platform = "android",
                        port = listeningPort,
                        fingerprintSha256 = fingerprint,
                        announce = true
                    )
                    writeJsonResponse(output, 200, "OK", json.encodeToString(info))
                }

                method == "POST" && path == "/api/sharefiles/v1/prepare-upload" -> {
                    val bodyBytes = readFixedBytes(input, contentLength.toInt().coerceAtMost(2 * 1024 * 1024))
                    val offer = runCatching {
                        json.decodeFromString<TransferOfferDto>(String(bodyBytes, Charsets.UTF_8))
                    }.getOrNull()

                    if (offer == null) {
                        writeJsonResponse(output, 400, "Bad Request", """{"error":"Invalid offer payload"}""")
                        return
                    }

                    val trusted = autoAcceptTrustedProvider() &&
                        repository.isTrusted(offer.senderId, offer.senderFingerprint)

                    val accepted = if (trusted) {
                        true
                    } else {
                        val deferred = CompletableDeferred<Boolean>()
                        onIncomingRequest(IncomingTransferRequest(offer, ConnectionTier.LAN_DIRECT, deferred))
                        withTimeoutOrNull(60_000L) { deferred.await() } ?: false
                    }

                    if (accepted) {
                        approvedSessions[offer.sessionId] = offer
                        // Handle plain text snippet immediately if no binary files attached
                        if (!offer.textSnippet.isNullOrBlank() && offer.files.isEmpty()) {
                            onFileReceived(
                                offer.sessionId,
                                offer.senderAlias,
                                "Text Snippet",
                                "text/plain",
                                offer.textSnippet.toByteArray().size.toLong(),
                                "",
                                Uri.EMPTY,
                                offer.textSnippet
                            )
                            onSessionFinished(offer.sessionId, true, null)
                        }
                        writeJsonResponse(
                            output,
                            200,
                            "OK",
                            json.encodeToString(TransferAcceptDto(offer.sessionId, true))
                        )
                    } else {
                        writeJsonResponse(
                            output,
                            403,
                            "Forbidden",
                            json.encodeToString(TransferAcceptDto(offer.sessionId, false, "Declined by receiver"))
                        )
                    }
                }

                method == "POST" && path == "/api/sharefiles/v1/upload" -> {
                    val sessionId = queryMap["sessionId"].orEmpty()
                    val fileId = queryMap["fileId"].orEmpty()
                    val fileName = queryMap["fileName"]?.ifBlank { "received_file" } ?: "received_file"
                    val mimeType = queryMap["mimeType"]?.ifBlank { "application/octet-stream" } ?: "application/octet-stream"
                    val expectedSha = queryMap["sha256"].orEmpty()

                    val offer = approvedSessions[sessionId]
                    if (offer == null) {
                        writeJsonResponse(output, 403, "Forbidden", """{"error":"Session not approved"}""")
                        return
                    }

                    val dest = repository.openReceiveDestination(fileName, mimeType)
                    val startMs = System.currentTimeMillis()
                    var transferred = 0L
                    val actualSha = dest.outputStream.use { outStream ->
                        ChunkProcessor.copyStreamWithSha256(
                            input = input,
                            output = outStream,
                            expectedBytes = contentLength
                        ) { chunkBytes ->
                            transferred += chunkBytes
                            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(100L)) / 1000.0
                            val speed = (transferred / elapsedSec).toLong()
                            onProgressUpdate(sessionId, offer.senderAlias, fileName, transferred, contentLength, speed)
                        }
                    }
                    dest.finalizeSave()

                    val matches = expectedSha.isBlank() || expectedSha.equals(actualSha, ignoreCase = true)
                    onFileReceived(
                        sessionId,
                        offer.senderAlias,
                        fileName,
                        mimeType,
                        transferred,
                        actualSha,
                        dest.uri,
                        null
                    )
                    if (!matches) {
                        onSessionFinished(sessionId, false, "SHA-256 verification failed for $fileName")
                    } else {
                        onSessionFinished(sessionId, true, null)
                    }

                    val ack = FileUploadAckDto(sessionId, fileId, actualSha, matches)
                    writeJsonResponse(output, 200, "OK", json.encodeToString(ack))
                }

                method == "POST" && path == "/api/sharefiles/v1/cancel" -> {
                    val sessionId = queryMap["sessionId"].orEmpty()
                    approvedSessions.remove(sessionId)
                    onSessionFinished(sessionId, false, "Cancelled by sender")
                    writeJsonResponse(output, 200, "OK", """{"cancelled":true}""")
                }

                else -> {
                    writeJsonResponse(output, 404, "Not Found", """{"error":"Endpoint not found"}""")
                }
            }
        }
    }

    private fun readUntilHeaderEnd(input: InputStream): ByteArray? {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (baos.size() < 16_384) {
            val b = input.read()
            if (b == -1) return null
            baos.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return baos.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun readFixedBytes(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    private fun writeJsonResponse(output: BufferedOutputStream, code: Int, status: String, jsonBody: String) {
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n")
            append("Access-Control-Allow-Origin: *\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bodyBytes)
        output.flush()
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) { }
        serverSocket = null
    }

    private class PeekedSocket(
        private val delegate: Socket,
        private val combinedInput: InputStream
    ) : Socket() {
        override fun getInputStream(): InputStream = combinedInput
        override fun getOutputStream() = delegate.getOutputStream()
        override fun getInetAddress() = delegate.inetAddress
        override fun getPort() = delegate.port
        override fun getLocalAddress() = delegate.localAddress
        override fun getLocalPort() = delegate.localPort
        override fun getRemoteSocketAddress() = delegate.remoteSocketAddress
        override fun getLocalSocketAddress() = delegate.localSocketAddress
        override fun isClosed() = delegate.isClosed
        override fun isConnected() = delegate.isConnected
        override fun close() = delegate.close()
        override fun setSoTimeout(timeout: Int) {
            delegate.soTimeout = timeout
        }
        override fun getSoTimeout() = delegate.soTimeout
    }
}

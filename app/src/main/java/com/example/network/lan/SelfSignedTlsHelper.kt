package com.example.network.lan

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class TlsIdentity(
    val sslContext: SSLContext,
    val sha256Fingerprint: String
)

/**
 * Generates an in-memory self-signed X.509 v3 RSA-2048 TLS identity using pure JVM/Android APIs
 * (zero BouncyCastle dependency) and computes its colon-separated SHA-256 certificate fingerprint.
 */
object SelfSignedTlsHelper {
    @Volatile
    private var cachedIdentity: TlsIdentity? = null

    fun getOrCreateIdentity(): TlsIdentity {
        return cachedIdentity ?: synchronized(this) {
            cachedIdentity ?: createIdentity().also { cachedIdentity = it }
        }
    }

    private fun createIdentity(): TlsIdentity {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()
        val cert = buildSelfSignedX509(keyPair)

        val keyStore = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("sharefiles_yv", keyPair.private, charArrayOf(), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, charArrayOf())
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        val fp = sha256Fingerprint(cert)
        return TlsIdentity(sslContext, fp)
    }

    fun sha256Fingerprint(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun createPinnedTrustManager(expectedFingerprint: String?): X509TrustManager {
        return object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw java.security.cert.CertificateException("Empty cert chain")
                if (!expectedFingerprint.isNullOrBlank()) {
                    val actual = sha256Fingerprint(chain[0])
                    if (!actual.equals(expectedFingerprint, ignoreCase = true) &&
                        !actual.startsWith(expectedFingerprint.take(20), ignoreCase = true)
                    ) {
                        throw java.security.cert.CertificateException("TLS SHA-256 fingerprint mismatch")
                    }
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
    }

    fun createPinnedClientSslContext(expectedFingerprint: String?): Pair<SSLContext, X509TrustManager> {
        val tm = createPinnedTrustManager(expectedFingerprint)
        val ctx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(tm), SecureRandom())
        }
        return ctx to tm
    }

    // Minimal DER-encoded X.509 v3 certificate signed with SHA256withRSA
    private fun buildSelfSignedX509(keyPair: KeyPair): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L)
        val notAfter = Date(now + 365L * 86_400_000L * 5L)

        val serial = BigInteger(64, SecureRandom()).abs()
        val dn = encodeDn("ShareFiles-YV")
        val algId = derSeq(
            byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B), // sha256WithRSAEncryption
            byteArrayOf(0x05, 0x00)
        )
        val validity = derSeq(encodeUtcTime(notBefore), encodeUtcTime(notAfter))
        val tbs = derSeq(
            derTag(0xA0, derInt(BigInteger.valueOf(2))), // version v3
            derInt(serial),
            algId,
            dn,
            validity,
            dn,
            keyPair.public.encoded
        )

        val sigBytes = signSha256Rsa(keyPair.private, tbs)
        val certDer = derSeq(tbs, algId, derBitString(sigBytes))

        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(certDer.inputStream()) as X509Certificate
    }

    private fun signSha256Rsa(privateKey: PrivateKey, data: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKey)
        sig.update(data)
        return sig.sign()
    }

    private fun encodeDn(cn: String): ByteArray {
        val oidCn = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)
        val strCn = derTag(0x0C, cn.toByteArray(Charsets.UTF_8)) // UTF8String
        val attr = derSeq(oidCn, strCn)
        val rdn = derTag(0x31, attr) // SET
        return derSeq(rdn)
    }

    private fun encodeUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derInt(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray): ByteArray {
        val payload = ByteArray(bytes.size + 1)
        payload[0] = 0x00
        System.arraycopy(bytes, 0, payload, 1, bytes.size)
        return derTag(0x03, payload)
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return derTag(0x30, out.toByteArray())
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            else -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }
}

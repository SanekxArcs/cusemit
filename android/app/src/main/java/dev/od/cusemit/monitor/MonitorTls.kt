package dev.od.cusemit.monitor

import android.annotation.SuppressLint
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Calendar
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

private fun fingerprintOf(certificate: ByteArray) = MessageDigest.getInstance("SHA-256").digest(certificate).hex()

/**
 * The host's identity: a key that never leaves the Android keystore and a
 * self-signed certificate. No authority vouches for it; the pairing code ties
 * it to the phones, which accept only this certificate from then on.
 */
object MonitorIdentity {
    private const val ALIAS = "cusemit-monitor"
    private val keyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    @Synchronized
    private fun ensureKey() {
        if (keyStore.containsAlias(ALIAS)) return
        val from = Calendar.getInstance().apply { add(Calendar.YEAR, -1) }
        val to = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            // TLS hashes the handshake itself, hence DIGEST_NONE.
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .setCertificateSubject(X500Principal("CN=Cusemit baby monitor"))
            .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
            .setCertificateNotBefore(from.time)
            .setCertificateNotAfter(to.time)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
            initialize(spec)
            generateKeyPair()
        }
    }

    val fingerprint: String by lazy {
        ensureKey()
        fingerprintOf(keyStore.getCertificate(ALIAS).encoded)
    }

    private val context: SSLContext by lazy {
        ensureKey()
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, null) }
        SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
    }

    /** Wraps an accepted connection. The caller keeps [socket]: closing it frees a stuck reader or writer. */
    fun accept(socket: Socket): SSLSocket =
        (context.socketFactory.createSocket(socket, socket.inetAddress.hostAddress, socket.port, true) as SSLSocket).apply {
            useClientMode = false
            startHandshake()
        }
}

/**
 * TLS towards a host. With [expected] only that certificate is accepted. While
 * pairing it is null: any certificate passes, and the pairing proofs then show
 * whether it belongs to the device that displays the code.
 */
fun connectTls(socket: Socket, expected: String?): Pair<SSLSocket, String> {
    var seen = ""
    @SuppressLint("CustomX509TrustManager")
    val trust = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            seen = fingerprintOf(chain[0].encoded)
            if (expected != null && seen != expected) throw CertificateException("Not the paired device")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    val tls = context.socketFactory.createSocket(socket, socket.inetAddress.hostAddress, socket.port, true) as SSLSocket
    tls.useClientMode = true
    tls.startHandshake()
    return tls to seen
}

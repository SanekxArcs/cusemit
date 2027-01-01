package dev.od.cusemit.monitor

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// The baby monitor's own small protocol: one TLS connection per listening
// phone, carrying [type: 1 byte][length: 4 bytes][body] in both directions.

/** Host → viewer: protocol name and the host's nonce. */
const val MSG_GREETING = 1

/** Viewer → host: nonce, proof of the pairing code, then this phone's name. */
const val MSG_AUTH = 2

/** Host → viewer: the host's own proof, then its name. */
const val MSG_WELCOME = 3
const val MSG_DENIED = 4

/** Host → viewer: one JPEG picture. */
const val MSG_VIDEO = 5

/** Host → viewer: 16-bit little-endian mono PCM at SAMPLE_RATE. */
const val MSG_AUDIO = 6
const val MSG_STATUS = 7

/** Viewer → host: [picture wanted, front camera]. */
const val MSG_WATCH = 8

/** Viewer → host: the parent's voice, in the same format as MSG_AUDIO. */
const val MSG_TALK = 9
const val MSG_PING = 10

const val MONITOR_MAGIC = "cusemit-monitor-1"
const val NONCE_BYTES = 16
const val PROOF_BYTES = 32

class Message(val type: Int, val body: ByteArray)

fun DataOutputStream.writeMessage(type: Int, body: ByteArray = ByteArray(0)) {
    writeByte(type)
    writeInt(body.size)
    write(body)
    flush()
}

/** Refuses a body over [limit] before making room for it. */
fun DataInputStream.readMessage(limit: Int): Message {
    val type = readUnsignedByte()
    val length = readInt()
    if (length < 0 || length > limit) throw IOException("Message of $length bytes is over the limit")
    return Message(type, ByteArray(length).also { readFully(it) })
}

/** What the baby's device reports about itself every few seconds. */
data class MonitorStatus(val camera: Boolean, val mic: Boolean, val charging: Boolean, val battery: Int) {
    fun encode() = byteArrayOf(
        ((if (camera) 1 else 0) or (if (mic) 2 else 0) or (if (charging) 4 else 0)).toByte(),
        battery.coerceIn(0, 100).toByte(),
    )

    companion object {
        fun decode(body: ByteArray): MonitorStatus? {
            if (body.size < 2) return null
            val flags = body[0].toInt()
            return MonitorStatus(flags and 1 != 0, flags and 2 != 0, flags and 4 != 0, body[1].toInt().coerceIn(0, 100))
        }
    }
}

// ── Pairing ──────────────────────────────────────────────────────────────────

// No 0/O or 1/I, which are easy to mix up when read off another screen.
private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
const val CODE_LENGTH = 8

fun newPairingCode(random: SecureRandom = SecureRandom()): String =
    String(CharArray(CODE_LENGTH) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })

fun formatPairingCode(code: String) = code.chunked(4).joinToString("-")

/** Typed text as a code, or null while it is not a complete one. */
fun parsePairingCode(input: String): String? =
    input.uppercase().filter { it.isLetterOrDigit() }.takeIf { code -> code.length == CODE_LENGTH && code.all { it in CODE_ALPHABET } }

/**
 * The shared secret behind a pairing code. It is bound to the certificate the
 * phone was shown, so someone in the middle with another certificate cannot
 * pass the proofs along, and slow to compute, so a captured proof does not
 * give the code away.
 */
fun pairingKey(code: String, fingerprint: String): ByteArray =
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(code.toCharArray(), (MONITOR_MAGIC + fingerprint).toByteArray(), 100_000, 256)).encoded

/** Shows knowledge of [key] for this one connection. [role] keeps one side's proof from being echoed back. */
fun pairingProof(key: ByteArray, role: String, hostNonce: ByteArray, viewerNonce: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        update(role.toByteArray())
        update(hostNonce)
        doFinal(viewerNonce)
    }

fun newNonce() = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }

fun sameBytes(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

// ── Addresses and samples ────────────────────────────────────────────────────

const val MONITOR_PORT = 8767

/** "192.168.1.20" or "192.168.1.20:8767" as host and port. */
fun parseMonitorAddress(input: String): Pair<String, Int>? {
    val match = Regex("""^(\d{1,3}(?:\.\d{1,3}){3})(?::(\d{1,5}))?$""").matchEntire(input.trim()) ?: return null
    val (host, port) = match.destructured
    if (host.split('.').any { it.toInt() > 255 }) return null
    val number = if (port.isEmpty()) MONITOR_PORT else port.toInt()
    return if (number in 1..65535) host to number else null
}

fun ShortArray.toPcmBytes(): ByteArray {
    val out = ByteArray(size * 2)
    for (i in indices) {
        out[i * 2] = this[i].toByte()
        out[i * 2 + 1] = (this[i].toInt() shr 8).toByte()
    }
    return out
}

fun ByteArray.toPcmSamples() =
    ShortArray(size / 2) { ((this[it * 2].toInt() and 0xFF) or (this[it * 2 + 1].toInt() shl 8)).toShort() }

package dev.od.cusemit.monitor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class ProtocolTest {
    private fun input(bytes: ByteArray) = DataInputStream(ByteArrayInputStream(bytes))

    @Test
    fun messagesSurviveTheTrip() {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeMessage(MSG_AUDIO, byteArrayOf(1, 2, 3))
            writeMessage(MSG_PING)
        }
        val stream = input(out.toByteArray())
        stream.readMessage(16).let {
            assertEquals(MSG_AUDIO, it.type)
            assertArrayEquals(byteArrayOf(1, 2, 3), it.body)
        }
        stream.readMessage(16).let {
            assertEquals(MSG_PING, it.type)
            assertEquals(0, it.body.size)
        }
    }

    @Test
    fun refusesOversizedAndNegativeLengths() {
        assertThrows(IOException::class.java) { input(byteArrayOf(5, 0, 0, 1, 0)).readMessage(255) }
        assertThrows(IOException::class.java) { input(byteArrayOf(5, -1, -1, -1, -1)).readMessage(255) }
    }

    @Test
    fun codesAreReadHoweverTheyAreTyped() {
        val code = newPairingCode()
        assertEquals(code, parsePairingCode(formatPairingCode(code)))
        assertEquals("ABCDEFGH", parsePairingCode(" abcd efgh "))
        assertNull(parsePairingCode("ABCD-EFG"))
        assertNull(parsePairingCode("ABCD-EFG0"))
    }

    @Test
    fun proofDependsOnCodeCertificateRoleAndNonces() {
        val key = pairingKey("ABCDEFGH", "aa")
        val host = newNonce()
        val viewer = newNonce()
        val proof = pairingProof(key, "viewer", host, viewer)
        assertEquals(PROOF_BYTES, proof.size)
        assertTrue(sameBytes(proof, pairingProof(pairingKey("ABCDEFGH", "aa"), "viewer", host, viewer)))
        assertFalse(sameBytes(proof, pairingProof(pairingKey("ABCDEFGJ", "aa"), "viewer", host, viewer)))
        assertFalse(sameBytes(proof, pairingProof(pairingKey("ABCDEFGH", "bb"), "viewer", host, viewer)))
        assertFalse(sameBytes(proof, pairingProof(key, "host", host, viewer)))
        assertFalse(sameBytes(proof, pairingProof(key, "viewer", newNonce(), viewer)))
    }

    @Test
    fun statusAndSamplesRoundTrip() {
        val status = MonitorStatus(camera = false, mic = true, charging = true, battery = 100)
        assertEquals(status, MonitorStatus.decode(status.encode()))
        assertNull(MonitorStatus.decode(byteArrayOf(1)))
        val samples = shortArrayOf(0, 1, -1, 255, 256, Short.MAX_VALUE, Short.MIN_VALUE)
        assertArrayEquals(samples, samples.toPcmBytes().toPcmSamples())
        val key = pairingKey("ABCDEFGH", "aa")
        assertArrayEquals(key, key.hex().unhex())
    }

    @Test
    fun addressesNeedAnIpAndMayHaveAPort() {
        assertEquals("192.168.1.20" to MONITOR_PORT, parseMonitorAddress(" 192.168.1.20 "))
        assertEquals("192.168.1.20" to 9000, parseMonitorAddress("192.168.1.20:9000"))
        assertNotNull(parseMonitorAddress("10.0.0.1"))
        assertNull(parseMonitorAddress("192.168.1.300"))
        assertNull(parseMonitorAddress("192.168.1.20:99999"))
        assertNull(parseMonitorAddress("example.com"))
    }
}

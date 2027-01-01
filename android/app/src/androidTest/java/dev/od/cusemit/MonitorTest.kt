package dev.od.cusemit

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.od.cusemit.monitor.MSG_AUDIO
import dev.od.cusemit.monitor.MSG_TALK
import dev.od.cusemit.monitor.MSG_VIDEO
import dev.od.cusemit.monitor.MSG_WATCH
import dev.od.cusemit.monitor.MonitorDeniedException
import dev.od.cusemit.monitor.MonitorHost
import dev.od.cusemit.monitor.MonitorHostService
import dev.od.cusemit.monitor.MonitorLink
import dev.od.cusemit.monitor.MonitorStore
import dev.od.cusemit.monitor.MonitorViewService
import dev.od.cusemit.monitor.MonitorViewer
import dev.od.cusemit.monitor.hasCamera
import dev.od.cusemit.monitor.pairWith
import dev.od.cusemit.monitor.pairingKey
import dev.od.cusemit.monitor.readMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * Runs both ends of the baby monitor on one device, over the loopback address:
 * real services, TLS, microphone and camera. Pairings made here are forgotten.
 */
@RunWith(AndroidJUnit4::class)
class MonitorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val shots = File(context.getExternalFilesDir(null), "monitor").apply { mkdirs() }
    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun shot(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(what: String, timeoutMs: Long = 15_000, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (!check()) {
            assertTrue("Timed out waiting for $what", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(100)
        }
    }

    @Before
    fun startHost() {
        for (permission in listOfNotNull(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA,
            Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 },
        )) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        MonitorStore.init(context)
        // Never on a device that somebody really uses as a baby monitor.
        assumeFalse(MonitorStore.hosting)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        SystemClock.sleep(1000)
        scenario.onActivity { MonitorHostService.start(it) }
        waitFor("the host") { MonitorHost.running }
    }

    @After
    fun stopAll() {
        if (!::scenario.isInitialized) return
        MonitorViewService.stop(context)
        MonitorHostService.stop(context)
        waitFor("the host to stop") { !MonitorHost.running }
        MonitorStore.devices.filter { it.host == "127.0.0.1" }.forEach { MonitorStore.forget(it.fingerprint) }
        scenario.close()
    }

    @Test
    fun onlyTheRightCodeGetsSoundAndPicture() {
        val port = MonitorHost.port
        assertThrows(MonitorDeniedException::class.java) { pairWith(context, "127.0.0.1", port, "AAAAAAAA") }
        assertThrows(IOException::class.java) {
            MonitorLink.open("127.0.0.1", port, "00".repeat(32), "test") { pairingKey(MonitorStore.code, it) }
        }
        assertTrue(MonitorHost.watchers.isEmpty())

        val link = MonitorLink.open("127.0.0.1", port, null, "Test phone") { pairingKey(MonitorStore.code, it) }
        link.startWriter()
        link.send(MSG_WATCH, byteArrayOf(1, 0))
        var sounds = 0
        var picture = 0
        val end = SystemClock.elapsedRealtime() + 20_000
        while ((sounds < 30 || (picture == 0 && hasCamera(context))) && SystemClock.elapsedRealtime() < end) {
            val message = link.input.readMessage(4 * 1024 * 1024)
            if (message.type == MSG_AUDIO) sounds++
            if (message.type == MSG_VIDEO) picture = message.body.size
        }
        assertTrue("sound: $sounds", sounds >= 30)
        assertTrue("picture bytes: $picture", picture > 1000 || !hasCamera(context))
        waitFor("the sign") { MonitorHost.watchers == listOf("Test phone") }
        SystemClock.sleep(500)
        shot("host-sign")

        repeat(10) { link.send(MSG_TALK, ByteArray(3200)) }
        waitFor("the parent's voice") { MonitorHost.talking }
        waitFor("the voice to end") { !MonitorHost.talking }

        MonitorHost.disconnectAll()
        assertThrows(IOException::class.java) { while (true) link.input.readMessage(4 * 1024 * 1024) }
        waitFor("the sign to go") { MonitorHost.watchers.isEmpty() }
    }

    @Test
    fun viewerPlaysReconnectsAndRaisesTheAlarm() {
        val device = pairWith(context, "127.0.0.1", MonitorHost.port, MonitorStore.code)
        scenario.onActivity { MonitorViewService.start(it, device) }
        waitFor("the live monitor") { MonitorViewer.phase == "live" && MonitorViewer.status != null }
        if (hasCamera(context)) waitFor("the picture") { MonitorViewer.picture != null }
        SystemClock.sleep(500)
        shot("viewer-live")

        // A short break heals by itself, without an alarm.
        MonitorHost.disconnectAll()
        waitFor("the loss") { MonitorViewer.phase == "lost" }
        waitFor("the reconnection") { MonitorViewer.phase == "live" }
        assertFalse(MonitorViewer.alarm)

        instrumentation.runOnMainSync { MonitorViewer.expanded = false }
        SystemClock.sleep(700)
        shot("viewer-behind-clock")

        // The baby's device is gone for good.
        MonitorHostService.stop(context)
        waitFor("the alarm", 25_000) { MonitorViewer.alarm }
        assertTrue(MonitorViewer.expanded)
        SystemClock.sleep(500)
        shot("viewer-alarm")
        instrumentation.runOnMainSync { MonitorViewer.silenceAlarm() }
        SystemClock.sleep(2500)
        assertFalse(MonitorViewer.alarm)

        // And back again.
        scenario.onActivity { MonitorHostService.start(it) }
        waitFor("the comeback") { MonitorViewer.phase == "live" }
        MonitorViewService.stop(context)
        waitFor("the viewer to stop") { MonitorViewer.device == null }
        assertEquals("", MonitorHost.error)
    }
}

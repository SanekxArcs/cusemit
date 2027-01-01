package dev.od.cusemit.monitor

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.od.cusemit.audio.MicCapture
import dev.od.cusemit.audio.frameLevel
import dev.od.cusemit.audio.startAlarm
import dev.od.cusemit.audio.startVibration
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.min

/** The host turned the code down: it was mistyped, or renewed since pairing. */
class MonitorDeniedException : IOException("The code does not match")

/** An open, mutually checked connection to a host. */
class MonitorLink private constructor(
    private val socket: Socket,
    val input: DataInputStream,
    private val output: DataOutputStream,
    val fingerprint: String,
    val key: ByteArray,
    val hostName: String,
) {
    private val outgoing = LinkedBlockingQueue<Message>(40)

    /** Queues a message. A stalled connection loses old ones instead of piling up delay. */
    fun send(type: Int, body: ByteArray = ByteArray(0)) {
        val message = Message(type, body)
        while (!outgoing.offer(message)) outgoing.poll()
    }

    fun startWriter() = thread(name = "cusemit-monitor-send") {
        try {
            while (!socket.isClosed) {
                val next = outgoing.poll(4, TimeUnit.SECONDS) ?: Message(MSG_PING, ByteArray(0))
                output.writeMessage(next.type, next.body)
            }
        } catch (_: Exception) {
            runCatching { socket.close() }
        }
    }

    /** Can touch the network: not on the main thread. */
    fun close() {
        runCatching { socket.close() }
    }

    companion object {
        /** Blocking. [keyFor] gives the pairing key once the host's certificate is known. */
        fun open(host: String, port: Int, expected: String?, ownName: String, keyFor: (String) -> ByteArray): MonitorLink {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), 4000)
                socket.tcpNoDelay = true
                // Sound comes many times a second and a status every five.
                socket.soTimeout = 8000
                val (tls, fingerprint) = connectTls(socket, expected)
                val input = DataInputStream(tls.inputStream.buffered())
                val output = DataOutputStream(tls.outputStream.buffered())
                val greeting = input.readMessage(256)
                val magic = MONITOR_MAGIC.toByteArray()
                if (greeting.type != MSG_GREETING || greeting.body.size != magic.size + NONCE_BYTES ||
                    !greeting.body.copyOf(magic.size).contentEquals(magic)
                ) throw IOException("Not a Cusemit baby monitor")
                val theirs = greeting.body.copyOfRange(magic.size, greeting.body.size)
                val nonce = newNonce()
                val key = keyFor(fingerprint)
                output.writeMessage(MSG_AUTH, nonce + pairingProof(key, "viewer", theirs, nonce) + ownName.toByteArray())
                val answer = input.readMessage(1024)
                if (answer.type == MSG_DENIED) throw MonitorDeniedException()
                if (answer.type != MSG_WELCOME || answer.body.size < PROOF_BYTES ||
                    !sameBytes(answer.body.copyOf(PROOF_BYTES), pairingProof(key, "host", theirs, nonce))
                ) throw IOException("The other device could not prove it knows the code")
                val name = String(answer.body, PROOF_BYTES, answer.body.size - PROOF_BYTES).trim().take(40).ifEmpty { "Baby monitor" }
                return MonitorLink(socket, input, output, fingerprint, key, name)
            } catch (failure: Exception) {
                runCatching { socket.close() }
                throw failure
            }
        }
    }
}

/** Checks a typed code against a host and remembers the device. Blocking. */
fun pairWith(context: Context, host: String, port: Int, code: String): MonitorDevice {
    val link = MonitorLink.open(host, port, null, deviceName(context)) { pairingKey(code, it) }
    link.close()
    return MonitorDevice(link.fingerprint, link.hostName, host, port, link.key.hex()).also(MonitorStore::saveDevice)
}

/**
 * The parent's phone: plays the baby's room, shows the picture while its screen
 * is open, and carries the parent's voice back. It keeps reconnecting on its
 * own, and sounds an alarm when no sound has come for a while: silence from a
 * broken monitor must not pass for a sleeping baby. Lives inside
 * [MonitorViewService].
 */
object MonitorViewer {
    private const val ALARM_AFTER_MS = 15_000L
    private val main = Handler(Looper.getMainLooper())

    var device by mutableStateOf<MonitorDevice?>(null)
        private set

    /** "connecting", "live", "lost" or "denied". */
    var phase by mutableStateOf("connecting")
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var status by mutableStateOf<MonitorStatus?>(null)
        private set
    var talking by mutableStateOf(false)
        private set
    var alarm by mutableStateOf(false)
        private set

    /** The microphone over there delivers nothing at all, not even noise. */
    var deadSilent by mutableStateOf(false)
        private set
    var muted by mutableStateOf(false)

    /** The monitor covers the screen, as opposed to listening behind the clock. */
    var expanded by mutableStateOf(false)

    /** Called on the main thread when the notification should change. */
    var onChange: () -> Unit = {}

    private var appContext: Context? = null
    private var player: PcmPlayer? = null
    private var talkMic: MicCapture? = null
    private var stopAlarm: (() -> Unit)? = null
    private var alarmSilenced = false
    private var finder: MonitorFinder? = null

    /** The connection loop with another number has been replaced and must end. */
    @Volatile private var round = 0
    @Volatile private var link: MonitorLink? = null
    @Volatile private var pictureWanted = false

    /** When sound last arrived; 0 until the first connection. */
    @Volatile private var soundAt = 0L
    @Volatile private var noiseAt = 0L

    // ── Life (main thread) ───────────────────────────────────────────────────

    fun start(context: Context, target: MonitorDevice) {
        stop()
        val app = context.applicationContext
        appContext = app
        device = target
        phase = "connecting"
        muted = false
        expanded = true
        player = PcmPlayer(app)
        val mine = ++round
        thread(name = "cusemit-monitor-viewer") { connectLoop(app, target.fingerprint, mine) }
        main.post(watchdog)
    }

    fun stop() {
        round++
        main.removeCallbacks(watchdog)
        stopTalking()
        silence()
        find(false)
        disconnect()
        device = null
        expanded = false
        picture = null
        status = null
        level = 0f
        soundAt = 0
        deadSilent = false
        alarmSilenced = false
    }

    private fun disconnect() {
        val open = link ?: return
        link = null
        thread(name = "cusemit-monitor-close") { open.close() }
    }

    fun wantPicture(wanted: Boolean) {
        pictureWanted = wanted
        if (!wanted) picture = null
        sendWatch()
    }

    fun flipCamera() {
        MonitorStore.updateView(front = !MonitorStore.frontCamera)
        picture = null
        sendWatch()
    }

    private fun sendWatch() {
        link?.send(MSG_WATCH, byteArrayOf(if (pictureWanted) 1 else 0, if (MonitorStore.frontCamera) 1 else 0))
    }

    // ── Talking (main thread) ────────────────────────────────────────────────

    /** The caller has checked the microphone permission. */
    fun startTalking() {
        if (talking || phase != "live") return
        talking = true
        val capture = MicCapture(
            onFrame = { link?.send(MSG_TALK, it.toPcmBytes()) },
            onError = { main.post { stopTalking() } },
            source = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        )
        talkMic = capture
        capture.start()
    }

    fun stopTalking() {
        talkMic?.stop()
        talkMic = null
        talking = false
    }

    // ── Alarm (main thread) ──────────────────────────────────────────────────

    private val watchdog = object : Runnable {
        override fun run() {
            if (device == null) return
            val now = SystemClock.elapsedRealtime()
            if (soundAt > 0) {
                val quiet = now - soundAt
                if (quiet < 3000) {
                    if (alarm) silence()
                    alarmSilenced = false
                } else if ((quiet > ALARM_AFTER_MS || phase == "denied") && !alarm && !alarmSilenced) ring()
                deadSilent = quiet < 3000 && now - noiseAt > 20_000
            }
            main.postDelayed(this, 1000)
        }
    }

    private fun ring() {
        val context = appContext ?: return
        alarm = true
        expanded = true
        val sound = startAlarm("beep")
        val vibration = startVibration(context)
        stopAlarm = {
            sound()
            vibration()
        }
        onChange()
    }

    private fun silence() {
        stopAlarm?.invoke()
        stopAlarm = null
        if (alarm) {
            alarm = false
            onChange()
        }
    }

    /** Quiet until the connection has been back once. */
    fun silenceAlarm() {
        alarmSilenced = true
        silence()
    }

    // ── Connection (own thread) ──────────────────────────────────────────────

    /** Runs [change] on the main thread unless this loop has been replaced. */
    private fun ui(mine: Int, change: () -> Unit) = main.post { if (mine == round) change() }

    private fun show(mine: Int, value: String) = ui(mine) {
        if (phase != value) {
            phase = value
            onChange()
        }
    }

    /** Looks for the device's new address while it cannot be reached at the old one. */
    private fun find(on: Boolean) {
        val context = appContext
        if (!on || context == null) {
            finder?.stop()
            finder = null
        } else if (finder == null) finder = MonitorFinder(context) { list ->
            val current = device ?: return@MonitorFinder
            val seen = list.firstOrNull { it.id == shortId(current.fingerprint) } ?: return@MonitorFinder
            if (seen.host == current.host && seen.port == current.port) return@MonitorFinder
            current.copy(host = seen.host, port = seen.port).let {
                device = it
                MonitorStore.saveDevice(it)
            }
        }.also { it.start() }
    }

    private fun connectLoop(context: Context, fingerprint: String, mine: Int) {
        while (mine == round) {
            val target = MonitorStore.devices.firstOrNull { it.fingerprint == fingerprint } ?: return
            var open: MonitorLink? = null
            try {
                open = MonitorLink.open(target.host, target.port, fingerprint, deviceName(context)) { target.key.unhex() }
                link = open
                if (mine != round) return
                open.startWriter()
                ui(mine) {
                    find(false)
                    // The first connection counts as heard, so a microphone that never
                    // delivers rings too. Later ones must bring real sound.
                    if (soundAt == 0L) {
                        soundAt = SystemClock.elapsedRealtime()
                        noiseAt = soundAt
                    }
                    sendWatch()
                }
                show(mine, "live")
                receive(open, mine)
            } catch (_: MonitorDeniedException) {
                show(mine, "denied")
                return
            } catch (failure: Exception) {
                Log.i("CusemitMonitor", "Monitor connection: ${failure.message}")
            } finally {
                open?.close()
                if (link === open) link = null
            }
            ui(mine) {
                stopTalking()
                picture = null
                level = 0f
                find(true)
            }
            show(mine, if (soundAt > 0) "lost" else "connecting")
            Thread.sleep(2000)
        }
    }

    private fun receive(open: MonitorLink, mine: Int) {
        var painted = 0L
        while (mine == round) {
            val message = open.input.readMessage(4 * 1024 * 1024)
            when (message.type) {
                MSG_AUDIO -> {
                    val now = SystemClock.elapsedRealtime()
                    val samples = message.body.toPcmSamples()
                    soundAt = now
                    if (samples.any { it.toInt() != 0 }) noiseAt = now
                    // Not while talking: the phone would send the room back to itself.
                    if (!muted && !talking) player?.push(message.body)
                    if (now - painted > 90) {
                        painted = now
                        val heard = min(1.0, frameLevel(samples) * 12).toFloat()
                        ui(mine) { level = heard }
                    }
                }
                MSG_VIDEO -> if (pictureWanted) {
                    val decoded = BitmapFactory.decodeByteArray(message.body, 0, message.body.size)?.asImageBitmap()
                    if (decoded != null) ui(mine) { if (pictureWanted) picture = decoded }
                }
                MSG_STATUS -> MonitorStatus.decode(message.body)?.let { ui(mine) { status = it } }
            }
        }
    }
}

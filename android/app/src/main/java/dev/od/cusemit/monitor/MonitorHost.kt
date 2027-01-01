package dev.od.cusemit.monitor

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.od.cusemit.audio.MicCapture
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

private const val TAG = "CusemitMonitor"
private const val MAX_CONNECTIONS = 8
private const val STATUS_EVERY_MS = 5_000L

/** Only the home network: never a phone's mobile-data address or the internet. */
private fun isLocal(address: InetAddress) =
    address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress

/**
 * The device in the baby's room. It waits for paired phones on the local
 * network and gives them its microphone and, while someone looks, its camera.
 * Neither is on while nobody is connected, and the clock shows a sign while
 * somebody is. Lives inside [MonitorHostService].
 */
object MonitorHost {
    private val main = Handler(Looper.getMainLooper())

    var running by mutableStateOf(false)
        private set
    var port by mutableStateOf(0)
        private set
    var error by mutableStateOf("")
        private set

    /** Names of the phones that are listening right now. */
    var watchers by mutableStateOf(emptyList<String>())
        private set
    var talking by mutableStateOf(false)
        private set

    private var appContext: Context? = null
    private var server: ServerSocket? = null
    private var announcer: MonitorAnnouncer? = null
    private var camera: MonitorCamera? = null
    private var player: PcmPlayer? = null
    private val sessions = CopyOnWriteArrayList<Session>()

    private var mic: MicCapture? = null
    @Volatile private var micWorks = true
    @Volatile private var cameraWorks = true
    @Volatile private var front = true

    // ── Life (main thread) ───────────────────────────────────────────────────

    fun start(context: Context) {
        if (server != null) return
        val app = context.applicationContext
        val socket = try {
            // The usual port keeps a typed-in address valid; any other is better than none.
            runCatching { ServerSocket(MONITOR_PORT) }.getOrElse { ServerSocket(0) }
        } catch (_: IOException) {
            fail("The baby monitor could not open a network port. Turn it off and on again.")
            return
        }
        appContext = app
        server = socket
        port = socket.localPort
        error = ""
        running = true
        micWorks = true
        cameraWorks = true
        camera = MonitorCamera(
            app,
            onPicture = { jpeg ->
                cameraWorks = true
                sessions.forEach { if (it.wantsPicture) it.offerPicture(jpeg) }
            },
            onFailure = { cameraWorks = false },
        )
        player = PcmPlayer(app, raiseVolume = true) { on -> main.post { talking = on } }
        thread(name = "cusemit-monitor-server") {
            // The first use creates the key, which takes a moment on older phones.
            val ready = runCatching { MonitorIdentity.fingerprint }.onFailure { Log.e(TAG, "No identity", it) }.isSuccess
            main.post {
                if (server !== socket) return@post
                if (ready) announcer = MonitorAnnouncer(app, deviceName(app), socket.localPort)
                else {
                    stop()
                    fail("This device could not create its security key, so the baby monitor cannot start.")
                }
            }
            if (ready) accept(socket)
        }
        main.postDelayed(statusTick, STATUS_EVERY_MS)
    }

    fun stop() {
        main.removeCallbacks(statusTick)
        main.removeCallbacks(retryMic)
        announcer?.stop()
        announcer = null
        server?.let { runCatching { it.close() } }
        server = null
        disconnectAll()
        camera?.hide()
        camera = null
        mic?.stop()
        mic = null
        running = false
        watchers = emptyList()
    }

    fun fail(message: String) {
        error = message
    }

    /** Ends every connection, e.g. after the code changed: phones with the old one stay out. */
    fun disconnectAll() = sessions.forEach { it.close() }

    private fun accept(socket: ServerSocket) {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept()
            } catch (_: IOException) {
                if (socket.isClosed) return
                Thread.sleep(500)
                continue
            }
            if (!isLocal(peer.inetAddress) || sessions.size >= MAX_CONNECTIONS) {
                runCatching { peer.close() }
                continue
            }
            val session = Session(peer)
            sessions += session
            // stop() may have run between accept and here.
            if (socket.isClosed) session.close()
            thread(name = "cusemit-monitor-session") { session.run() }
        }
    }

    // ── Microphone and camera follow the listeners (main thread) ─────────────

    private val retryMic = Runnable { refresh() }

    private fun refresh() {
        val context = appContext ?: return
        if (server == null) return
        val present = sessions.filter { it.paired }
        watchers = present.map { it.name }

        if (present.isEmpty()) {
            mic?.stop()
            mic = null
        } else if (mic == null) startMic()

        if (present.any { it.wantsPicture } && hasCamera(context)) camera?.show(front) else camera?.hide()
    }

    private fun startMic() {
        main.removeCallbacks(retryMic)
        lateinit var capture: MicCapture
        capture = MicCapture(
            onFrame = { frame ->
                micWorks = true
                val pcm = frame.toPcmBytes()
                sessions.forEach { if (it.paired) it.offerSound(pcm) }
            },
            onError = {
                main.post {
                    if (mic !== capture) return@post
                    // Another app may have taken it: keep trying while someone listens.
                    capture.stop()
                    mic = null
                    micWorks = false
                    main.postDelayed(retryMic, 2000)
                }
            },
            source = MediaRecorder.AudioSource.MIC,
        )
        mic = capture
        capture.start()
    }

    private val statusTick = object : Runnable {
        override fun run() {
            val context = appContext ?: return
            val body = status(context)
            sessions.forEach { if (it.paired) it.offerStatus(body) }
            main.postDelayed(this, STATUS_EVERY_MS)
        }
    }

    private fun status(context: Context): ByteArray {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = (battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return MonitorStatus(cameraWorks && hasCamera(context), micWorks, plugged, level * 100 / scale).encode()
    }

    // ── One connected phone ──────────────────────────────────────────────────

    private class Session(private val socket: Socket) {
        private val signal = Object()
        private val sound = ArrayDeque<ByteArray>()
        private var picture: ByteArray? = null
        private var report: ByteArray? = null
        private var closed = false

        @Volatile var name = ""
            private set
        @Volatile var paired = false
            private set
        @Volatile var wantsPicture = false
            private set

        fun offerSound(pcm: ByteArray) = synchronized(signal) {
            // About a second. A slow link loses old sound rather than lagging behind.
            if (sound.size >= 16) sound.removeFirst()
            sound.addLast(pcm)
            signal.notifyAll()
        }

        fun offerPicture(jpeg: ByteArray) = synchronized(signal) {
            picture = jpeg
            signal.notifyAll()
        }

        fun offerStatus(body: ByteArray) = synchronized(signal) {
            report = body
            signal.notifyAll()
        }

        fun close() {
            synchronized(signal) {
                closed = true
                signal.notifyAll()
            }
            // Closing the plain socket frees a reader or writer stuck in TLS. It
            // can touch the network, so never on the main thread.
            thread(name = "cusemit-monitor-close") { runCatching { socket.close() } }
        }

        fun run() {
            val deadline = Runnable { if (!paired) close() }
            try {
                main.postDelayed(deadline, 15_000)
                socket.tcpNoDelay = true
                // Phones say something every few seconds; one that left the Wi-Fi never says goodbye.
                socket.soTimeout = 15_000
                val tls = MonitorIdentity.accept(socket)
                val input = DataInputStream(tls.inputStream.buffered())
                val output = DataOutputStream(tls.outputStream.buffered())
                if (!pair(input, output)) return
                main.post { refresh() }
                appContext?.let { offerStatus(status(it)) }
                thread(name = "cusemit-monitor-writer") { write(output) }
                read(input)
            } catch (failure: Exception) {
                Log.i(TAG, "Connection ended: ${failure.message}")
            } finally {
                main.removeCallbacks(deadline)
                paired = false
                wantsPicture = false
                sessions -= this
                close()
                main.post { refresh() }
            }
        }

        private fun pair(input: DataInputStream, output: DataOutputStream): Boolean {
            val nonce = newNonce()
            output.writeMessage(MSG_GREETING, MONITOR_MAGIC.toByteArray() + nonce)
            val auth = input.readMessage(1024)
            if (auth.type != MSG_AUTH || auth.body.size < NONCE_BYTES + PROOF_BYTES) return false
            val theirs = auth.body.copyOfRange(0, NONCE_BYTES)
            val proof = auth.body.copyOfRange(NONCE_BYTES, NONCE_BYTES + PROOF_BYTES)
            val key = pairingKey(MonitorStore.code, MonitorIdentity.fingerprint)
            if (!sameBytes(proof, pairingProof(key, "viewer", nonce, theirs))) {
                // With 40 random bits in the code, a second per guess is lock enough.
                Thread.sleep(1000)
                output.writeMessage(MSG_DENIED)
                return false
            }
            name = String(auth.body, NONCE_BYTES + PROOF_BYTES, auth.body.size - NONCE_BYTES - PROOF_BYTES).trim().take(40).ifEmpty { "A phone" }
            val ownName = appContext?.let(::deviceName).orEmpty()
            output.writeMessage(MSG_WELCOME, pairingProof(key, "host", nonce, theirs) + ownName.toByteArray())
            paired = true
            return true
        }

        private fun read(input: DataInputStream) {
            while (true) {
                val message = input.readMessage(64 * 1024)
                when (message.type) {
                    MSG_WATCH -> if (message.body.size >= 2) {
                        wantsPicture = message.body[0].toInt() != 0
                        if (wantsPicture) front = message.body[1].toInt() != 0
                        main.post { refresh() }
                    }
                    MSG_TALK -> player?.push(message.body)
                }
            }
        }

        private fun write(output: DataOutputStream) {
            try {
                while (true) {
                    var sounds = emptyList<ByteArray>()
                    var jpeg: ByteArray? = null
                    var status: ByteArray? = null
                    synchronized(signal) {
                        while (!closed && sound.isEmpty() && picture == null && report == null) signal.wait()
                        if (closed) return
                        sounds = sound.toList()
                        sound.clear()
                        jpeg = picture
                        picture = null
                        status = report
                        report = null
                    }
                    for (pcm in sounds) output.writeMessage(MSG_AUDIO, pcm)
                    status?.let { output.writeMessage(MSG_STATUS, it) }
                    jpeg?.let { output.writeMessage(MSG_VIDEO, it) }
                }
            } catch (_: Exception) {
                close()
            }
        }
    }
}

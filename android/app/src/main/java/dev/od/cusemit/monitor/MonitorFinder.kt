package dev.od.cusemit.monitor

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.NetworkInterface

private const val SERVICE_TYPE = "_cusemit._tcp."
private const val ID_ATTRIBUTE = "id"

/** A baby monitor seen on the network, not checked yet. */
data class FoundMonitor(val id: String, val name: String, val host: String, val port: Int)

/** This device's addresses on the home network, for typing in by hand. */
fun localAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
}.getOrDefault(emptyList())

/** Announces the host on the local network until [stop]. */
class MonitorAnnouncer(context: Context, name: String, port: Int) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val listener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
    }

    init {
        // Without the announcement the address can still be typed in.
        runCatching {
            nsd.registerService(
                NsdServiceInfo().apply {
                    serviceName = name
                    serviceType = SERVICE_TYPE
                    setPort(port)
                    setAttribute(ID_ATTRIBUTE, shortId(MonitorIdentity.fingerprint))
                },
                NsdManager.PROTOCOL_DNS_SD, listener,
            )
        }
    }

    fun stop() {
        runCatching { nsd.unregisterService(listener) }
    }
}

/**
 * Finds hosts on the local network. Services are resolved one at a time,
 * because older Android versions refuse a second resolve while one is running.
 * Use it from the main thread; callbacks arrive there too.
 */
class MonitorFinder(context: Context, private val onChange: (List<FoundMonitor>) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var lock: WifiManager.MulticastLock? = null
    private var listener: NsdManager.DiscoveryListener? = null
    private val found = LinkedHashMap<String, FoundMonitor>()
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start() {
        if (listener != null) return
        lock = runCatching {
            wifi.createMulticastLock("cusemit-monitor").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                main.post {
                    queue.addLast(info)
                    resolveNext()
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                main.post { if (found.remove(info.serviceName) != null) publish() }
            }
        }
        listener = discovery
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery) }.onFailure { listener = null }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        queue.clear()
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    @Suppress("DEPRECATION") // The replacement needs API 34; this covers API 26 and up.
    private fun resolveNext() {
        if (resolving || listener == null) return
        val next = queue.removeFirstOrNull() ?: return
        resolving = true
        fun done(add: FoundMonitor?) = main.post {
            resolving = false
            if (add != null && listener != null) {
                found[add.name] = add
                publish()
            }
            resolveNext()
        }
        runCatching {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    done(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
                    val host = (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress
                    val id = info.attributes[ID_ATTRIBUTE]?.let { String(it) }
                    done(if (host != null && id != null) FoundMonitor(id, info.serviceName, host, info.port) else null)
                }
            })
        }.onFailure { done(null) }
    }

    private fun publish() = onChange(found.values.toList())
}

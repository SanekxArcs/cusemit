package dev.od.cusemit.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** App-lifetime work that should outlive any one screen (key checks, sync). */
val AppScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

class HttpResult(val status: Int, val body: ByteArray) {
    val ok get() = status in 200..299
    val text get() = String(body, Charsets.UTF_8)
}

/**
 * One blocking request on the IO pool. Cancelling the caller disconnects the
 * socket, so an aborted voice command stops costing data straight away.
 */
suspend fun http(
    url: String,
    method: String = "GET",
    headers: Map<String, String> = emptyMap(),
    body: ByteArray? = null,
    timeoutMs: Int = 30_000,
): HttpResult = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    val watcher = launch {
        try {
            awaitCancellation()
        } finally {
            connection.disconnect()
        }
    }
    try {
        connection.requestMethod = method
        connection.connectTimeout = minOf(timeoutMs, 15_000)
        connection.readTimeout = timeoutMs
        connection.instanceFollowRedirects = true
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..399) connection.inputStream else connection.errorStream
        HttpResult(status, stream?.use { it.readBytes() } ?: ByteArray(0))
    } finally {
        watcher.cancel()
    }
}

/** The app's stand-in for `navigator.onLine`. */
object Connectivity {
    var online by mutableStateOf(true)
        private set

    fun init(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        fun read() {
            val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
            online = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        read()
        try {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = AppScope.launch { read() }.let {}
                override fun onLost(network: Network) = AppScope.launch { read() }.let {}
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    AppScope.launch { read() }.let {}
            })
        } catch (_: Exception) {
            // Without a callback the first reading stands; requests still report failures.
        }
    }
}

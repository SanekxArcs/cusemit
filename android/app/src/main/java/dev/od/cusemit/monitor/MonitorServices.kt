package dev.od.cusemit.monitor

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.od.cusemit.MainActivity
import dev.od.cusemit.R
import dev.od.cusemit.Toasts

private const val CHANNEL = "monitor"
private const val ACTION_STOP = "dev.od.cusemit.monitor.STOP"
private const val EXTRA_DEVICE = "device"

/**
 * What both ends share: a notification with a Stop button, and the processor
 * and Wi-Fi kept awake, so the monitor goes on with the screen off. Both start
 * from the visible app with a plain startService: startForegroundService would
 * crash the app if Android then refused the foreground.
 */
abstract class MonitorService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MonitorStore.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Baby monitor", NotificationManager.IMPORTANCE_LOW),
        )
    }

    protected fun notification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_monitor)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stop)
            .build()
    }

    /** False when Android refuses, e.g. because the app is no longer on screen. */
    protected fun goForeground(id: Int, notification: Notification, type: Int): Boolean = try {
        ServiceCompat.startForeground(this, id, notification, type)
        true
    } catch (failure: Exception) {
        Log.e("CusemitMonitor", "Foreground service refused", failure)
        false
    }

    @SuppressLint("WakelockTimeout") // Held for as long as the person leaves the monitor on.
    protected fun stayAwake() {
        if (wake != null) return
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cusemit:monitor").apply { acquire() }
        @Suppress("DEPRECATION") // Its replacement only works while the screen is on.
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "cusemit:monitor").apply { acquire() }
    }

    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        wifi?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}

/** Runs [MonitorHost] on the device in the baby's room. */
class MonitorHostService : MonitorService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            MonitorStore.updateHosting(false)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
            if (hasCamera(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
        if (!goForeground(41, notification("Baby monitor is on", "Paired phones on this Wi-Fi can listen and watch."), type)) {
            MonitorHost.fail("Android did not let the baby monitor start. Turn it off and on again.")
            stopSelf()
            return START_NOT_STICKY
        }
        stayAwake()
        MonitorHost.start(this)
        // Android would not give a restarted service the microphone; the app starts it when opened.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        MonitorHost.stop()
        super.onDestroy()
    }

    companion object {
        fun canRun(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Only while the app is on screen: Android gives the microphone to no service started otherwise. */
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, MonitorHostService::class.java)) }
                .onFailure { MonitorHost.fail("Android did not let the baby monitor start. Turn it off and on again.") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorHostService::class.java))
        }
    }
}

/** Runs [MonitorViewer] on the parent's phone. */
class MonitorViewService : MonitorService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val target = intent?.getStringExtra(EXTRA_DEVICE)?.let { id -> MonitorStore.devices.firstOrNull { it.fingerprint == id } }
        if (intent?.action == ACTION_STOP || target == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground(42, notification("Baby monitor", "Connecting to ${target.name}…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)) {
            Toasts.error("Android did not let the baby monitor start. Try again.")
            stopSelf()
            return START_NOT_STICKY
        }
        stayAwake()
        MonitorViewer.onChange = {
            val text = when {
                MonitorViewer.phase == "denied" -> "The code was changed. Pair again."
                MonitorViewer.alarm || MonitorViewer.phase == "lost" -> "No sound from ${target.name}. Reconnecting…"
                MonitorViewer.phase == "live" -> "Listening to ${target.name}"
                else -> "Connecting to ${target.name}…"
            }
            // Without the notification permission this does nothing; the monitor itself goes on.
            getSystemService(NotificationManager::class.java).notify(42, notification("Baby monitor", text))
        }
        MonitorViewer.start(this, target)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        MonitorViewer.onChange = {}
        MonitorViewer.stop()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context, device: MonitorDevice) {
            runCatching {
                context.startService(Intent(context, MonitorViewService::class.java).putExtra(EXTRA_DEVICE, device.fingerprint))
            }.onFailure { Toasts.error("Android did not let the baby monitor start. Try again.") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorViewService::class.java))
        }
    }
}

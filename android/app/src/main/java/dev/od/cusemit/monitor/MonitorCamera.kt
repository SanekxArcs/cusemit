package dev.od.cusemit.monitor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

fun hasCamera(context: Context) =
    context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/** The camera as JPEG pictures, about ten a second. Main thread only; [onPicture] runs on its own thread. */
class MonitorCamera(
    private val context: Context,
    private val onPicture: (ByteArray) -> Unit,
    private val onFailure: () -> Unit,
) {
    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var owner: Owner? = null

    /** "front", "back" or null for off: what was asked for last. */
    private var wanted: String? = null
    private var lastPicture = 0L

    fun show(front: Boolean) {
        val side = if (front) "front" else "back"
        if (wanted == side) return
        wanted = side
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // Switched off or turned around while the camera was getting ready.
            if (wanted != side) return@addListener
            runCatching { bind(future.get(), front) }.onFailure {
                Log.e("CusemitMonitor", "Camera failed", it)
                hide()
                onFailure()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun hide() {
        wanted = null
        runCatching { provider?.unbindAll() }
        owner?.registry?.currentState = Lifecycle.State.DESTROYED
        owner = null
    }

    private fun bind(cameras: ProcessCameraProvider, front: Boolean) {
        provider = cameras
        cameras.unbindAll()
        owner?.registry?.currentState = Lifecycle.State.DESTROYED
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                ).build(),
            )
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image -> image.use(::compress) }
        val preferred = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val other = if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        val running = Owner().also { it.registry.currentState = Lifecycle.State.RESUMED }
        owner = running
        cameras.bindToLifecycle(running, if (cameras.hasCamera(preferred)) preferred else other, analysis)
    }

    private fun compress(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPicture < 90) return
        lastPicture = now
        var bitmap = image.toBitmap()
        val rotation = image.imageInfo.rotationDegrees
        if (rotation != 0) bitmap = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(rotation.toFloat()) }, true,
        )
        val jpeg = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 60, jpeg)
        onPicture(jpeg.toByteArray())
    }
}

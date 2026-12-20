package com.premraj.safeshake.photo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.premraj.safeshake.core.EmergencyLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * One photo per explicit SOS request. It never opens a UI, keeps a camera open while armed,
 * requests permission, or attempts to bypass Android's locked/background camera controls.
 *
 * [capture]'s prepared flag MUST mean that the user enabled emergency photos and that the
 * camera foreground-service type was successfully started from the visible app. CAMERA
 * permission by itself (also used by the flashlight) is not consent to take photographs.
 */
class EmergencyPhotoController(context: Context) {
    private val app = context.applicationContext
    private val active = AtomicReference<Attempt?>(null)
    private val closed = AtomicBoolean(false)

    suspend fun capture(
        prepared: Boolean,
        location: EmergencyLocation?,
        address: String? = null,
    ): PhotoCaptureResult {
        if (closed.get()) return PhotoCaptureResult(message = "Emergency camera has stopped. Re-arm from the app.")
        if (!prepared) return PhotoCaptureResult(message = "Photo unavailable. Enable SOS photos and camera permission, then re-arm from the open app.")
        if (!cameraGranted()) return PhotoCaptureResult(message = "Camera permission was removed. Call and location sharing continue.")
        val attempt = Attempt()
        if (!active.compareAndSet(null, attempt)) return PhotoCaptureResult(message = "An SOS photo is already being captured.")
        if (closed.get()) attempt.cancel()
        var savedId: String? = null
        var completed = false
        try {
            val photo = withTimeoutOrNull(PhotoPolicy.CAPTURE_TIMEOUT_MS) {
                attempt.check()
                val frame = acquireJpeg(attempt)
                attempt.check()
                val stamped = withContext(Dispatchers.Default) {
                    ensureActive()
                    attempt.check()
                    GpsPhotoStamp.stamp(frame.jpeg, location, address, frame.capturedAt)
                }
                coroutineContext.ensureActive()
                attempt.check()
                val metadata = EmergencyPhoto(UUID.randomUUID().toString(), frame.capturedAt, stamped.size,
                    PhotoStampText.summary(location, address, frame.capturedAt), location?.latitude, location?.longitude)
                withContext(Dispatchers.IO) {
                    ensureActive()
                    attempt.check()
                    savedId = metadata.id
                    PhotoVault(app).save(metadata, stamped)
                    ensureActive()
                    attempt.check()
                }
                metadata
            } ?: return PhotoCaptureResult(message = "Camera did not respond within 12 seconds. Call and location sharing continue.")
            if (!attempt.complete()) throw PhotoUnavailable("SOS photo capture was cancelled.")
            completed = true
            return PhotoCaptureResult(photo, "SOS photo saved privately on this phone.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unavailable: PhotoUnavailable) {
            return PhotoCaptureResult(message = unavailable.message ?: "SOS photo is unavailable. Call and location sharing continue.")
        } catch (_: SecurityException) {
            return PhotoCaptureResult(message = "Android blocked camera access. Check permission and camera privacy, then re-arm from the app.")
        } catch (_: Exception) {
            return PhotoCaptureResult(message = "Photo could not be saved. Check camera availability and free storage. Call and location sharing continue.")
        } finally {
            attempt.camera.getAndSet(null)?.cancel()
            if (!completed) savedId?.let { id ->
                withContext(NonCancellable + Dispatchers.IO) { runCatching { PhotoVault(app).delete(id) } }
            }
            active.compareAndSet(attempt, null)
        }
    }

    /** Cancels just this photo request. A later SOS can use the controller again. */
    fun cancel() { active.get()?.cancel() }

    /** Prevents future captures and closes any current native camera resources. */
    fun close() { closed.set(true); cancel() }

    private fun cameraGranted(): Boolean = ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private suspend fun acquireJpeg(attempt: Attempt): CapturedJpeg = suspendCancellableCoroutine { continuation ->
        val camera = SingleCapture(app) { result ->
            if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
        }
        attempt.camera.set(camera)
        continuation.invokeOnCancellation { camera.cancel() }
        if (attempt.cancelled.get()) camera.cancel() else camera.start()
    }

    private class Attempt {
        val camera = AtomicReference<SingleCapture?>(null)
        val cancelled = AtomicBoolean(false)
        private var completed = false
        fun cancel() {
            val shouldCancel = synchronized(this) {
                if (completed) false else { cancelled.set(true); true }
            }
            if (shouldCancel) camera.get()?.cancel()
        }
        fun check() { if (cancelled.get()) throw PhotoUnavailable("SOS photo capture was cancelled.") }
        fun complete(): Boolean = synchronized(this) {
            if (cancelled.get()) false else { completed = true; true }
        }
    }

    private data class CapturedJpeg(val jpeg: ByteArray, val capturedAt: Long)
    private class PhotoUnavailable(message: String) : Exception(message)

    /** Native session lifetime is limited to a single request; no plaintext disk temp. */
    private class SingleCapture(
        private val context: Context,
        private val deliver: (Result<CapturedJpeg>) -> Unit,
    ) {
        private val stopped = AtomicBoolean(false)
        private val finished = AtomicBoolean(false)
        private val thread = HandlerThread("SafeShakePhoto").apply { start() }
        private val handler = Handler(thread.looper)
        // This looper outlives a cancelled request. A late onOpened must still close its device.
        private val deviceHandler = Handler(Looper.getMainLooper())
        private var camera: CameraDevice? = null
        private var session: CameraCaptureSession? = null
        private var jpegReader: ImageReader? = null
        private var previewReader: ImageReader? = null
        private var characteristics: CameraCharacteristics? = null
        private var captureStarted = false
        private var capturedAt = 0L
        private var previewStarted = 0L
        private var previewFrames = 0
        private val takePhoto = Runnable { shoot() }

        fun start() { handler.post { open() } }
        fun cancel() {
            stopped.set(true)
            handler.post { finish(Result.failure(PhotoUnavailable("SOS photo capture was cancelled."))) }
        }

        @SuppressLint("MissingPermission") // Checked before capture, rechecked here; revocation is caught.
        private fun open() {
            if (stopped.get()) { finish(Result.failure(PhotoUnavailable("SOS photo capture was cancelled."))); return }
            try {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    throw PhotoUnavailable("Camera permission was removed. Call and location sharing continue.")
                }
                val manager = context.getSystemService(CameraManager::class.java)
                    ?: throw PhotoUnavailable("This phone has no available camera service.")
                val cameraId = manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                } ?: throw PhotoUnavailable("This phone has no available rear camera. Call and location sharing continue.")
                val info = manager.getCameraCharacteristics(cameraId)
                characteristics = info
                val outputs = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?: throw PhotoUnavailable("Camera image output is unavailable.")
                val jpegSize = chooseJpegSize(outputs.getOutputSizes(ImageFormat.JPEG).orEmpty())
                    ?: throw PhotoUnavailable("The rear camera cannot capture a JPEG photo.")
                val previewSize = choosePreviewSize(outputs.getOutputSizes(ImageFormat.YUV_420_888).orEmpty(), jpegSize)
                    ?: throw PhotoUnavailable("The rear camera preview is unavailable.")
                jpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).also { reader ->
                    reader.setOnImageAvailableListener({ source -> readJpeg(source) }, handler)
                }
                previewReader = ImageReader.newInstance(previewSize.width, previewSize.height, ImageFormat.YUV_420_888, 2).also { reader ->
                    reader.setOnImageAvailableListener({ source ->
                        runCatching { source.acquireLatestImage()?.close() }
                    }, handler)
                }
                manager.openCamera(cameraId, deviceState, deviceHandler)
            } catch (error: Exception) {
                finish(Result.failure(friendlyError(error)))
            }
        }

        private val deviceState = object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                if (stopped.get()) { device.close(); return }
                if (!handler.post {
                    if (stopped.get()) device.close()
                    else {
                        camera = device
                        configure(device)
                    }
                }) device.close()
            }
            override fun onDisconnected(device: CameraDevice) {
                device.close()
                handler.post { finish(Result.failure(PhotoUnavailable("Camera disconnected. Call and location sharing continue."))) }
            }
            override fun onError(device: CameraDevice, error: Int) {
                device.close()
                val message = when (error) {
                    ERROR_CAMERA_IN_USE, ERROR_MAX_CAMERAS_IN_USE -> "Camera is busy with another app or the phone call. Call and location sharing continue."
                    ERROR_CAMERA_DISABLED -> "Android or camera privacy controls blocked the photo. Re-arm after enabling camera access."
                    else -> "Camera was interrupted. Call and location sharing continue."
                }
                handler.post { finish(Result.failure(PhotoUnavailable(message))) }
            }
        }

        @Suppress("DEPRECATION")
        private fun configure(device: CameraDevice) {
            try {
                val surfaces = listOf(requireNotNull(previewReader).surface, requireNotNull(jpegReader).surface)
                device.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configured: CameraCaptureSession) {
                        if (stopped.get()) { configured.close(); return }
                        session = configured
                        try {
                            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(requireNotNull(previewReader).surface)
                                autoExposureAndFocus(this)
                            }
                            previewStarted = SystemClock.elapsedRealtime()
                            configured.setRepeatingRequest(request.build(), object : CameraCaptureSession.CaptureCallback() {
                                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                                    previewFrames++
                                    if (previewFrames >= 3 && SystemClock.elapsedRealtime() - previewStarted >= 250) shoot()
                                }
                            }, handler)
                            handler.postDelayed(takePhoto, 450)
                        } catch (error: Exception) { finish(Result.failure(friendlyError(error))) }
                    }
                    override fun onConfigureFailed(failed: CameraCaptureSession) {
                        failed.close()
                        finish(Result.failure(PhotoUnavailable("Camera could not prepare a photo. Call and location sharing continue.")))
                    }
                }, handler)
            } catch (error: Exception) { finish(Result.failure(friendlyError(error))) }
        }

        private fun shoot() {
            if (stopped.get() || captureStarted) return
            val device = camera ?: return
            val configured = session ?: return
            captureStarted = true
            handler.removeCallbacks(takePhoto)
            try {
                val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(requireNotNull(jpegReader).surface)
                    autoExposureAndFocus(this)
                    set(CaptureRequest.JPEG_QUALITY, 92.toByte())
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                }
                capturedAt = System.currentTimeMillis()
                configured.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                        finish(Result.failure(PhotoUnavailable("Camera could not take the photo. Call and location sharing continue.")))
                    }
                }, handler)
            } catch (error: Exception) { finish(Result.failure(friendlyError(error))) }
        }

        private fun autoExposureAndFocus(builder: CaptureRequest.Builder) {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            val modes = characteristics?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            val focus = when {
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in modes -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                CaptureRequest.CONTROL_AF_MODE_AUTO in modes -> CaptureRequest.CONTROL_AF_MODE_AUTO
                else -> CaptureRequest.CONTROL_AF_MODE_OFF
            }
            builder.set(CaptureRequest.CONTROL_AF_MODE, focus)
        }

        @Suppress("DEPRECATION")
        private fun jpegOrientation(): Int {
            val sensor = characteristics?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            val rotation = context.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation ?: Surface.ROTATION_0
            val degrees = when (rotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
            return (sensor - degrees + 360) % 360
        }

        private fun readJpeg(reader: ImageReader) {
            try {
                val image = reader.acquireLatestImage() ?: return
                val bytes = try {
                    if (stopped.get()) return
                    val buffer = image.planes.first().buffer
                    require(buffer.remaining() in 1..PhotoPolicy.MAX_RAW_JPEG_BYTES)
                    ByteArray(buffer.remaining()).also { buffer.get(it) }
                } finally { image.close() }
                finish(Result.success(CapturedJpeg(bytes, capturedAt.takeIf { it > 0 } ?: System.currentTimeMillis())))
            } catch (error: Exception) {
                if (!stopped.get()) finish(Result.failure(friendlyError(error)))
            }
        }

        private fun finish(result: Result<CapturedJpeg>) {
            if (!finished.compareAndSet(false, true)) return
            stopped.set(true)
            handler.removeCallbacks(takePhoto)
            runCatching { session?.stopRepeating() }
            runCatching { session?.abortCaptures() }
            runCatching { session?.close() }
            session = null
            runCatching { camera?.close() }
            camera = null
            runCatching { jpegReader?.setOnImageAvailableListener(null, null) }
            runCatching { jpegReader?.close() }
            jpegReader = null
            runCatching { previewReader?.setOnImageAvailableListener(null, null) }
            runCatching { previewReader?.close() }
            previewReader = null
            try { deliver(result) } finally { thread.quitSafely() }
        }

        private fun friendlyError(error: Exception): Exception = when (error) {
            is PhotoUnavailable -> error
            is SecurityException -> PhotoUnavailable("Camera permission or Android background access blocked the photo. Re-arm from the open app.")
            is CameraAccessException -> when (error.reason) {
                CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> PhotoUnavailable("Camera is busy with another app or the phone call. Call and location sharing continue.")
                CameraAccessException.CAMERA_DISABLED -> PhotoUnavailable("Android or camera privacy controls blocked the photo. Re-arm after enabling camera access.")
                else -> PhotoUnavailable("Camera is unavailable. Call and location sharing continue.")
            }
            else -> PhotoUnavailable("Camera could not take the photo. Call and location sharing continue.")
        }

        private fun chooseJpegSize(sizes: Array<out Size>): Size? = sizes
            .filter { it.width <= 1920 && it.height <= 1920 }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.minByOrNull { it.width.toLong() * it.height }

        private fun choosePreviewSize(sizes: Array<out Size>, jpeg: Size): Size? {
            val candidates = sizes.filter { it.width <= 640 && it.height <= 640 }.ifEmpty { sizes.toList() }
            val ratio = jpeg.width.toDouble() / jpeg.height
            return candidates.minWithOrNull(compareBy<Size> { abs(it.width.toDouble() / it.height - ratio) }
                .thenBy { it.width.toLong() * it.height })
        }
    }
}

package com.premraj.safeshake.core

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper

class FlashlightController(private val context: Context, observeState: Boolean = false) {
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    @Volatile private var torchEnabled = false
    @Volatile private var torchAvailable = true
    @Volatile private var selectedCamera: String? = null
    private val cameraId: String? get() = selectedCamera ?: findBestTorchCamera()?.also { selectedCamera = it }
    // Torch callbacks describe the shared hardware, including lights switched on by other apps.
    @Volatile private var switchedOnHere = false
    private var observing = false
    private val callback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id == cameraId) {
                torchEnabled = enabled
                torchAvailable = true
                if (!enabled) switchedOnHere = false
            }
        }
        override fun onTorchModeUnavailable(id: String) {
            if (id == cameraId) { torchEnabled = false; torchAvailable = false; switchedOnHere = false }
        }
    }

    init {
        if (observeState) observing = runCatching {
            cameraManager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
            true
        }.getOrDefault(false)
    }

    fun isAvailable(): Boolean = cameraId != null

    fun toggle(): Result<Boolean> {
        return setEnabled(!torchEnabled)
    }

    fun setEnabled(enabled: Boolean): Result<Boolean> {
        if (!PermissionCoordinator.cameraGranted(context)) return Result.failure(SecurityException("Camera permission is needed for the flashlight."))
        val id = cameraId ?: return Result.failure(IllegalStateException("No flashlight is available on this device."))
        if (enabled && !torchAvailable) return Result.failure(IllegalStateException("The flashlight is in use."))
        return try {
            cameraManager.setTorchMode(id, enabled)
            switchedOnHere = enabled
            torchEnabled = enabled
            Result.success(enabled)
        } catch (exception: CameraAccessException) {
            selectedCamera = null
            Result.failure(exception)
        } catch (exception: IllegalArgumentException) {
            Result.failure(exception)
        } catch (exception: SecurityException) {
            Result.failure(exception)
        }
    }

    fun turnOff() {
        if (switchedOnHere && torchEnabled) setEnabled(false)
    }

    fun close() {
        turnOff()
        if (observing) runCatching { cameraManager.unregisterTorchCallback(callback) }
        observing = false
    }

    private fun findBestTorchCamera(): String? {
        var fallback: String? = null
        return runCatching {
            cameraManager.cameraIdList.forEach { id ->
                val characteristics = cameraManager.getCameraCharacteristics(id)
                if (characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) return@forEach
                if (fallback == null) fallback = id
                if (characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                    return@runCatching id
                }
            }
            fallback
        }.getOrNull()
    }
}

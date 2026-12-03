package dev.gestures.xperia

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper

/** Torch via CameraManager.setTorchMode: needs no camera permission and never opens the camera. */
class Torch(c: Context) {
    private val cm = c.getSystemService(CameraManager::class.java)
    private val id: String? = try {
        cm.cameraIdList.firstOrNull { cid ->
            val ch = cm.getCameraCharacteristics(cid)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    } catch (e: Exception) {
        Diag.log("torch: no camera ($e)")
        null
    }

    @Volatile
    var on = false
        private set

    private val cb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == id) on = enabled
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == id) on = false
        }
    }

    init {
        cm.registerTorchCallback(cb, Handler(Looper.getMainLooper()))
    }

    fun toggle(): Boolean {
        val cid = id ?: return false
        return try {
            cm.setTorchMode(cid, !on)
            true
        } catch (e: Exception) {
            Diag.log("torch: error ${e.message}")
            false
        }
    }

    fun release() = cm.unregisterTorchCallback(cb)
}

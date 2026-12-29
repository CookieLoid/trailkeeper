package app.trailkeeper.power

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread

/**
 * A two-second look with the front camera, just before the screen would dim. The camera chip only
 * reports whether there is a face. Pictures are thrown away unread and nothing is stored.
 */
class FaceCheck(private val ctx: Context) {
    private val thread by lazy { HandlerThread("face").apply { start() } }
    private val h by lazy { Handler(thread.looper) }
    private var finish: ((Boolean) -> Unit)? = null

    private fun frontCamera(cm: CameraManager): String? = cm.cameraIdList.firstOrNull {
        val c = cm.getCameraCharacteristics(it)
        c[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT &&
            c[CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES]?.any { m -> m != 0 } == true
    }
    fun supported() = runCatching { frontCamera(ctx.getSystemService(CameraManager::class.java)) != null }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    fun check(done: (Boolean) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { done(false); return }
        h.post {
            var camera: CameraDevice? = null; var reader: ImageReader? = null; var ended = false
            val end = { seen: Boolean ->
                if (!ended) { ended = true; finish = null; runCatching { camera?.close() }; runCatching { reader?.close() }; done(seen) }
            }
            finish = end
            h.postDelayed({ end(false) }, 2500)
            try {
                val cm = ctx.getSystemService(CameraManager::class.java)
                val id = frontCamera(cm) ?: return@post end(false)
                val ch = cm.getCameraCharacteristics(id)
                val size = ch[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!.getOutputSizes(ImageFormat.YUV_420_888)
                    .filter { it.width >= 320 }.minBy { it.width * it.height }
                val mode = ch[CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES]!!.filter { it != 0 }.min()
                val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).also { reader = it }
                r.setOnImageAvailableListener({ runCatching { it.acquireLatestImage()?.close() } }, h)
                cm.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(d: CameraDevice) {
                        camera = d; if (ended) { d.close(); return }
                        runCatching {
                            @Suppress("DEPRECATION")
                            d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) {
                                    runCatching {
                                        val q = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                            addTarget(r.surface); set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, mode)
                                        }
                                        s.setRepeatingRequest(q.build(), object : CameraCaptureSession.CaptureCallback() {
                                            override fun onCaptureCompleted(s: CameraCaptureSession, q: CaptureRequest, res: TotalCaptureResult) {
                                                if (res[CaptureResult.STATISTICS_FACES]?.isNotEmpty() == true) end(true)
                                            }
                                        }, h)
                                    }.onFailure { end(false) }
                                }
                                override fun onConfigureFailed(s: CameraCaptureSession) = end(false)
                            }, h)
                        }.onFailure { end(false) }
                    }
                    override fun onDisconnected(d: CameraDevice) { d.close(); end(false) }
                    override fun onError(d: CameraDevice, e: Int) { d.close(); end(false) }
                }, h)
            } catch (e: Exception) { end(false) }
        }
    }
    fun cancel() { finish?.let { f -> h.post { f(false) } } }
}

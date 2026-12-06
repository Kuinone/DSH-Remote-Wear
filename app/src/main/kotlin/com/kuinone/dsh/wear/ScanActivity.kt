package com.kuinone.dsh.wear

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Minimal QR scanner: the camera preview feeds NV21 frames straight into ZXing. No camera library
 * dependency, which matters on Wear OS 2 where CameraX support is thin.
 */
class ScanActivity : Activity(), SurfaceHolder.Callback, Camera.PreviewCallback {

    companion object {
        const val EXTRA_RESULT = "com.kuinone.dsh.wear.SCAN_RESULT"
        private const val REQUEST_CAMERA = 41
    }

    private var camera: Camera? = null
    private var surface: SurfaceView? = null
    private var hint: TextView? = null
    private var reader: MultiFormatReader? = null
    private var previewWidth = 0
    private var previewHeight = 0
    private var busy = false
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        val view = SurfaceView(this)
        view.holder.addCallback(this)
        root.addView(view)
        surface = view

        val label = TextView(this)
        label.text = "对准配对二维码"
        label.setTextColor(Color.WHITE)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        label.gravity = Gravity.CENTER
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        )
        params.bottomMargin = (32 * resources.displayMetrics.density).toInt()
        root.addView(label, params)
        hint = label
        setContentView(root)

        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            hint?.text = "没有相机权限"
        }
    }

    private fun openCamera(): Camera? {
        if (camera != null) return camera
        val candidate = runCatching { Camera.open() }.getOrElse {
            val count = runCatching { Camera.getNumberOfCameras() }.getOrDefault(0)
            (0 until count).firstNotNullOfOrNull { id -> runCatching { Camera.open(id) }.getOrNull() }
        } ?: return null
        candidate.setDisplayOrientation(0)
        val parameters = candidate.parameters
        val size = parameters.supportedPreviewSizes
            .filter { it.width <= 1280 }
            .minByOrNull { kotlin.math.abs(it.width - 720) }
            ?: parameters.supportedPreviewSizes.firstOrNull()
        if (size != null) {
            parameters.setPreviewSize(size.width, size.height)
            previewWidth = size.width
            previewHeight = size.height
        }
        parameters.previewFormat = android.graphics.ImageFormat.NV21
        parameters.focusMode = parameters.supportedFocusModes.firstOrNull {
            it == Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
        } ?: parameters.focusMode
        candidate.parameters = parameters
        candidate.setPreviewCallbackWithBuffer(this)
        camera = candidate
        return candidate
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val cam = openCamera() ?: run {
            hint?.text = "这台设备没有可用的摄像头"
            return
        }
        runCatching {
            cam.setPreviewDisplay(holder)
            cam.startPreview()
            val bufferSize = previewWidth * previewHeight * 3 / 2
            if (bufferSize > 0) cam.addCallbackBuffer(ByteArray(bufferSize))
        }.onFailure {
            hint?.text = "摄像头启动失败：${it.message}"
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = releaseCamera()

    override fun onPreviewFrame(data: ByteArray?, cam: Camera?) {
        if (data == null || cam == null) return
        if (finished || busy) {
            cam.addCallbackBuffer(data)
            return
        }
        busy = true
        try {
            val source = PlanarYUVLuminanceSource(data, previewWidth, previewHeight, 0, 0, previewWidth, previewHeight, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = reader ?: MultiFormatReader().apply {
                setHints(
                    mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                        DecodeHintType.TRY_HARDER to true,
                        DecodeHintType.CHARACTER_SET to "UTF-8",
                    ),
                )
            }.also { reader = it }
            val result = runCatching { reader.decodeWithState(bitmap) }.getOrNull()
            if (result != null) {
                finished = true
                setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, result.text))
                releaseCamera()
                finish()
                return
            }
        } finally {
            busy = false
            cam.addCallbackBuffer(data)
        }
    }

    private fun releaseCamera() {
        val cam = camera ?: return
        camera = null
        runCatching { cam.setPreviewCallbackWithBuffer(null) }
        runCatching { cam.stopPreview() }
        runCatching { cam.release() }
    }

    override fun onPause() {
        super.onPause()
        releaseCamera()
    }

    override fun onResume() {
        super.onResume()
        surface?.holder?.let { if (it.surface != null) surfaceCreated(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseCamera()
    }
}

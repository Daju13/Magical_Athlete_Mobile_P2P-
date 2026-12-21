package com.magicalathlete.p2p.ar

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.util.Range
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Camera2 capability report used to qualify devices for the independent AR backend.
 * It deliberately does not start a camera stream; it only reads public characteristics.
 */
class CameraDiagnosticsActivity : Activity() {

    private lateinit var reportView: TextView
    private var reportText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render("Lendo características Camera2…")
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            collectReport()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_PERMISSION_REQUEST
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                collectReport()
            } else {
                render("Permissão da câmera negada. Ela é necessária para consultar as características Camera2.")
            }
        }
    }

    private fun collectReport() {
        reportText = buildString {
            appendLine("MAGICAL ATHLETE - CAMERA2 DIAGNOSTICS")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
            appendLine()

            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            manager.cameraIdList.forEach { cameraId ->
                appendLine("========== CAMERA ID $cameraId ==========")
                try {
                    val c = manager.getCameraCharacteristics(cameraId)
                    val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                        CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                        CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                        CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                        else -> "UNKNOWN"
                    }
                    appendLine("Facing: $facing")
                    appendLine("Hardware level: ${c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)?.let(::hardwareLevel)}")
                    appendLine("Sensor orientation: ${c.get(CameraCharacteristics.SENSOR_ORIENTATION)} degrees")
                    appendLine("Active array: ${c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)}")
                    appendLine("Pixel array: ${c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)}")
                    appendLine("Physical sensor size: ${c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)} mm")
                    appendLine("Focal lengths: ${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.contentToString()}")
                    appendLine("Apertures: ${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.contentToString()}")
                    appendLine("AF modes: ${c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contentToString()}")
                    appendLine("AE modes: ${c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.contentToString()}")
                    appendLine("AE compensation range: ${c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)}")
                    appendLine("Flash available: ${c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)}")
                    appendLine("Optical stabilization: ${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contentToString()}")
                    appendLine("Video stabilization: ${c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.contentToString()}")
                    appendLine("Capabilities: ${c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contentToString()}")
                    appendLine("FPS ranges: ${c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.joinToString()}")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        appendLine("Intrinsic calibration: ${c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.contentToString() ?: "NOT_REPORTED"}")
                        appendLine("Lens distortion: ${c.get(CameraCharacteristics.LENS_DISTORTION)?.contentToString() ?: "NOT_REPORTED"}")
                    } else {
                        appendLine("Intrinsic calibration: API below 28")
                        appendLine("Lens distortion: API below 28")
                    }

                    val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    appendLine("YUV_420_888 output sizes:")
                    appendLine(map?.getOutputSizes(ImageFormat.YUV_420_888)?.joinToString { "${it.width}x${it.height}" } ?: "NOT_REPORTED")
                    appendLine("PRIVATE output sizes (preview candidates):")
                    appendLine(map?.getOutputSizes(SurfaceTexture::class.java)?.joinToString { "${it.width}x${it.height}" } ?: "NOT_REPORTED")
                    appendLine("JPEG output sizes:")
                    appendLine(map?.getOutputSizes(ImageFormat.JPEG)?.joinToString { "${it.width}x${it.height}" } ?: "NOT_REPORTED")
                } catch (error: Exception) {
                    appendLine("ERROR reading camera: ${error.javaClass.simpleName}: ${error.message}")
                }
                appendLine()
            }
            appendLine("Notes:")
            appendLine("- Characteristics are device-reported metadata, not a calibration validation.")
            appendLine("- Stream sizes listed individually are not proof that every combination can run concurrently.")
            appendLine("- A physical checkerboard calibration may still be required if intrinsics/distortion are absent or unreliable.")
        }
        render(reportText)
    }

    private fun hardwareLevel(level: Int): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "UNKNOWN($level)"
    }

    private fun render(message: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(0xFF080E1C.toInt())
        }
        val title = TextView(this).apply {
            text = "DIAGNÓSTICO CAMERA2"
            textSize = 20f
            setTextColor(0xFFFFD166.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(title)
        reportView = TextView(this).apply {
            text = message
            textSize = 12f
            setTextColor(0xFFE5E7EB.toInt())
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, dp(12))
        }
        val scroll = ScrollView(this).apply { addView(reportView) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(this).apply {
            text = "COMPARTILHAR RELATÓRIO"
            setOnClickListener {
                if (reportText.isNotBlank()) {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Magical Athlete Camera2 diagnostics")
                        putExtra(Intent.EXTRA_TEXT, reportText)
                    }, "Enviar relatório"))
                }
            }
        })
        root.addView(Button(this).apply {
            text = "VOLTAR"
            setOnClickListener { finish() }
        })
        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CAMERA_PERMISSION_REQUEST = 4102
    }
}

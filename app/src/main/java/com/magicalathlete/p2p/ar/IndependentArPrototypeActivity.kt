package com.magicalathlete.p2p.ar

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * First independent-AR milestone:
 * CameraX live preview + continuous QR fiducial recognition.
 *
 * This Activity deliberately does not create an ARCore Session or use Sceneform.
 * Pose estimation and the independent 3D renderer are subsequent milestones,
 * after validating image orientation, marker geometry and camera calibration.
 */
class IndependentArPrototypeActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var statusView: TextView
    private lateinit var analysisExecutor: ExecutorService
    private lateinit var barcodeScanner: BarcodeScanner
    private val processingFrame = AtomicBoolean(false)
    private var cameraProvider: ProcessCameraProvider? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else statusView.text = "Permissão da câmera negada. O protótipo não pode iniciar."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        analysisExecutor = Executors.newSingleThreadExecutor()
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        barcodeScanner = BarcodeScanning.getClient(options)
        createLayout()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun createLayout() {
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        statusView = TextView(this).apply {
            text = "Iniciando câmera traseira…"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setBackgroundColor(0xCC080E1C.toInt())
        }

        val root = FrameLayout(this)
        root.addView(
            previewView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(statusView)
            addView(android.widget.Button(this@IndependentArPrototypeActivity).apply {
                text = "VOLTAR"
                setOnClickListener { finish() }
            })
        }
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        setContentView(root)
    }

    private fun startCamera() {
        statusView.text = "Solicitando câmera traseira…"
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    analyzeFrame(imageProxy)
                }
                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
                statusView.text =
                    "Câmera ativa. Procure o marcador QR MAGICAL-ATHLETE-AR-TABLE:V1."
            } catch (error: Exception) {
                statusView.text =
                    "Não foi possível iniciar a câmera: ${error.javaClass.simpleName}: ${error.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrame(imageProxy: androidx.camera.core.ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null || !processingFrame.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        barcodeScanner.process(input)
            .addOnSuccessListener(analysisExecutor) { barcodes ->
                val marker = barcodes.firstOrNull {
                    it.rawValue == AR_MARKER_PAYLOAD && it.cornerPoints?.size == 4
                }
                if (marker != null) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            statusView.text =
                                "MARCADOR RECONHECIDO\nQR válido: 4 cantos detectados.\nPróxima etapa: estimativa de pose e tabuleiro 3D."
                        }
                    }
                }
            }
            .addOnFailureListener(analysisExecutor) { error ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        statusView.text = "Falha na análise: ${error.localizedMessage}"
                    }
                }
            }
            .addOnCompleteListener(analysisExecutor) {
                processingFrame.set(false)
                imageProxy.close()
            }
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        if (::barcodeScanner.isInitialized) barcodeScanner.close()
        if (::analysisExecutor.isInitialized) analysisExecutor.shutdown()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val AR_MARKER_PAYLOAD = "MAGICAL-ATHLETE-AR-TABLE:V1"
    }
}

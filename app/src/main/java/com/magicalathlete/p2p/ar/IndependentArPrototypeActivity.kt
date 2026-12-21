package com.magicalathlete.p2p.ar

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import org.opencv.android.OpenCVLoader
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3
import org.opencv.core.Size
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Independent marker-pose diagnostic.
 *
 * CameraX supplies frames, ML Kit locates the four QR corners and OpenCV estimates
 * the marker pose. No ARCore Session or Sceneform renderer is used here.
 *
 * Calibration values are the POCO X6 Pro rear-camera Camera2 values supplied
 * during device diagnostics. The active-array crop is estimated from the stream
 * aspect ratio; this must be validated against the physical device before using
 * the pose as an authoritative world transform.
 */
class IndependentArPrototypeActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var statusView: TextView
    private lateinit var axisOverlay: AxisOverlayView
    private lateinit var analysisExecutor: ExecutorService
    private lateinit var barcodeScanner: BarcodeScanner
    private val processingFrame = AtomicBoolean(false)
    private var cameraProvider: ProcessCameraProvider? = null
    private var lastPoseText = "Aguardando marcador QR…"
    private var openCvReady = false
    // Analyzer is single-threaded, so this state needs no additional lock.
    private var previousQuaternion: DoubleArray? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else statusView.text = "Permissão da câmera negada. O protótipo não pode iniciar."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        analysisExecutor = Executors.newSingleThreadExecutor()
        openCvReady = OpenCVLoader.initLocal()
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        barcodeScanner = BarcodeScanning.getClient(options)
        createLayout()

        if (!openCvReady) {
            statusView.text = "Falha ao inicializar OpenCV. Verifique o pacote nativo."
            return
        }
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
        axisOverlay = AxisOverlayView(this)
        statusView = TextView(this).apply {
            text = "Inicializando OpenCV e câmera…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xCC080E1C.toInt())
        }

        val root = FrameLayout(this)
        root.addView(previewView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(axisOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(statusView)
            addView(android.widget.Button(this@IndependentArPrototypeActivity).apply {
                text = "VOLTAR"
                setOnClickListener { finish() }
            })
        }
        root.addView(overlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        ))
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
                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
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
                statusView.text = "Câmera ativa. Aponte para o QR de 15 cm."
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
        val rotation = imageProxy.imageInfo.rotationDegrees
        val rawWidth = imageProxy.width
        val rawHeight = imageProxy.height
        val input = InputImage.fromMediaImage(mediaImage, rotation)
        barcodeScanner.process(input)
            .addOnSuccessListener(analysisExecutor) { barcodes ->
                val marker = barcodes.firstOrNull {
                    it.rawValue == AR_MARKER_PAYLOAD && it.cornerPoints?.size == 4
                }
                if (marker != null) {
                    val corners = marker.cornerPoints!!
                    val pose = estimatePose(
                        corners.map { Point(it.x.toDouble(), it.y.toDouble()) },
                        rawWidth,
                        rawHeight,
                        rotation
                    )
                    if (pose != null) {
                        val rotatedSize = if (rotation == 90 || rotation == 270) {
                            android.util.Size(rawHeight, rawWidth)
                        } else {
                            android.util.Size(rawWidth, rawHeight)
                        }
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                axisOverlay.updatePose(
                                    pose.axisPoints,
                                    rotatedSize.width,
                                    rotatedSize.height
                                )
                                statusView.text = pose.diagnostic
                            }
                        }
                    } else {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                statusView.text =
                                    "QR detectado, mas a pose não convergiu. Ajuste distância e inclinação."
                                axisOverlay.clearPose()
                            }
                        }
                    }
                } else {
                    previousQuaternion = null
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            statusView.text = "Procurando QR MAGICAL-ATHLETE-AR-TABLE:V1…"
                            axisOverlay.clearPose()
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

    private data class PoseResult(
        val axisPoints: List<Point>,
        val diagnostic: String
    )

    private fun estimatePose(
        detectedCorners: List<Point>,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int
    ): PoseResult? {
        val imagePoints = MatOfPoint2f(*detectedCorners.toTypedArray())
        val objectPoints = MatOfPoint3f(
            Point3(-MARKER_SIZE_METERS / 2.0, MARKER_SIZE_METERS / 2.0, 0.0),
            Point3(MARKER_SIZE_METERS / 2.0, MARKER_SIZE_METERS / 2.0, 0.0),
            Point3(MARKER_SIZE_METERS / 2.0, -MARKER_SIZE_METERS / 2.0, 0.0),
            Point3(-MARKER_SIZE_METERS / 2.0, -MARKER_SIZE_METERS / 2.0, 0.0)
        )
        val cameraMatrix = createCameraMatrix(rawWidth, rawHeight, rotationDegrees)
        val distortion = MatOfDouble(0.001, 0.0, 0.0, 0.0, 0.0)
        val rvec = Mat()
        val tvec = Mat()

        return try {
            val solved = Calib3d.solvePnP(
                objectPoints,
                imagePoints,
                cameraMatrix,
                distortion,
                rvec,
                tvec,
                false,
                Calib3d.SOLVEPNP_IPPE_SQUARE
            )
            if (!solved) return null

            val projectedCorners = MatOfPoint2f()
            Calib3d.projectPoints(
                objectPoints, rvec, tvec, cameraMatrix, distortion, projectedCorners
            )
            val observed = imagePoints.toArray()
            val projected = projectedCorners.toArray()
            val squaredError = observed.indices.sumOf { index ->
                val dx = observed[index].x - projected[index].x
                val dy = observed[index].y - projected[index].y
                dx * dx + dy * dy
            }
            val reprojectionError = sqrt(squaredError / observed.size)

            val axisObjectPoints = MatOfPoint3f(
                Point3(0.0, 0.0, 0.0),
                Point3(AXIS_LENGTH_METERS, 0.0, 0.0),
                Point3(0.0, AXIS_LENGTH_METERS, 0.0),
                Point3(0.0, 0.0, AXIS_LENGTH_METERS)
            )
            val projectedAxes = MatOfPoint2f()
            Calib3d.projectPoints(
                axisObjectPoints, rvec, tvec, cameraMatrix, distortion, projectedAxes
            )
            val axisPoints = projectedAxes.toList()
            val tx = tvec.get(0, 0)[0]
            val ty = tvec.get(1, 0)[0]
            val tz = tvec.get(2, 0)[0]
            val distance = sqrt(tx * tx + ty * ty + tz * tz)

            val rotationMatrix = Mat()
            Calib3d.Rodrigues(rvec, rotationMatrix)
            val r = Array(3) { row ->
                DoubleArray(3) { col -> rotationMatrix.get(row, col)[0] }
            }
            val c0 = doubleArrayOf(r[0][0], r[1][0], r[2][0])
            val c1 = doubleArrayOf(r[0][1], r[1][1], r[2][1])
            val c2 = doubleArrayOf(r[0][2], r[1][2], r[2][2])
            fun dot(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] }
            val orthogonalityError = max(
                max(kotlin.math.abs(dot(c0, c0) - 1.0), kotlin.math.abs(dot(c1, c1) - 1.0)),
                max(kotlin.math.abs(dot(c2, c2) - 1.0),
                    max(kotlin.math.abs(dot(c0, c1)), max(kotlin.math.abs(dot(c0, c2)), kotlin.math.abs(dot(c1, c2)))))
            )
            val determinant =
                r[0][0] * (r[1][1] * r[2][2] - r[1][2] * r[2][1]) -
                r[0][1] * (r[1][0] * r[2][2] - r[1][2] * r[2][0]) +
                r[0][2] * (r[1][0] * r[2][1] - r[1][1] * r[2][0])
            val r00 = r[0][0]
            val r10 = r[1][0]
            val r20 = r[2][0]
            val r21 = r[2][1]
            val r22 = r[2][2]
            val yaw = Math.toDegrees(kotlin.math.atan2(r10, r00))
            val pitch = Math.toDegrees(kotlin.math.atan2(-r20, sqrt(r21 * r21 + r22 * r22)))
            val roll = Math.toDegrees(kotlin.math.atan2(r21, r22))
            val quaternion = rotationMatrixToQuaternion(r)
            val previous = previousQuaternion
            val rotationStep = if (previous == null) Double.NaN else {
                val qDot = kotlin.math.abs(quaternion.indices.sumOf { quaternion[it] * previous[it] })
                    .coerceIn(0.0, 1.0)
                Math.toDegrees(2.0 * kotlin.math.acos(qDot))
            }
            previousQuaternion = quaternion

            val xDx = axisPoints[1].x - axisPoints[0].x
            val xDy = axisPoints[1].y - axisPoints[0].y
            val yDx = axisPoints[2].x - axisPoints[0].x
            val yDy = axisPoints[2].y - axisPoints[0].y
            val zDx = axisPoints[3].x - axisPoints[0].x
            val zDy = axisPoints[3].y - axisPoints[0].y
            val cross2d = xDx * yDy - xDy * yDx
            val rotationQuality = if (
                kotlin.math.abs(determinant - 1.0) < 0.02 && orthogonalityError < 0.02
            ) "R OK" else "R SUSPEITA"
            val continuity = if (rotationStep.isNaN()) "Δrot inicial" else
                String.format(java.util.Locale.US, "Δrot %.1f°/frame", rotationStep)
            val diagnostic = String.format(
                java.util.Locale.US,
                "POSE 6DOF | distância %.2f m\nX %.3f Y %.3f Z %.3f m | Z+ %s\nYaw %.1f° Pitch %.1f° Roll %.1f°\nReproj %.2f px | det(R) %.3f | ortho %.4f\n%s | %s | X×Y %s\nTela X(%.0f,%.0f) Y(%.0f,%.0f) Z(%.0f,%.0f) px",
                distance, tx, ty, tz, if (tz > 0.0) "sim" else "NÃO",
                yaw, pitch, roll, reprojectionError, determinant, orthogonalityError,
                rotationQuality, continuity, if (cross2d >= 0.0) "+" else "−",
                xDx, xDy, yDx, yDy, zDx, zDy
            )
            PoseResult(axisPoints, diagnostic).also {
                rotationMatrix.release()
                projectedAxes.release()
                axisObjectPoints.release()
                projectedCorners.release()
            }
        } catch (_: Exception) {
            null
        } finally {
            imagePoints.release()
            objectPoints.release()
            cameraMatrix.release()
            distortion.release()
            rvec.release()
            tvec.release()
        }
    }

    private fun rotationMatrixToQuaternion(r: Array<DoubleArray>): DoubleArray {
        val trace = r[0][0] + r[1][1] + r[2][2]
        val q = DoubleArray(4)
        if (trace > 0.0) {
            val scale = sqrt(trace + 1.0) * 2.0
            q[3] = 0.25 * scale
            q[0] = (r[2][1] - r[1][2]) / scale
            q[1] = (r[0][2] - r[2][0]) / scale
            q[2] = (r[1][0] - r[0][1]) / scale
        } else if (r[0][0] > r[1][1] && r[0][0] > r[2][2]) {
            val scale = sqrt(1.0 + r[0][0] - r[1][1] - r[2][2]) * 2.0
            q[3] = (r[2][1] - r[1][2]) / scale
            q[0] = 0.25 * scale
            q[1] = (r[0][1] + r[1][0]) / scale
            q[2] = (r[0][2] + r[2][0]) / scale
        } else if (r[1][1] > r[2][2]) {
            val scale = sqrt(1.0 + r[1][1] - r[0][0] - r[2][2]) * 2.0
            q[3] = (r[0][2] - r[2][0]) / scale
            q[0] = (r[0][1] + r[1][0]) / scale
            q[1] = 0.25 * scale
            q[2] = (r[1][2] + r[2][1]) / scale
        } else {
            val scale = sqrt(1.0 + r[2][2] - r[0][0] - r[1][1]) * 2.0
            q[3] = (r[1][0] - r[0][1]) / scale
            q[0] = (r[0][2] + r[2][0]) / scale
            q[1] = (r[1][2] + r[2][1]) / scale
            q[2] = 0.25 * scale
        }
        val norm = sqrt(q.sumOf { it * it }).coerceAtLeast(1e-12)
        return DoubleArray(4) { q[it] / norm }
    }

    /**
     * Scales the supplied native Camera2 intrinsics from the 4624x3472 active
     * array into the actual analysis stream, estimating a centered sensor crop.
     * Then rotates K into ML Kit's upright image coordinate system.
     */
    private fun createCameraMatrix(
        frameWidth: Int,
        frameHeight: Int,
        rotationDegrees: Int
    ): Mat {
        val activeWidth = 4624.0
        val activeHeight = 3472.0
        val frameAspect = frameWidth.toDouble() / frameHeight.toDouble()
        val activeAspect = activeWidth / activeHeight
        var cropLeft = 0.0
        var cropTop = 0.0
        var cropWidth = activeWidth
        var cropHeight = activeHeight
        if (frameAspect > activeAspect) {
            cropHeight = activeWidth / frameAspect
            cropTop = (activeHeight - cropHeight) / 2.0
        } else {
            cropWidth = activeHeight * frameAspect
            cropLeft = (activeWidth - cropWidth) / 2.0
        }
        val scaleX = frameWidth / cropWidth
        val scaleY = frameHeight / cropHeight
        val fx = 3356.5574 * scaleX
        val fy = 3356.5576 * scaleY
        val cx = (2312.0 - cropLeft) * scaleX
        val cy = (1736.0 - cropTop) * scaleY

        val values = when (rotationDegrees) {
            90 -> doubleArrayOf(fy, 0.0, frameHeight - cy, 0.0, fx, cx, 0.0, 0.0, 1.0)
            180 -> doubleArrayOf(fx, 0.0, frameWidth - cx, 0.0, fy, frameHeight - cy, 0.0, 0.0, 1.0)
            270 -> doubleArrayOf(fy, 0.0, cy, 0.0, fx, frameWidth - cx, 0.0, 0.0, 1.0)
            else -> doubleArrayOf(fx, 0.0, cx, 0.0, fy, cy, 0.0, 0.0, 1.0)
        }
        return Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *values) }
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        if (::barcodeScanner.isInitialized) barcodeScanner.close()
        previousQuaternion = null
        if (::analysisExecutor.isInitialized) analysisExecutor.shutdown()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private inner class AxisOverlayView(context: android.content.Context) : View(context) {
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private var points: List<Point>? = null
        private var sourceWidth = 0
        private var sourceHeight = 0

        fun updatePose(projected: List<Point>, width: Int, height: Int) {
            points = projected
            sourceWidth = width
            sourceHeight = height
            invalidate()
        }

        fun clearPose() {
            points = null
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val p = points ?: return
            if (p.size != 4 || sourceWidth == 0 || sourceHeight == 0) return
            // PreviewView uses FILL_CENTER, so apply the same center-crop mapping.
            val scale = max(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
            val offsetX = (width - sourceWidth * scale) / 2f
            val offsetY = (height - sourceHeight * scale) / 2f
            fun sx(point: Point) = offsetX + point.x.toFloat() * scale
            fun sy(point: Point) = offsetY + point.y.toFloat() * scale

            axisPaint.color = Color.WHITE
            canvas.drawCircle(sx(p[0]), sy(p[0]), dp(5).toFloat(), axisPaint)
            axisPaint.color = Color.RED
            canvas.drawLine(sx(p[0]), sy(p[0]), sx(p[1]), sy(p[1]), axisPaint)
            axisPaint.color = Color.GREEN
            canvas.drawLine(sx(p[0]), sy(p[0]), sx(p[2]), sy(p[2]), axisPaint)
            axisPaint.color = Color.BLUE
            canvas.drawLine(sx(p[0]), sy(p[0]), sx(p[3]), sy(p[3]), axisPaint)
        }
    }

    companion object {
        private const val AR_MARKER_PAYLOAD = "MAGICAL-ATHLETE-AR-TABLE:V1"
        private const val MARKER_SIZE_METERS = 0.15
        private const val AXIS_LENGTH_METERS = 0.05
    }
}

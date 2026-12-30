package com.magicalathlete.p2p.ar

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.Path
import android.os.Bundle
import android.os.SystemClock
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import com.magicalathlete.p2p.audio.GameAudioManager
import com.magicalathlete.p2p.ui.MagicalAthleteP2PTheme
import com.magicalathlete.p2p.ui.RaceTableScreen
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import com.caverock.androidsvg.SVG
import org.opencv.android.OpenCVLoader
import org.openftc.apriltag.AprilTagDetectorJNI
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
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Independent marker-pose diagnostic.
 *
 * CameraX supplies frames, OpenFTC AprilTag locates the marker and OpenCV estimates
 * its pose. No ARCore Session or Sceneform renderer is used here.
 *
 * Calibration values are the POCO X6 Pro rear-camera Camera2 values supplied
 * during device diagnostics. The active-array crop is estimated from the stream
 * aspect ratio; this must be validated against the physical device before using
 * the pose as an authoritative world transform.
 */
class IndependentArPrototypeActivity : ComponentActivity() {

    private var isDiceTestMode = false
    private var testDiceResultShown = false

    private lateinit var previewView: PreviewView
    private lateinit var statusView: TextView
    private lateinit var trackingView: TextView
    private lateinit var axisOverlay: AxisOverlayView
    private lateinit var diceRoiOverlay: DiceRoiOverlayView
    @Volatile private var diceRoiPercent = 50
    private lateinit var openGlBoardView: OpenGlBoardView
    private lateinit var arAudioManager: GameAudioManager
    private lateinit var analysisExecutor: ExecutorService
    private val processingFrame = AtomicBoolean(false)
    private val pendingPoseUi = AtomicReference<PendingPoseUi?>(null)
    private val poseUiDispatchPending = AtomicBoolean(false)
    @Volatile private var lastStatusUpdateAtMs = 0L
    private var uiDispatchCount = 0
    private lateinit var sensorManager: SensorManager
    private var gyroSensor: Sensor? = null
    private var gyroRegistered = false
    private var lastGyroTimestampNs = 0L
    private var gyroSamples = 0
    private var gyroIntegratedDegrees = 0.0
    private var gyroMaxGapMs = 0.0
    private var lastAnalyzerFrameNs = 0L
    private var frameIntervalCount = 0
    private var frameIntervalTotalMs = 0.0
    private var frameIntervalMaxMs = 0.0
    private var analysisDurationCount = 0
    private var analysisDurationTotalMs = 0.0
    private var analysisDurationMaxMs = 0.0
    private var validPoseCount = 0
    private var rejectedPoseCount = 0
    private var poseSolveDurationTotalMs = 0.0
    private var poseSolveDurationMaxMs = 0.0
    private var uiDispatchLatencyTotalMs = 0.0
    private var uiDispatchLatencyMaxMs = 0.0
    private var renderLatencyCount = 0
    private var renderLatencyTotalMs = 0.0
    private var renderLatencyMaxMs = 0.0
    private val gyroListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
            val previous = lastGyroTimestampNs
            val timestamp = event.timestamp
            if (previous > 0L && timestamp > previous && rotationTestActive) {
                val deltaNs = timestamp - previous
                val deltaMs = deltaNs / 1_000_000.0
                synchronized(rotationTestLock) {
                    gyroSamples++
                    gyroMaxGapMs = max(gyroMaxGapMs, deltaMs)
                    if (deltaMs <= MAX_GYRO_INTEGRATION_GAP_MS) {
                        val x = event.values[0].toDouble()
                        val y = event.values[1].toDouble()
                        val z = event.values[2].toDouble()
                        gyroIntegratedDegrees += Math.toDegrees(
                            sqrt(x*x + y*y + z*z) * deltaNs / 1_000_000_000.0
                        )
                    }
                }
            }
            lastGyroTimestampNs = timestamp
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private var cameraProvider: ProcessCameraProvider? = null
    private var lastPoseText = "Aguardando AprilTag 36h11 ID 0…"
    private val physicalDiceRecognizer = PhysicalDiceRecognizer()
    private var lastDiceScanRequestId = -1L
    private var stableDiceValue: Int? = null
    private var stableDiceFrames = 0
    private var stableDiceCenterX = 0.0
    private var stableDiceCenterY = 0.0
    private var stableDiceSize = 0.0
    private var lastDiceStatusAtMs = 0L
    private var openCvReady = false
    private var aprilTagDetectorPtr = 0L
    // Analyzer is single-threaded, so this state needs no additional lock.
    private var previousQuaternion: DoubleArray? = null
    // AprilTag corner identity/order is deterministic; conversion to IPPE_SQUARE
    // order is handled explicitly by ArPoseTransform, without temporal reordering.
    // Last trusted OpenCV extrinsics seed ITERATIVE PnP through planar edge-on views.
    private var previousRvec: Mat? = null
    private var previousTvec: Mat? = null
    // Keep temporal pose history across short QR detector interruptions.
    private var trackingLossStartedAtMs: Long? = null
    // Prevents repeatedly resetting the IPPE branch during one recovery episode.
    private var poseReferenceResetForRecovery = false
    @Volatile private var lastPoseRejectionReason: String? = null
    @Volatile private var rotationTestActive = false
    @Volatile private var rotationTestShowingSummary = false
    private val rotationTestLock = Any()
    private var rotationTestSamples = 0
    private var rotationTestLostFrames = 0
    private var rotationTestAccumulatedDegrees = 0.0
    private var rotationTestNetOrbitDegrees = 0.0
    private var rotationTestRejectedOrbitIntervals = 0
    private var rotationTestLargePoseJumps = 0
    private var rotationTestMaxStepDegrees = 0.0
    private var rotationTestLastOrbitAzimuth: Double? = null
    private var rotationTestOrbitSamples = 0
    private var rotationTestMinReprojection = Double.POSITIVE_INFINITY
    private var rotationTestMaxReprojection = 0.0
    private var rotationTestCrossSignChanges = 0
    private var rotationTestPreviousCrossSign = 0
    private var rotationTestLastQuaternion: DoubleArray? = null
    private var translationSamples = 0
    private var translationSumX = 0.0
    private var translationSumY = 0.0
    private var translationSumZ = 0.0
    private var translationSumSqX = 0.0
    private var translationSumSqY = 0.0
    private var translationSumSqZ = 0.0
    private var translationFirst: DoubleArray? = null
    private var translationLast: DoubleArray? = null
    private var translationMaxOffsetMeters = 0.0
    private var diagnosticFrameWidth = 0
    private var diagnosticFrameHeight = 0
    private var diagnosticRotationDegrees = 0
    private var diagnosticCropRect = "não disponível"
    private var diagnosticRowStride = 0
    private var diagnosticPixelStride = 0

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else statusView.text = "Permissão da câmera negada. O protótipo não pode iniciar."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isDiceTestMode = intent.getBooleanExtra(EXTRA_AR_DICE_TEST_MODE, false)
        if (isDiceTestMode) {
            ArRaceSession.setDiceInputMode(DiceInputMode.PHYSICAL)
            ArRaceSession.requestPhysicalDiceScan()
        }
        analysisExecutor = Executors.newSingleThreadExecutor()
        arAudioManager = GameAudioManager(this)
        openCvReady = OpenCVLoader.initLocal()
        if (openCvReady) {
            aprilTagDetectorPtr = AprilTagDetectorJNI.createApriltagDetector(
                AprilTagDetectorJNI.TagFamily.TAG_36h11.string,
                2.0f,
                2
            )
        }
        createLayout()
        // Consume the 2D screen's live render projection. The AR Activity only
        // maps positions to GLB SPACE nodes; movement and ACK ownership stay in 2D.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ArRaceSession.snapshot.collect { snapshot ->
                    openGlBoardView.updateRunners(
                        ArRaceStateBridge.placements(
                            snapshot.publicState.players,
                            snapshot.animatedPositions
                        )
                    )
                }
            }
        }
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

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

    private fun createBoardTexture(): Bitmap? {
        return try {
            val svg = SVG.getFromAsset(assets, "BoardMagical.svg")
            val bitmapWidth = 1200
            val bitmapHeight = (bitmapWidth * 566.0 / 1852.0).toInt().coerceAtLeast(1)
            svg.setDocumentWidth(bitmapWidth.toFloat())
            svg.setDocumentHeight(bitmapHeight.toFloat())
            Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888).also {
                svg.renderToCanvas(Canvas(it))
            }
        } catch (_: Exception) {
            null
        }
    }
    private fun createLayout() {
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        openGlBoardView = OpenGlBoardView(this)
        axisOverlay = AxisOverlayView(this, null)
        diceRoiOverlay = DiceRoiOverlayView(this)
        statusView = TextView(this).apply {
            text = "Inicializando OpenCV e câmera…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xCC080E1C.toInt())
        }

        trackingView = TextView(this).apply {            text = "Aguardando pose válida…"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setBackgroundColor(0xAA080E1C.toInt())
        }

        val root = FrameLayout(this)
        root.addView(previewView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(openGlBoardView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        if (isDiceTestMode) {
            root.addView(diceRoiOverlay, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            val roiControl = TextView(this).apply {
                text = "ROI 50%"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setBackgroundColor(0xCC080E1C.toInt())
                setOnClickListener { showDiceRoiAdjustment() }
                tag = "dice_roi_control"
            }
            root.addView(roiControl, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { topMargin = dp(16); marginEnd = dp(16) })
            diceRoiOverlay.setRoiPercent(diceRoiPercent)
        }
        // Reuse the exact 2D race UI as a transparent HUD over the camera/GLB.
        // Its board Canvas is disabled in AR mode; the right player panel and
        // turn controls remain identical to the standard race screen.
        val raceHud = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setContent {
                MagicalAthleteP2PTheme {
                    val snapshot by ArRaceSession.snapshot.collectAsState()
                    // AR is used only while a race is actively running.
                    // Keep the final movement visible until its authoritative animation
                    // event is cleared, then return to MainActivity for partial results,
                    // next-runner selection, or the final championship podium.
                    LaunchedEffect(
                        snapshot.playerState.phase,
                        snapshot.animationEvent?.seqId,
                        snapshot.publicState.players.size
                    ) {
                        if (
                            snapshot.publicState.players.isNotEmpty() &&
                            snapshot.playerState.phase != "RACING" &&
                            snapshot.animationEvent == null
                        ) {
                            finish()
                        }
                    }
                    when {
                        snapshot.playerState.phase == "RACING" || snapshot.animationEvent != null -> {
                            RaceTableScreen(
                                playerState = snapshot.playerState,
                                publicState = snapshot.publicState,
                                animationEvent = snapshot.animationEvent,
                                onAnimationFinished = {},
                                onRollDice = { reroll, doubleRocket, jogLegs ->
                                    ArRaceSession.dispatch(
                                        ArRaceAction.RollDice(reroll, doubleRocket, jogLegs)
                                    )
                                },
                                onPromptChoice = { choiceId ->
                                    ArRaceSession.dispatch(ArRaceAction.PromptChoice(choiceId))
                                },
                                audioManager = arAudioManager,
                                arMode = true,
                                externalAnimatedPositions = snapshot.animatedPositions,
                                isHost = snapshot.isHost
                            )
                        }
                    }
                }
            }
        }
        root.addView(raceHud, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (::openGlBoardView.isInitialized) openGlBoardView.onResume()
        val sensor = gyroSensor
        if (sensor != null && !gyroRegistered) {
            gyroRegistered = sensorManager.registerListener(gyroListener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        if (::openGlBoardView.isInitialized) openGlBoardView.onPause()
        if (gyroRegistered) {
            sensorManager.unregisterListener(gyroListener)
            gyroRegistered = false
        }
        lastGyroTimestampNs = 0L
        super.onPause()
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
                            android.util.Size(960, 540),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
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
                statusView.text = "OpenGL ES 3: carregando tabuleiro GLB original…"
            } catch (error: Exception) {
                statusView.text =
                    "Não foi possível iniciar a câmera: ${error.javaClass.simpleName}: ${error.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(imageProxy: androidx.camera.core.ImageProxy) {
        val frameStartNs = SystemClock.elapsedRealtimeNanos()
        val previousFrameNs = lastAnalyzerFrameNs
        if (previousFrameNs > 0L && frameStartNs > previousFrameNs && rotationTestActive) {
            val intervalMs = (frameStartNs - previousFrameNs) / 1_000_000.0
            synchronized(rotationTestLock) {
                frameIntervalCount++
                frameIntervalTotalMs += intervalMs
                frameIntervalMaxMs = max(frameIntervalMaxMs, intervalMs)
            }
        }
        lastAnalyzerFrameNs = frameStartNs
        if (!processingFrame.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val rawWidth = imageProxy.width
        val rawHeight = imageProxy.height
        val crop = imageProxy.cropRect
        if (rotationTestActive) synchronized(rotationTestLock) {
            diagnosticFrameWidth = rawWidth
            diagnosticFrameHeight = rawHeight
            diagnosticRotationDegrees = rotation
            diagnosticCropRect = "${crop.left},${crop.top},${crop.right},${crop.bottom}"
            imageProxy.planes.firstOrNull()?.let { plane ->
                diagnosticRowStride = plane.rowStride
                diagnosticPixelStride = plane.pixelStride
            }
        }
        var gray: Mat? = null
        try {
            val plane = imageProxy.planes.firstOrNull()
                ?: throw IllegalStateException("Plano Y da câmera indisponível")
            val source = plane.buffer.duplicate()
            val base = source.position()
            val luminance = ByteArray(rawWidth * rawHeight)
            for (y in 0 until rawHeight) {
                val rowOffset = base + y * plane.rowStride
                for (x in 0 until rawWidth) {
                    luminance[y * rawWidth + x] = source.get(rowOffset + x * plane.pixelStride)
                }
            }

            val grayFrame = Mat(rawHeight, rawWidth, CvType.CV_8UC1)
            gray = grayFrame
            grayFrame.put(0, 0, luminance)
            processPhysicalDiceFrame(grayFrame)
            val detectorPtr = aprilTagDetectorPtr
            if (detectorPtr == 0L) throw IllegalStateException("Detector AprilTag 36h11 não inicializado")
            val intrinsics = createRawCameraIntrinsics(rawWidth, rawHeight)
            val detections = AprilTagDetectorJNI.runAprilTagDetectorSimple(
                detectorPtr, grayFrame, MARKER_SIZE_METERS,
                intrinsics[0], intrinsics[1], intrinsics[2], intrinsics[3]
            )
            val detection = detections.firstOrNull { it.id == APRILTAG_ID }
            val poseSolveStartNs = SystemClock.elapsedRealtimeNanos()
            val pose = if (detection != null && detection.corners.size == 4) {
                val rawCorners = detection.corners.map { Point(it.x, it.y) }
                val uprightCorners = rawCorners.map { point ->
                    when (rotation) {
                        90 -> Point(rawHeight - point.y, point.x)
                        180 -> Point(rawWidth - point.x, rawHeight - point.y)
                        270 -> Point(point.y, rawWidth - point.x)
                        else -> Point(point.x, point.y)
                    }
                }
                ArPoseTransform.aprilTagCornersToIppeSquareOrder(uprightCorners).let {
                    estimatePose(it, rawWidth, rawHeight, rotation)
                }
            } else null
            val poseSolveMs = (SystemClock.elapsedRealtimeNanos() - poseSolveStartNs) / 1_000_000.0

            synchronized(rotationTestLock) {
                if (rotationTestActive) {
                    if (pose != null) validPoseCount++ else rejectedPoseCount++
                    poseSolveDurationTotalMs += poseSolveMs
                    poseSolveDurationMaxMs = max(poseSolveDurationMaxMs, poseSolveMs)
                }
            }

            if (pose != null) {
                trackingLossStartedAtMs = null
                poseReferenceResetForRecovery = false
                lastPoseRejectionReason = null
                if (rotationTestActive) recordRotationTest(pose)
                val rotatedSize = if (rotation == 90 || rotation == 270) {
                    android.util.Size(rawHeight, rawWidth)
                } else {
                    android.util.Size(rawWidth, rawHeight)
                }
                dispatchPoseToUi(
                    PendingPoseUi(pose, rotatedSize.width, rotatedSize.height, frameStartNs)
                )
                val now = SystemClock.elapsedRealtime()
                if (!rotationTestShowingSummary && now - lastStatusUpdateAtMs >= STATUS_UPDATE_INTERVAL_MS) {
                    lastStatusUpdateAtMs = now
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && !rotationTestShowingSummary) {
                            trackingView.text = "APRILTAG ID $APRILTAG_ID | tracking estável"
                        }
                    }
                }
            } else {
                val now = SystemClock.elapsedRealtime()
                if (trackingLossStartedAtMs == null) trackingLossStartedAtMs = now
                val elapsed = now - (trackingLossStartedAtMs ?: now)
                if (rotationTestActive) synchronized(rotationTestLock) {
                    rotationTestLostFrames++
                }
                if (elapsed > TRACKING_REFERENCE_RESET_MS) {
                    previousQuaternion = null
                    previousRvec?.release()
                    previousRvec = null
                    previousTvec?.release()
                    previousTvec = null
                    poseReferenceResetForRecovery = true
                    synchronized(rotationTestLock) {
                        rotationTestLastQuaternion = null
                        rotationTestLastOrbitAzimuth = null
                    }
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && !rotationTestShowingSummary) {
                        val trackingLabel = when {
                            elapsed <= TRACKING_HOLD_MS -> "TRACKING | mantendo pose anterior"
                            elapsed <= TRACKING_HOLD_MS + TRACKING_FADE_MS -> "RECUPERAÇÃO | AprilTag ausente"
                            else -> "TRACKING LOST | procurando AprilTag ID $APRILTAG_ID"
                        }
                        trackingView.text = (if (rotationTestActive) "TESTE ATIVO: " else "") +
                            "AprilTag não detectada (${elapsed} ms).\n$trackingLabel"
                    }
                    axisOverlay.markTrackingLost()
                }
            }
        } catch (error: Exception) {
            lastPoseRejectionReason = "Falha no detector AprilTag: ${error.javaClass.simpleName}"
            runOnUiThread {
                if (!isFinishing && !isDestroyed && !rotationTestShowingSummary) {
                    trackingView.text = lastPoseRejectionReason ?: "Falha no detector AprilTag."
                }
            }
        } finally {
            gray?.release()
            if (rotationTestActive) {
                val durationMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000.0
                synchronized(rotationTestLock) {
                    analysisDurationCount++
                    analysisDurationTotalMs += durationMs
                    analysisDurationMaxMs = max(analysisDurationMaxMs, durationMs)
                }
            }
            processingFrame.set(false)
            imageProxy.close()
        }
    }

    /**
     * Uses the existing CameraX analyzer stream. A face is accepted only after
     * ten consecutive frames agree on value and nearly identical image bounds.
     */

    private fun showDiceRoiAdjustment() {
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }
        val valueLabel = TextView(this).apply {
            text = "Área central: ${diceRoiPercent}%"
            setTextColor(Color.WHITE)
            textSize = 14f
        }
        val slider = android.widget.SeekBar(this).apply {
            max = 13
            progress = ((diceRoiPercent - 25) / 5).coerceIn(0, 13)
        }
        content.addView(valueLabel)
        content.addView(slider)
        slider.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                valueLabel.text = "Área central: ${25 + progress * 5}%"
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
        })
        android.app.AlertDialog.Builder(this)
            .setTitle("Ajustar área de leitura")
            .setView(content)
            .setNegativeButton("CANCELAR", null)
            .setPositiveButton("APLICAR") { _, _ ->
                diceRoiPercent = 25 + slider.progress * 5
                diceRoiOverlay.setRoiPercent(diceRoiPercent)
                stableDiceValue = null
                stableDiceFrames = 0
                val root = diceRoiOverlay.parent as? FrameLayout
                val control = root?.let { parent ->
                    (0 until parent.childCount).map { parent.getChildAt(it) }
                        .firstOrNull { it.tag == "dice_roi_control" } as? TextView
                }
                control?.text = "ROI ${diceRoiPercent}%"
            }
            .show()
    }

    private fun processPhysicalDiceFrame(gray: Mat) {
        val scan = ArRaceSession.snapshot.value
        if (scan.diceInputMode != DiceInputMode.PHYSICAL ||
            !scan.physicalDiceScanRequested ||
            (!isDiceTestMode && (!scan.playerState.isMyTurn || scan.playerState.phase != "RACING")) ||
            (isDiceTestMode && testDiceResultShown)
        ) {
            stableDiceValue = null
            stableDiceFrames = 0
            return
        }
        if (scan.physicalDiceScanRequestId != lastDiceScanRequestId) {
            lastDiceScanRequestId = scan.physicalDiceScanRequestId
            stableDiceValue = null
            stableDiceFrames = 0
        }
        val roiPercent = if (isDiceTestMode) diceRoiPercent else 100
        val roiWidth = (gray.cols() * roiPercent / 100).coerceAtLeast(1)
        val roiHeight = (gray.rows() * roiPercent / 100).coerceAtLeast(1)
        val roiLeft = (gray.cols() - roiWidth) / 2
        val roiTop = (gray.rows() - roiHeight) / 2
        val roi = if (roiPercent < 100) gray.submat(org.opencv.core.Rect(roiLeft, roiTop, roiWidth, roiHeight)) else gray
        val localDetection = try { physicalDiceRecognizer.detect(roi) } finally {
            if (roi !== gray) roi.release()
        }
        val detection = localDetection?.copy(
            centerX = localDetection.centerX + roiLeft,
            centerY = localDetection.centerY + roiTop
        )
        val now = SystemClock.elapsedRealtime()
        if (detection == null) {
            stableDiceValue = null
            stableDiceFrames = 0
            if (now - lastDiceStatusAtMs >= 650L) {
                lastDiceStatusAtMs = now
                ArRaceSession.updatePhysicalDiceStatus("Procurando um dado branco com face e pontos visíveis…")
            }
            return
        }
        val centerDelta = kotlin.math.hypot(detection.centerX - stableDiceCenterX, detection.centerY - stableDiceCenterY)
        val sizeDelta = if (stableDiceSize > 0.0) kotlin.math.abs(detection.size - stableDiceSize) / stableDiceSize else 0.0
        val stable = stableDiceValue == detection.value && centerDelta <= 7.0 && sizeDelta <= 0.12 && detection.confidence >= 0.68
        if (stable) stableDiceFrames++ else {
            stableDiceValue = detection.value
            stableDiceFrames = 1
        }
        stableDiceCenterX = detection.centerX
        stableDiceCenterY = detection.centerY
        stableDiceSize = detection.size
        if (stableDiceFrames >= 10) {
            if (isDiceTestMode) {
                testDiceResultShown = true
                ArRaceSession.completePhysicalDiceTestScan(detection.value)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        android.app.AlertDialog.Builder(this)
                            .setTitle(detection.value.toString())
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            } else {
                ArRaceSession.submitPhysicalDiceResult(detection.value)
            }
            stableDiceValue = null
            stableDiceFrames = 0
        } else if (!isDiceTestMode && now - lastDiceStatusAtMs >= 650L) {
            lastDiceStatusAtMs = now
            ArRaceSession.updatePhysicalDiceStatus("Dado detectado: ${detection.value}. Aguardando estabilidade (${stableDiceFrames}/10)…")
        }
    }

    /**
     * Keeps only the newest camera pose and presents at most one pose per display
     * frame. Camera analysis never floods the main queue with stale UI callbacks.
     */
    private fun dispatchPoseToUi(update: PendingPoseUi) {
        pendingPoseUi.set(update)
        schedulePoseUiFrame()
    }

    private fun schedulePoseUiFrame() {
        if (!poseUiDispatchPending.compareAndSet(false, true)) return
        runOnUiThread {
            if (isFinishing || isDestroyed) {
                pendingPoseUi.set(null)
                poseUiDispatchPending.set(false)
                return@runOnUiThread
            }
            Choreographer.getInstance().postFrameCallback {
                // Take one snapshot only. Any newer pose is rendered on the next vsync.
                val latest = pendingPoseUi.getAndSet(null)
                poseUiDispatchPending.set(false)
                if (latest != null && !isFinishing && !isDestroyed) {
                    val latencyMs = (SystemClock.elapsedRealtimeNanos() - latest.frameStartNs) / 1_000_000.0
                    if (rotationTestActive) synchronized(rotationTestLock) {
                        uiDispatchCount++
                        uiDispatchLatencyTotalMs += latencyMs
                        uiDispatchLatencyMaxMs = max(uiDispatchLatencyMaxMs, latencyMs)
                    }
                    axisOverlay.updatePose(latest.pose.axisPoints, latest.pose.boardPoints, latest.width, latest.height, latest.frameStartNs)
                    openGlBoardView.updateCameraIntrinsics(latest.pose.fx, latest.pose.fy, latest.pose.cx, latest.pose.cy, latest.pose.cameraWidth, latest.pose.cameraHeight)
                    openGlBoardView.updatePose(
                        ArPoseTransform.toOpenGlModelMatrix(
                            latest.pose.quaternion,
                            latest.pose.translationX,
                            latest.pose.translationY,
                            latest.pose.translationZ
                        )
                    )
                    val now = SystemClock.elapsedRealtime()
                    if (!rotationTestShowingSummary && now - lastStatusUpdateAtMs >= STATUS_UPDATE_INTERVAL_MS) {
                        lastStatusUpdateAtMs = now
                        trackingView.text = if (rotationTestActive) "TRACKING OK | teste de rotação ativo" else "TRACKING OK | pose atualizada"
                    }
                }
                // If analysis produced a newer pose during this frame, schedule exactly
                // one callback for the next display refresh. Never spin on the UI thread.
                if (pendingPoseUi.get() != null) schedulePoseUiFrame()
            }
        }
    }

    private data class PendingPoseUi(val pose: PoseResult, val width: Int, val height: Int, val frameStartNs: Long)

    private data class PoseResult(
        val axisPoints: List<Point>,
        val boardPoints: List<Point>,
        val diagnostic: String,
        val quaternion: DoubleArray,
        val reprojectionError: Double,
        val translationX: Double,
        val translationY: Double,
        val translationZ: Double,
        val projectedCrossSign: Int,
        val orbitAzimuthDegrees: Double?,
        val fx: Float,
        val fy: Float,
        val cx: Float,
        val cy: Float,
        val cameraWidth: Int,
        val cameraHeight: Int
    )

    private fun resetRotationTest() {
        synchronized(rotationTestLock) {
            rotationTestSamples = 0
            rotationTestLostFrames = 0
            rotationTestAccumulatedDegrees = 0.0
            rotationTestNetOrbitDegrees = 0.0
            rotationTestRejectedOrbitIntervals = 0
            rotationTestLargePoseJumps = 0
            rotationTestMaxStepDegrees = 0.0
            rotationTestLastOrbitAzimuth = null
            rotationTestOrbitSamples = 0
            rotationTestMinReprojection = Double.POSITIVE_INFINITY
            rotationTestMaxReprojection = 0.0
            rotationTestCrossSignChanges = 0
            rotationTestPreviousCrossSign = 0
            rotationTestLastQuaternion = null
            translationSamples = 0
            translationSumX = 0.0
            translationSumY = 0.0
            translationSumZ = 0.0
            translationSumSqX = 0.0
            translationSumSqY = 0.0
            translationSumSqZ = 0.0
            translationFirst = null
            translationLast = null
            translationMaxOffsetMeters = 0.0
            diagnosticFrameWidth = 0
            diagnosticFrameHeight = 0
            diagnosticRotationDegrees = 0
            diagnosticCropRect = "não disponível"
            diagnosticRowStride = 0
            diagnosticPixelStride = 0
            gyroSamples = 0
            gyroIntegratedDegrees = 0.0
            gyroMaxGapMs = 0.0
            lastGyroTimestampNs = 0L
            lastAnalyzerFrameNs = 0L
            frameIntervalCount = 0
            frameIntervalTotalMs = 0.0
            frameIntervalMaxMs = 0.0
            analysisDurationCount = 0
            analysisDurationTotalMs = 0.0
            analysisDurationMaxMs = 0.0
            validPoseCount = 0
            rejectedPoseCount = 0
            poseSolveDurationTotalMs = 0.0
            poseSolveDurationMaxMs = 0.0
            uiDispatchLatencyTotalMs = 0.0
            uiDispatchLatencyMaxMs = 0.0
            renderLatencyCount = 0
            renderLatencyTotalMs = 0.0
            renderLatencyMaxMs = 0.0
            uiDispatchCount = 0
        }
    }

    private fun recordRotationTest(pose: PoseResult) {
        synchronized(rotationTestLock) {
            rotationTestSamples++
            val translation = doubleArrayOf(pose.translationX, pose.translationY, pose.translationZ)
            translationSamples++
            translationSumX += translation[0]
            translationSumY += translation[1]
            translationSumZ += translation[2]
            translationSumSqX += translation[0] * translation[0]
            translationSumSqY += translation[1] * translation[1]
            translationSumSqZ += translation[2] * translation[2]
            if (translationFirst == null) translationFirst = translation.copyOf()
            translationLast = translation.copyOf()
            translationFirst?.let { first ->
                val offset = sqrt(translation.indices.sumOf { i ->
                    val delta = translation[i] - first[i]
                    delta * delta
                })
                translationMaxOffsetMeters = max(translationMaxOffsetMeters, offset)
            }
            rotationTestMinReprojection = minOf(rotationTestMinReprojection, pose.reprojectionError)
            rotationTestMaxReprojection = maxOf(rotationTestMaxReprojection, pose.reprojectionError)
            val previous = rotationTestLastQuaternion
            if (previous != null) {
                val dot = kotlin.math.abs(
                    pose.quaternion.indices.sumOf { pose.quaternion[it] * previous[it] }
                ).coerceIn(0.0, 1.0)
                val orientationStep = Math.toDegrees(2.0 * kotlin.math.acos(dot))
                rotationTestMaxStepDegrees = max(rotationTestMaxStepDegrees, orientationStep)
                if (orientationStep > MAX_ACCEPTED_POSE_STEP_DEGREES) {
                    rotationTestLargePoseJumps++
                }
            }
            rotationTestLastQuaternion = pose.quaternion.copyOf()

            val currentAzimuth = pose.orbitAzimuthDegrees
            if (currentAzimuth != null && currentAzimuth.isFinite()) {
                val previousAzimuth = rotationTestLastOrbitAzimuth
                if (previousAzimuth != null) {
                    var delta = currentAzimuth - previousAzimuth
                    while (delta > 180.0) delta -= 360.0
                    while (delta < -180.0) delta += 360.0
                    if (kotlin.math.abs(delta) <= MAX_ORBIT_STEP_DEGREES) {
                        rotationTestNetOrbitDegrees += delta
                        rotationTestAccumulatedDegrees += kotlin.math.abs(delta)
                        rotationTestOrbitSamples++
                    } else {
                        rotationTestRejectedOrbitIntervals++
                    }
                }
                rotationTestLastOrbitAzimuth = currentAzimuth
            } else {
                rotationTestLastOrbitAzimuth = null
            }
            if (pose.projectedCrossSign != 0) {
                if (rotationTestPreviousCrossSign != 0 &&
                    pose.projectedCrossSign != rotationTestPreviousCrossSign
                ) rotationTestCrossSignChanges++
                rotationTestPreviousCrossSign = pose.projectedCrossSign
            }
        }
    }

    private fun rotationTestSummary(): String = synchronized(rotationTestLock) {
        if (rotationTestSamples == 0) return@synchronized "Teste sem amostras válidas. Mantenha a AprilTag visível."
        val meanX = if (translationSamples > 0) translationSumX / translationSamples else 0.0
        val meanY = if (translationSamples > 0) translationSumY / translationSamples else 0.0
        val meanZ = if (translationSamples > 0) translationSumZ / translationSamples else 0.0
        fun stdDev(sum: Double, sumSq: Double): Double = if (translationSamples > 1) {
            sqrt(((sumSq - sum * sum / translationSamples) / (translationSamples - 1)).coerceAtLeast(0.0))
        } else 0.0
        val first = translationFirst
        val last = translationLast
        val netDrift = if (first != null && last != null) sqrt(last.indices.sumOf { i ->
            val delta = last[i] - first[i]
            delta * delta
        }) else 0.0
        String.format(
            java.util.Locale.US,
            "RESULTADO DO TESTE\nAmostras: %d | AprilTag perdida: %d frames\nÓrbita líquida: %.1f° | percurso angular: %.1f°\nIntervalos válidos: %d | rejeitados: %d\nMaior salto 3D: %.2f° | saltos > %.0f°: %d\nErro reprojeção: mín %.2f / máx %.2f px\nTranslação média X/Y/Z: %.4f / %.4f / %.4f m\nDesvio padrão X/Y/Z: %.4f / %.4f / %.4f m\nDeriva início-fim: %.4f m | maior afastamento inicial: %.4f m\nInversões X×Y: %d\nFrame: %dx%d | rotação %d° | cropRect [%s] | strides %d/%d\nCâmera: intervalo médio/máx %.1f/%.1f ms | análise média/máx %.1f/%.1f ms\nGiroscópio: %d amostras | percurso integrado %.1f° | maior intervalo %.1f ms\nPoses válidas/rejeitadas: %d/%d | PnP médio/máx %.1f/%.1f ms\nFila UI média/máx %.1f/%.1f ms | render média/máx %.1f/%.1f ms\nIntrínsecos usam crop central estimado do active array; cropRect é o recorte do ImageProxy e não comprova o crop físico do sensor.",
            rotationTestSamples, rotationTestLostFrames, rotationTestNetOrbitDegrees,
            rotationTestAccumulatedDegrees, rotationTestOrbitSamples,
            rotationTestRejectedOrbitIntervals, rotationTestMaxStepDegrees,
            MAX_ACCEPTED_POSE_STEP_DEGREES, rotationTestLargePoseJumps,
            rotationTestMinReprojection, rotationTestMaxReprojection,
            meanX, meanY, meanZ,
            stdDev(translationSumX, translationSumSqX),
            stdDev(translationSumY, translationSumSqY),
            stdDev(translationSumZ, translationSumSqZ),
            netDrift, translationMaxOffsetMeters,
            rotationTestCrossSignChanges,
            diagnosticFrameWidth, diagnosticFrameHeight, diagnosticRotationDegrees,
            diagnosticCropRect, diagnosticRowStride, diagnosticPixelStride,
            if (frameIntervalCount > 0) frameIntervalTotalMs / frameIntervalCount else 0.0,
            frameIntervalMaxMs,
            if (analysisDurationCount > 0) analysisDurationTotalMs / analysisDurationCount else 0.0,
            analysisDurationMaxMs,
            gyroSamples, gyroIntegratedDegrees, gyroMaxGapMs,
            validPoseCount, rejectedPoseCount,
            if (validPoseCount + rejectedPoseCount > 0) poseSolveDurationTotalMs / (validPoseCount + rejectedPoseCount) else 0.0,
            poseSolveDurationMaxMs,
            if (uiDispatchCount > 0) uiDispatchLatencyTotalMs / uiDispatchCount else 0.0,
            uiDispatchLatencyMaxMs,
            if (renderLatencyCount > 0) renderLatencyTotalMs / renderLatencyCount else 0.0,
            renderLatencyMaxMs
        )
    }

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
        return try {
            val candidateRvecs = mutableListOf<Mat>()
            val candidateTvecs = mutableListOf<Mat>()
            val candidateCount = Calib3d.solvePnPGeneric(
                objectPoints,
                imagePoints,
                cameraMatrix,
                distortion,
                candidateRvecs,
                candidateTvecs,
                false,
                Calib3d.SOLVEPNP_IPPE_SQUARE
            )
            // Near a marker edge, planar IPPE can return two similarly plausible
            // poses. Refine from the last trusted extrinsics first so the solution
            // follows the physical trajectory instead of changing planar branches.
            val trustedRvec = previousRvec
            val trustedTvec = previousTvec
            if (trustedRvec != null && trustedTvec != null) {
                val iterativeRvec = trustedRvec.clone()
                val iterativeTvec = trustedTvec.clone()
                val refined = try {
                    Calib3d.solvePnP(
                        objectPoints, imagePoints, cameraMatrix, distortion,
                        iterativeRvec, iterativeTvec, true, Calib3d.SOLVEPNP_ITERATIVE
                    )
                } catch (_: Exception) { false }
                if (refined) {
                    candidateRvecs.add(0, iterativeRvec)
                    candidateTvecs.add(0, iterativeTvec)
                } else {
                    iterativeRvec.release()
                    iterativeTvec.release()
                }
            }
            if (candidateRvecs.isEmpty() || candidateTvecs.isEmpty()) {
                candidateRvecs.forEach { it.release() }
                candidateTvecs.forEach { it.release() }
                return null
            }

            data class Candidate(
                val rvec: Mat,
                val tvec: Mat,
                val rotation: Array<DoubleArray>,
                val quaternion: DoubleArray,
                val reprojection: Double,
                val positiveDepth: Boolean,
                val continuityDegrees: Double,
                val score: Double
            )

            val previous = previousQuaternion
            val candidates = candidateRvecs.indices.mapNotNull { index ->
                val rv = candidateRvecs[index]
                val tv = candidateTvecs.getOrNull(index) ?: return@mapNotNull null
                val projected = MatOfPoint2f()
                val rotationMat = Mat()
                try {
                    Calib3d.projectPoints(objectPoints, rv, tv, cameraMatrix, distortion, projected)
                    val observed = imagePoints.toArray()
                    val predicted = projected.toArray()
                    if (predicted.size != observed.size || predicted.isEmpty()) return@mapNotNull null
                    val squaredError = observed.indices.sumOf { pointIndex ->
                        val dx = observed[pointIndex].x - predicted[pointIndex].x
                        val dy = observed[pointIndex].y - predicted[pointIndex].y
                        dx * dx + dy * dy
                    }
                    val reprojection = sqrt(squaredError / observed.size)
                    Calib3d.Rodrigues(rv, rotationMat)
                    val rotation = Array(3) { row ->
                        DoubleArray(3) { col -> rotationMat.get(row, col)[0] }
                    }
                    val tx = tv.get(0, 0)[0]
                    val ty = tv.get(1, 0)[0]
                    val tz = tv.get(2, 0)[0]
                    val positiveDepth = objectPoints.toArray().all { point ->
                        val cameraZ = rotation[2][0] * point.x +
                            rotation[2][1] * point.y +
                            rotation[2][2] * point.z + tz
                        cameraZ > 0.0
                    }
                    val quaternion = rotationMatrixToQuaternion(rotation)
                    val continuity = if (previous == null) 0.0 else {
                        val qDot = kotlin.math.abs(
                            quaternion.indices.sumOf { quaternion[it] * previous[it] }
                        ).coerceIn(0.0, 1.0)
                        Math.toDegrees(2.0 * kotlin.math.acos(qDot))
                    }
                    // During continuous tracking, penalize pose flips strongly.
                    // Reprojection remains relevant, but should not trigger IPPE branch changes.
                    val score = reprojection + if (previous == null) 0.0 else
                        minOf(continuity, 120.0) * IPPE_CONTINUITY_WEIGHT
                    Candidate(rv, tv, rotation, quaternion, reprojection, positiveDepth, continuity, score)
                } catch (_: Exception) {
                    null
                } finally {
                    projected.release()
                    rotationMat.release()
                }
            }

            val validCandidates = candidates.filter { it.positiveDepth && it.reprojection.isFinite() }
            // Keep the same planar IPPE branch while motion is continuous.
            // Never switch planar IPPE branches merely because every candidate
            // violates temporal continuity. That fallback was the source of the
            // observed ~90 degree pose flips. Reject this frame and retain the
            // last trusted pose; tracking can resume on the next consistent frame.
            val continuityCandidates = if (previous == null) validCandidates else
                validCandidates.filter { it.continuityDegrees <= MAX_IPPE_CONTINUITY_DEGREES }
            val selected = continuityCandidates.minWithOrNull(
                compareBy<Candidate> { it.score }
                    .thenBy { it.reprojection }
            )
            if (selected == null) {
                candidateRvecs.forEach { it.release() }
                candidateTvecs.forEach { it.release() }
                lastPoseRejectionReason = if (validCandidates.isEmpty()) {
                    "Nenhuma solução IPPE com profundidade positiva."
                } else {
                    val smallestStep = validCandidates.minOf { it.continuityDegrees }
                    String.format(                        java.util.Locale.US,
                        "Pose rejeitada: salto mínimo %.1f° (limite %.1f°). Mantendo referência anterior.",
                        smallestStep, MAX_IPPE_CONTINUITY_DEGREES
                    )
                }
                return null
            }
            lastPoseRejectionReason = null

            val rvec = selected.rvec
            val tvec = selected.tvec
            val reprojectionError = selected.reprojection
            val alternative = candidates
                .filter { it !== selected }
                .minByOrNull { it.score }
            val rejectedByDepth = candidates.count { !it.positiveDepth }
            val alternativeAngle = if (alternative == null) Double.NaN else {
                val qDot = kotlin.math.abs(
                    selected.quaternion.indices.sumOf {
                        selected.quaternion[it] * alternative.quaternion[it]
                    }
                ).coerceIn(0.0, 1.0)
                Math.toDegrees(2.0 * kotlin.math.acos(qDot))
            }
            val reprojectionDelta = alternative?.let {
                it.reprojection - selected.reprojection
            } ?: Double.NaN
            val continuityDelta = alternative?.let {
                it.continuityDegrees - selected.continuityDegrees
            } ?: Double.NaN
            val alternativeText = if (alternative == null) {
                String.format(java.util.Locale.US,
                    "IPPE %d solução | rejeitadas por Z: %d", candidateCount, rejectedByDepth)
            } else {
                String.format(
                    java.util.Locale.US,
                    "IPPE %d | erro sel %.2f alt %.2f px | Δerro %.2f px\nΔângulo real %.1f° | Δcontinuidade %.1f° | rejeitadas Z: %d",
                    candidateCount, selected.reprojection, alternative.reprojection,
                    reprojectionDelta, alternativeAngle, continuityDelta, rejectedByDepth
                )
            }

            // Convert once from the AprilTag object basis to the canonical GLB
            // board basis: +X right, +Y outward normal, +Z route-forward (printed bottom).
            // This is a proper rotation; no axis reflection or texture-dependent flip.
            val boardRotation = ArPoseTransform.markerToBoardRotation(selected.rotation)
            val boardRotationMat = Mat(3, 3, CvType.CV_64F).apply {
                put(0, 0, *boardRotation.flatMap { it.toList() }.toDoubleArray())
            }
            val boardRvec = Mat()
            Calib3d.Rodrigues(boardRotationMat, boardRvec)

            val boardWidth = BOARD_WIDTH_METERS
            val boardHeight = boardWidth * BOARD_SVG_HEIGHT / BOARD_SVG_WIDTH
            // Bitmap corner order TL, TR, BR, BL in the canonical board plane XZ.
            // +Y is the surface normal; +Z is route-forward (printed bottom here).
            val boardObjectPoints = MatOfPoint3f(
                Point3(-boardWidth / 2.0, 0.0, -boardHeight / 2.0),
                Point3(boardWidth / 2.0, 0.0, -boardHeight / 2.0),
                Point3(boardWidth / 2.0, 0.0, boardHeight / 2.0),
                Point3(-boardWidth / 2.0, 0.0, boardHeight / 2.0)
            )
            val projectedBoard = MatOfPoint2f()
            Calib3d.projectPoints(boardObjectPoints, boardRvec, tvec, cameraMatrix, distortion, projectedBoard)
            val boardPoints = projectedBoard.toList()
            boardObjectPoints.release()
            projectedBoard.release()

            val axisObjectPoints = MatOfPoint3f(
                Point3(0.0, 0.0, 0.0),
                Point3(AXIS_LENGTH_METERS, 0.0, 0.0),
                Point3(0.0, AXIS_LENGTH_METERS, 0.0),
                Point3(0.0, 0.0, AXIS_LENGTH_METERS)
            )
            val projectedAxes = MatOfPoint2f()
            Calib3d.projectPoints(
                axisObjectPoints, boardRvec, tvec, cameraMatrix, distortion, projectedAxes
            )
            val axisPoints = projectedAxes.toList()
            boardRotationMat.release()
            boardRvec.release()
            val tx = tvec.get(0, 0)[0]
            val ty = tvec.get(1, 0)[0]
            val tz = tvec.get(2, 0)[0]
            val distance = sqrt(tx * tx + ty * ty + tz * tz)

            val r = boardRotation
            val c0 = doubleArrayOf(r[0][0], r[1][0], r[2][0])
            val c1 = doubleArrayOf(r[0][1], r[1][1], r[2][1])
            val c2 = doubleArrayOf(r[0][2], r[1][2], r[2][2])
            fun dot(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] }
            val orthogonalityError = max(
                max(kotlin.math.abs(dot(c0, c0) - 1.0), kotlin.math.abs(dot(c1, c1) - 1.0)),                max(kotlin.math.abs(dot(c2, c2) - 1.0),
                    max(kotlin.math.abs(dot(c0, c1)), max(kotlin.math.abs(dot(c0, c2)), kotlin.math.abs(dot(c1, c2)))))
            )
            val determinant =
                r[0][0] * (r[1][1] * r[2][2] - r[1][2] * r[2][1]) -
                r[0][1] * (r[1][0] * r[2][2] - r[1][2] * r[2][0]) +
                r[0][2] * (r[1][0] * r[2][1] - r[1][1] * r[2][0])
            // Camera center in marker coordinates: C = -R^T * t.
            // XY azimuth measures orbit around the QR, excluding pitch/roll path length.
            // Orbit continuity remains measured in the AprilTag marker plane,
            // not in the remapped GLB board basis.
            val markerR = selected.rotation
            val cameraX = -(markerR[0][0] * tx + markerR[1][0] * ty + markerR[2][0] * tz)
            val cameraY = -(markerR[0][1] * tx + markerR[1][1] * ty + markerR[2][1] * tz)
            val cameraOrbitRadius = sqrt(cameraX * cameraX + cameraY * cameraY)
            val orbitAzimuth = if (cameraOrbitRadius >= MIN_ORBIT_RADIUS_METERS) {
                Math.toDegrees(kotlin.math.atan2(cameraY, cameraX))
            } else null
            val yaw = Math.toDegrees(kotlin.math.atan2(r[1][0], r[0][0]))
            val pitch = Math.toDegrees(kotlin.math.atan2(-r[2][0], sqrt(r[2][1] * r[2][1] + r[2][2] * r[2][2])))
            val roll = Math.toDegrees(kotlin.math.atan2(r[2][1], r[2][2]))
            val rotationStep = if (previous == null) Double.NaN else selected.continuityDegrees
            previousQuaternion = selected.quaternion.copyOf()
            previousRvec?.release()
            previousTvec?.release()
            previousRvec = selected.rvec.clone()
            previousTvec = selected.tvec.clone()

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
                "POSE 6DOF | distância %.2f m\nX %.3f Y %.3f Z %.3f m | Z+ sim\nYaw %.1f° Pitch %.1f° Roll %.1f°\nReproj %.2f px | det(R) %.3f | ortho %.4f\n%s | %s | X×Y %s\n%s\nTela X(%.0f,%.0f) Y(%.0f,%.0f) Z(%.0f,%.0f) px",
                distance, tx, ty, tz, yaw, pitch, roll, reprojectionError,
                determinant, orthogonalityError, rotationQuality, continuity,
                if (cross2d >= 0.0) "+" else "−", alternativeText,
                xDx, xDy, yDx, yDy, zDx, zDy
            )
            PoseResult(
                axisPoints, boardPoints, diagnostic, rotationMatrixToQuaternion(boardRotation),
                reprojectionError, tx, ty, tz,
                if (cross2d > 0.0) 1 else if (cross2d < 0.0) -1 else 0,
                orbitAzimuth,
                cameraMatrix.get(0, 0)[0].toFloat(),
                cameraMatrix.get(1, 1)[0].toFloat(),
                cameraMatrix.get(0, 2)[0].toFloat(),
                cameraMatrix.get(1, 2)[0].toFloat(),
                if (rotationDegrees == 90 || rotationDegrees == 270) rawHeight else rawWidth,
                if (rotationDegrees == 90 || rotationDegrees == 270) rawWidth else rawHeight
            ).also {
                // Release both candidate sets after all projections are complete.
                candidateRvecs.forEach { it.release() }
                candidateTvecs.forEach { it.release() }
                axisObjectPoints.release()
                projectedAxes.release()
            }
        } catch (_: Exception) {
            null
        } finally {
            imagePoints.release()
            objectPoints.release()
            cameraMatrix.release()
            distortion.release()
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
     * array into the analysis stream using an estimated centered sensor crop.
     * The actual CameraX cropRect is logged separately for physical validation.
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

    /** Intrinsics in the unrotated CameraX Y-plane coordinate system used by JNI. */
    private fun createRawCameraIntrinsics(frameWidth: Int, frameHeight: Int): DoubleArray {        val activeWidth = 4624.0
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
        val sx = frameWidth / cropWidth
        val sy = frameHeight / cropHeight
        return doubleArrayOf(
            3356.5574 * sx, 3356.5576 * sy,
            (2312.0 - cropLeft) * sx, (1736.0 - cropTop) * sy
        )
    }
    override fun onDestroy() {
        cameraProvider?.unbindAll()
        if (::openGlBoardView.isInitialized) openGlBoardView.onPause()
        if (aprilTagDetectorPtr != 0L) {
            AprilTagDetectorJNI.releaseApriltagDetector(aprilTagDetectorPtr)
            aprilTagDetectorPtr = 0L
        }
                previousQuaternion = null
        previousRvec?.release()
        previousRvec = null
        previousTvec?.release()
        previousTvec = null
        trackingLossStartedAtMs = null
        lastPoseRejectionReason = null
        if (::analysisExecutor.isInitialized) analysisExecutor.shutdown()
        if (::arAudioManager.isInitialized) arAudioManager.release()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private inner class AxisOverlayView(context: android.content.Context, private val boardBitmap: Bitmap?) : View(context) {
        private val boardMatrix = Matrix()
        private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { isFilterBitmap = true }
        private val boardShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
        private val boardEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC172033.toInt()
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }
        private var boardPoints: List<Point>? = null
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private var points: List<Point>? = null
        private var sourceWidth = 0
        private var sourceHeight = 0
        private var lastValidPoseAtMs = 0L
        private var trackingDegraded = false

        // Smooth small frame-to-frame detector/PnP jitter without allowing a
        // stale pose to drag the axes after a genuine reacquisition.
        // Target poses arrive at camera-analysis cadence (~20 FPS). Rendering is
        // decoupled from that cadence: onDraw advances a time-based filter on every
        // display vsync, so the board does not visibly jump between camera frames.
        private var targetPoints: List<Point>? = null
        private var targetBoardPoints: List<Point>? = null
        private var lastRenderFrameNs = 0L
        private var sourceFrameStartNs = 0L
        private var lastMeasuredFrameStartNs = 0L

        fun updatePose(projected: List<Point>, projectedBoard: List<Point>, width: Int, height: Int, frameStartNs: Long) {
            val dimensionsChanged = sourceWidth != width || sourceHeight != height
            val firstPose = points == null || boardPoints == null || dimensionsChanged || trackingDegraded
            targetPoints = projected.map { Point(it.x, it.y) }
            targetBoardPoints = projectedBoard.map { Point(it.x, it.y) }
            if (firstPose) {
                points = projected.map { Point(it.x, it.y) }
                boardPoints = projectedBoard.map { Point(it.x, it.y) }
                lastRenderFrameNs = 0L
            }
            sourceWidth = width
            sourceHeight = height
            sourceFrameStartNs = frameStartNs
            lastValidPoseAtMs = SystemClock.elapsedRealtime()
            trackingDegraded = false
            invalidate()
        }

        private fun advancePoseForFrame(): Boolean {
            val target = targetPoints ?: return false
            val targetBoard = targetBoardPoints ?: return false
            val current = points ?: return false
            val currentBoard = boardPoints ?: return false
            if (current.size != target.size || currentBoard.size != targetBoard.size) return false

            val nowNs = SystemClock.elapsedRealtimeNanos()
            val dtMs = if (lastRenderFrameNs == 0L) 16.0
                else ((nowNs - lastRenderFrameNs) / 1_000_000.0).coerceIn(1.0, 50.0)
            lastRenderFrameNs = nowNs

            // Estimate screen-space speed from the largest target displacement.
            // Fast camera motion gets a shorter time constant to avoid visible lag;
            // slow motion gets stronger damping to suppress detector/PnP jitter.
            var maxDisplacement = 0.0
            for (i in current.indices) {
                maxDisplacement = max(maxDisplacement,
                    kotlin.math.hypot(target[i].x - current[i].x, target[i].y - current[i].y))
            }
            for (i in currentBoard.indices) {
                maxDisplacement = max(maxDisplacement,
                    kotlin.math.hypot(targetBoard[i].x - currentBoard[i].x, targetBoard[i].y - currentBoard[i].y))
            }
            val timeConstantMs = if (maxDisplacement > 28.0) 22.0
                else if (maxDisplacement > 9.0) 34.0 else 52.0
            val alpha = (1.0 - kotlin.math.exp(-dtMs / timeConstantMs)).coerceIn(0.08, 0.92)

            var remaining = 0.0
            points = current.indices.map { i ->
                val dx = target[i].x - current[i].x
                val dy = target[i].y - current[i].y
                remaining = max(remaining, kotlin.math.hypot(dx, dy))
                Point(current[i].x + dx * alpha, current[i].y + dy * alpha)
            }
            boardPoints = currentBoard.indices.map { i ->
                val dx = targetBoard[i].x - currentBoard[i].x
                val dy = targetBoard[i].y - currentBoard[i].y
                remaining = max(remaining, kotlin.math.hypot(dx, dy))
                Point(currentBoard[i].x + dx * alpha, currentBoard[i].y + dy * alpha)
            }
            return remaining > 0.35
        }

        private fun drawBoardSurface(canvas: Canvas, projected: List<Point>?, sx: (Point) -> Float, sy: (Point) -> Float) {
            val bitmap = boardBitmap ?: return
            val p = projected ?: return
            if (p.size != 4) return
            val src = floatArrayOf(0f, 0f, bitmap.width.toFloat(), 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), 0f, bitmap.height.toFloat())
            val dst = FloatArray(8)
            p.forEachIndexed { i, point -> dst[i * 2] = sx(point); dst[i * 2 + 1] = sy(point) }
            if (!boardMatrix.setPolyToPoly(src, 0, dst, 0, 4)) return
            val outline = Path().apply {
                moveTo(dst[0], dst[1]); lineTo(dst[2], dst[3]); lineTo(dst[4], dst[5]); lineTo(dst[6], dst[7]); close()
            }
            val lost = if (trackingDegraded && lastValidPoseAtMs > 0L) SystemClock.elapsedRealtime() - lastValidPoseAtMs else 0L
            val fade = if (lost <= TRACKING_HOLD_MS) 1f else (1f - (lost - TRACKING_HOLD_MS).toFloat() / TRACKING_FADE_MS).coerceIn(0f, 1f)
            val oldShadow = boardShadowPaint.alpha
            val oldEdge = boardEdgePaint.alpha
            val oldBitmap = boardPaint.alpha
            boardShadowPaint.alpha = (oldShadow * fade).toInt()
            boardEdgePaint.alpha = (oldEdge * fade).toInt()
            boardPaint.alpha = (255f * fade).toInt()
            canvas.save(); canvas.translate(0f, dp(5).toFloat()); canvas.drawPath(outline, boardShadowPaint); canvas.restore()
            canvas.drawBitmap(bitmap, boardMatrix, boardPaint)
            canvas.drawPath(outline, boardEdgePaint)
            boardShadowPaint.alpha = oldShadow; boardEdgePaint.alpha = oldEdge; boardPaint.alpha = oldBitmap
        }

        // Preserve the last valid pose briefly, then fade it while reacquisition runs.
        fun markTrackingLost() {
            trackingDegraded = true
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (rotationTestActive && sourceFrameStartNs > 0L && sourceFrameStartNs != lastMeasuredFrameStartNs) {
                val renderLatencyMs = (SystemClock.elapsedRealtimeNanos() - sourceFrameStartNs) / 1_000_000.0
                synchronized(rotationTestLock) {
                    renderLatencyCount++
                    renderLatencyTotalMs += renderLatencyMs
                    renderLatencyMaxMs = max(renderLatencyMaxMs, renderLatencyMs)
                }
                lastMeasuredFrameStartNs = sourceFrameStartNs
            }
            if (advancePoseForFrame()) postInvalidateOnAnimation()
            val p = points ?: return
            if (p.size != 4 || sourceWidth == 0 || sourceHeight == 0) return
            val lostForMs = if (trackingDegraded && lastValidPoseAtMs > 0L) {
                SystemClock.elapsedRealtime() - lastValidPoseAtMs
            } else 0L
            val fadeEndMs = TRACKING_HOLD_MS + TRACKING_FADE_MS
            if (lostForMs >= fadeEndMs) return
            val originalAlpha = axisPaint.alpha
            if (lostForMs > TRACKING_HOLD_MS) {
                val remaining = 1.0 - (lostForMs - TRACKING_HOLD_MS).toDouble() / TRACKING_FADE_MS
                axisPaint.alpha = (originalAlpha * remaining.coerceIn(0.0, 1.0)).toInt()
            }
            if (trackingDegraded && lostForMs < fadeEndMs) {
                postInvalidateDelayed(32L)
            }
            // PreviewView uses FILL_CENTER, so apply the same center-crop mapping.
            val scale = max(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
            val offsetX = (width - sourceWidth * scale) / 2f
            val offsetY = (height - sourceHeight * scale) / 2f
            fun sx(point: Point) = offsetX + point.x.toFloat() * scale
            fun sy(point: Point) = offsetY + point.y.toFloat() * scale

            drawBoardSurface(canvas, boardPoints, ::sx, ::sy)
            axisPaint.color = Color.WHITE
            canvas.drawCircle(sx(p[0]), sy(p[0]), dp(5).toFloat(), axisPaint)
            axisPaint.color = Color.RED
            canvas.drawLine(sx(p[0]), sy(p[0]), sx(p[1]), sy(p[1]), axisPaint)
            axisPaint.color = Color.GREEN
            canvas.drawLine(sx(p[0]), sy(p[0]), sx(p[2]), sy(p[2]), axisPaint)
            axisPaint.color = Color.BLUE
            canvas.drawLine(sx(p[0]), sy(p[0]), sx(p[3]), sy(p[3]), axisPaint)
            axisPaint.alpha = originalAlpha
        }
    }


    private inner class DiceRoiOverlayView(context: android.content.Context) : View(context) {
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(7).toFloat(), dp(5).toFloat()), 0f)
        }
        @Volatile private var percent = 50

        fun setRoiPercent(value: Int) {
            percent = value.coerceIn(25, 90)
            postInvalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val fraction = percent / 100f
            val roiWidth = width * fraction
            val roiHeight = height * fraction
            val left = (width - roiWidth) / 2f
            val top = (height - roiHeight) / 2f
            canvas.drawRect(left, top, left + roiWidth, top + roiHeight, borderPaint)
        }
    }

    companion object {
        const val EXTRA_AR_DICE_TEST_MODE = "com.magicalathlete.p2p.extra.AR_DICE_TEST_MODE"
        private const val APRILTAG_ID = 0
        private const val MARKER_SIZE_METERS = 0.15
        private const val BOARD_WIDTH_METERS = 0.42
        private const val BOARD_SVG_WIDTH = 1852.0
        private const val BOARD_SVG_HEIGHT = 566.0
        private const val AXIS_LENGTH_METERS = 0.05
        private const val AXIS_SMOOTHING_MIN_ALPHA = 0.24
        private const val AXIS_SMOOTHING_MAX_ALPHA = 0.90
        private const val AXIS_SMOOTHING_SPEED_SCALE = 14.0
        private const val STATUS_UPDATE_INTERVAL_MS = 200L
        private const val IPPE_CONTINUITY_WEIGHT = 0.50
        private const val MAX_IPPE_CONTINUITY_DEGREES = 85.0
        private const val MAX_ACCEPTED_POSE_STEP_DEGREES = 55.0
        private const val MAX_ORBIT_STEP_DEGREES = 30.0
        private const val MIN_ORBIT_RADIUS_METERS = 0.04
        private const val TRACKING_HOLD_MS = 300L
        private const val TRACKING_FADE_MS = 600L
        private const val POSE_BRANCH_RECOVERY_MS = 750L
        private const val TRACKING_REFERENCE_RESET_MS = 2500L
        private const val MAX_GYRO_INTEGRATION_GAP_MS = 50.0
    }
}

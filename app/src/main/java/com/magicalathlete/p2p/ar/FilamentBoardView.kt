package com.magicalathlete.p2p.ar

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import com.google.android.filament.View
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.nio.ByteBuffer
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.tan

/**
 * Diagnostic GLB renderer.
 *
 * The GLB is never normalized or transformed. Its measured bounding box is used
 * only to aim the Filament camera at the thinnest-axis face, which is the most
 * reliable way to identify the board plane when the export's local axes differ.
 *
 * Passing manipulator=null is intentional: ModelViewer then does not overwrite
 * the camera with an orbit controller on every frame. The camera is configured
 * directly after the GLB has loaded.
 */
class FilamentBoardView(context: Context) : TextureView(context),
    Choreographer.FrameCallback {

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
        isOpaque = false
    }
    private val modelViewer: ModelViewer

    @Volatile private var frameLoopRunning = false
    @Volatile private var destroyed = false
    @Volatile private var modelLoaded = false
    @Volatile private var renderError: String? = null
    @Volatile private var renderedFrames = 0L
    @Volatile private var lastLoadProgress = 0f
    @Volatile private var modelBounds = "indisponível"
    @Volatile private var modelEntityCount = 0
    @Volatile private var modelRenderableCount = 0
    @Volatile private var cameraDescription = "aguardando GLB"

    init {
        isOpaque = false
        // Explicit null disables the default orbit manipulator. This lets the
        // bounding-box camera below remain in control on every rendered frame.
        modelViewer = ModelViewer(
            textureView = this,
            uiHelper = uiHelper,
            manipulator = null
        )
        modelViewer.view.blendMode = View.BlendMode.TRANSLUCENT
        modelViewer.scene.skybox = null
        loadBoardModel()
    }

    private fun loadBoardModel() {
        try {
            val bytes = context.assets.open(BOARD_ASSET_PATH).use { it.readBytes() }
            Log.i(TAG, "Loading $BOARD_ASSET_PATH (${bytes.size} bytes)")
            modelViewer.loadModelGlb(ByteBuffer.wrap(bytes))
            val asset = modelViewer.asset ?: error("GLB asset is null after loadModelGlb")

            val bounds = asset.boundingBox
            val center = bounds.center
            val half = bounds.halfExtent
            val h = FloatArray(3) { kotlin.math.abs(half[it]) }
            val normalAxis = (0..2).minByOrNull { h[it] } ?: 2
            val remaining = (0..2).filter { it != normalAxis }
            val upAxis = remaining.maxByOrNull { h[it] } ?: remaining[0]
            val rightAxis = remaining.first { it != upAxis }

            modelEntityCount = asset.entities.size
            modelRenderableCount = asset.renderableEntities.size
            modelBounds = "center=(${center[0]},${center[1]},${center[2]}) " +
                "half=(${half[0]},${half[1]},${half[2]})"
            modelLoaded = true

            frameCamera(center, h, normalAxis, upAxis, rightAxis)
            Log.i(
                TAG,
                "GLB loaded: entities=$modelEntityCount renderables=$modelRenderableCount " +
                    "bounds=$modelBounds camera=$cameraDescription"
            )
        } catch (error: Exception) {
            modelLoaded = false
            renderError = "load: ${error.javaClass.simpleName}: ${error.message}"
            Log.e(TAG, "Unable to load board GLB", error)
        }
    }

    private fun frameCamera(
        center: FloatArray,
        half: FloatArray,
        normalAxis: Int,
        upAxis: Int,
        rightAxis: Int
    ) {
        val aspect = if (height > 0 && width > 0) width.toDouble() / height else 0.65
        val focalLength = modelViewer.cameraFocalLength.toDouble()
        val sensorHalfHeight = 12.0 // ModelViewer's default 24 mm sensor, half-height.
        val verticalFov = 2.0 * atan(sensorHalfHeight / focalLength)
        val horizontalFov = 2.0 * atan(tan(verticalFov / 2.0) * aspect.coerceAtLeast(0.1))
        val distanceForHeight = half[upAxis] / tan(verticalFov / 2.0)
        val distanceForWidth = half[rightAxis] / tan(horizontalFov / 2.0)
        val distance = max(distanceForHeight, distanceForWidth) * CAMERA_MARGIN

        val eye = DoubleArray(3) { center[it].toDouble() }
        val target = DoubleArray(3) { center[it].toDouble() }
        val up = DoubleArray(3)
        eye[normalAxis] += distance
        up[upAxis] = 1.0

        modelViewer.camera.lookAt(
            eye[0], eye[1], eye[2],
            target[0], target[1], target[2],
            up[0], up[1], up[2]
        )
        cameraDescription = "normalAxis=$normalAxis upAxis=$upAxis rightAxis=$rightAxis " +
            "distance=${"%.2f".format(java.util.Locale.US, distance)} aspect=${"%.3f".format(java.util.Locale.US, aspect)}"
    }

    fun isModelLoaded(): Boolean = modelLoaded

    fun diagnostics(): String =
        "loaded=$modelLoaded entities=$modelEntityCount renderables=$modelRenderableCount " +
            "textureAvailable=$isAvailable size=${width}x$height frames=$renderedFrames " +
            "progress=$lastLoadProgress bounds=$modelBounds camera=$cameraDescription " +
            "error=${renderError ?: "none"}"

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.i(TAG, "TextureView attached")
        startFrameLoop()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        Log.i(TAG, "TextureView detached")
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val asset = modelViewer.asset ?: return
        val bounds = asset.boundingBox
        val center = bounds.center
        val half = FloatArray(3) { kotlin.math.abs(bounds.halfExtent[it]) }
        val normalAxis = (0..2).minByOrNull { half[it] } ?: 2
        val remaining = (0..2).filter { it != normalAxis }
        val upAxis = remaining.maxByOrNull { half[it] } ?: remaining[0]
        val rightAxis = remaining.first { it != upAxis }
        frameCamera(center, half, normalAxis, upAxis, rightAxis)
        Log.i(TAG, "Surface resized; camera reframed: $cameraDescription")
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed || !isAttachedToWindow) {
            frameLoopRunning = false
            return
        }
        try {
            modelViewer.render(frameTimeNanos)
            renderedFrames++
            lastLoadProgress = modelViewer.progress
            if (renderedFrames == 1L || renderedFrames % DIAGNOSTIC_LOG_INTERVAL == 0L) {
                modelViewer.asset?.let { asset ->
                    modelEntityCount = asset.entities.size
                    modelRenderableCount = asset.renderableEntities.size
                }
                Log.i(
                    TAG,
                    "Render: frames=$renderedFrames swapChain=${modelViewer.swapChain != null} " +
                        "textureAvailable=$isAvailable progress=$lastLoadProgress " +
                        "entities=$modelEntityCount renderables=$modelRenderableCount " +
                        "camera=$cameraDescription bounds=$modelBounds"
                )
            }
        } catch (error: Exception) {
            renderError = "render: ${error.javaClass.simpleName}: ${error.message}"
            Log.e(TAG, "Filament render failed: ${diagnostics()}", error)
            frameLoopRunning = false
            return
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun startFrameLoop() {
        if (frameLoopRunning || destroyed || !isAttachedToWindow) return
        frameLoopRunning = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stopFrameLoop() {
        if (!frameLoopRunning) return
        frameLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    fun release() {
        if (destroyed) return
        destroyed = true
        stopFrameLoop()
        Log.i(TAG, "Releasing Filament: ${diagnostics()}")
        modelViewer.destroy()
    }

    companion object {
        init { Utils.init() }
        private const val TAG = "FilamentBoardView"
        private const val BOARD_ASSET_PATH = "ar/board/mildmile3Dboard.glb"
        private const val CAMERA_MARGIN = 1.35
        private const val DIAGNOSTIC_LOG_INTERVAL = 120L
    }
}

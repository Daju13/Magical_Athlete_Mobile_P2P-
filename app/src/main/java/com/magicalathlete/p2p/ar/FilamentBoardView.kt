package com.magicalathlete.p2p.ar

import android.content.Context
import android.graphics.PixelFormat
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.google.android.filament.View
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Transparent Filament surface for the board GLB.
 * The asset is kept exactly as authored; only the viewer camera is configured.
 * AprilTag pose binding remains a separate integration step.
 */
class FilamentBoardView(context: Context) : SurfaceView(context),
    Choreographer.FrameCallback, SurfaceHolder.Callback {

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
        isOpaque = false
    }
    private val modelViewer: ModelViewer

    @Volatile private var frameLoopRunning = false
    @Volatile private var destroyed = false
    @Volatile private var modelLoaded = false
    @Volatile private var surfaceReady = false
    @Volatile private var renderError: String? = null
    @Volatile private var renderedFrames = 0L
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    @Volatile private var modelBounds = "indisponível"
    @Volatile private var modelEntityCount = 0

    init {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        modelViewer = ModelViewer(
            surfaceView = this,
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
            val extent = max(half[0], max(half[1], half[2])).coerceAtLeast(0.01f)
            modelEntityCount = asset.entities.size
            modelBounds = "center=(${center[0]},${center[1]},${center[2]}) " +
                "half=(${half[0]},${half[1]},${half[2]})"
            Log.i(TAG, "GLB loaded: entities=$modelEntityCount bounds=$modelBounds")

            // Camera-only framing; no GLB geometry, node transform, or scale changes.
            val distance = extent * CAMERA_DISTANCE_FACTOR
            modelViewer.camera.lookAt(
                center[0].toDouble(), center[1].toDouble(), (center[2] + distance).toDouble(),
                center[0].toDouble(), center[1].toDouble(), center[2].toDouble(),
                0.0, 1.0, 0.0
            )
            modelLoaded = true
            Log.i(TAG, "Camera framed from +Z: distance=$distance")
        } catch (error: Exception) {
            modelLoaded = false
            renderError = "load: ${error.javaClass.simpleName}: ${error.message}"
            Log.e(TAG, "Unable to load/render board GLB", error)
        }
    }

    fun isModelLoaded(): Boolean = modelLoaded

    fun diagnostics(): String =
        "GLB loaded=$modelLoaded entities=$modelEntityCount; surface=$surfaceReady " +
            "${surfaceWidth}x$surfaceHeight; frames=$renderedFrames; " +
            "bounds=$modelBounds; error=${renderError ?: "none"}"

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.i(TAG, "View attached; starting Filament frame loop")
        startFrameLoop()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        Log.i(TAG, "View detached; Filament frame loop stopped")
        super.onDetachedFromWindow()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        Log.i(TAG, "Surface created")
        startFrameLoop()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        surfaceReady = true
        Log.i(TAG, "Surface changed: format=$format size=${width}x$height")
        startFrameLoop()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        Log.i(TAG, "Surface destroyed")
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed || !isAttachedToWindow || !surfaceReady) {
            frameLoopRunning = false
            return
        }
        try {
            modelViewer.render(frameTimeNanos)
            renderedFrames++
        } catch (error: Exception) {
            renderError = "render: ${error.javaClass.simpleName}: ${error.message}"
            Log.e(TAG, "Filament render failed", error)
            frameLoopRunning = false
            return
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun startFrameLoop() {
        if (frameLoopRunning || destroyed || !isAttachedToWindow || !surfaceReady) return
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
        holder.removeCallback(this)
        modelViewer.destroy()
        Log.i(TAG, "Released. Final diagnostics: ${diagnostics()}")
    }

    companion object {
        init { Utils.init() }
        private const val TAG = "FilamentBoardView"
        private const val BOARD_ASSET_PATH = "ar/board/mildmile3Dboard.glb"
        private const val CAMERA_DISTANCE_FACTOR = 3.2f
    }
}

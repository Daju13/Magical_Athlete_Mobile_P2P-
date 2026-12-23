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
import kotlin.math.max

/**
 * Filament renderer hosted by TextureView so Android composes it in the normal
 * View hierarchy. This avoids SurfaceView's separate-surface black seams over
 * the CameraX preview on some device/GPU combinations.
 *
 * The GLB is loaded without changing its authored geometry, node transforms,
 * or scale. Only the viewer camera is configured. AprilTag pose binding is
 * deliberately deferred until this standalone render path is visible.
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
    @Volatile private var modelBounds = "indisponível"
    @Volatile private var modelEntityCount = 0

    init {
        // TextureView participates in normal Android composition; no Z-order
        // manipulation or separate SurfaceView buffer is required.
        isOpaque = false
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
            val extent = max(half[0], max(half[1], half[2])).coerceAtLeast(0.01f)
            modelEntityCount = asset.entities.size
            modelBounds = "center=(${center[0]},${center[1]},${center[2]}) " +
                "half=(${half[0]},${half[1]},${half[2]})"
            Log.i(TAG, "GLB loaded: entities=$modelEntityCount bounds=$modelBounds")

            // Camera-only framing. Never normalize or transform the source asset.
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
        "GLB loaded=$modelLoaded entities=$modelEntityCount; textureAvailable=$isAvailable " +
            "size=${width}x$height; frames=$renderedFrames; bounds=$modelBounds; " +
            "error=${renderError ?: "none"}"

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.i(TAG, "TextureView attached; starting Filament frame loop")
        startFrameLoop()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        Log.i(TAG, "TextureView detached; Filament frame loop stopped")
        super.onDetachedFromWindow()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed || !isAttachedToWindow) {
            frameLoopRunning = false
            return
        }
        try {
            // ModelViewer/UiHelper owns TextureView's SurfaceTexture lifecycle.
            // Rendering may begin before availability; the helper activates the
            // swap chain when the TextureView surface is created.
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

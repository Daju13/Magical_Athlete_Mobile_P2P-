package com.magicalathlete.p2p.ar

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import com.google.android.filament.View
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.Manipulator
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Standalone Filament diagnostic renderer.
 *
 * Filament 1.57.1 substitutes a default orbit manipulator when null is passed.
 * ModelViewer.render() applies that manipulator camera every frame, overwriting
 * camera.lookAt() calls made by the application. Use an explicit manipulator.
 *
 * The GLB remains untouched: no unit-cube normalization, root transform,
 * geometry edits, or scale changes.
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

    init {
        isOpaque = false

        val cameraManipulator = Manipulator.Builder()
            .targetPosition(0.0f, 0.0f, 0.0f)
            .orbitHomePosition(0.0f, 0.0f, CAMERA_HOME_DISTANCE)
            .upVector(0.0f, 1.0f, 0.0f)
            .fovDegrees(CAMERA_FOV_DEGREES)
            .farPlane(CAMERA_FAR_PLANE)
            .viewport(1, 1)
            .build(Manipulator.Mode.ORBIT)

        modelViewer = ModelViewer(
            textureView = this,
            uiHelper = uiHelper,
            manipulator = cameraManipulator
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
            val extent = max(half[0], max(half[1], half[2]))
            modelEntityCount = asset.entities.size
            modelRenderableCount = asset.renderableEntities.size
            modelBounds = "center=(${center[0]},${center[1]},${center[2]}) " +
                "half=(${half[0]},${half[1]},${half[2]})"
            modelLoaded = true

            Log.i(
                TAG,
                "GLB created: entities=$modelEntityCount renderables=$modelRenderableCount " +
                    "bounds=$modelBounds maxHalfExtent=$extent"
            )
            Log.i(
                TAG,
                "Camera manipulator: target=(0,0,0), home=(0,0,$CAMERA_HOME_DISTANCE), " +
                    "FOV=$CAMERA_FOV_DEGREES"
            )
        } catch (error: Exception) {
            modelLoaded = false
            renderError = "load: ${error.javaClass.simpleName}: ${error.message}"
            Log.e(TAG, "Unable to load board GLB", error)
        }
    }

    fun isModelLoaded(): Boolean = modelLoaded

    fun diagnostics(): String =
        "loaded=$modelLoaded entities=$modelEntityCount renderables=$modelRenderableCount " +
            "textureAvailable=$isAvailable size=${width}x$height frames=$renderedFrames " +
            "progress=$lastLoadProgress bounds=$modelBounds error=${renderError ?: "none"}"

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
                val asset = modelViewer.asset
                if (asset != null) {
                    modelRenderableCount = asset.renderableEntities.size
                    modelEntityCount = asset.entities.size
                }
                Log.i(
                    TAG,
                    "Render diagnostic: frames=$renderedFrames " +
                        "swapChain=${modelViewer.swapChain != null} " +
                        "textureAvailable=$isAvailable progress=$lastLoadProgress " +
                        "entities=$modelEntityCount renderables=$modelRenderableCount " +
                        "bounds=$modelBounds"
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
        private const val CAMERA_HOME_DISTANCE = 8.0f
        private const val CAMERA_FOV_DEGREES = 55.0f
        private const val CAMERA_FAR_PLANE = 100.0f
        private const val DIAGNOSTIC_LOG_INTERVAL = 120L
    }
}

package com.magicalathlete.p2p.ar

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import com.google.android.filament.IndirectLight
import com.google.android.filament.View
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.Manipulator
import com.google.android.filament.utils.ModelViewer
import com.google.android.filament.utils.Utils
import java.nio.ByteBuffer

/**
 * Filament GLB renderer for the independent AR prototype.
 * transformToUnitCube changes only the model root transform at runtime;
 * it does not rewrite the GLB mesh data, materials, or textures.
 */
class FilamentBoardView(context: Context) : TextureView(context),
    Choreographer.FrameCallback {

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
        isOpaque = false
    }

    // ModelViewer always creates/uses a camera manipulator. Explicitly target
    // the same center used by transformToUnitCube's default position.
    private val cameraManipulator = Manipulator.Builder()
        .targetPosition(0.0f, 0.0f, -4.0f)
        .viewport(1, 1)
        .build(Manipulator.Mode.ORBIT)

    private val modelViewer: ModelViewer

    @Volatile private var frameLoopRunning = false
    @Volatile private var destroyed = false
    @Volatile private var modelLoaded = false
    @Volatile private var renderError: String? = null
    @Volatile private var renderedFrames = 0L
    @Volatile private var lastLoadProgress = 0f
    @Volatile private var modelEntityCount = 0
    @Volatile private var modelRenderableCount = 0
    @Volatile private var cameraDescription = "target=(0,0,-4)"
    private var ambientLight: IndirectLight? = null

    init {
        isOpaque = false
        modelViewer = ModelViewer(
            textureView = this,
            uiHelper = uiHelper,
            manipulator = cameraManipulator
        )

        modelViewer.renderer.clearOptions =
            modelViewer.renderer.clearOptions.apply {
                clear = true
                clearColor = floatArrayOf(0f, 0f, 0f, 0f)
            }
        modelViewer.view.blendMode = View.BlendMode.TRANSLUCENT
        modelViewer.scene.skybox = null

        // Neutral ambient irradiance complements ModelViewer's built-in sun.
        ambientLight = IndirectLight.Builder()
            .irradiance(1, floatArrayOf(0.55f, 0.55f, 0.55f))
            .intensity(30_000.0f)
            .build(modelViewer.engine)
        modelViewer.scene.indirectLight = ambientLight

        modelViewer.cameraNear = 0.01f
        modelViewer.cameraFar = 100.0f
        setOnTouchListener(modelViewer)

        Log.i(TAG, "Renderer initialized: transparent TextureView, explicit orbit target, ambient SH")
        loadBoardModel()
    }

    private fun loadBoardModel() {
        try {
            val bytes = context.assets.open(BOARD_ASSET_PATH).use { it.readBytes() }
            Log.i(TAG, "Loading $BOARD_ASSET_PATH (\${bytes.size} bytes)")
            modelViewer.loadModelGlb(ByteBuffer.wrap(bytes))
            val asset = modelViewer.asset ?: error("GLB asset is null after loadModelGlb")

            val bounds = asset.boundingBox
            val center = bounds.center
            val half = bounds.halfExtent
            modelEntityCount = asset.entities.size
            modelRenderableCount = asset.renderableEntities.size

            // Explicitly requested normalization, applied at the root transform.
            modelViewer.transformToUnitCube()
            modelLoaded = true

            Log.i(
                TAG,
                "GLB created: entities=$modelEntityCount renderables=$modelRenderableCount " +
                    "sourceCenter=(\${center[0]},\${center[1]},\${center[2]}) " +
                    "sourceHalf=(\${half[0]},\${half[1]},\${half[2]}); " +
                    "transformToUnitCube applied; camera target=(0,0,-4)"
            )
        } catch (error: Exception) {
            modelLoaded = false
            renderError = "load: \${error.javaClass.simpleName}: \${error.message}"
            Log.e(TAG, "Unable to load board GLB", error)
        }
    }

    fun isModelLoaded(): Boolean = modelLoaded

    fun diagnostics(): String =
        "loaded=$modelLoaded entities=$modelEntityCount renderables=$modelRenderableCount " +
            "textureAvailable=$isAvailable size=\${width}x$height frames=$renderedFrames " +
            "progress=$lastLoadProgress camera=$cameraDescription error=\${renderError ?: "none"}"

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.i(TAG, "TextureView attached: measured=\${width}x$height")
        startFrameLoop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        Log.i(TAG, "TextureView size changed: \${oldw}x$oldh -> \${w}x$h")
        if (w > 0 && h > 0) {
            cameraManipulator.setViewport(w, h)
            cameraDescription = "target=(0,0,-4) viewport=\${w}x$h"
        }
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
                    "Render: frames=$renderedFrames swapChain=\${modelViewer.swapChain != null} " +
                        "textureAvailable=$isAvailable textureSize=\${width}x$height " +
                        "progress=$lastLoadProgress entities=$modelEntityCount " +
                        "renderables=$modelRenderableCount visibleRenderables=\${modelViewer.view.visibleRenderableCount} " +
                        "camera=$cameraDescription"
                )
            }
        } catch (error: Exception) {
            renderError = "render: \${error.javaClass.simpleName}: \${error.message}"
            Log.e(TAG, "Filament render failed: \${diagnostics()}", error)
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
        Log.i(TAG, "Releasing Filament: \${diagnostics()}")
        ambientLight?.let {
            modelViewer.scene.indirectLight = null
            modelViewer.engine.destroyIndirectLight(it)
            ambientLight = null
        }
        modelViewer.destroy()
    }

    companion object {
        init { Utils.init() }
        private const val TAG = "FilamentBoardView"
        private const val BOARD_ASSET_PATH = "ar/board/mildmile3Dboard.glb"
        private const val DIAGNOSTIC_LOG_INTERVAL = 120L
    }
}

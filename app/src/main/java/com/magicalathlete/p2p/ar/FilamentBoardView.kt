package com.magicalathlete.p2p.ar

import android.content.Context
import android.view.Choreographer
import android.view.SurfaceView
import com.google.android.filament.Filament
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.ModelViewer
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Transparent Filament surface for the board GLB.
 *
 * The GLB is loaded without transformToUnitCube(), normalization, or scale changes.
 * Its authored dimensions and node transforms remain authoritative.
 *
 * This is the first rendering layer. The AprilTag-to-model world transform will
 * be supplied by the pose bridge in the next integration step; this view currently
 * frames the original asset for renderer validation.
 */
class FilamentBoardView(context: Context) : SurfaceView(context), Choreographer.FrameCallback {

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
        isOpaque = false
    }
    private val modelViewer: ModelViewer
    private var frameLoopRunning = false
    private var destroyed = false
    private var modelLoaded = false

    init {
        setZOrderMediaOverlay(true)
        holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        modelViewer = ModelViewer(
            surfaceView = this,
            uiHelper = uiHelper,
            manipulator = null
        )
        modelViewer.view.blendMode = com.google.android.filament.View.BlendMode.TRANSLUCENT
        modelViewer.scene.skybox = null
        loadBoardModel()
        startFrameLoop()
    }

    private fun loadBoardModel() {
        try {
            val bytes = context.assets.open(BOARD_ASSET_PATH).use { it.readBytes() }
            modelViewer.loadModelGlb(ByteBuffer.wrap(bytes))
            val asset = modelViewer.asset
            if (asset != null) {
                // Center the camera on the model's existing bounds. This changes only
                // the viewer camera, never the model's geometry or physical scale.
                val bounds = asset.boundingBox
                val center = bounds.center
                val half = bounds.halfExtent
                val extent = max(half[0], max(half[1], half[2])).coerceAtLeast(0.01f)
                val distance = extent * 3.2f
                modelViewer.camera.lookAt(
                    center[0].toDouble(),
                    center[1].toDouble(),
                    (center[2] + distance).toDouble(),
                    center[0].toDouble(),
                    center[1].toDouble(),
                    center[2].toDouble(),
                    0.0, 1.0, 0.0
                )
                modelLoaded = true
            }
        } catch (error: Exception) {
            android.util.Log.e(TAG, "Unable to load board GLB", error)
        }
    }

    fun isModelLoaded(): Boolean = modelLoaded

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed || !isAttachedToWindow) return
        modelViewer.render(frameTimeNanos)
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun startFrameLoop() {
        if (frameLoopRunning || destroyed) return
        frameLoopRunning = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun release() {
        if (destroyed) return
        destroyed = true
        frameLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(this)
        modelViewer.destroy()
    }

    companion object {
        // Load Filament's JNI libraries before ModelViewer creates its native Engine.
        init {
            Filament.init()
        }

        private const val TAG = "FilamentBoardView"
        private const val BOARD_ASSET_PATH = "ar/board/mildmile3Dboard.glb"
    }
}

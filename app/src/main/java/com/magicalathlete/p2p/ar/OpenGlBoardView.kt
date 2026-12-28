package com.magicalathlete.p2p.ar

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 3 board renderer. The GLB is decoded from app assets on the GL thread;
 * authored mesh coordinates are preserved without unit-cube normalization.
 *
 * The board pose comes from the current OpenCV/AprilTag estimate.
 */
class OpenGlBoardView(context: Context) : GLSurfaceView(context) {
    private val boardRenderer = BoardRenderer(context.applicationContext)

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        // CameraX PreviewView uses a SurfaceView in PERFORMANCE mode. Put the GL surface
        // above that camera surface, but keep it behind the Activity window so Compose HUD
        // and diagnostic overlays remain visible.
        setZOrderMediaOverlay(true)
        setRenderer(boardRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        Log.i(TAG, "OpenGL ES 3 board surface configured")
    }

    fun diagnostics(): String = boardRenderer.diagnostics()

    /** Selects the same track used by the 2D race screen (odd=Mild Mile, even=Wild Wilds). */
    fun updateBoardTrack(raceNumber: Int) {
        queueEvent { boardRenderer.setBoardTrack(raceNumber) }
    }

    /** Replace the rendered runners with the latest authoritative 2D placements. */
    fun updateRunners(placements: List<ArRunnerPlacement>) {
        val snapshot = placements.toList()
        queueEvent { boardRenderer.setRunnerPlacements(snapshot) }
    }

    /** Updates the board pose from the latest OpenCV camera-from-marker transform. */
    fun updateCameraIntrinsics(fx: Float, fy: Float, cx: Float, cy: Float, imageWidth: Int, imageHeight: Int) {
        if (imageWidth <= 0 || imageHeight <= 0) return
        queueEvent { boardRenderer.setCameraIntrinsics(fx, fy, cx, cy, imageWidth, imageHeight) }
    }

    fun updatePose(cameraFromMarker: FloatArray) {
        if (cameraFromMarker.size != 16) return
        val snapshot = cameraFromMarker.copyOf()
        queueEvent { boardRenderer.setModelMatrix(snapshot) }
    }

    override fun onPause() { super.onPause() }

    private class BoardRenderer(private val context: Context) : Renderer {
        private var width = 0
        private var height = 0
        private var cameraFx = 0f
        private var cameraFy = 0f
        private var cameraCx = 0f
        private var cameraCy = 0f
        private var cameraImageWidth = 0
        private var cameraImageHeight = 0
        private var program = 0
        private var textureId = 0
        private var vertexBuffer = 0
        private var uvBuffer = 0
        private var indexBuffer = 0
        private var indexCount = 0
        private var currentRaceNumber = 1
        private var boardTopSurfaceY = 0f
        private var boardSpaces: List<BoardSpaceTransform> = emptyList()
        private data class RunnerTexture(
            val textureId: Int,
            val runnerId: String,
            val vertexBuffer: Int,
            val uvBuffer: Int,
            val vertexCount: Int,
            val isThreeDimensional: Boolean
        )
        private var runnerPlacements: List<ArRunnerPlacement> = emptyList()
        private val runnerTextures = mutableMapOf<String, RunnerTexture>()
        private var frameCount = 0L
        private var lastError = "not initialized"
        private var assetStatus = "GLB aguardando"
        private val projection = FloatArray(16)
        private val view = FloatArray(16)
        private val model = FloatArray(16)
        private val mvp = FloatArray(16)
        private val viewProjection = FloatArray(16)
        @Volatile private var poseAvailable = false
        private var positionHandle = -1
        private var uvHandle = -1
        private var mvpHandle = -1
        private var textureHandle = -1

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
            uvHandle = GLES20.glGetAttribLocation(program, "aUv")
            mvpHandle = GLES20.glGetUniformLocation(program, "uMvp")
            textureHandle = GLES20.glGetUniformLocation(program, "uTexture")
            loadBoard(currentRaceNumber)
            Log.i(TAG, "OpenGL renderer initialized: $assetStatus")
        }

        fun setBoardTrack(raceNumber: Int) {
            val normalizedRace = raceNumber.coerceAtLeast(1)
            if (normalizedRace == currentRaceNumber && indexCount > 0 && textureId != 0) return
            currentRaceNumber = normalizedRace
            releaseBoardResources()
            loadBoard(normalizedRace)
        }

        private fun releaseBoardResources() {
            if (textureId != 0) GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            val buffers = intArrayOf(vertexBuffer, uvBuffer, indexBuffer).filter { it != 0 }.toIntArray()
            if (buffers.isNotEmpty()) GLES30.glDeleteBuffers(buffers.size, buffers, 0)
            textureId = 0
            vertexBuffer = 0
            uvBuffer = 0
            indexBuffer = 0
            indexCount = 0
            boardSpaces = emptyList()
            boardTopSurfaceY = 0f
        }

        private fun loadBoard(raceNumber: Int) {
            val isWildTrack = raceNumber % 2 == 0
            val glbPath = if (isWildTrack) WILD_WILDS_GLB else MILD_MILE_GLB
            try {
                val asset = GlbBoardAsset.load(context, glbPath)
                boardTopSurfaceY = asset.topSurfaceY
                boardSpaces = asset.spaces
                require(boardSpaces.size == 31) { "Expected 31 board spaces, found ${boardSpaces.size}" }
                val buffers = IntArray(3)
                GLES30.glGenBuffers(3, buffers, 0)
                vertexBuffer = buffers[0]
                uvBuffer = buffers[1]
                indexBuffer = buffers[2]
                uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer, asset.positions)
                uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, uvBuffer, asset.uvs)
                val indexData = ByteBuffer.allocateDirect(asset.indices.size * 2)
                    .order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(asset.indices); position(0) }
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
                GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, asset.indices.size * 2, indexData, GLES30.GL_STATIC_DRAW)
                indexCount = asset.indices.size
                val bitmap = BitmapFactory.decodeByteArray(asset.textureBytes, 0, asset.textureBytes.size)
                    ?: error("Embedded board PNG decode failed")
                createBoardTexture(bitmap)
                assetStatus = "${if (isWildTrack) "Wild Wilds" else "Mild Mile"} 3D: ${asset.positions.size / 3} vértices, ${indexCount / 3} triângulos, ${boardSpaces.size} empties"
                Log.i(TAG, "$assetStatus bounds=[${asset.minBounds.contentToString()}..${asset.maxBounds.contentToString()}]")
            } catch (error: Exception) {
                Log.w(TAG, "3D board unavailable for race $raceNumber ($glbPath); using matching PNG fallback", error)
                runCatching { loadBoardPngFallback(isWildTrack) }
                    .onFailure { fallbackError ->
                        assetStatus = "Falha GLB/PNG: ${fallbackError.message}"
                        lastError = assetStatus
                        Log.e(TAG, "Unable to load 3D or PNG board", fallbackError)
                    }
            }
        }

        private fun createBoardTexture(bitmap: android.graphics.Bitmap) {
            val texture = IntArray(1)
            GLES20.glGenTextures(1, texture, 0)
            check(texture[0] != 0) { "Board texture allocation failed" }
            textureId = texture[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            bitmap.recycle()
        }

        /**
         * PNG fallback uses the same 2D track layout and logical-space numbering.
         * It is a flat textured plane in the GLB coordinate convention (+Y up, +Z to artwork top).
         */
        private fun loadBoardPngFallback(isWildTrack: Boolean) {
            val pngPath = if (isWildTrack) WILD_WILDS_PNG else MILD_MILE_PNG
            val bitmap = context.assets.open(pngPath).use { BitmapFactory.decodeStream(it) }
                ?: error("Unable to decode $pngPath")
            val halfWidth = BOARD_WIDTH_METERS * 0.5f
            val halfDepth = BOARD_WIDTH_METERS * (BOARD_ART_HEIGHT / BOARD_ART_WIDTH) * 0.5f
            val positions = floatArrayOf(
                -halfWidth, 0f, halfDepth,
                 halfWidth, 0f, halfDepth,
                -halfWidth, 0f, -halfDepth,
                 halfWidth, 0f, -halfDepth
            )
            val uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
            val indices = shortArrayOf(0, 2, 1, 1, 2, 3)
            val buffers = IntArray(3)
            GLES30.glGenBuffers(3, buffers, 0)
            check(buffers.none { it == 0 }) { "Fallback board VBO allocation failed" }
            vertexBuffer = buffers[0]
            uvBuffer = buffers[1]
            indexBuffer = buffers[2]
            uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer, positions)
            uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, uvBuffer, uvs)
            val indexData = ByteBuffer.allocateDirect(indices.size * 2)
                .order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(indices); position(0) }
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, indexData, GLES30.GL_STATIC_DRAW)
            indexCount = indices.size
            boardTopSurfaceY = 0f
            boardSpaces = fallbackBoardSpaces()
            createBoardTexture(bitmap)
            assetStatus = "${if (isWildTrack) "Wild Wilds" else "Mild Mile"} PNG fallback: 31 posições 2D mapeadas"
            Log.i(TAG, assetStatus)
        }

        private fun fallbackBoardSpaces(): List<BoardSpaceTransform> {
            val centers = buildList {
                add(205f to 102f)
                for (i in 0 until 12) add((456.5f + i * 117.55f) to 102.5f)
                add(1749.5f to 222f)
                add(1749.5f to 344f)
                for (i in 0 until 15) add((1749.5f - i * 117.5f) to 464f)
                add(104.5f to 303f)
            }
            return centers.mapIndexed { index, point ->
                val matrix = FloatArray(16)
                Matrix.setIdentityM(matrix, 0)
                matrix[12] = (point.first / BOARD_ART_WIDTH - 0.5f) * BOARD_WIDTH_METERS
                matrix[13] = 0f
                matrix[14] = (0.5f - point.second / BOARD_ART_HEIGHT) *
                    BOARD_WIDTH_METERS * (BOARD_ART_HEIGHT / BOARD_ART_WIDTH)
                BoardSpaceTransform(BoardSpaceMapping.nodeName(index), matrix)
            }
        }

        private fun uploadFloatBuffer(target: Int, id: Int, values: FloatArray) {
            val data: FloatBuffer = ByteBuffer.allocateDirect(values.size * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values); position(0) }
            GLES30.glBindBuffer(target, id)
            GLES30.glBufferData(target, values.size * 4, data, GLES30.GL_STATIC_DRAW)
        }

        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
            width = w
            height = h.coerceAtLeast(1)
            GLES20.glViewport(0, 0, width, height)
            updateProjection()
            Matrix.setIdentityM(view, 0)
            Log.i(TAG, "OpenGL board viewport: ${width}x$height")
        }

        private fun captureGlError(stage: String) {
            var error = GLES20.glGetError()
            if (error == GLES20.GL_NO_ERROR) return
            val errors = mutableListOf<String>()
            while (error != GLES20.GL_NO_ERROR) {
                errors += "0x${error.toString(16)}"
                error = GLES20.glGetError()
            }
            lastError = "$stage: GL error ${errors.joinToString()}"
            Log.e(TAG, lastError)
        }

        override fun onDrawFrame(gl: GL10?) {
            captureGlError("frame-start")
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            if (program == 0) return
            GLES20.glUseProgram(program)
            // The board uses the calibrated camera projection.
            val canDrawBoard = poseAvailable && indexCount > 0 && textureId != 0
            Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
            if (canDrawBoard) {
            Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
            GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvp, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBuffer)
            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 0, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvBuffer)
            GLES20.glEnableVertexAttribArray(uvHandle)
            GLES20.glVertexAttribPointer(uvHandle, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES30.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glUniform1i(textureHandle, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
            captureGlError("board-draw")
            GLES20.glDisableVertexAttribArray(positionHandle)
            GLES20.glDisableVertexAttribArray(uvHandle)

                drawRunners()
            }

            frameCount++
            if (frameCount == 1L || frameCount % 300L == 0L) {
                Log.i(TAG, "OpenGL board frame=$frameCount status=$assetStatus error=$lastError")
            }
        }

        fun setRunnerPlacements(placements: List<ArRunnerPlacement>) {
            val receivedCount = placements.size
            runnerPlacements = placements.filter {
                it.runnerId.isNotBlank() &&
                    it.logicalSpace in BoardSpaceMapping.FIRST_SPACE..BoardSpaceMapping.LAST_SPACE
            }
            val runnerIds = runnerPlacements.map { it.runnerId }.distinct()
            // Do not allocate GL resources from the state-update event. Keep only
            // the authoritative placements here; textures/VBOs are created lazily
            // by drawRunners(), which is called from onDrawFrame with the EGL
            // context definitely current (same lifecycle as the known-good #724
            // loadRunner() path in onSurfaceCreated).
            Log.i(
                TAG,
                "Runner projection received=$receivedCount accepted=${runnerPlacements.size} " +
                    "ids=${runnerIds.joinToString()} pendingTextures=${runnerIds.filterNot { it in runnerTextures }.joinToString()}"
            )
        }

        private fun ensureRunnerTexture(runnerId: String) {
            if (runnerId in runnerTextures) return

            // Prefer the authored 3D runner model. The suffix after "3Drunner_"
            // is exactly the runner ID used by the corresponding PNG artwork.
            val threeDimensionalAsset = runCatching {
                GlbRunnerAsset.load(context, "ar/runners/3Drunner_${runnerId}.glb")
            }.onFailure { error ->
                Log.i(TAG, "3D runner asset unavailable for $runnerId; using PNG fallback: ${error.message}")
            }.getOrNull()

            val textureBytes: ByteArray
            val vertexValues: FloatArray
            val uvValues: FloatArray
            val indexValues: ShortArray
            val isThreeDimensional: Boolean

            if (threeDimensionalAsset != null) {
                textureBytes = threeDimensionalAsset.textureBytes
                vertexValues = threeDimensionalAsset.positions
                uvValues = threeDimensionalAsset.uvs
                indexValues = threeDimensionalAsset.indices
                isThreeDimensional = true
            } else {
                val bitmap = sequenceOf(
                    "runners/runner_$runnerId.png",
                    "runners/$runnerId.png"
                ).mapNotNull { path ->
                    runCatching {
                        context.assets.open(path).use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                }.firstOrNull() ?: run {
                    Log.w(TAG, "No 3D or PNG runner asset found for $runnerId")
                    return
                }

                val texture = IntArray(1)
                GLES20.glGenTextures(1, texture, 0)
                if (texture[0] == 0) {
                    bitmap.recycle()
                    lastError = "runner-texture-allocation-failed:$runnerId"
                    Log.e(TAG, lastError)
                    return
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
                configureRunnerTexture()
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                bitmap.recycle()

                val spritePositions = floatArrayOf(
                    -0.022f, 0.002f, 0f,
                     0.022f, 0.002f, 0f,
                    -0.022f, 0.078f, 0f,
                     0.022f, 0.078f, 0f
                )
                val spriteUvs = floatArrayOf(
                    0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f
                )
                val expandedSprite = expandRunnerMesh(
                    spritePositions, spriteUvs, shortArrayOf(0, 1, 2, 2, 1, 3)
                )
                val buffers = IntArray(2)
                GLES30.glGenBuffers(2, buffers, 0)
                if (buffers.any { it == 0 }) {
                    GLES30.glDeleteBuffers(2, buffers, 0)
                    GLES20.glDeleteTextures(1, texture, 0)
                    lastError = "runner-vbo-allocation-failed:$runnerId:" + buffers.contentToString()
                    Log.e(TAG, lastError)
                    return
                }
                uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0], expandedSprite.first)
                uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, buffers[1], expandedSprite.second)
                runnerTextures[runnerId] = RunnerTexture(
                    texture[0], runnerId, buffers[0], buffers[1],
                    expandedSprite.first.size / 3, false
                )
                return
            }

            val texture = IntArray(1)
            GLES20.glGenTextures(1, texture, 0)
            if (texture[0] == 0) {
                lastError = "runner-texture-allocation-failed:$runnerId"
                Log.e(TAG, lastError)
                return
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
            configureRunnerTexture()
            val bitmap = BitmapFactory.decodeByteArray(textureBytes, 0, textureBytes.size)
                ?: run {
                    GLES20.glDeleteTextures(1, texture, 0)
                    Log.w(TAG, "Runner texture decode failed for $runnerId")
                    return
                }
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            bitmap.recycle()

            val expandedMesh = expandRunnerMesh(vertexValues, uvValues, indexValues)
            val buffers = IntArray(2)
            GLES30.glGenBuffers(2, buffers, 0)
            if (buffers.any { it == 0 }) {
                GLES30.glDeleteBuffers(2, buffers, 0)
                GLES20.glDeleteTextures(1, texture, 0)
                lastError = "runner-vbo-allocation-failed:$runnerId:" + buffers.contentToString()
                Log.e(TAG, lastError)
                return
            }
            uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0], expandedMesh.first)
            uploadFloatBuffer(GLES30.GL_ARRAY_BUFFER, buffers[1], expandedMesh.second)
            runnerTextures[runnerId] = RunnerTexture(
                texture[0], runnerId, buffers[0], buffers[1],
                expandedMesh.first.size / 3, isThreeDimensional
            )
            Log.i(
                TAG,
                "Loaded " + (if (isThreeDimensional) "3D" else "2D") + " runner $runnerId " +
                    "vertices=" + (expandedMesh.first.size / 3) + "; sourceIndices=" + indexValues.size
            )
        }

        private fun configureRunnerTexture() {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        /**
         * Expand indexed runner geometry to a sequential triangle list.
         * Runner rendering then uses glDrawArrays and does not need an EBO.
         * The board keeps its own indexed GLB path unchanged.
         */
        private fun expandRunnerMesh(
            positions: FloatArray,
            uvs: FloatArray,
            indices: ShortArray
        ): Pair<FloatArray, FloatArray> {
            require(positions.size % 3 == 0) { "Runner positions are not VEC3 data" }
            require(uvs.size % 2 == 0) { "Runner UVs are not VEC2 data" }
            val sourceVertexCount = positions.size / 3
            require(uvs.size / 2 == sourceVertexCount) {
                "Runner POSITION/UV vertex count mismatch"
            }
            require(indices.isNotEmpty() && indices.size % 3 == 0) {
                "Runner indices are not a triangle list"
            }

            val expandedPositions = FloatArray(indices.size * 3)
            val expandedUvs = FloatArray(indices.size * 2)
            indices.forEachIndexed { outputIndex, encodedIndex ->
                val sourceIndex = encodedIndex.toInt() and 0xFFFF
                require(sourceIndex < sourceVertexCount) {
                    "Runner index $sourceIndex exceeds vertex count $sourceVertexCount"
                }
                System.arraycopy(positions, sourceIndex * 3, expandedPositions, outputIndex * 3, 3)
                System.arraycopy(uvs, sourceIndex * 2, expandedUvs, outputIndex * 2, 2)
            }
            return expandedPositions to expandedUvs
        }

        private fun drawRunners() {
            if (runnerPlacements.isEmpty()) return

            // GL object creation is deliberately deferred until this render callback.
            // queueEvent() can deliver placement updates during Activity/surface
            // startup; onDrawFrame guarantees the EGL context is current.
            runnerPlacements.map { it.runnerId }.distinct()
                .filterNot { it in runnerTextures }
                .forEach(::ensureRunnerTexture)

            val grouped = runnerPlacements.groupBy { it.logicalSpace }
            GLES30.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glUniform1i(textureHandle, 0)

            runnerPlacements.forEach { placement ->
                val space = boardSpaces.getOrNull(placement.logicalSpace) ?: return@forEach
                val texture = runnerTextures[placement.runnerId] ?: return@forEach
                val occupants = grouped[placement.logicalSpace].orEmpty()
                val stackIndex = occupants.indexOf(placement)
                val spread = (stackIndex - (occupants.size - 1) / 2f) * 0.026f

                val worldFromSpace = FloatArray(16)
                Matrix.multiplyMM(worldFromSpace, 0, model, 0, space.matrix, 0)
                // Every runner asset uses its authored origin as the foot pivot.
                // The pivot stays just above the board's +Y-facing surface.
                Matrix.translateM(worldFromSpace, 0, spread, 0.003f, 0f)

                if (texture.isThreeDimensional) {
                    // GLB convention: +Y is up and +Z is forward. Turn the model
                    // around the vertical axis on the first half of the track.
                    if (placement.logicalSpace < 14) {
                        Matrix.rotateM(worldFromSpace, 0, 180f, 0f, 1f, 0f)
                    }
                } else {
                    // Keep the existing 2D sprite orientation unchanged.
                    Matrix.scaleM(
                        worldFromSpace, 0,
                        if (placement.logicalSpace < 14) -1f else 1f,
                        1f, 1f
                    )
                }

                Matrix.multiplyMM(mvp, 0, viewProjection, 0, worldFromSpace, 0)
                GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvp, 0)
                captureGlError("runner-uniform:${placement.runnerId}")

                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, texture.vertexBuffer)
                captureGlError("runner-bind-vertices:${placement.runnerId}:buffer=${texture.vertexBuffer}")
                GLES20.glEnableVertexAttribArray(positionHandle)
                GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 0, 0)
                captureGlError("runner-position-attribute:${placement.runnerId}")
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, texture.uvBuffer)
                captureGlError("runner-bind-uv:${placement.runnerId}:buffer=${texture.uvBuffer}")
                GLES20.glEnableVertexAttribArray(uvHandle)
                GLES20.glVertexAttribPointer(uvHandle, 2, GLES20.GL_FLOAT, false, 0, 0)
                captureGlError("runner-uv-attribute:${placement.runnerId}")
                // Runner meshes are expanded to a triangle list at load time.
                // Only vertex/UV VBOs are bound; no runner EBO is needed.
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.textureId)
                captureGlError("runner-bind-texture:${placement.runnerId}:texture=${texture.textureId}")
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, texture.vertexCount)
                captureGlError("runner-draw-arrays:${placement.runnerId}:space=${placement.logicalSpace}:vertices=${texture.vertexCount}")
                GLES20.glDisableVertexAttribArray(positionHandle)
                GLES20.glDisableVertexAttribArray(uvHandle)
            }
        }

        fun setCameraIntrinsics(fx: Float, fy: Float, cx: Float, cy: Float, imageWidth: Int, imageHeight: Int) {
            cameraFx = fx; cameraFy = fy; cameraCx = cx; cameraCy = cy
            cameraImageWidth = imageWidth; cameraImageHeight = imageHeight
            updateProjection()
        }

        private fun updateProjection() {
            if (width <= 0 || height <= 0 || cameraImageWidth <= 0 || cameraImageHeight <= 0 || cameraFx <= 0f || cameraFy <= 0f) return
            val scale = maxOf(width.toFloat() / cameraImageWidth, height.toFloat() / cameraImageHeight)
            val offsetX = (width - cameraImageWidth * scale) * 0.5f
            val offsetY = (height - cameraImageHeight * scale) * 0.5f
            val fx = cameraFx * scale; val fy = cameraFy * scale
            val cx = cameraCx * scale + offsetX; val cy = cameraCy * scale + offsetY
            val near = 0.01f; val far = 100f
            java.util.Arrays.fill(projection, 0f)
            projection[0] = 2f * fx / width
            projection[5] = 2f * fy / height
            projection[8] = 1f - 2f * cx / width
            projection[9] = 2f * cy / height - 1f
            projection[10] = -(far + near) / (far - near)
            projection[11] = -1f
            projection[14] = -(2f * far * near) / (far - near)
        }
        fun setModelMatrix(matrix: FloatArray) {
            System.arraycopy(matrix, 0, model, 0, 16)
            poseAvailable = true
        }

        fun diagnostics(): String {
            val placementsSnapshot = runnerPlacements.toList()
            val runnerIds = placementsSnapshot.map { it.runnerId }.distinct()
            val loadedIds = runnerTextures.keys.sorted()
            return "$assetStatus topY=$boardTopSurfaceY spaces=${boardSpaces.size} " +
                "pose=$poseAvailable runners=${placementsSnapshot.size}/${runnerIds.size} " +
                "ids=${runnerIds.joinToString().ifBlank { "none" }} " +
                "loaded=${loadedIds.joinToString().ifBlank { "none" }} error=$lastError"
        }

        private fun linkProgram(vertex: String, fragment: String): Int {
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
            val result = GLES20.glCreateProgram()
            GLES20.glAttachShader(result, vs)
            GLES20.glAttachShader(result, fs)
            GLES20.glLinkProgram(result)
            val status = IntArray(1)
            GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, status, 0)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            if (status[0] == 0) {
                val log = GLES20.glGetProgramInfoLog(result)
                GLES20.glDeleteProgram(result)
                error("OpenGL program link failed: $log")
            }
            return result
        }

        private fun compileShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                error("OpenGL shader compile failed: $log")
            }
            return shader
        }

        companion object {
            private const val MILD_MILE_GLB = "ar/board/mildmile3Dboard.glb"
            private const val WILD_WILDS_GLB = "ar/board/wildwilds3Dboard.glb"
            private const val MILD_MILE_PNG = "board_mildmile.png"
            private const val WILD_WILDS_PNG = "board_wildwilds.png"
            private const val BOARD_WIDTH_METERS = 0.42f
            private const val BOARD_ART_WIDTH = 1852f
            private const val BOARD_ART_HEIGHT = 566f
            private const val VERTEX_SHADER = """
                uniform mat4 uMvp;
                attribute vec3 aPosition;
                attribute vec2 aUv;
                varying vec2 vUv;
                void main() { gl_Position = uMvp * vec4(aPosition, 1.0); vUv = aUv; }
            """
            private const val FRAGMENT_SHADER = """
                precision mediump float;
                varying vec2 vUv;
                uniform sampler2D uTexture;
                void main() { gl_FragColor = texture2D(uTexture, vUv); }
            """
        }
    }

    companion object { private const val TAG = "OpenGlBoardView" }
}
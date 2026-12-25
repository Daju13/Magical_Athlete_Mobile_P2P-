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
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 3 board renderer. The GLB is decoded from app assets on the GL thread;
 * authored mesh coordinates are preserved without unit-cube normalization.
 *
 * The board and runner share one board-local coordinate frame. The board pose
 * comes from the current OpenCV/AprilTag estimate, and the runner pivot is aligned
 * to the measured top-face plane before the shared pose matrix is applied.
 */
class OpenGlBoardView(context: Context) : GLSurfaceView(context) {
    private val boardRenderer = BoardRenderer(context.applicationContext)

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderMediaOverlay(true)
        setRenderer(boardRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        Log.i(TAG, "OpenGL ES 3 board surface configured")
    }

    fun diagnostics(): String = boardRenderer.diagnostics()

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
        private var boardTopSurfaceY = 0f
        private var boardSpaces: List<BoardSpaceTransform> = emptyList()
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
            loadBoard()
            Log.i(TAG, "OpenGL renderer initialized: $assetStatus")
        }

        private fun loadBoard() {
            try {
                val asset = GlbBoardAsset.load(context, BOARD_ASSET_PATH)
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
                    .order(ByteOrder.nativeOrder()).asShortBuffer().apply {
                        put(asset.indices)
                        position(0)
                    }
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffer)
                GLES30.glBufferData(
                    GLES30.GL_ELEMENT_ARRAY_BUFFER, asset.indices.size * 2,
                    indexData, GLES30.GL_STATIC_DRAW
                )
                indexCount = asset.indices.size

                val bitmap = BitmapFactory.decodeByteArray(asset.textureBytes, 0, asset.textureBytes.size)
                    ?: error("Embedded board PNG decode failed")
                val texture = IntArray(1)
                GLES20.glGenTextures(1, texture, 0)
                textureId = texture[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                bitmap.recycle()
                assetStatus = "GLB OK: ${asset.positions.size / 3} vértices, ${indexCount / 3} triângulos, ${boardSpaces.size} empties carregados, textura carregada"
                Log.i(TAG, "$assetStatus bounds=[${asset.minBounds.contentToString()}..${asset.maxBounds.contentToString()}]")
            } catch (error: Exception) {
                assetStatus = "Falha GLB: ${error.message}"
                lastError = assetStatus
                Log.e(TAG, "Unable to load GLB board", error)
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

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            if (program == 0) return
            GLES20.glUseProgram(program)
            // Board and runner use the same calibrated camera projection.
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
            GLES20.glDisableVertexAttribArray(positionHandle)
            GLES20.glDisableVertexAttribArray(uvHandle)

            }


            frameCount++
            if (frameCount == 1L || frameCount % 300L == 0L) {
                val error = GLES20.glGetError()
                lastError = if (error == GLES20.GL_NO_ERROR) "none" else "GL error 0x${error.toString(16)}"
                Log.i(TAG, "OpenGL board frame=$frameCount status=$assetStatus error=$lastError")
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

        private fun interpolateRigidTransform(from: FloatArray, to: FloatArray, t: Float, out: FloatArray) {
            quaternionFromMatrix(from, runnerFromRotation)
            quaternionFromMatrix(to, runnerToRotation)
            slerp(runnerFromRotation, runnerToRotation, t, runnerCurrentRotation)
            val x = runnerCurrentRotation[0]
            val y = runnerCurrentRotation[1]
            val z = runnerCurrentRotation[2]
            val w = runnerCurrentRotation[3]
            val xx=x*x; val yy=y*y; val zz=z*z
            val xy=x*y; val xz=x*z; val yz=y*z
            val wx=w*x; val wy=w*y; val wz=w*z
            Matrix.setIdentityM(out, 0)
            out[0]=1f-2f*(yy+zz); out[1]=2f*(xy+wz); out[2]=2f*(xz-wy)
            out[4]=2f*(xy-wz); out[5]=1f-2f*(xx+zz); out[6]=2f*(yz+wx)
            out[8]=2f*(xz+wy); out[9]=2f*(yz-wx); out[10]=1f-2f*(xx+yy)
            // Chess-like hop for every single space: rise along the interpolated
            // board normal, then return to the destination surface at t = 1.
            val linearX = from[12] + (to[12] - from[12]) * t
            val linearY = from[13] + (to[13] - from[13]) * t
            val linearZ = from[14] + (to[14] - from[14]) * t
            val hop = kotlin.math.sin(Math.PI.toFloat() * t) * RUNNER_HOP_HEIGHT
            out[12] = linearX + out[4] * hop
            out[13] = linearY + out[5] * hop
            out[14] = linearZ + out[6] * hop
        }

        private fun quaternionFromMatrix(m: FloatArray, q: FloatArray) {
            val m00=m[0]; val m11=m[5]; val m22=m[10]
            val trace=m00+m11+m22
            if (trace>0f) {
                val s=kotlin.math.sqrt(trace+1f)*2f
                q[3]=0.25f*s; q[0]=(m[6]-m[9])/s; q[1]=(m[8]-m[2])/s; q[2]=(m[1]-m[4])/s
            } else if (m00>m11 && m00>m22) {
                val s=kotlin.math.sqrt(1f+m00-m11-m22)*2f
                q[3]=(m[6]-m[9])/s; q[0]=0.25f*s; q[1]=(m[4]+m[1])/s; q[2]=(m[8]+m[2])/s
            } else if (m11>m22) {
                val s=kotlin.math.sqrt(1f+m11-m00-m22)*2f
                q[3]=(m[8]-m[2])/s; q[0]=(m[4]+m[1])/s; q[1]=0.25f*s; q[2]=(m[9]+m[6])/s
            } else {
                val s=kotlin.math.sqrt(1f+m22-m00-m11)*2f
                q[3]=(m[1]-m[4])/s; q[0]=(m[8]+m[2])/s; q[1]=(m[9]+m[6])/s; q[2]=0.25f*s
            }
        }

        private fun slerp(a: FloatArray, b: FloatArray, t: Float, out: FloatArray) {
            var dot=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]+a[3]*b[3]
            val sign=if(dot<0f)-1f else 1f
            dot=kotlin.math.abs(dot).coerceIn(-1f,1f)
            if(dot>0.9995f) {
                var norm=0f
                for(i in 0..3) { out[i]=a[i]+(b[i]*sign-a[i])*t; norm+=out[i]*out[i] }
                val inverse=1f/kotlin.math.sqrt(norm.coerceAtLeast(1e-12f))
                for(i in 0..3) out[i]*=inverse
                return
            }
            val theta=kotlin.math.acos(dot)
            val sinTheta=kotlin.math.sin(theta)
            val wa=kotlin.math.sin((1f-t)*theta)/sinTheta
            val wb=kotlin.math.sin(t*theta)/sinTheta*sign
            for(i in 0..3) out[i]=a[i]*wa+b[i]*wb
        }

        fun diagnostics(): String = "$assetStatus topY=$boardTopSurfaceY spaces=${boardSpaces.size} pose=$poseAvailable error=$lastError"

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
            private const val BOARD_ASSET_PATH = "ar/board/mildmile3Dboard.glb"
            // 0.16 mm separation along the canonical board +Y surface normal.
            private const val RUNNER_CLEARANCE = 0.00016f
            private const val RUNNER_HOP_HEIGHT = 0.012f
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

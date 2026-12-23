package com.magicalathlete.p2p.ar

import android.content.Context
import android.graphics.PixelFormat
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * First-stage OpenGL ES renderer used to validate Android surface composition
 * independently of Filament. Draws a diagnostic cube; GLB loading and AprilTag
 * pose integration are intentionally separate follow-up milestones.
 */
class OpenGlBoardView(context: Context) : GLSurfaceView(context) {

    private val boardRenderer = DiagnosticRenderer()

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderMediaOverlay(true)
        setRenderer(boardRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        Log.i(TAG, "OpenGL ES 3 diagnostic surface configured")
    }

    fun diagnostics(): String = boardRenderer.diagnostics()

    override fun onPause() {
        super.onPause()
    }

    private class DiagnosticRenderer : Renderer {
        private var width = 0
        private var height = 0
        private var program = 0
        private var frameCount = 0L
        private var lastError = "none"
        private val projection = FloatArray(16)
        private val view = FloatArray(16)
        private val model = FloatArray(16)
        private val mvp = FloatArray(16)
        private var positionHandle = 0
        private var colorHandle = 0
        private var mvpHandle = 0
        private lateinit var vertices: FloatBuffer
        private lateinit var colors: FloatBuffer

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
            val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
            program = GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, vertexShader)
                GLES20.glAttachShader(it, fragmentShader)
                GLES20.glLinkProgram(it)
                val status = IntArray(1)
                GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, status, 0)
                if (status[0] == 0) {
                    lastError = GLES20.glGetProgramInfoLog(it)
                    GLES20.glDeleteProgram(it)
                    throw IllegalStateException("OpenGL link failed: $lastError")
                }
            }
            GLES20.glDeleteShader(vertexShader)
            GLES20.glDeleteShader(fragmentShader)
            positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
            colorHandle = GLES20.glGetAttribLocation(program, "aColor")
            mvpHandle = GLES20.glGetUniformLocation(program, "uMvp")
            vertices = floatBuffer(CUBE_VERTICES)
            colors = floatBuffer(CUBE_COLORS)
            Log.i(TAG, "OpenGL renderer initialized; program=$program")
        }

        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
            width = w
            height = h.coerceAtLeast(1)
            GLES20.glViewport(0, 0, width, height)
            Matrix.perspectiveM(projection, 0, 45f, width.toFloat() / height, 0.1f, 20f)
            Log.i(TAG, "OpenGL surface changed: ${width}x$height")
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            if (program == 0 || width == 0 || height == 0) return
            GLES20.glUseProgram(program)
            Matrix.setLookAtM(view, 0, 0f, 0f, 3.2f, 0f, 0f, 0f, 0f, 1f, 0f)
            Matrix.setIdentityM(model, 0)
            // Keep the diagnostic object compact in portrait layouts. This is
            // only the test cube scale; imported game assets retain their own units.
            Matrix.scaleM(model, 0, 0.28f, 0.28f, 0.28f)
            val angle = (System.nanoTime() / 40_000_000L % 360L).toFloat()
            Matrix.rotateM(model, 0, angle, 0.35f, 1f, 0.15f)
            val pv = FloatArray(16)
            Matrix.multiplyMM(pv, 0, projection, 0, view, 0)
            Matrix.multiplyMM(mvp, 0, pv, 0, model, 0)
            GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvp, 0)
            vertices.position(0)
            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 0, vertices)
            colors.position(0)
            GLES20.glEnableVertexAttribArray(colorHandle)
            GLES20.glVertexAttribPointer(colorHandle, 4, GLES20.GL_FLOAT, false, 0, colors)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, CUBE_VERTEX_COUNT)
            GLES20.glDisableVertexAttribArray(positionHandle)
            GLES20.glDisableVertexAttribArray(colorHandle)
            frameCount++
            if (frameCount == 1L || frameCount % 300L == 0L) {
                val error = GLES20.glGetError()
                lastError = if (error == GLES20.GL_NO_ERROR) "none" else "GL error 0x${error.toString(16)}"
                Log.i(TAG, "OpenGL frame=$frameCount viewport=${width}x$height error=$lastError")
            }
        }

        fun diagnostics(): String =
            "renderer=OpenGL ES 3 viewport=${width}x$height frames=$frameCount program=$program error=$lastError"

        private fun compileShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                throw IllegalStateException("OpenGL shader compile failed: $log")
            }
            return shader
        }

        private fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values); position(0) }

        companion object {
            private const val VERTEX_SHADER = """
                uniform mat4 uMvp;
                attribute vec3 aPosition;
                attribute vec4 aColor;
                varying vec4 vColor;
                void main() { gl_Position = uMvp * vec4(aPosition, 1.0); vColor = aColor; }
            """
            private const val FRAGMENT_SHADER = """
                precision mediump float;
                varying vec4 vColor;
                void main() { gl_FragColor = vColor; }
            """
            private const val CUBE_VERTEX_COUNT = 36
            private val CUBE_VERTICES = floatArrayOf(
                -1f,-1f, 1f,  1f,-1f, 1f,  1f, 1f, 1f,  -1f,-1f, 1f,  1f,1f,1f,  -1f,1f,1f,
                -1f,-1f,-1f, -1f,1f,-1f, 1f,1f,-1f, -1f,-1f,-1f, 1f,1f,-1f, 1f,-1f,-1f,
                -1f,1f,-1f, -1f,1f,1f, 1f,1f,1f, -1f,1f,-1f, 1f,1f,1f, 1f,1f,-1f,
                -1f,-1f,-1f, 1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,1f,
                1f,-1f,-1f, 1f,1f,-1f, 1f,1f,1f, 1f,-1f,-1f, 1f,1f,1f, 1f,-1f,1f,
                -1f,-1f,-1f, -1f,-1f,1f, -1f,1f,1f, -1f,-1f,-1f, -1f,1f,1f, -1f,1f,-1f
            )
            private val CUBE_COLORS = FloatArray(CUBE_VERTEX_COUNT * 4).also { data ->
                val faceColors = arrayOf(
                    floatArrayOf(1f,0.2f,0.2f,1f), floatArrayOf(0.2f,1f,0.2f,1f),
                    floatArrayOf(0.2f,0.4f,1f,1f), floatArrayOf(1f,0.8f,0.2f,1f),
                    floatArrayOf(0.8f,0.2f,1f,1f), floatArrayOf(0.2f,1f,1f,1f)
                )
                for (face in 0 until 6) for (vertex in 0 until 6) {
                    val offset = (face * 6 + vertex) * 4
                    faceColors[face].copyInto(data, offset)
                }
            }
        }
    }

    companion object { private const val TAG = "OpenGlBoardView" }
}

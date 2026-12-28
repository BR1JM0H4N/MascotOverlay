package com.brijmohan.overlays

import android.graphics.SurfaceTexture
import android.opengl.*
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Draws a side-by-side (colour | alpha) video as a transparent image. */
class AlphaRenderer(
    private val output: SurfaceTexture, private var w: Int, private var h: Int,
    private val onReady: (Surface) -> Unit
) {
    private val thread = HandlerThread("gl").apply { start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var display: EGLDisplay
    private lateinit var context: EGLContext
    private lateinit var window: EGLSurface
    private lateinit var input: SurfaceTexture
    private lateinit var inputSurface: Surface
    private val matrix = FloatArray(16)
    private var matrixLoc = 0
    private var released = false

    init { gl.post { setup() } }

    fun resize(width: Int, height: Int) { gl.post { w = width; h = height } }
    fun videoSize(width: Int, height: Int) { gl.post { if (!released) input.setDefaultBufferSize(width, height) } }

    private fun setup() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 1)
        val configs = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE), 0, configs, 0, 1, IntArray(1), 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        window = EGL14.eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, window, window, context)

        val program = GLES20.glCreateProgram()
        fun shader(type: Int, src: String) {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src); GLES20.glCompileShader(s); GLES20.glAttachShader(program, s)
        }
        shader(GLES20.GL_VERTEX_SHADER, """
            attribute vec2 pos; varying vec2 uv;
            void main() { uv = pos * 0.5 + 0.5; gl_Position = vec4(pos, 0.0, 1.0); }
        """)
        shader(GLES20.GL_FRAGMENT_SHADER, """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES tex; uniform mat4 m; varying vec2 uv;
            void main() {
              float x = clamp(uv.x * 0.5, 0.001, 0.499);
              vec3 rgb = texture2D(tex, (m * vec4(x, uv.y, 0.0, 1.0)).xy).rgb;
              float a = texture2D(tex, (m * vec4(x + 0.5, uv.y, 0.0, 1.0)).xy).r;
              gl_FragColor = vec4(rgb * a, a);
            }
        """)
        GLES20.glLinkProgram(program); GLES20.glUseProgram(program)
        matrixLoc = GLES20.glGetUniformLocation(program, "m")

        val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        quad.put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0)
        val pos = GLES20.glGetAttribLocation(program, "pos")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)

        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES20.glBindTexture(target, id[0])
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        input = SurfaceTexture(id[0])
        input.setOnFrameAvailableListener({ draw() }, gl)
        inputSurface = Surface(input)
        main.post { if (!released) onReady(inputSurface) }
    }

    private fun draw() {
        if (released) return
        input.updateTexImage()
        input.getTransformMatrix(matrix)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUniformMatrix4fv(matrixLoc, 1, false, matrix, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGL14.eglSwapBuffers(display, window)
    }

    fun release() {
        released = true
        gl.post {
            inputSurface.release(); input.release()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, window)
            EGL14.eglDestroyContext(display, context)
            output.release()
            thread.quitSafely()
        }
    }
}

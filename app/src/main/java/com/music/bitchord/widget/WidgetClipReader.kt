package com.music.bitchord.widget

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Where a decoder puts its pictures so that they can be read as bitmaps of [width] x [height].
 *
 * They go through the GPU because only it can be trusted to know how a decoder lays a picture
 * out. MediaTek's hand over tiled, compressed buffers that say they are plain YUV: read by the
 * CPU, they are green noise.
 *
 * Every call belongs on [handler]'s thread, which [onFrame] is also called on.
 */
internal class WidgetClipReader(
    private val width: Int,
    private val height: Int,
    handler: Handler,
    onFrame: (WidgetClipReader) -> Unit,
) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var target: EGLSurface = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var program = 0
    private val matrix = FloatArray(16)
    private val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())

    /** For the player to draw on. */
    val surface: Surface

    init {
        try {
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "no EGL" }
            val configs = arrayOfNulls<EGLConfig>(1)
            val found = IntArray(1)
            EGL14.eglChooseConfig(
                display,
                intArrayOf(
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_NONE,
                ),
                0, configs, 0, 1, found, 0,
            )
            check(found[0] > 0) { "no EGL config" }
            context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            target = EGL14.eglCreatePbufferSurface(
                display, configs[0], intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE), 0,
            )
            check(EGL14.eglMakeCurrent(display, target, target, context)) { "no EGL surface" }

            val name = IntArray(1)
            GLES20.glGenTextures(1, name, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name[0])
            for ((setting, value) in listOf(
                GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR,
                GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE,
                GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
            )) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, setting, value)
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] == GLES20.GL_TRUE) { "program: ${GLES20.glGetProgramInfoLog(program)}" }

            val made = SurfaceTexture(name[0])
            texture = made
            made.setOnFrameAvailableListener({ onFrame(this) }, handler)
            surface = Surface(made)
        } catch (e: Throwable) {
            texture?.release()
            closeGl()
            throw e
        }
    }

    /** Takes in the newest picture, and says when it was for. */
    fun next(): Long {
        val from = checkNotNull(texture)
        from.updateTexImage()
        return from.timestamp
    }

    /** The picture [next] took in, which is [clipWidth] x [clipHeight], cropped from its centre to fill. */
    fun read(clipWidth: Int, clipHeight: Int): Bitmap {
        checkNotNull(texture).getTransformMatrix(matrix)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        val corners = ByteBuffer.allocateDirect(CORNERS.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        corners.put(CORNERS).position(0)
        val corner = GLES20.glGetAttribLocation(program, "corner")
        GLES20.glEnableVertexAttribArray(corner)
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "place"), 1, false, matrix, 0)
        val (across, down) = WidgetClip.shown(clipWidth, clipHeight, width, height)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "shown"), across, down)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        pixels.position(0)
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        val error = GLES20.glGetError()
        check(error == GLES20.GL_NO_ERROR) { "GL error $error" }
        pixels.position(0)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(pixels) }
    }

    /** Once the player no longer draws on [surface]. */
    fun close() {
        texture?.setOnFrameAvailableListener(null)
        surface.release()
        texture?.release()
        texture = null
        closeGl()
    }

    private fun closeGl() {
        // The display is the whole app's, so it is left as it is.
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (target != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, target)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        target = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        EGL14.eglReleaseThread()
    }

    private fun shader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] == GLES20.GL_TRUE) { "shader: ${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private companion object {
        val CORNERS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

        /** Drawn upside down: OpenGL reads back from the bottom row, and a bitmap starts at the top. */
        const val VERTEX = """
            attribute vec2 corner;
            uniform mat4 place;
            uniform vec2 shown;
            varying vec2 at;
            void main() {
                gl_Position = vec4(corner, 0.0, 1.0);
                vec2 clip = vec2(corner.x, -corner.y) * shown * 0.5 + 0.5;
                at = (place * vec4(clip, 0.0, 1.0)).xy;
            }
        """

        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying highp vec2 at;
            uniform samplerExternalOES clip;
            void main() {
                gl_FragColor = vec4(texture2D(clip, at).rgb, 1.0);
            }
        """
    }
}

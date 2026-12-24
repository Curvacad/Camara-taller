package es.curvacad.scan

import android.opengl.GLES11Ext
import android.opengl.GLES20
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Dibuja la imagen de la cámara a pantalla completa. */
class Fondo {
    var textura = 0
        private set
    private var prog = 0
    private val ndc = buf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv = buf(FloatArray(8))
    private var listo = false

    private fun buf(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    fun crear() {
        listo = false
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        textura = t[0]
        val tg = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES20.glBindTexture(tg, textura)
        GLES20.glTexParameteri(tg, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(tg, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(tg, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(tg, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        prog = GLES20.glCreateProgram()
        sombreador(GLES20.GL_VERTEX_SHADER, "attribute vec4 p;attribute vec2 u;varying vec2 v;void main(){gl_Position=p;v=u;}")
        sombreador(
            GLES20.GL_FRAGMENT_SHADER,
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES t;void main(){gl_FragColor=texture2D(t,v);}"
        )
        GLES20.glLinkProgram(prog)
    }

    private fun sombreador(tipo: Int, src: String) {
        val s = GLES20.glCreateShader(tipo)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        GLES20.glAttachShader(prog, s)
    }

    fun dibujar(frame: Frame) {
        if (!listo || frame.hasDisplayGeometryChanged()) {
            ndc.position(0); uv.position(0)
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc, Coordinates2d.TEXTURE_NORMALIZED, uv
            )
            listo = true
        }
        if (frame.timestamp == 0L) return
        ndc.position(0); uv.position(0)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(prog)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textura)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "t"), 0)
        val p = GLES20.glGetAttribLocation(prog, "p")
        val u = GLES20.glGetAttribLocation(prog, "u")
        GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, ndc)
        GLES20.glVertexAttribPointer(u, 2, GLES20.GL_FLOAT, false, 0, uv)
        GLES20.glEnableVertexAttribArray(p)
        GLES20.glEnableVertexAttribArray(u)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(p)
        GLES20.glDisableVertexAttribArray(u)
    }
}

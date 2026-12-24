package es.curvacad.scan

import android.opengl.GLES20
import com.google.ar.core.Frame
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Copia pequeña y en grises de lo que se ve en pantalla. Solo desde el hilo de dibujo. */
class Lectura {
    private var fbo = 0
    private var tex = 0
    var w = 0
        private set
    var h = 0
        private set
    private var buf: ByteBuffer? = null

    fun crear(ancho: Int, alto: Int) {
        w = 360
        h = w * alto / ancho
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        tex = t[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenFramebuffers(1, t, 0)
        fbo = t[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
    }

    fun leer(f: Frame, fondo: Fondo, ancho: Int, alto: Int): ByteArray? {
        val b = buf ?: return null
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
        fondo.dibujar(f)
        b.position(0)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, ancho, alto)
        val a = ByteArray(w * h * 4)
        b.position(0)
        b.get(a)
        val g = ByteArray(w * h)
        for (y in 0 until h) {
            var k = (h - 1 - y) * w * 4 // OpenGL empieza por abajo
            for (x in 0 until w) {
                g[y * w + x] = (((a[k].toInt() and 255) * 77 + (a[k + 1].toInt() and 255) * 150 + (a[k + 2].toInt() and 255) * 29) shr 8).toByte()
                k += 4
            }
        }
        return g
    }
}

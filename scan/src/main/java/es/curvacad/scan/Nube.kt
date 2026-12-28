package es.curvacad.scan

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/** Nube de puntos de la pieza: un dedo la gira y dos la acercan o la mueven. */
class Nube(c: Context) : GLSurfaceView(c), GLSurfaceView.Renderer {
    @Volatile private var datos: ByteBuffer? = null
    @Volatile private var cuantos = 0
    @Volatile private var paso = .002f
    @Volatile private var radio = .3f
    @Volatile private var az = 25f
    @Volatile private var el = 12f
    @Volatile private var zoom = 1f
    @Volatile private var mx = 0f
    @Volatile private var my = 0f
    private var prog = 0
    private var w = 1
    private var h = 1
    private var ux = 0f
    private var uy = 0f
    private var dedos = 0
    private val pellizco = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { zoom = (zoom * g.scaleFactor).coerceIn(.5f, 12f); requestRender(); return true }
    })

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Puntos con x a la derecha, y hacia abajo y z hacia la pared. */
    fun pon(p: FloatArray, color: IntArray, pasoM: Double) {
        val n = color.size
        if (n == 0) return
        val a = FloatArray(3) { 1e9f }
        val b = FloatArray(3) { -1e9f }
        for (i in 0 until n) for (k in 0..2) { a[k] = minOf(a[k], p[3 * i + k]); b[k] = maxOf(b[k], p[3 * i + k]) }
        val m = ByteBuffer.allocateDirect(n * 16).order(ByteOrder.nativeOrder())
        for (i in 0 until n) {
            m.putFloat(p[3 * i] - (a[0] + b[0]) / 2).putFloat(-(p[3 * i + 1] - (a[1] + b[1]) / 2)).putFloat(-(p[3 * i + 2] - (a[2] + b[2]) / 2))
            val c = color[i]
            m.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put(-1)
        }
        m.position(0)
        radio = max(b[0] - a[0], max(b[1] - a[1], b[2] - a[2])) / 2
        paso = pasoM.toFloat()
        cuantos = n
        datos = m
        requestRender()
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pellizco.onTouchEvent(e)
        var x = 0f
        var y = 0f
        for (i in 0 until e.pointerCount) { x += e.getX(i) / e.pointerCount; y += e.getY(i) / e.pointerCount }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && e.pointerCount == dedos) {
            if (dedos == 1) { az += (x - ux) * .3f; el = (el + (y - uy) * .3f).coerceIn(-89f, 89f) }
            else { mx += (x - ux) / height * 2; my -= (y - uy) / height * 2 }
            requestRender()
        }
        dedos = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) 0 else e.pointerCount
        ux = x
        uy = y
        return true
    }

    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        fun s(t: Int, f: String) = GLES20.glCreateShader(t).also { GLES20.glShaderSource(it, f); GLES20.glCompileShader(it) }
        prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, s(GLES20.GL_VERTEX_SHADER, "uniform mat4 m;uniform float t;attribute vec3 p;attribute vec3 c;varying vec3 v;void main(){gl_Position=m*vec4(p,1.);gl_PointSize=max(2.,t/gl_Position.w);v=c;}"))
        GLES20.glAttachShader(prog, s(GLES20.GL_FRAGMENT_SHADER, "precision mediump float;varying vec3 v;void main(){gl_FragColor=vec4(v,1.);}"))
        GLES20.glBindAttribLocation(prog, 0, "p")
        GLES20.glBindAttribLocation(prog, 1, "c")
        GLES20.glLinkProgram(prog)
    }

    override fun onSurfaceChanged(g: GL10?, a: Int, b: Int) { w = a; h = max(1, b); GLES20.glViewport(0, 0, a, b) }

    override fun onDrawFrame(g: GL10?) {
        GLES20.glClearColor(.93f, .93f, .90f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val d = datos ?: return
        val pr = FloatArray(16)
        val vi = FloatArray(16)
        val t = FloatArray(16)
        val f = 2.4f
        val as1 = w.toFloat() / h
        // cabe entera también en una pantalla estrecha
        val dist = radio * 1.35f * f / minOf(1f, as1 * 1.25f)
        val k = 1f / f
        Matrix.frustumM(pr, 0, -k * as1 * .05f * dist, k * as1 * .05f * dist, -k * .05f * dist, k * .05f * dist, .05f * dist, 6f * dist)
        Matrix.setIdentityM(vi, 0)
        Matrix.translateM(vi, 0, 0f, 0f, -dist)
        Matrix.scaleM(vi, 0, zoom.coerceAtMost(12f), zoom, 1f)
        Matrix.rotateM(vi, 0, el, 1f, 0f, 0f)
        Matrix.rotateM(vi, 0, az, 0f, 1f, 0f)
        Matrix.multiplyMM(t, 0, pr, 0, vi, 0)
        val mv = FloatArray(16)
        Matrix.setIdentityM(mv, 0)
        mv[12] = mx * h / w
        mv[13] = my
        // mueve en pantalla, después de la perspectiva
        val m = FloatArray(16)
        for (c in 0..3) { for (r in 0..3) m[c * 4 + r] = t[c * 4 + r]; m[c * 4] += mv[12] * t[c * 4 + 3]; m[c * 4 + 1] += mv[13] * t[c * 4 + 3] }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(prog)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "m"), 1, false, m, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "t"), paso * 1.5f * f * h / 2 * zoom)
        val q = d.duplicate().order(ByteOrder.nativeOrder())
        q.position(0)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 16, q)
        val r = d.duplicate().order(ByteOrder.nativeOrder())
        r.position(12)
        GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(1, 3, GLES20.GL_UNSIGNED_BYTE, true, 16, r)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, cuantos)
    }
}

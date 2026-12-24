package es.curvacad.scan

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class FijadorTest {
    private val w = 180
    private val h = 390

    private fun ruido(x: Float, y: Float, s: Int): Float {
        fun r(i: Int, j: Int): Float { val n = sin((i * 127.1 + j * 311.7 + s * 74.7)) * 43758.5453; return (n - Math.floor(n)).toFloat() }
        val i = Math.floor(x.toDouble()).toInt()
        val j = Math.floor(y.toDouble()).toInt()
        val a = x - i
        val b = y - j
        return (r(i, j) * (1 - a) + r(i + 1, j) * a) * (1 - b) + (r(i, j + 1) * (1 - a) + r(i + 1, j + 1) * a) * b
    }

    /** Pieza cuadrada con dibujo a z=0 delante de una pared a z=-fondo. La cámara mira hacia el origen. */
    private fun vista(cx: Float, cy: Float, cz: Float, medio: Float, fondo: Float, paredLisa: Boolean): Vista {
        val pos = floatArrayOf(cx, cy, cz)
        val l = sqrt(cx * cx + cy * cy + cz * cz)
        val z = floatArrayOf(cx / l, cy / l, cz / l)
        val lx = sqrt(z[2] * z[2] + z[0] * z[0])
        val x = floatArrayOf(z[2] / lx, 0f, -z[0] / lx)
        val y = floatArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
        val v = FloatArray(16)
        for (c in 0..2) { v[c * 4] = x[c]; v[c * 4 + 1] = y[c]; v[c * 4 + 2] = z[c] }
        fun d(a: FloatArray) = -(a[0] * pos[0] + a[1] * pos[1] + a[2] * pos[2])
        v[12] = d(x); v[13] = d(y); v[14] = d(z); v[15] = 1f
        val fx = 1 / tan(Math.toRadians(23.0)).toFloat()
        val p = FloatArray(16)
        p[0] = fx; p[5] = fx * w / h; p[10] = -(20f + .05f) / (20f - .05f); p[11] = -1f; p[14] = -2 * 20f * .05f / (20f - .05f)
        val vp = FloatArray(16)
        for (c in 0..3) for (r in 0..3) vp[c * 4 + r] = (0..3).sumOf { (p[it * 4 + r] * v[c * 4 + it]).toDouble() }.toFloat()
        val g = ByteArray(w * h)
        val s = Vista(g, w, h, vp, pos)
        val inv = invertir(vp)
        for (j in 0 until h) for (i in 0 until w) {
            val r = s.rayo(i.toFloat(), j.toFloat(), inv)
            var t = -cz / r[2]
            val a = cx + r[0] * t
            val b = cy + r[1] * t
            val c = if (kotlin.math.abs(a) < medio && kotlin.math.abs(b) < medio) 30 + 190 * ruido(a * 90, b * 90, 1)
            else if (paredLisa) 200f + ((i * 7 + j * 13) % 5)
            else { t = (-fondo - cz) / r[2]; 60 + 150 * ruido((cx + r[0] * t) * 45, (cy + r[1] * t) * 45, 2) }
            g[j * w + i] = c.toInt().coerceIn(0, 255).toByte()
        }
        return s
    }

    private fun probar(dist: Float, medio: Float, lisa: Boolean): FloatArray {
        val f = Fijador(vista(0f, .01f, dist, medio, .06f, lisa), w / 2f, h / 2f)
        assertTrue("detalle", f.valido)
        var a = 0.0
        while (!f.listo && a < 14) {
            a += 1.0
            val t = Math.toRadians(a)
            f.mirar(vista((sin(t) * dist).toFloat(), .02f, (cos(t) * dist).toFloat(), medio, .06f, lisa))
        }
        assertTrue("fijado a $dist m, angulo ${f.angulo}", f.listo)
        return f.punto!!
    }

    @Test fun fijaLaPiezaYNoLaPared() {
        for ((d, m) in listOf(.4f to .05f, .7f to .1f, 1.5f to .3f)) for (lisa in listOf(true, false)) {
            val p = probar(d, m, lisa)
            val e = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2])
            assertTrue("a $d m, pared lisa $lisa: error $e", e < .025f * d)
        }
    }

    @Test fun dosToquesDanElCentro() {
        val c = floatArrayOf(.2f, 1.1f, -.8f)
        fun toque(o: FloatArray, e: Float): Pair<FloatArray, FloatArray> {
            val d = floatArrayOf(c[0] - o[0], c[1] + e - o[1], c[2] - o[2])
            val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            return Pair(o, FloatArray(3) { d[it] / l })
        }
        val a = toque(floatArrayOf(.2f, 1.2f, .2f), .01f)
        val b = toque(floatArrayOf(-.5f, 1.2f, -.1f), -.01f)
        val r = cruce(a.first, a.second, b.first, b.second)!!
        for (i in 0..2) assertEquals(c[i], r.first[i], .015f)
        assertTrue(r.second < .025f)
        // Casi desde el mismo sitio no vale.
        val m = toque(floatArrayOf(.1f, 1.2f, .2f), 0f)
        assertNull(cruce(a.first, a.second, m.first, m.second))
    }

    @Test fun loLisoNoSirve() {
        val g = ByteArray(w * h) { (200 + it % 3).toByte() }
        val v = vista(0f, 0f, .7f, .1f, .06f, true)
        assertFalse(Fijador(Vista(g, w, h, v.vp, v.pos), w / 2f, h / 2f).valido)
    }

    @Test fun sinMoverseNoFija() {
        val f = Fijador(vista(0f, 0f, .7f, .1f, .06f, true), w / 2f, h / 2f)
        repeat(20) { f.mirar(vista(0f, 0f, .7f, .1f, .06f, true)) }
        assertFalse(f.listo)
        assertEquals(0f, f.progreso, 0f)
    }
}

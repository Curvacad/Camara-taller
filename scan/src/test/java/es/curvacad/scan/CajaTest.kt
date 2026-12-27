package es.curvacad.scan

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class CajaTest {
    private val w = 360
    private val h = 780
    private val semilla = java.util.Random(5)
    /** Varillas de una pieza: x, profundidad, y0, y1, medio grosor. */
    private val varillas = List(26) {
        floatArrayOf((-.28f + .56f * it / 25 + .012f * (semilla.nextFloat() - .5f)).coerceIn(-.28f, .28f), .02f + .12f * semilla.nextFloat(), -.25f + .2f * semilla.nextFloat(), .05f + .2f * semilla.nextFloat(), if (it % 4 == 0) .012f else .003f)
    }

    private fun camara(cx: Float, cy: Float, cz: Float): Vista {
        val pos = floatArrayOf(cx, cy, cz)
        val l = sqrt(cx * cx + cy * cy + cz * cz)
        val z = floatArrayOf(cx / l, cy / l, cz / l)
        val lx = hypot(z[2], z[0])
        val x = floatArrayOf(z[2] / lx, 0f, -z[0] / lx)
        val y = floatArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
        val v = FloatArray(16)
        for (c in 0..2) { v[c * 4] = x[c]; v[c * 4 + 1] = y[c]; v[c * 4 + 2] = z[c] }
        fun d(a: FloatArray) = -(a[0] * cx + a[1] * cy + a[2] * cz)
        v[12] = d(x); v[13] = d(y); v[14] = d(z); v[15] = 1f
        val fx = 1 / tan(Math.toRadians(21.0)).toFloat()
        val p = FloatArray(16)
        p[0] = fx; p[5] = fx * w / h; p[10] = -(20f + .05f) / (20f - .05f); p[11] = -1f; p[14] = -2 * 20f * .05f / (20f - .05f)
        val vp = FloatArray(16)
        for (c in 0..3) for (r in 0..3) vp[c * 4 + r] = (0..3).sumOf { (p[it * 4 + r] * v[c * 4 + it]).toDouble() }.toFloat()
        val g = ByteArray(w * h) { (185 + (it % w) * 20 / w + (it * 31 % 7)).toByte() }
        val s = Vista(g, w, h, vp, pos)
        val a = FloatArray(2)
        val b = FloatArray(2)
        for (q in varillas) {
            s.proyectar(floatArrayOf(q[0], q[3], q[1]), a)
            s.proyectar(floatArrayOf(q[0], q[2], q[1]), b)
            val n = 700
            val m = maxOf(1f, q[4] / l * fx * w / 2)
            for (k in 0..n) {
                val px = a[0] + (b[0] - a[0]) * k / n
                val py = (a[1] + (b[1] - a[1]) * k / n).toInt()
                for (i in (px - m).toInt()..(px + m).toInt()) if (i in 0 until w && py in 0 until h) g[py * w + i] = 60
            }
        }
        return s
    }

    @Test fun encuentraLaPiezaEncuadrada() {
        val v = camara(0f, 0f, 1.15f)
        val l = Localizador(v, Rect2(w * .04f, h * .2f, w * .96f, h * .8f))
        assertTrue(l.valido)
        var a = 0.0
        while (!l.listo && a < 15) { a += 1.0; val t = Math.toRadians(a); l.mirar(camara((sin(t) * 1.15).toFloat(), 0f, (cos(t) * 1.15).toFloat())) }
        assertTrue("sin localizar, ${l.progreso}", l.listo)
        val c = l.centro!!
        val k = l.caja!!
        assertEquals(0f, c[0], .03f)
        assertEquals(0f, c[1], .05f)
        assertEquals(.08f, c[2], .07f)
        assertTrue("ancho ${k.medios[0]}", k.medios[0] in .27f..(.36f))
        // Todas las varillas dentro, con un poco de holgura.
        for (q in varillas) assertTrue(abs(q[0] - c[0]) < k.medios[0] * 1.1f)
    }

    @Test fun conElFondoLlenoUsaElRecuadro() {
        val g = ByteArray(w * h) { ((it / 9 % 2) * 120 + 60).toByte() }
        val r = Rect2(20f, 150f, 340f, 600f)
        assertSame(r, buscarPieza(Vista(g, w, h, FloatArray(16), FloatArray(3)), r))
    }

    @Test fun recuperaElCentroTrasUnSalto() {
        val c = floatArrayOf(0f, 0f, .08f)
        val s = Seguidor(w, 80f)
        val o = FloatArray(2)
        fun medida(v: Vista, p: FloatArray) = Medida.de(v.pos, v.rayo(w / 2f, h / 2f, invertir(v.vp)), p)
        for (g in listOf(0.0, 3.5, 7.0)) {
            val t = Math.toRadians(g)
            val v = camara((sin(t) * 1.15).toFloat(), 0f, (cos(t) * 1.15).toFloat())
            val m = medida(v, c)
            v.proyectar(c, o)
            s.guardar(v, o[0], o[1], m.az, m.el, m.dist)
        }
        assertEquals(3, s.total)
        val t = Math.toRadians(9.0)
        val v = camara((sin(t) * 1.15).toFloat(), 0f, (cos(t) * 1.15).toFloat())
        val bien = medida(v, c)
        v.proyectar(c, o)
        assertFalse(s.mirar(v, o[0], o[1], bien.az, bien.el, bien.dist)!!.hayQueMover(w))
        val mal = floatArrayOf(.035f, -.01f, .08f)
        val m = medida(v, mal)
        v.proyectar(mal, o)
        val r = s.mirar(v, o[0], o[1], m.az, m.el, m.dist)!!
        assertTrue(r.hayQueMover(w))
        val q = enPantalla(v, mal, o[0] + r.dx, o[1] + r.dy)
        assertEquals(c[0], q[0], .012f)
        assertEquals(c[1], q[1], .012f)
        assertNull(s.mirar(v, o[0], o[1], 40f, 0f, 1.15f))
    }

    @Test fun laCajaRodeaElCentro() {
        val c = floatArrayOf(1f, 2f, 3f)
        val k = Caja.de(floatArrayOf(1f, 2f, 4f), c, .3f, .4f, .1f)
        val e = k.esquinas(c)
        assertEquals(8, e.size)
        assertEquals(1f, e.map { it[0] }.average().toFloat(), 1e-4f)
        assertEquals(.6f, e.maxOf { it[0] } - e.minOf { it[0] }, 1e-4f)
        assertEquals(.8f, e.maxOf { it[1] } - e.minOf { it[1] }, 1e-4f)
        assertEquals(.2f, e.maxOf { it[2] } - e.minOf { it[2] }, 1e-4f)
    }
}

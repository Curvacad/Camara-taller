package es.curvacad.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Escena inventada: pared en z = 0 con un bloque de 12 x 20 x 8 cm que sale hacia +z; mundo con y hacia arriba. */
class CalculoTest {
    private val f = 2100.0
    private val an = 2250
    private val al = 3000

    private fun camara(az: Double, el: Double, d: Double): Vista3 {
        val c = doubleArrayOf(d * sin(az) * cos(el), d * sin(el), d * cos(az) * cos(el))
        val z = DoubleArray(3) { -c[it] / d }
        val x = doubleArrayOf(-z[2], .0, z[0]).let { v -> val l = sqrt(v[0] * v[0] + v[2] * v[2]); DoubleArray(3) { v[it] / l } }
        val y = doubleArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
        return Vista3(x + y + z, c)
    }

    private fun camaras(paso: Double) = ArrayList<Vista3>().apply { for (e in listOf(-28, 0, 20)) for (a in 0..(90 / paso).toInt()) add(camara(Math.toRadians(-45 + a * paso), Math.toRadians(e.toDouble()), .6)) }

    private fun puntos(n: Int, r: Random) = Array(n) { if (it % 2 == 0) doubleArrayOf(r.nextDouble() * .5 - .25, r.nextDouble() * .6 - .3, .0) else doubleArrayOf(r.nextDouble() * .12 - .06, r.nextDouble() * .2 - .1, .08) }

    private fun proyecta(v: Vista3, p: DoubleArray): DoubleArray { val q = DoubleArray(3) { k -> (0..2).sumOf { v.R[3 * k + it] * (p[it] - v.c[it]) } }; return doubleArrayOf(q[0] / q[2] * f + an / 2.0, q[1] / q[2] * f + al / 2.0) }

    @Test fun corrigeLaPosicionDelAr() {
        val r = Random(5); val V = camaras(15.0); val P = puntos(1200, r); val D = Array(P.size) { ByteArray(128).also { b -> r.nextBytes(b); for (i in b.indices) b[i] = ((b[i].toInt() and 255) / 4).toByte() } }
        val fotos = V.map { v ->
            val l = P.indices.map { Pair(it, proyecta(v, P[it])) }.filter { it.second[0] in 5.0..an - 5.0 && it.second[1] in 5.0..al - 5.0 }
            val d = ByteArray(l.size * 128); l.forEachIndexed { k, q -> for (i in 0 until 128) d[k * 128 + i] = (D[q.first][i] + r.nextInt(3)).toByte() }
            Rasgos(l.size, FloatArray(l.size) { (l[it].second[0] + r.nextGaussian() * .3).toFloat() }, FloatArray(l.size) { (l[it].second[1] + r.nextGaussian() * .3).toFloat() }, d)
        }
        val ex = Executors.newFixedThreadPool(2)
        val mal = V.map { v -> Vista3(v.R.copyOf(), DoubleArray(3) { v.c[it] + r.nextGaussian() * .006 }) }
        val c = Colocador(fotos, mal, Lente(f * 1.01, an / 2.0, al / 2.0), an, al, DoubleArray(3), ex) { _, _ -> }.coloca()
        ex.shutdown()
        fun lejos(a: Vista3, b: Vista3) = sqrt((0..2).sumOf { (a.c[it] - b.c[it]) * (a.c[it] - b.c[it]) })
        val antes = V.indices.map { lejos(V[it], mal[it]) }.average(); val luego = V.indices.map { lejos(V[it], c.vistas[it]) }.average()
        assertTrue("error ${c.error}", c.error < 1.0)
        assertTrue("antes $antes, después $luego", luego < antes / 2 && luego < .004)
        assertEquals(f, c.lente.f, f * .01)
    }

    @Test fun mideUnBloque() {
        val r = Random(2); val V = camaras(4.5); val P = puntos(3000, r)
        val C = Colocadas(V.toTypedArray(), Lente(f, an / 2.0, al / 2.0), P.flatMap { it.toList() }.toDoubleArray(), IntArray(P.size) { 9 }, .5, IntArray(V.size) { 200 }, 9999)
        val lee = { i: Int, e: Float ->
            val w = (an * e).toInt(); val h = (al * e).toInt(); val v = V[i]
            Imagen(w, h, IntArray(w * h) { k ->
                val a = ((k % w + .5) / e - an / 2.0) / f; val b = ((k / w + .5) / e - al / 2.0) / f
                val d = DoubleArray(3) { v.R[it] * a + v.R[3 + it] * b + v.R[6 + it] }
                // corte con el bloque por sus tres pares de caras
                var t0 = .0; var t1 = 1e9; val lo = doubleArrayOf(-.06, -.1, .0); val hi = doubleArrayOf(.06, .1, .08)
                for (q in 0..2) { val x = (lo[q] - v.c[q]) / d[q]; val y = (hi[q] - v.c[q]) / d[q]; t0 = maxOf(t0, minOf(x, y)); t1 = minOf(t1, maxOf(x, y)) }
                if (t0 < t1) 0xff902020.toInt() else { val t = -v.c[2] / d[2]; val g = 200 + (12 * sin((v.c[0] + d[0] * t) * 60) * cos((v.c[1] + d[1] * t) * 50)).toInt(); -0x1000000 or (g shl 16) or (g shl 8) or g }
            }, 0f, 0f, e)
        }
        val ex = Executors.newFixedThreadPool(2)
        val m = Medidor(C, an, al, DoubleArray(3), ex, lee) { _, _ -> }.mide()
        ex.shutdown()
        assertTrue("ancho ${m.ancho}", abs(m.ancho - .12) < .010)
        // con tres alturas de cámara, un techo plano y macizo sale algo alto: es el límite de tallar por siluetas
        assertTrue("alto ${m.alto}", m.alto > .195 && m.alto < .220)
        assertTrue("fondo ${m.fondo}", abs(m.fondo - .08) < .008)
    }
}

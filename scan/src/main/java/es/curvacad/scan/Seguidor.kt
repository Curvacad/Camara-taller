package es.curvacad.scan

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Cuánto se ha corrido el centro respecto a donde lo pone el AR, en píxeles de la vista. */
class Corrimiento(val dx: Float, val dy: Float, val valor: Float, val sinMover: Float) {
    fun hayQueMover(w: Int) = valor > .62f && valor > sinMover + .07f && hypot(dx, dy) > w * .012f
    fun coincide(w: Int) = valor > .58f && hypot(dx, dy) <= w * .012f || sinMover > .7f
}

/**
 * Recuerda cómo se ve el centro de la pieza desde cada sitio. Si el AR se descoloca de golpe,
 * compara la imagen con el recuerdo más cercano y dice dónde está el centro de verdad.
 */
class Seguidor(w: Int, medioPieza: Float) {
    private class Hoja(val az: Float, val el: Float, val dist: Float, val p: FloatArray)

    private val medio = medioPieza.toInt().coerceIn(w / 9, w / 5)
    private val paso = maxOf(1, medio / 16)
    private val alcance = w / 8
    private val hojas = ArrayList<Hoja>()
    val total get() = hojas.size

    private fun muestra(v: Vista, x: Float, y: Float, k: Float): FloatArray? {
        val n = medio / paso
        if (!v.dentro(x - medio * k, y - medio * k) || !v.dentro(x + medio * k, y + medio * k)) return null
        val p = FloatArray((2 * n + 1) * (2 * n + 1))
        var i = 0
        for (b in -n..n) for (a in -n..n) p[i++] = v.valor(x + a * paso * k, y + b * paso * k)
        var m = 0f
        for (q in p) m += q
        m /= p.size
        var s = 0f
        for (j in p.indices) { p[j] -= m; s += p[j] * p[j] }
        s = sqrt(s)
        if (s / sqrt(p.size.toFloat()) < 5f) return null
        for (j in p.indices) p[j] /= s
        return p
    }

    private fun cercana(az: Float, el: Float) = hojas
        .filter { abs(it.az - az) <= 5.5f && abs(it.el - el) <= 6f }
        .minByOrNull { hypot(it.az - az, it.el - el) }

    fun conoce(az: Float, el: Float) = cercana(az, el) != null

    /** Guarda la vista si por aquí aún no había ninguna. */
    fun guardar(v: Vista, x: Float, y: Float, az: Float, el: Float, dist: Float) {
        if (hojas.any { hypot(it.az - az, it.el - el) < 2.2f }) return
        val p = muestra(v, x, y, 1f) ?: return
        hojas.add(Hoja(az, el, dist, p))
        if (hojas.size > 260) hojas.removeAt(1)
    }

    fun mirar(v: Vista, x: Float, y: Float, az: Float, el: Float, dist: Float): Corrimiento? {
        val h = cercana(az, el) ?: return null
        val k = (h.dist / dist).coerceIn(.75f, 1.33f)
        fun s(dx: Float, dy: Float): Float {
            val p = muestra(v, x + dx, y + dy, k) ?: return -1f
            var t = 0f
            for (i in p.indices) t += p[i] * h.p[i]
            return t
        }
        val cero = s(0f, 0f)
        // Con varillas repetidas hay muchos sitios parecidos: a igualdad, gana el más cercano.
        fun nota(q: Float, dx: Float, dy: Float) = q - .16f * hypot(dx, dy) / alcance
        var bx = 0f
        var by = 0f
        var m = cero
        var n = cero
        fun probar(dx: Float, dy: Float) {
            val q = s(dx, dy)
            val t = nota(q, dx, dy)
            if (t > n) { n = t; m = q; bx = dx; by = dy }
        }
        for (j in -alcance..alcance step 3) for (i in -alcance..alcance step 3) probar(i.toFloat(), j.toFloat())
        val cx = bx
        val cy = by
        for (j in -2..2) for (i in -2..2) probar(cx + i, cy + j)
        return Corrimiento(bx, by, m, cero)
    }
}

/** El punto que se ve en (x, y) a la misma distancia hacia delante que c. */
fun enPantalla(v: Vista, c: FloatArray, x: Float, y: Float): FloatArray {
    val inv = invertir(v.vp)
    val f = v.rayo(v.w / 2f, v.h / 2f, inv)
    val z = (0..2).sumOf { ((c[it] - v.pos[it]) * f[it]).toDouble() }.toFloat()
    val r = v.rayo(x, y, inv)
    val k = r[0] * f[0] + r[1] * f[1] + r[2] * f[2]
    return FloatArray(3) { v.pos[it] + r[it] / k * z }
}

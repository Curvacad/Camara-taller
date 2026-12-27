package es.curvacad.scan

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt

/** Imagen en grises de lo que se ve en pantalla, con la matriz que lleva del mundo a la pantalla. */
class Vista(val gris: ByteArray, val w: Int, val h: Int, val vp: FloatArray, val pos: FloatArray) {
    /** Mundo a píxel; devuelve false si queda detrás. */
    fun proyectar(p: FloatArray, o: FloatArray): Boolean {
        val c = vp[3] * p[0] + vp[7] * p[1] + vp[11] * p[2] + vp[15]
        if (c <= 1e-4f) return false
        o[0] = ((vp[0] * p[0] + vp[4] * p[1] + vp[8] * p[2] + vp[12]) / c + 1) / 2 * w
        o[1] = (1 - (vp[1] * p[0] + vp[5] * p[1] + vp[9] * p[2] + vp[13]) / c) / 2 * h
        return true
    }

    /** Dirección unitaria del rayo que pasa por un píxel. */
    fun rayo(x: Float, y: Float, inv: FloatArray): FloatArray {
        val nx = x / w * 2 - 1
        val ny = 1 - y / h * 2
        val c = inv[3] * nx + inv[7] * ny + inv[11] * .5f + inv[15]
        val d = FloatArray(3) { (inv[it] * nx + inv[4 + it] * ny + inv[8 + it] * .5f + inv[12 + it]) / c - pos[it] }
        val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
        return FloatArray(3) { d[it] / l }
    }

    fun valor(x: Float, y: Float): Float {
        val i = x.toInt()
        val j = y.toInt()
        val a = x - i
        val b = y - j
        val k = j * w + i
        fun g(n: Int) = (gris[n].toInt() and 255).toFloat()
        return (g(k) * (1 - a) + g(k + 1) * a) * (1 - b) + (g(k + w) * (1 - a) + g(k + w + 1) * a) * b
    }

    fun dentro(x: Float, y: Float) = x >= 0 && y >= 0 && x < w - 1.01f && y < h - 1.01f
}

/**
 * Sitúa en el espacio lo que se ha tocado, comparando cómo se ve al moverse a los lados.
 * Prueba muchas distancias sobre el rayo del toque y se queda con la que cuadra en todas las vistas.
 */
class Fijador(private val ref: Vista, private val x: Float, private val y: Float, menor: Int = ref.w / 20) {
    companion object {
        private const val N = 110
        private const val CERCA = .15f
        private const val LEJOS = 4f
        const val GRADOS = 7f
        const val VISTAS = 8
    }

    private val inv = invertir(ref.vp)
    private val frente = ref.rayo(ref.w / 2f, ref.h / 2f, inv)
    private var medio = 0
    private val malla: IntArray
    private val patron: FloatArray
    /** Falso si lo tocado es liso y no hay nada que comparar. */
    val valido: Boolean
    private val vistas = ArrayList<Vista>()
    private val suma = FloatArray(N)
    private val cuenta = IntArray(N)
    private val r0 = aFrente(ref.rayo(x, y, inv))
    private val rx = aFrente(ref.rayo(x + 10, y, inv))
    private val ry = aFrente(ref.rayo(x, y + 10, inv))
    private var ultima = ref.pos
    var angulo = 0f
        private set
    /** Mejor estimación hasta ahora. */
    var punto: FloatArray? = null
        private set
    var listo = false
        private set

    val progreso get() = minOf(angulo / GRADOS, vistas.size / VISTAS.toFloat(), 1f)

    init {
        // El recorte crece hasta que tiene detalle suficiente.
        var p = FloatArray(0)
        var m = IntArray(0)
        var ok = false
        for (s in intArrayOf(ref.w / 20, ref.w / 12, ref.w / 7).map { maxOf(it, menor) }.distinct()) {
            medio = s
            val paso = maxOf(1, s / 11)
            val l = ArrayList<Int>()
            for (j in -s..s step paso) for (i in -s..s step paso) if (ref.dentro(x + i, y + j)) { l.add(i); l.add(j) }
            m = l.toIntArray()
            p = FloatArray(m.size / 2) { ref.valor(x + m[2 * it], y + m[2 * it + 1]) }
            if (p.size > 60 && desviacion(p) > 9f) { ok = true; break }
        }
        malla = m
        patron = p
        valido = ok
        normalizar(patron)
    }

    /** Añade una vista. Solo cuenta si el móvil se ha movido lo bastante. */
    fun mirar(v: Vista) {
        if (listo || !valido || dist(v.pos, ultima) < .0065f || dist(v.pos, ref.pos) < .015f) return
        ultima = v.pos
        vistas.add(v)
        if (vistas.size > 40) vistas.removeAt(0)
        for (k in 0 until N) {
            val s = parecido(v, fondo(k.toFloat())) ?: continue
            suma[k] += maxOf(0f, s)
            cuenta[k]++
        }
        evaluar()
    }

    private fun fondo(k: Float) = 1f / (1f / LEJOS + (1f / CERCA - 1f / LEJOS) * k / (N - 1))

    private fun media(k: Int) = if (cuenta[k] * 10 >= vistas.size * 6 && cuenta[k] > 0) suma[k] / cuenta[k] else 0f

    private fun evaluar() {
        if (vistas.size < 3) return
        val m = FloatArray(N) { media(it) }
        val max = m.max()
        // Entre picos parecidos gana el más cercano: es la pieza y no la pared de detrás.
        val k = (N - 2 downTo 1).firstOrNull { m[it] >= m[it - 1] && m[it] >= m[it + 1] && m[it] >= .92f * max } ?: return
        var mejor = k.toFloat()
        var valor = -1f
        for (i in -12..12) {
            val q = (k + i / 8f).coerceIn(0f, N - 1f)
            var s = 0f
            var n = 0
            for (v in vistas) parecido(v, fondo(q))?.let { s += it; n++ }
            if (n > 0 && s / n > valor) { valor = s / n; mejor = q }
        }
        val z = fondo(mejor)
        val p = FloatArray(3) { ref.pos[it] + r0[it] * z }
        punto = p
        angulo = maxOf(angulo, vistas.maxOf { separacion(p, it.pos) })
        // Debe destacar frente a otras distancias.
        val resto = (0 until N).filter { fondo(it.toFloat()) / z !in .8f..1.25f }.maxOfOrNull { m[it] } ?: 0f
        listo = vistas.size >= VISTAS && angulo >= GRADOS && valor > .55f && valor > resto + .06f
    }

    private fun separacion(p: FloatArray, q: FloatArray): Float {
        val a = FloatArray(3) { ref.pos[it] - p[it] }
        val b = FloatArray(3) { q[it] - p[it] }
        val c = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]) / (largo(a) * largo(b) + 1e-9f)
        return (acos(c.coerceIn(-1f, 1f).toDouble()) * 180 / PI).toFloat()
    }

    /** Correlación entre lo tocado y esa misma zona vista desde v, suponiendo que está a distancia z. */
    private fun parecido(v: Vista, z: Float): Float? {
        val o = FloatArray(2)
        val a = FloatArray(2)
        val b = FloatArray(2)
        if (!v.proyectar(FloatArray(3) { ref.pos[it] + r0[it] * z }, o)) return null
        if (!v.proyectar(FloatArray(3) { ref.pos[it] + rx[it] * z }, a)) return null
        if (!v.proyectar(FloatArray(3) { ref.pos[it] + ry[it] * z }, b)) return null
        val ax = (a[0] - o[0]) / 10
        val ay = (a[1] - o[1]) / 10
        val bx = (b[0] - o[0]) / 10
        val by = (b[1] - o[1]) / 10
        val q = FloatArray(patron.size)
        for (n in q.indices) {
            val i = malla[2 * n]
            val j = malla[2 * n + 1]
            val px = o[0] + ax * i + bx * j
            val py = o[1] + ay * i + by * j
            if (!v.dentro(px, py)) return null
            q[n] = v.valor(px, py)
        }
        if (desviacion(q) < 3f) return 0f
        normalizar(q)
        var s = 0f
        for (n in q.indices) s += q[n] * patron[n]
        return s
    }

    private fun aFrente(r: FloatArray): FloatArray {
        val c = r[0] * frente[0] + r[1] * frente[1] + r[2] * frente[2]
        return FloatArray(3) { r[it] / c }
    }

    private fun desviacion(p: FloatArray): Float {
        val m = p.average().toFloat()
        var s = 0f
        for (a in p) s += (a - m) * (a - m)
        return sqrt(s / p.size)
    }

    private fun normalizar(p: FloatArray) {
        if (p.isEmpty()) return
        val m = p.average().toFloat()
        var s = 0f
        for (i in p.indices) { p[i] -= m; s += p[i] * p[i] }
        val l = sqrt(s) + 1e-6f
        for (i in p.indices) p[i] /= l
    }

    private fun largo(a: FloatArray) = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
    private fun dist(a: FloatArray, b: FloatArray) = largo(FloatArray(3) { a[it] - b[it] })
}

/**
 * Centro de la pieza a partir de dos toques desde sitios distintos: donde más se acercan los dos rayos.
 * Devuelve el punto y a qué distancia pasan uno de otro, o null si miran casi en la misma dirección.
 */
fun cruce(o1: FloatArray, d1: FloatArray, o2: FloatArray, d2: FloatArray): Pair<FloatArray, Float>? {
    fun p(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    val c = p(d1, d2)
    val den = 1 - c * c
    if (den < .1f) return null // menos de unos 18 grados
    val w = FloatArray(3) { o1[it] - o2[it] }
    val s = (c * p(d2, w) - p(d1, w)) / den
    val t = (p(d2, w) - c * p(d1, w)) / den
    if (s < .1f || t < .1f) return null
    val a = FloatArray(3) { o1[it] + d1[it] * s }
    val b = FloatArray(3) { o2[it] + d2[it] * t }
    val e = FloatArray(3) { a[it] - b[it] }
    return Pair(FloatArray(3) { (a[it] + b[it]) / 2 }, sqrt(p(e, e)))
}

/** Inversa de una matriz 4x4 por columnas (Gauss-Jordan). */
fun invertir(m: FloatArray): FloatArray {
    val a = Array(4) { f -> DoubleArray(8) { c -> if (c < 4) m[c * 4 + f].toDouble() else if (c - 4 == f) 1.0 else 0.0 } }
    for (i in 0..3) {
        val p = (i..3).maxByOrNull { kotlin.math.abs(a[it][i]) }!!
        val t = a[i]; a[i] = a[p]; a[p] = t
        val d = a[i][i]
        for (c in 0..7) a[i][c] /= d
        for (f in 0..3) if (f != i) {
            val k = a[f][i]
            for (c in 0..7) a[f][c] -= k * a[i][c]
        }
    }
    return FloatArray(16) { a[it % 4][4 + it / 4].toFloat() }
}

package es.curvacad.scan

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Rectángulo en píxeles. */
class Rect2(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val cx get() = (x0 + x1) / 2
    val cy get() = (y0 + y1) / 2
}

/**
 * Caja que rodea la pieza, de pie y mirando hacia donde se encuadró. El centro va aparte porque
 * sigue al ancla del AR. medios: medio ancho, medio alto y medio fondo, en metros.
 */
class Caja(val derecha: FloatArray, val fuera: FloatArray, val medios: FloatArray) {
    fun esquinas(c: FloatArray, holgura: Float = 1f): List<FloatArray> = (0 until 8).map { k ->
        val a = medios[0] * holgura * (if (k and 1 == 0) -1 else 1)
        val b = medios[1] * holgura * (if (k and 2 == 0) -1 else 1)
        val f = medios[2] * holgura * (if (k and 4 == 0) -1 else 1)
        FloatArray(3) { c[it] + derecha[it] * a + fuera[it] * f + (if (it == 1) b else 0f) }
    }

    /** Lo que se recorta en la foto: la caja con aire, y más por arriba, donde asoman las varillas largas. */
    fun paraFoto(c: FloatArray): List<FloatArray> = esquinas(c, 1.12f).onEachIndexed { k, p ->
        p[1] += medios[1] * 2 * (if (k and 2 == 0) -.05f else .16f)
    }

    fun escalada(k: Float) = Caja(derecha, fuera, floatArrayOf(medios[0] * k, medios[1] * k, medios[2] * k))

    companion object {
        /** Parejas de esquinas que forman las aristas. */
        val ARISTAS = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 0, 2, 1, 3, 4, 6, 5, 7, 0, 4, 1, 5, 2, 6, 3, 7)

        /** Vista desde pos, con el centro en c y ancho y alto medios ya en metros. */
        fun de(pos: FloatArray, c: FloatArray, ancho: Float, alto: Float, hondo: Float): Caja {
            val x = pos[0] - c[0]
            val z = pos[2] - c[2]
            val l = hypot(x, z).coerceAtLeast(1e-4f)
            val f = floatArrayOf(x / l, 0f, z / l)
            return Caja(floatArrayOf(f[2], 0f, -f[0]), f, floatArrayOf(ancho, alto, hondo))
        }
    }
}

/**
 * Busca la pieza dentro del recuadro: lo que se distingue de la pared que hay alrededor.
 * Si el fondo está demasiado lleno para separarla, devuelve el recuadro entero.
 */
fun buscarPieza(v: Vista, r: Rect2): Rect2 {
    val x0 = r.x0.toInt().coerceIn(0, v.w - 2)
    val x1 = r.x1.toInt().coerceIn(x0 + 1, v.w - 1)
    val y0 = r.y0.toInt().coerceIn(0, v.h - 2)
    val y1 = r.y1.toInt().coerceIn(y0 + 1, v.h - 1)
    val an = x1 - x0 + 1
    val al = y1 - y0 + 1
    // La luz de la pared cambia despacio: se ajusta un plano a los valores del borde.
    val borde = maxOf(3, an / 22)
    fun g(x: Int, y: Int) = (v.gris[y * v.w + x].toInt() and 255).toFloat()
    val muestras = ArrayList<FloatArray>()
    for (y in y0..y1 step 2) for (x in x0..x1 step 2)
        if (x - x0 < borde || x1 - x < borde || y - y0 < borde || y1 - y < borde)
            muestras.add(floatArrayOf((x - x0) / an.toFloat() - .5f, (y - y0) / al.toFloat() - .5f, g(x, y)))
    val med = muestras.map { it[2] }.sorted()[muestras.size / 2]
    var a = 0f
    var b = 0f
    var c = med
    repeat(4) {
        val m = Array(3) { DoubleArray(4) }
        for (s in muestras) {
            if (abs(s[2] - (a * s[0] + b * s[1] + c)) > 22f) continue
            val f = doubleArrayOf(s[0].toDouble(), s[1].toDouble(), 1.0)
            for (i in 0..2) { for (j in 0..2) m[i][j] += f[i] * f[j]; m[i][3] += f[i] * s[2] }
        }
        val q = resolver3(m) ?: return@repeat
        a = q[0]; b = q[1]; c = q[2]
    }
    fun pieza(x: Int, y: Int) = abs(g(x, y) - (a * ((x - x0) / an.toFloat() - .5f) + b * ((y - y0) / al.toFloat() - .5f) + c)) > 34f
    val sucios = muestras.count { abs(it[2] - (a * it[0] + b * it[1] + c)) > 34f }
    if (sucios > muestras.size * .16f) return r
    val col = IntArray(an)
    val fil = IntArray(al)
    var total = 0
    for (y in y0..y1) for (x in x0..x1) if (pieza(x, y)) { col[x - x0]++; fil[y - y0]++; total++ }
    if (total < an * al * .008f) return r
    // Se dejan fuera los restos sueltos: menos del 0,6 % por cada lado.
    fun lado(h: IntArray, cruza: Int, tope: Float): Pair<Int, Int> {
        val t = total * .006f
        var i = 0
        var s = 0
        while (i < h.size - 1 && s + h[i] < t) { s += h[i]; i++ }
        var j = h.size - 1
        s = 0
        while (j > i && s + h[j] < t) { s += h[j]; j-- }
        // Las varillas que asoman solas pesan poco, pero son pieza: se siguen mientras no se corten.
        // Si de golpe hay mucho, es otra cosa que está al lado.
        val lejos = h.size * .28f
        fun fina(k: Int, d: Int) = (0..3).any { h.getOrElse(k + d * it) { 0 } >= 2 } && h[k] <= cruza * tope
        val i0 = i
        while (i > 0 && i0 - i < lejos && fina(i - 1, -1)) i--
        val j0 = j
        while (j < h.size - 1 && j - j0 < lejos && fina(j + 1, 1)) j++
        return Pair(i, j)
    }
    val (cx0, cx1) = lado(col, al, .5f)
    val (cy0, cy1) = lado(fil, an, .16f)
    if (cx1 - cx0 < an * .06f || cy1 - cy0 < al * .06f) return r
    return Rect2((x0 + cx0).toFloat(), (y0 + cy0).toFloat(), (x0 + cx1).toFloat(), (y0 + cy1).toFloat())
}

private fun resolver3(m: Array<DoubleArray>): FloatArray? {
    for (i in 0..2) {
        val p = (i..2).maxByOrNull { abs(m[it][i]) }!!
        if (abs(m[p][i]) < 1e-6) return null
        val t = m[i]; m[i] = m[p]; m[p] = t
        for (f in 0..2) if (f != i) {
            val k = m[f][i] / m[i][i]
            for (c in i..3) m[f][c] -= k * m[i][c]
        }
    }
    return FloatArray(3) { (m[it][3] / m[it][it]).toFloat() }
}

/**
 * Sitúa en el espacio la pieza encuadrada sin que haya que tocarla. Sigue varias zonas a la vez
 * mientras el móvil se mueve a los lados y se queda con la distancia en la que coinciden.
 */
class Localizador(val ref: Vista, marco: Rect2) {
    val pieza = buscarPieza(ref, marco)
    private val zonas: List<Fijador>
    private val inv = invertir(ref.vp)
    private val frente = ref.rayo(ref.w / 2f, ref.h / 2f, inv)
    @Volatile var centro: FloatArray? = null
        private set
    @Volatile var caja: Caja? = null
        private set
    @Volatile var listo = false
        private set
    @Volatile var progreso = 0f
        private set
    val valido get() = zonas.size >= 2

    init {
        val l = ArrayList<Fijador>()
        val an = pieza.x1 - pieza.x0
        val al = pieza.y1 - pieza.y0
        for (j in 0..3) for (i in 0..2) {
            val f = Fijador(ref, pieza.x0 + an * (.18f + .32f * i), pieza.y0 + al * (.14f + .24f * j), ref.w / 14)
            if (f.valido) l.add(f)
        }
        zonas = l
    }

    fun mirar(v: Vista) {
        if (listo) return
        zonas.forEach { it.mirar(v) }
        val hechas = zonas.filter { it.listo }
        val falta = maxOf(2, (zonas.size * .4f).toInt())
        progreso = minOf(zonas.map { it.progreso }.sortedDescending()[minOf(falta, zonas.size) - 1], .3f + .7f * hechas.size / falta).coerceIn(0f, 1f)
        if (hechas.size < falta) return
        // Una mayoría a parecida distancia: las que se han confundido quedan fuera.
        val z = hechas.map { hondo(it.punto!!) }.sorted()
        val m = z[z.size / 2]
        val buenas = z.filter { abs(it - m) < .16f * m }
        if (buenas.size < maxOf(2, falta * 2 / 3)) return
        val d = buenas[buenas.size * 2 / 5]
        val hueco = (buenas.last() - buenas.first()) / 2 + .02f
        poner(d, hueco)
        progreso = 1f
        listo = true
    }

    private fun hondo(p: FloatArray): Float = (0..2).sumOf { ((p[it] - ref.pos[it]) * frente[it]).toDouble() }.toFloat()

    private fun poner(d: Float, hueco: Float) {
        fun en(x: Float, y: Float): FloatArray {
            val r = ref.rayo(x, y, inv)
            val c = r[0] * frente[0] + r[1] * frente[1] + r[2] * frente[2]
            return FloatArray(3) { ref.pos[it] + r[it] / c * d }
        }
        val c = en(pieza.cx, pieza.cy)
        val a = en(pieza.x0, pieza.cy)
        val b = en(pieza.x1, pieza.cy)
        val e = en(pieza.cx, pieza.y0)
        val f = en(pieza.cx, pieza.y1)
        fun l(p: FloatArray, q: FloatArray) = sqrt((0..2).sumOf { ((p[it] - q[it]) * (p[it] - q[it])).toDouble() }).toFloat()
        val ancho = l(a, b) / 2 * 1.07f
        centro = c
        caja = Caja.de(ref.pos, c, ancho, l(e, f) / 2 * 1.07f, hueco.coerceIn(.04f, maxOf(.06f, ancho * .6f)))
    }
}

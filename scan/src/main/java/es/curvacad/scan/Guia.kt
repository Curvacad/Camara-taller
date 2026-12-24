package es.curvacad.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Posición del móvil respecto al punto marcado. Ángulos en grados, distancia en metros. */
class Medida(val az: Float, val el: Float, val dist: Float, val punteria: Float) {
    companion object {
        /** cam: posición de la cámara; dir: hacia dónde mira (unitario); p: punto marcado. Y hacia arriba. */
        fun de(cam: FloatArray, dir: FloatArray, p: FloatArray): Medida {
            val x = cam[0] - p[0]
            val y = cam[1] - p[1]
            val z = cam[2] - p[2]
            val d = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-4f)
            val cos = (-(x * dir[0] + y * dir[1] + z * dir[2]) / d).coerceIn(-1f, 1f)
            return Medida(grados(atan2(x, z)), grados(atan2(y, hypot(x, z))), d, grados(acos(cos)))
        }

        private fun grados(r: Float) = (r * 180 / PI).toFloat()
    }
}

enum class Tono { BIEN, AVISO, MAL }

class Estado(
    val texto: String,
    val tono: Tono,
    /** Ángulo actual respecto al centro; positivo hacia la derecha. */
    val angulo: Float,
    /** Desvío de distancia en metros; negativo si estás demasiado cerca. */
    val desvio: Float,
    val tonoDistancia: Tono,
    val siguiente: Int,
    val listoPara: Int?
)

/** Una pasada horizontal alrededor del punto. No depende de Android para poder probarla. */
class Guia(private val inicio: Medida) {
    val distancia = inicio.dist
    val puntos = FloatArray(15) { (it - 7) * 5f }
    val hechos = BooleanArray(puntos.size)
    val total get() = puntos.size
    val cuenta get() = hechos.count { it }
    val acabado get() = hechos.all { it }

    private fun envolver(a: Float): Float {
        var r = a
        while (r > 180) r -= 360
        while (r < -180) r += 360
        return r
    }

    fun evaluar(m: Medida, quieto: Boolean): Estado {
        val ang = envolver(m.az - inicio.az)
        val desv = m.dist - distancia
        val rel = abs(desv) / distancia
        val tD = if (rel <= .07f) Tono.BIEN else if (rel <= .14f) Tono.AVISO else Tono.MAL
        val alto = (distancia * (m.el - inicio.el) * PI / 180).toFloat()
        val sig = hechos.indexOfFirst { !it }
        fun est(t: String, tono: Tono, listo: Int? = null) = Estado(t, tono, ang, desv, tD, sig, listo)
        if (sig < 0) return est("Pasada completa", Tono.BIEN)

        if (m.punteria > 5f) return est("Apunta al punto marcado", Tono.AVISO)
        if (tD != Tono.BIEN) return est((if (desv < 0) "Aléjate " else "Acércate ") + cm(desv), tD)
        if (abs(m.el - inicio.el) > 3.5f) return est((if (alto > 0) "Baja el móvil " else "Sube el móvil ") + cm(alto), Tono.AVISO)

        val aqui = hechos.indices.firstOrNull { !hechos[it] && abs(ang - puntos[it]) <= 1f }
        if (aqui != null) return if (quieto) est("Quieto", Tono.BIEN, aqui) else est("Para aquí", Tono.BIEN)

        val falta = puntos[sig] - ang
        val lado = if (falta > 0) "a la derecha" else "a la izquierda"
        val quien = if (cuenta == 0) "Empieza " else "Sigue "
        return est("$quien$lado · ${abs(falta).roundToInt().coerceAtLeast(1)}°", Tono.BIEN)
    }

    private fun cm(m: Float) = "${(abs(m) * 100).roundToInt()} cm"
}

/** Decide si el móvil está quieto mirando cuánto se ha movido en la última décima de segundo. */
class Quietud(private val maxMs: Float = .07f, private val maxGrados: Float = 4f) {
    private class M(val t: Long, val p: FloatArray, val d: FloatArray)
    private val cola = ArrayDeque<M>()
    private var desde = 0L

    fun paso(ns: Long, p: FloatArray, d: FloatArray): Boolean {
        cola.addLast(M(ns, p.clone(), d.clone()))
        while (cola.size > 2 && ns - cola[1].t >= 100_000_000L) cola.removeFirst()
        val a = cola.first()
        val s = (ns - a.t) / 1e9f
        if (s < .09f) return false
        val v = sqrt((0..2).sumOf { ((p[it] - a.p[it]) * (p[it] - a.p[it])).toDouble() }).toFloat() / s
        val c = (0..2).sumOf { (d[it] * a.d[it]).toDouble() }.coerceIn(-1.0, 1.0)
        val w = (acos(c) * 180 / PI).toFloat() / s
        if (s > .5f || v > maxMs || w > maxGrados) { desde = 0L; return false }
        if (desde == 0L) desde = ns
        return ns - desde >= 120_000_000L
    }

    fun reiniciar() { cola.clear(); desde = 0L }
}

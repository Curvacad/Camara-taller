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

/** Los dos recorridos. alturas: grados de las pasadas media, alta y baja. */
enum class Modo(val nombre: String, val clave: String, val paso: Float, val lado: Int, val alturas: FloatArray) {
    PARED("Pared", "pared", 3.5f, 12, floatArrayOf(0f, 18f, -18f)),
    PEANA("Peana en pared", "peana_en_pared", 4f, 15, floatArrayOf(0f, 20f, -12f))
}

class Punto(val az: Float, val el: Float, val fila: Int)

class Estado(
    val texto: String,
    val tono: Tono,
    /** Ángulo y altura actuales respecto al centro; positivos hacia la derecha y hacia arriba. */
    val az: Float,
    val el: Float,
    /** Desvío de distancia en metros; negativo si estás demasiado cerca. */
    val desvio: Float,
    val tonoDistancia: Tono,
    /** Desvío de altura en metros; positivo si estás demasiado alto. */
    val desvioAlto: Float,
    val tonoAlto: Tono,
    val giro: Float,
    val siguiente: Int,
    val listoPara: Int?
)

/** Cúpula de tres pasadas en zigzag alrededor del punto. No depende de Android para poder probarla. */
class Guia(private val inicio: Medida, val modo: Modo) {
    companion object {
        val NOMBRES = arrayOf("media", "alta", "baja")
    }

    val distancia = inicio.dist
    /** En el orden en que se recorren: media hacia la derecha, alta de vuelta, baja hacia la derecha. */
    val puntos: List<Punto> = modo.alturas.toList().flatMapIndexed { f, el ->
        (-modo.lado..modo.lado).map { Punto((if (f == 1) -it else it) * modo.paso, el, f) }
    }
    val hechos = BooleanArray(puntos.size)
    val total get() = puntos.size
    val cuenta get() = hechos.count { it }
    val acabado get() = hechos.all { it }
    val porFila get() = 2 * modo.lado + 1

    fun hechosEn(fila: Int) = puntos.indices.count { puntos[it].fila == fila && hechos[it] }

    /** Pasa una medida a ángulos relativos al centro de la cúpula. */
    fun relativo(m: Medida): Pair<Float, Float> = Pair(envolver(m.az - inicio.az), m.el - inicio.el)

    /**
     * Vuelve a repartir las fotos entre los puntos con sus posiciones ya corregidas por el AR.
     * Devuelve cuántos puntos que estaban hechos han dejado de estarlo.
     */
    fun repartir(tomas: List<Pair<Float, Float>>): Int {
        var perdidos = 0
        for (i in puntos.indices) {
            val p = puntos[i]
            val ok = tomas.any { abs(it.first - p.az) <= modo.paso * .62f && abs(it.second - p.el) <= 5.5f }
            if (hechos[i] && !ok) perdidos++
            hechos[i] = ok
        }
        return perdidos
    }

    private fun envolver(a: Float): Float {
        var r = a
        while (r > 180) r -= 360
        while (r < -180) r += 360
        return r
    }

    /** giro: inclinación lateral del móvil en grados, positiva si está girado hacia la derecha. */
    fun evaluar(m: Medida, giro: Float, estable: Boolean): Estado {
        val (az, el) = relativo(m)
        val desv = m.dist - distancia
        val rel = abs(desv) / distancia
        val tD = if (rel <= .07f) Tono.BIEN else if (rel <= .14f) Tono.AVISO else Tono.MAL
        val sig = hechos.indexOfFirst { !it }
        val meta = if (sig < 0) puntos.last() else puntos[sig]
        val dEl = el - meta.el
        val alto = (distancia * dEl * PI / 180).toFloat()
        val tA = if (abs(dEl) <= 3.5f) Tono.BIEN else if (abs(dEl) <= 9f) Tono.AVISO else Tono.MAL
        fun est(t: String, tono: Tono, listo: Int? = null) =
            Estado(t, tono, az, el, desv, tD, alto, tA, giro, sig, listo)
        if (sig < 0) return est("Cúpula completa", Tono.BIEN)

        if (m.punteria > 5f) return est("Apunta al punto verde", Tono.AVISO)
        if (abs(giro) > 7f) return est(if (giro > 0) "Endereza el móvil hacia la izquierda" else "Endereza el móvil hacia la derecha", Tono.AVISO)
        if (tA != Tono.BIEN) return est((if (alto > 0) "Baja el móvil " else "Sube el móvil ") + cm(alto), Tono.AVISO)
        if (tD != Tono.BIEN) return est((if (desv < 0) "Aléjate " else "Acércate ") + cm(desv), tD)

        val aqui = puntos.indices.firstOrNull {
            !hechos[it] && puntos[it].fila == meta.fila && abs(az - puntos[it].az) <= .9f
        }
        if (aqui != null) return if (estable) est("Bien", Tono.BIEN, aqui) else est("Más despacio", Tono.BIEN)

        val falta = meta.az - az
        val lado = if (falta > 0) "a la derecha" else "a la izquierda"
        val quien = if (hechosEn(meta.fila) == 0) "Empieza " else "Sigue "
        return est("$quien$lado · ${abs(falta).roundToInt().coerceAtLeast(1)}°", Tono.BIEN)
    }

    private fun cm(m: Float) = "${(abs(m) * 100).roundToInt()} cm"
}

/**
 * Decide si la foto saldría nítida. No hace falta pararse: basta con que el punto marcado
 * apenas se mueva dentro de la imagen durante la exposición.
 */
class Estabilidad {
    private class M(val t: Long, val p: FloatArray, val v: FloatArray)
    private val cola = ArrayDeque<M>()
    private var desde = 0L
    /** Último salto brusco de la posición: el AR se ha recolocado. */
    var salto = 0L
        private set

    /** p: posición de la cámara respecto al punto; v: dirección del punto vista desde la cámara (unitaria). */
    fun paso(ns: Long, p: FloatArray, v: FloatArray, maxGrados: Float): Boolean {
        cola.lastOrNull()?.let {
            val dt = (ns - it.t) / 1e9f
            if (dt <= 0f) return false
            if (dt < .2f && dist(p, it.p) > .025f + 1.2f * dt) { salto = ns; cola.clear(); desde = 0L }
        }
        cola.addLast(M(ns, p.clone(), v.clone()))
        while (cola.size > 2 && ns - cola[1].t >= 90_000_000L) cola.removeFirst()
        val a = cola.first()
        val s = (ns - a.t) / 1e9f
        if (s < .06f) return false
        val c = (0..2).sumOf { (v[it] * a.v[it]).toDouble() }.coerceIn(-1.0, 1.0)
        val w = (acos(c) * 180 / PI).toFloat() / s
        if (s > .5f || dist(p, a.p) / s > .16f || w > maxGrados) { desde = 0L; return false }
        if (desde == 0L) desde = ns
        return ns - desde >= 60_000_000L && ns - salto > 700_000_000L
    }

    fun reiniciar() { cola.clear(); desde = 0L }

    private fun dist(a: FloatArray, b: FloatArray) =
        sqrt((0..2).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }).toFloat()
}

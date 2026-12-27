package es.curvacad.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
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

/** Lo que se añade a la cúpula para ver los lados y lo que queda detrás, cada vez más pegado a la pared. */
enum class Zona(val nombre: String) {
    CUPULA("Cúpula"), DERECHA("Lateral derecho"), ARRIBA("Por arriba"), IZQUIERDA("Lateral izquierdo"), ABAJO("Por abajo")
}

/** fila: pasada de la cúpula, o -1 en las demás zonas. */
class Punto(val az: Float, val el: Float, val fila: Int, val zona: Zona = Zona.CUPULA)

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
        /** Ángulo que admite una foto fuera de la cúpula respecto a su punto, y el que la da por hecha. */
        private const val CERCA = 2.4f
        private const val VALE = 4.5f

        /** Ángulo entre dos direcciones dadas por azimut y altura. */
        fun entre(az0: Float, el0: Float, az1: Float, el1: Float): Float {
            val a = Math.toRadians(el0.toDouble())
            val b = Math.toRadians(el1.toDouble())
            val c = sin(a) * sin(b) + cos(a) * cos(b) * cos(Math.toRadians((az0 - az1).toDouble()))
            return Math.toDegrees(acos(c.coerceIn(-1.0, 1.0))).toFloat()
        }

        /** Sigue desde donde acaba la cúpula y da la vuelta entera, para no desandar camino. */
        fun extras(m: Modo): List<Punto> {
            val l = ArrayList<Punto>()
            fun p(z: Zona, el: Float, vararg az: Float) = az.forEach { l.add(Punto(it, el, -1, z)) }
            if (m == Modo.PEANA) {
                // Por debajo está el apoyo: solo se puede ver desde más arriba.
                p(Zona.ARRIBA, 34f, 48f, 32f, 16f, 0f, -16f, -32f, -48f)
                p(Zona.ARRIBA, 48f, -30f, 0f, 30f)
                p(Zona.ARRIBA, 61f, 0f)
                return l
            }
            val h = m.alturas[1]
            p(Zona.DERECHA, -h, 49f, 56f, 63f, 70f, 77f)
            p(Zona.DERECHA, 0f, 77f, 70f, 63f, 56f, 49f)
            p(Zona.DERECHA, h, 49f, 56f, 63f, 70f, 77f)
            p(Zona.ARRIBA, 33f, 32f, 16f, 0f, -16f, -32f)
            p(Zona.ARRIBA, 47f, -24f, 0f, 24f)
            p(Zona.ARRIBA, 60f, 20f, -20f)
            p(Zona.ARRIBA, 73f, -20f, 20f)
            p(Zona.IZQUIERDA, h, -49f, -56f, -63f, -70f, -77f)
            p(Zona.IZQUIERDA, 0f, -77f, -70f, -63f, -56f, -49f)
            p(Zona.IZQUIERDA, -h, -49f, -56f, -63f, -70f, -77f)
            p(Zona.ABAJO, -33f, -32f, -16f, 0f, 16f, 32f)
            p(Zona.ABAJO, -47f, 24f, 0f, -24f)
            p(Zona.ABAJO, -60f, -20f, 20f)
            p(Zona.ABAJO, -73f, 20f, -20f)
            return l
        }
    }

    val distancia = inicio.dist
    /** En el orden en que se recorren: media hacia la derecha, alta de vuelta, baja hacia la derecha. */
    val puntos: List<Punto> = modo.alturas.toList().flatMapIndexed { f, el ->
        (-modo.lado..modo.lado).map { Punto((if (f == 1) -it else it) * modo.paso, el, f) }
    } + extras(modo)
    /** Puntos a los que no se ha podido llegar. */
    val saltados = BooleanArray(puntos.size)
    val hechos = BooleanArray(puntos.size)
    val total get() = puntos.size
    val cuenta get() = hechos.count { it }
    val acabado get() = siguiente < 0
    /** El primero que falta, sin contar los saltados. */
    val siguiente get() = puntos.indices.firstOrNull { !hechos[it] && !saltados[it] } ?: -1
    val faltan get() = puntos.indices.count { !hechos[it] && !saltados[it] }
    val cupula get() = puntos.count { it.zona == Zona.CUPULA }
    val cupulaHecha get() = puntos.indices.all { puntos[it].zona != Zona.CUPULA || hechos[it] }
    val porFila get() = 2 * modo.lado + 1

    fun hechosEn(fila: Int) = puntos.indices.count { puntos[it].fila == fila && hechos[it] }

    fun totalEn(z: Zona) = puntos.count { it.zona == z }
    fun hechosEn(z: Zona) = puntos.indices.count { puntos[it].zona == z && hechos[it] }

    /** Deja pasar el punto que toca, o toda su zona. La cúpula no se salta. */
    fun saltar(entera: Boolean) {
        val s = siguiente
        if (s < 0 || puntos[s].zona == Zona.CUPULA) return
        for (i in puntos.indices) if (i == s || entera && puntos[i].zona == puntos[s].zona && !hechos[i]) saltados[i] = true
    }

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
            val ok = if (p.zona == Zona.CUPULA) tomas.any { abs(it.first - p.az) <= modo.paso * .62f && abs(it.second - p.el) <= 5.5f }
            else tomas.any { entre(it.first, it.second, p.az, p.el) <= VALE }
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
        val sig = siguiente
        val extra = sig >= 0 && puntos[sig].zona != Zona.CUPULA
        // Junto a la pared no siempre hay sitio para guardar la distancia justa, y no hace falta.
        val tD = if (rel <= .07f || extra && desv / distancia in -.25f..0.14f) Tono.BIEN
            else if (rel <= .14f || extra && desv < 0 && rel <= .35f) Tono.AVISO else Tono.MAL
        val meta = if (sig < 0) puntos.last() else puntos[sig]
        val dEl = el - meta.el
        val alto = (distancia * dEl * PI / 180).toFloat()
        val tA = if (abs(dEl) <= 3.5f) Tono.BIEN else if (abs(dEl) <= 9f) Tono.AVISO else Tono.MAL
        fun est(t: String, tono: Tono, listo: Int? = null) =
            Estado(t, tono, az, el, desv, tD, alto, tA, giro, sig, listo)
        if (sig < 0) return est("Recorrido completo", Tono.BIEN)

        if (m.punteria > (if (extra) 7f else 5f)) return est("Apunta al punto verde", Tono.AVISO)
        if (abs(giro) > 7f) return est(if (giro > 0) "Endereza el móvil hacia la izquierda" else "Endereza el móvil hacia la derecha", Tono.AVISO)
        if (extra) return fuera(meta, az, el, desv, tD, estable, ::est)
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

    /** Laterales, arriba y abajo: se guía con centímetros, porque los grados engañan cerca de la pared. */
    private fun fuera(meta: Punto, az: Float, el: Float, desv: Float, tD: Tono, estable: Boolean, est: (String, Tono, Int?) -> Estado): Estado {
        val aqui = puntos.indices.filter { !hechos[it] && !saltados[it] && puntos[it].zona == meta.zona }
            .minByOrNull { entre(az, el, puntos[it].az, puntos[it].el) }
        if (tD == Tono.BIEN && aqui != null && entre(az, el, puntos[aqui].az, puntos[aqui].el) <= CERCA)
            return if (estable) est("Bien", Tono.BIEN, aqui) else est("Más despacio", Tono.BIEN, null)
        if (tD != Tono.BIEN) return est((if (desv < 0) "Aléjate " else "Acércate ") + cm(desv), tD, null)
        val sube = (distancia * (meta.el - el) * PI / 180).toFloat()
        val lado = (distancia * cos(Math.toRadians(minOf(abs(el), abs(meta.el)).toDouble())) * (meta.az - az) * PI / 180).toFloat()
        val aPared = if (abs(meta.el) > abs(el) + 2f && abs(meta.el) > 40f || abs(meta.az) > abs(az) + 2f && abs(meta.az) > 55f) ", hacia la pared" else ""
        return if (abs(sube) > abs(lado)) est((if (sube > 0) "Sube " else "Baja ") + cm(sube) + aPared, if (abs(sube) > .1f) Tono.AVISO else Tono.BIEN, null)
        else est((if (lado > 0) "A la derecha " else "A la izquierda ") + cm(lado) + aPared, if (abs(lado) > .2f) Tono.AVISO else Tono.BIEN, null)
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

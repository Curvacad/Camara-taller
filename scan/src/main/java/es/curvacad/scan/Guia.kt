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

/**
 * Recorrido alrededor del punto: tres pasadas de cúpula y, si se quiere, laterales, arriba y abajo.
 * Solo hay una pasada abierta cada vez. Un punto hecho no vuelve a pedirse: si el AR se corrige unos
 * centímetros da igual, porque la posición exacta de cada foto se saca después de las propias fotos.
 * No depende de Android para poder probarla.
 */
class Guia(private var inicio: Medida, val modo: Modo) {
    companion object {
        val NOMBRES = arrayOf("media", "alta", "baja")
        /** Lo que la mano puede desviarse sin que la foto deje de servir. */
        const val MARGEN_DISTANCIA = .15f
        private const val METROS_ALTO = .10f
        private const val CERCA = 4f
        /** Con esto hecho y los dos extremos vistos, una pasada se da por buena. */
        private const val BASTA = .8f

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
    /** Grados de altura que se admiten a cada lado de una pasada. */
    val margenAlto = Math.toDegrees((METROS_ALTO / distancia).toDouble()).toFloat().coerceIn(6f, 8f)
    val puntos: List<Punto> = modo.alturas.toList().flatMapIndexed { f, el ->
        (-modo.lado..modo.lado).map { Punto((if (f == 1) -it else it) * modo.paso, el, f) }
    } + extras(modo)
    val hechos = BooleanArray(puntos.size)
    /** Pasadas: las tres de la cúpula y luego cada zona. */
    private val grupos: List<List<Int>> =
        (0..2).map { f -> puntos.indices.filter { puntos[it].fila == f } } +
            Zona.values().filter { it != Zona.CUPULA }.map { z -> puntos.indices.filter { puntos[it].zona == z } }.filter { it.isNotEmpty() }
    private val cerrados = BooleanArray(grupos.size)
    private var repaso = false
    /** Hacia dónde se va barriendo: 1 a la derecha, -1 a la izquierda, 0 sin decidir. */
    private var sentido = 0
    private var ultimoAz = 0f

    val total get() = puntos.size
    val cuenta get() = hechos.count { it }
    val porFila get() = 2 * modo.lado + 1
    /** Pasada abierta, o -1 si ya no queda ninguna. */
    val actual get() = cerrados.indexOfFirst { !it }
    val acabado get() = actual < 0
    val cupula get() = puntos.count { it.zona == Zona.CUPULA }
    val cupulaCerrada get() = (0..2).all { cerrados[it] }
    /** Puntos sin hacer en pasadas ya cerradas. */
    val huecos get() = grupos.indices.filter { cerrados[it] }.sumOf { g -> grupos[g].count { !hechos[it] } }
    val faltan get() = grupos.indices.filter { !cerrados[it] }.sumOf { g -> grupos[g].count { !hechos[it] } }

    val faltanCupula get() = (0..2).filter { !cerrados[it] }.sumOf { g -> grupos[g].count { !hechos[it] } }

    fun nombre(g: Int) = grupos.getOrNull(g)?.let { l -> puntos[l[0]].let { if (it.zona == Zona.CUPULA) "Pasada ${NOMBRES[it.fila]}" else it.zona.nombre } } ?: ""
    fun hechosEn(g: Int) = grupos[g].count { hechos[it] }
    fun totalEn(g: Int) = grupos[g].size

    /** Foto aceptada. az: dónde se hizo, para saber hacia dónde se barre. */
    fun marcar(i: Int, az: Float = puntos[i].az) {
        if (cuenta > 0 && abs(az - ultimoAz) > .8f) sentido = if (az > ultimoAz) 1 else -1
        ultimoAz = az
        hechos[i] = true
        val g = actual
        if (g < 0) return
        val l = grupos[g]
        val hechas = l.count { hechos[it] }
        // Un par de huecos sueltos no merecen volver atrás: se cierra y se ofrecen al final.
        val vale = hechas == l.size || !repaso && g < 3 && hechas >= l.size * BASTA && hechos[l.first()] && hechos[l.last()]
        if (vale) cerrar(g)
    }

    /** Deja la pasada abierta como esté y abre la siguiente. */
    fun siguiente() { if (actual >= 0) cerrar(actual) }

    private fun cerrar(g: Int) {
        cerrados[g] = true
        sentido = 0
    }

    /** Vuelve a abrir solo las pasadas con huecos. */
    fun repasar() {
        repaso = true
        for (g in grupos.indices) if (grupos[g].any { !hechos[it] }) cerrados[g] = false
        sentido = 0
    }

    /** El AR se ha vuelto a situar desde el frente: cambia el origen y lo hecho sigue hecho. */
    fun recentrar(m: Medida) { inicio = m }

    /** Pasa una medida a ángulos relativos al centro de la cúpula. */
    fun relativo(m: Medida): Pair<Float, Float> = Pair(envolver(m.az - inicio.az), m.el - inicio.el)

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
        val rel = desv / distancia
        val g = actual
        val extra = g >= 3
        // Junto a la pared no siempre hay sitio para guardar la distancia.
        val tD = if (rel in -(if (extra) .28f else MARGEN_DISTANCIA)..MARGEN_DISTANCIA) Tono.BIEN else if (abs(rel) <= .35f) Tono.AVISO else Tono.MAL
        val libres = if (g < 0) emptyList() else grupos[g].filter { !hechos[it] }
        val sig = when {
            libres.isEmpty() -> -1
            extra -> libres.minByOrNull { entre(az, el, puntos[it].az, puntos[it].el) }!!
            else -> haciaDonde(libres, az)
        }
        val meta = if (sig < 0) puntos[0] else puntos[sig]
        val dEl = el - meta.el
        val alto = (distancia * dEl * PI / 180).toFloat()
        val tA = if (abs(dEl) <= (if (extra) CERCA else margenAlto)) Tono.BIEN else if (abs(dEl) <= 13f) Tono.AVISO else Tono.MAL
        fun est(t: String, tono: Tono, listo: Int? = null) =
            Estado(t, tono, az, el, desv, tD, alto, tA, giro, sig, listo)
        if (sig < 0) return est("Recorrido completo", Tono.BIEN)

        if (m.punteria > 8f) return est("Apunta al punto verde", Tono.AVISO)
        if (abs(giro) > 10f) return est(if (giro > 0) "Endereza el móvil hacia la izquierda" else "Endereza el móvil hacia la derecha", Tono.AVISO)
        if (extra) return fuera(meta, sig, az, el, desv, tD, estable, ::est)
        if (tA != Tono.BIEN) return est((if (alto > 0) "Baja el móvil " else "Sube el móvil ") + cm(alto), Tono.AVISO)
        if (tD != Tono.BIEN) return est((if (desv < 0) "Aléjate " else "Acércate ") + cm(desv), tD)

        // Barrido libre: vale cualquier punto pendiente de la pasada por el que se esté pasando.
        val aqui = libres.minByOrNull { abs(az - puntos[it].az) }!!
        if (abs(az - puntos[aqui].az) <= modo.paso * .5f) return if (estable) est("Bien", Tono.BIEN, aqui) else est("Más despacio", Tono.BIEN)

        val falta = meta.az - az
        return est((if (falta > 0) "A la derecha" else "A la izquierda") + " · ${abs(falta).roundToInt().coerceAtLeast(1)}°", Tono.BIEN)
    }

    /** Sigue en el sentido en que se va; al empezar una pasada, por el extremo más cercano. */
    private fun haciaDonde(libres: List<Int>, az: Float): Int {
        if (sentido == 0 || libres.size == porFila) {
            val a = libres.minByOrNull { puntos[it].az }!!
            val b = libres.maxByOrNull { puntos[it].az }!!
            if (libres.size == porFila) return if (abs(az - puntos[a].az) <= abs(az - puntos[b].az)) a else b
            return libres.minByOrNull { abs(az - puntos[it].az) }!!
        }
        val delante = libres.filter { (puntos[it].az - az) * sentido > -modo.paso * .5f }
        return (delante.ifEmpty { libres }).minByOrNull { abs(az - puntos[it].az) }!!
    }

    /** Laterales, arriba y abajo: se guía con centímetros, porque los grados engañan cerca de la pared. */
    private fun fuera(meta: Punto, i: Int, az: Float, el: Float, desv: Float, tD: Tono, estable: Boolean, est: (String, Tono, Int?) -> Estado): Estado {
        if (tD != Tono.BIEN) return est((if (desv < 0) "Aléjate " else "Acércate ") + cm(desv), tD, null)
        if (entre(az, el, meta.az, meta.el) <= CERCA)
            return if (estable) est("Bien", Tono.BIEN, i) else est("Más despacio", Tono.BIEN, null)
        val sube = (distancia * (meta.el - el) * PI / 180).toFloat()
        val lado = (distancia * cos(Math.toRadians(minOf(abs(el), abs(meta.el)).toDouble())) * (meta.az - az) * PI / 180).toFloat()
        val aPared = if (abs(meta.el) > abs(el) + 2f && abs(meta.el) > 40f || abs(meta.az) > abs(az) + 2f && abs(meta.az) > 55f) ", hacia la pared" else ""
        return if (abs(sube) > abs(lado)) est((if (sube > 0) "Sube " else "Baja ") + cm(sube) + aPared, if (abs(sube) > .1f) Tono.AVISO else Tono.BIEN, null)
        else est((if (lado > 0) "A la derecha " else "A la izquierda ") + cm(lado) + aPared, if (abs(lado) > .2f) Tono.AVISO else Tono.BIEN, null)
    }

    private fun cm(m: Float) = "${(abs(m) * 100).roundToInt()} cm"
}

/** Decide si una foto recién hecha sirve, antes de darla por buena. */
class Revisor {
    private val buenas = ArrayList<Float>()
    private var seguidas = 0
    /** Fotos repetidas en total. */
    var repetidas = 0
        private set

    /**
     * corrido: píxeles que se movió la imagen durante la exposición; nitidez: detalle de la zona de la
     * pieza; fuera: por dónde se sale, o null. Devuelve el motivo para repetirla, o null si vale.
     */
    fun mirar(corrido: Float, nitidez: Float, fuera: String?): String? {
        val m = if (buenas.size < 3) 0f else buenas.takeLast(9).sorted().let { it[it.size / 2] }
        val motivo = if (fuera != null) "Se salía $fuera" else if (corrido > 3f) "Salió movida" else if (nitidez < m * .45f) "Salió borrosa" else null
        if (motivo != null && seguidas < 3) {
            seguidas++
            repetidas++
            return motivo
        }
        // Tras tres intentos en el mismo sitio, la zona es así: se acepta para no quedarse atascado.
        seguidas = 0
        buenas.add(nitidez)
        return null
    }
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
    /** Cuánto se movió de golpe, en metros. */
    var tamano = 0f
        private set

    /** p: posición de la cámara respecto al punto; v: dirección del punto vista desde la cámara (unitaria). */
    fun paso(ns: Long, p: FloatArray, v: FloatArray, maxGrados: Float): Boolean {
        cola.lastOrNull()?.let {
            val dt = (ns - it.t) / 1e9f
            if (dt <= 0f) return false
            if (dt < .2f && dist(p, it.p) > .025f + 1.2f * dt) { salto = ns; tamano = dist(p, it.p); cola.clear(); desde = 0L }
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

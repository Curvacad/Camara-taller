package es.curvacad.scan

import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sqrt

/** Una foto ya derecha y recortada, y desde dónde dijo el AR que se hizo. */
class Foto(val nombre: String, val x: Int, val y: Int, val w: Int, val h: Int, val vista: Vista3, val giro: Float) {
    companion object {
        /** [q] giro (x, y, z, w) y [p] posición de la cámara del AR en el mundo; la foto va de pie. */
        fun de(nombre: String, recorte: IntArray, q: DoubleArray, p: DoubleArray): Foto {
            val (x, y, z, w) = q
            val g = doubleArrayOf(1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w), 2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w), 2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y))
            // ejes de la foto (x derecha, y abajo, z delante) en los de la cámara del AR (apaisada, mira a -z)
            val R = DoubleArray(9); for (i in 0..2) { R[i] = g[3 * i + 1]; R[3 + i] = g[3 * i]; R[6 + i] = -g[3 * i + 2] }
            return Foto(nombre, recorte[0], recorte[1], recorte[2], recorte[3], Vista3(R, p), atan2(R[1], -R[4]).toFloat())
        }
    }
}

class Tiempo(val nombre: String, val ms: Long)
class Resultado(val colocadas: Colocadas, val medidas: Medidas?, val motivo: String, val tiempos: List<Tiempo>, val memoriaMB: Int, val hilos: Int, val registro: List<String>)

/** Todo el cálculo, sin nada de Android: así se prueba igual aquí que en el teléfono. */
class Calculo(private val fotos: List<Foto>, private val focal: Double, private val ancho: Int, private val alto: Int, private val punto: DoubleArray, private val pared: Boolean, private val nucleos: Int, private val lee: (Int, Float) -> Imagen, private val aviso: (String, Float) -> Unit) {
    @Volatile var parado = false
    @Volatile private var pico = 0L
    private fun avisa(t: String, f: Float) { if (parado) throw java.util.concurrent.CancellationException(); val r = Runtime.getRuntime(); pico = maxOf(pico, r.totalMemory() - r.freeMemory()); aviso(t, f) }

    private fun mira(ex: ExecutorService): List<Rasgos> {
        val van = AtomicInteger(); val det = ThreadLocal.withInitial { Detector() }
        return fotos.indices.map { i -> ex.submit(Callable {
            if (parado) throw java.util.concurrent.CancellationException()
            val f = fotos[i]; val e = min(.7, sqrt(2.2e6 / (f.w.toDouble() * f.h))).toFloat(); val im = lee(i, e)
            val g = FloatArray(im.w * im.h) { val p = im.px[it]; ((p shr 16 and 255) * .299f + (p shr 8 and 255) * .587f + (p and 255) * .114f) / 255 }
            val r = det.get()!!.extrae(g, im.w, im.h, f.giro, im.esc, im.x0, im.y0, 5000); avisa("Mirando las fotos", .5f * van.incrementAndGet() / fotos.size); r
        }) }.map { it.get() }
    }

    fun hazlo(): Resultado {
        val tiempos = ArrayList<Tiempo>(); val reg = ArrayList<String>(); var t0 = System.nanoTime(); val empieza = t0
        fun marca(n: String) { val t = System.nanoTime(); tiempos += Tiempo(n, (t - t0) / 1_000_000); t0 = t }
        fun apunta(s: String) { reg += "%.1f s  %s".format((System.nanoTime() - empieza) / 1e9, s) }
        // cada hilo del buscador necesita unos 110 MB; si aun así no caben, se repite con menos hilos
        var h1 = ((Runtime.getRuntime().maxMemory() / 1_000_000 - 190) / 110).toInt().coerceIn(1, min(5, nucleos)); var ex: ExecutorService = Executors.newFixedThreadPool(h1)
        try {
            var R: List<Rasgos>? = null
            while (R == null) try { R = mira(ex) } catch (e: java.util.concurrent.ExecutionException) {
                if (e.cause !is OutOfMemoryError || h1 == 1) throw e
                ex.shutdownNow(); ex.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS); h1 = if (h1 > 2) 2 else 1; apunta("sin memoria: sigo con $h1 hilos"); ex = Executors.newFixedThreadPool(h1)
            }
            ex.shutdownNow(); ex = Executors.newFixedThreadPool(nucleos); marca("Mirar"); apunta("${R.sumOf { it.n } / R.size} rasgos por foto, $h1 hilos")
            var col: Colocador? = Colocador(R, fotos.map { it.vista }, Lente(focal, ancho / 2.0, alto / 2.0), ancho, alto, punto, ex) { _, f -> avisa("Colocando las fotos", .5f + .25f * f) }
            val c = col!!.coloca(::apunta); col = null; R = null; marca("Colocar"); apunta("error %.2f px, %d puntos".format(c.error, c.largo.size))
            var m: Medidas? = null; var porque = ""
            if (!pared) porque = "De momento solo mide piezas colgadas en la pared"
            else try { m = Medidor(c, ancho, alto, punto, ex, lee) { _, f -> avisa("Midiendo la pieza", .75f + .25f * f) }.mide(::apunta) } catch (e: IllegalArgumentException) { porque = "No se pudo medir: ${e.message}" }
            marca("Medir"); avisa("Listo", 1f)
            return Resultado(c, m, porque, tiempos, (pico / 1_000_000).toInt(), h1, reg)
        } finally { ex.shutdownNow() }
    }
}

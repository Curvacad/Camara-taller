package es.curvacad.scan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Lo que se ve encima de la cámara. Se sustituye entero en cada fotograma. */
class Escena(
    val texto: String,
    val detalle: String = "",
    val tono: Tono = Tono.BIEN,
    /** Punto marcado en píxeles de pantalla, o null si no está a la vista. */
    val px: Float? = null,
    val py: Float? = null,
    val estado: Estado? = null,
    val guia: Guia? = null,
    val hechos: BooleanArray? = null,
    /** Recuadro donde debe caber la pieza. */
    val marco: Boolean = false,
    /** Línea de ayuda: x0, y0, x1, y1. */
    val linea: FloatArray? = null,
    /** Aristas de la caja que rodea la pieza: x0, y0, x1, y1... en píxeles. */
    val caja: FloatArray? = null,
    /** Lo que se ha encontrado al encuadrar: x0, y0, x1, y1. */
    val zona: FloatArray? = null
)

class Capa(c: Context) : View(c) {
    @Volatile var escena = Escena("Preparando la cámara")
    private val d = resources.displayMetrics.density
    var arriba = 0
    /** Alto que ocupan los botones de abajo. */
    var abajo = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    private fun color(t: Tono) = when (t) {
        Tono.BIEN -> Color.rgb(53, 199, 89)
        Tono.AVISO -> Color.rgb(255, 159, 10)
        Tono.MAL -> Color.rgb(255, 69, 58)
    }

    override fun onDraw(c: Canvas) {
        val e = escena
        val w = width.toFloat()
        val h = height.toFloat()
        if (e.marco) recuadro(c, w, h)
        e.linea?.let {
            p.style = Paint.Style.STROKE
            for (k in 0..1) {
                p.strokeWidth = (if (k == 0) 6f else 3f) * d
                p.color = if (k == 0) Color.argb(110, 0, 0, 0) else color(Tono.BIEN)
                c.drawLine(it[0], it[1], it[2], it[3], p)
            }
        }
        e.zona?.let {
            p.style = Paint.Style.STROKE
            for (k in 0..1) {
                p.strokeWidth = (if (k == 0) 5f else 2.5f) * d
                p.color = if (k == 0) Color.argb(110, 0, 0, 0) else color(Tono.BIEN)
                r.set(it[0], it[1], it[2], it[3])
                c.drawRoundRect(r, 6 * d, 6 * d, p)
            }
        }
        e.caja?.let {
            p.style = Paint.Style.STROKE
            for (k in 0..1) {
                p.strokeWidth = (if (k == 0) 4f else 1.8f) * d
                p.color = if (k == 0) Color.argb(80, 0, 0, 0) else color(Tono.BIEN)
                c.drawLines(it, p)
            }
        }
        mira(c, e, w / 2, h / 2)
        val g = e.guia
        if (g != null && e.hechos != null) {
            e.estado?.let {
                nivel(c, w - 34 * d, h, "Distancia", it.desvio / g.distancia / .30f, .85f, Guia.MARGEN_DISTANCIA / .30f, it.tonoDistancia, "%.2f m".format(g.distancia + it.desvio), true)
                nivel(c, 34 * d, h, "Altura", -it.desvioAlto / g.distancia * 57.3f / 16f, .8f, g.margenAlto / 16f, it.tonoAlto, "%+d cm".format((it.desvioAlto * 100).toInt()), false)
            }
            cupula(c, e.estado, g, e.hechos, w, h)
        }
        mensaje(c, e, w)
    }

    private fun recuadro(c: Canvas, w: Float, h: Float) {
        p.style = Paint.Style.STROKE
        r.set(w / 2 - w * MARCO_X, h / 2 - h * MARCO_Y, w / 2 + w * MARCO_X, h / 2 + h * MARCO_Y)
        for (k in 0..1) {
            p.strokeWidth = (if (k == 0) 4f else 1.5f) * d
            p.color = if (k == 0) Color.argb(90, 0, 0, 0) else Color.argb(220, 255, 255, 255)
            c.drawRoundRect(r, 10 * d, 10 * d, p)
        }
    }

    /** Fondo de papel con borde fino, como los paneles de CurvaCAD. Usa el rectángulo r. */
    private fun papel(c: Canvas, radio: Float) {
        p.style = Paint.Style.FILL
        p.color = HOJA
        c.drawRoundRect(r, radio, radio, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = d
        p.color = BORDE
        c.drawRoundRect(r, radio, radio, p)
        p.style = Paint.Style.FILL
    }

    private fun mensaje(c: Canvas, e: Escena, w: Float) {
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.CENTER
        p.isFakeBoldText = true
        p.textSize = 22 * d
        val max = w - 56 * d
        val m = p.measureText(e.texto)
        if (m > max) p.textSize *= max / m
        val ancho = p.measureText(e.texto)
        p.isFakeBoldText = false
        val y = arriba + 16 * d
        val alto = (if (e.detalle.isEmpty()) 52 else 74) * d
        val td = p.textSize
        p.textSize = 14 * d
        val a2 = p.measureText(e.detalle)
        val medio = maxOf(ancho, a2) / 2 + 20 * d
        r.set(w / 2 - medio, y, w / 2 + medio, y + alto)
        papel(c, 6 * d)
        p.color = TENUE
        if (e.detalle.isNotEmpty()) c.drawText(e.detalle, w / 2, y + 60 * d, p)
        p.textSize = td
        p.isFakeBoldText = true
        p.color = if (e.tono == Tono.BIEN) TINTA else OXIDO
        c.drawText(e.texto, w / 2, y + 34 * d, p)
        p.isFakeBoldText = false
    }

    private fun mira(c: Canvas, e: Escena, x: Float, y: Float) {
        p.style = Paint.Style.STROKE
        for (k in 0..1) {
            p.strokeWidth = (if (k == 0) 5 else 2) * d
            p.color = if (k == 0) Color.argb(110, 0, 0, 0) else Color.WHITE
            c.drawCircle(x, y, 26 * d, p)
            c.drawLine(x - 6 * d, y, x + 6 * d, y, p)
            c.drawLine(x, y - 6 * d, x, y + 6 * d, p)
        }
        e.estado?.let {
            // Horizonte: se inclina con el móvil y se pone verde al enderezarlo.
            p.strokeWidth = 3 * d
            p.color = color(if (kotlin.math.abs(it.giro) <= 3f) Tono.BIEN else if (kotlin.math.abs(it.giro) <= 7f) Tono.AVISO else Tono.MAL)
            c.save()
            c.rotate(-it.giro, x, y)
            c.drawLine(x - 62 * d, y, x - 34 * d, y, p)
            c.drawLine(x + 34 * d, y, x + 62 * d, y, p)
            c.restore()
        }
        if (e.px != null && e.py != null) {
            p.style = Paint.Style.FILL
            p.color = Color.argb(140, 0, 0, 0)
            c.drawCircle(e.px, e.py, 9 * d, p)
            p.color = color(Tono.BIEN)
            c.drawCircle(e.px, e.py, 7 * d, p)
        }
    }

    /**
     * Nivel vertical. valor va de -1 (arriba) a 1 (abajo); 0 es el sitio bueno.
     * En distancia, acercarse sube la marca; en altura, la marca sube con el móvil.
     */
    private fun nivel(c: Canvas, x: Float, h: Float, nombre: String, valor: Float, naranja: Float, verde: Float, t: Tono, texto: String, derecha: Boolean) {
        val cy = h * .46f
        val mitad = h * .13f
        p.style = Paint.Style.FILL
        r.set(x - 13 * d, cy - mitad - 13 * d, x + 13 * d, cy + mitad + 13 * d)
        p.color = Color.argb(150, 0, 0, 0)
        c.drawRoundRect(r, 13 * d, 13 * d, p)
        fun banda(k: Float, tono: Tono) {
            p.color = color(tono)
            c.drawRect(x - 3 * d, cy - mitad * k, x + 3 * d, cy + mitad * k, p)
        }
        banda(1f, Tono.MAL)
        banda(naranja, Tono.AVISO)
        banda(verde, Tono.BIEN)
        val y = cy + mitad * valor.coerceIn(-1f, 1f)
        p.color = Color.WHITE
        r.set(x - 17 * d, y - 4 * d, x + 17 * d, y + 4 * d)
        c.drawRoundRect(r, 4 * d, 4 * d, p)
        p.textSize = 13 * d
        p.textAlign = if (derecha) Paint.Align.RIGHT else Paint.Align.LEFT
        val borde = if (derecha) x + 17 * d else x - 17 * d
        fun rotulo(s: String, yy: Float, col: Int) {
            val a = p.measureText(s)
            p.color = Color.argb(170, 0, 0, 0)
            if (derecha) r.set(borde - a - 12 * d, yy - 15 * d, borde, yy + 6 * d) else r.set(borde, yy - 15 * d, borde + a + 12 * d, yy + 6 * d)
            c.drawRoundRect(r, 6 * d, 6 * d, p)
            p.color = col
            c.drawText(s, if (derecha) borde - 6 * d else borde + 6 * d, yy, p)
        }
        rotulo(nombre, cy - mitad - 24 * d, Color.WHITE)
        rotulo(texto, cy + mitad + 34 * d, color(t))
    }

    /** La cúpula vista de frente: una hilera de puntos por pasada y tu posición en blanco. */
    private fun cupula(c: Canvas, s: Estado?, g: Guia, ok: BooleanArray, w: Float, h: Float) {
        if (g.cupulaCerrada) return vuelta(c, s, g, ok, w, h)
        val base = h - abajo - 66 * d
        val medio = (w - 72 * d) / 2
        val maxAz = g.modo.paso * g.modo.lado
        val alt = g.modo.alturas[1]
        val porGrado = 30 * d / alt
        fun en(az: Float, el: Float): Pair<Float, Float> {
            val k = (az / maxAz).coerceIn(-1.12f, 1.12f)
            val e = el.coerceIn(-1.35f * alt, 1.35f * alt)
            // Las hileras de arriba y de abajo se curvan como en una esfera.
            return Pair(w / 2 + medio * k * (1 - .06f * kotlin.math.abs(e) / alt), base - e * porGrado * (1 - .22f * k * k))
        }
        p.style = Paint.Style.FILL
        r.set(18 * d, base - 48 * d, w - 18 * d, base + 48 * d)
        papel(c, 6 * d)
        val fila = s?.let { if (it.siguiente >= 0) g.puntos[it.siguiente].fila else -1 } ?: -1
        for (i in g.puntos.indices) {
            val q = g.puntos[i]
            if (q.zona != Zona.CUPULA) continue
            val (x, y) = en(q.az, q.el)
            p.color = if (ok[i]) Color.rgb(47, 158, 68) else if (q.fila == fila) AZUL else Color.rgb(176, 184, 178)
            c.drawCircle(x, y, (if (ok[i]) 4.5f else 2.8f) * d, p)
            if (s != null && i == s.siguiente) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2 * d
                p.color = OXIDO
                c.drawCircle(x, y, 8 * d, p)
                p.style = Paint.Style.FILL
            }
        }
        if (s != null) {
            val (x, y) = en(s.az, s.el)
            p.color = TINTA
            r.set(x - 2 * d, y - 13 * d, x + 2 * d, y + 13 * d)
            c.drawRoundRect(r, 2 * d, 2 * d, p)
        }
    }

    /** Todo el recorrido visto de frente: el centro es la pieza y el borde, la pared. */
    private fun vuelta(c: Canvas, s: Estado?, g: Guia, ok: BooleanArray, w: Float, h: Float) {
        val base = h - abajo - 84 * d
        val rx = (w - 72 * d) / 2
        val ry = 60 * d
        fun en(az: Float, el: Float): Pair<Float, Float> {
            val a = Math.toRadians(az.toDouble())
            val b = Math.toRadians(el.toDouble())
            val x = sin(a) * cos(b)
            val y = sin(b)
            val t = Guia.entre(0f, 0f, az, el) / 84f
            val l = kotlin.math.hypot(x, y).coerceAtLeast(1e-6)
            return Pair((w / 2 + rx * t * x / l).toFloat(), (base - ry * t * y / l).toFloat())
        }
        r.set(18 * d, base - 66 * d, w - 18 * d, base + 66 * d)
        papel(c, 6 * d)
        for (i in g.puntos.indices) {
            val q = g.puntos[i]
            val (x, y) = en(q.az, q.el)
            val nuevo = q.zona != Zona.CUPULA
            p.color = if (ok[i]) Color.rgb(47, 158, 68) else if (nuevo) MORADO else Color.rgb(176, 184, 178)
            c.drawCircle(x, y, (if (!nuevo) 1.8f else if (ok[i]) 4.5f else 3.4f) * d, p)
            if (s != null && i == s.siguiente) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2 * d
                p.color = OXIDO
                c.drawCircle(x, y, 8 * d, p)
                p.style = Paint.Style.FILL
            }
        }
        if (s != null) {
            val (x, y) = en(s.az, s.el)
            p.color = TINTA
            c.drawCircle(x.coerceIn(22 * d, w - 22 * d), y.coerceIn(base - 62 * d, base + 62 * d), 5 * d, p)
        }
    }

    companion object {
        // Colores de CurvaCAD.
        val HOJA = Color.argb(240, 246, 243, 233)
        val LAMINA = Color.rgb(255, 253, 245)
        val BORDE = Color.rgb(198, 199, 183)
        val TINTA = Color.rgb(36, 55, 70)
        val TENUE = Color.rgb(78, 96, 95)
        val AZUL = Color.rgb(35, 83, 164)
        val AGUADA = Color.rgb(226, 234, 244)
        /** Puntos de fuera de la cúpula. */
        val MORADO = Color.rgb(122, 74, 166)
        val OXIDO = Color.rgb(184, 71, 39)
        /** Medio ancho y medio alto del recuadro, en fracción de la pantalla. */
        const val MARCO_X = .44f
        const val MARCO_Y = .27f
    }
}

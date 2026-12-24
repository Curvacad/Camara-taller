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
    val distancia: Float = 0f,
    val puntos: FloatArray? = null,
    val hechos: BooleanArray? = null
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
        mira(c, e, w / 2, h / 2)
        e.estado?.let {
            nivel(c, it, e.distancia, w, h)
            if (e.puntos != null && e.hechos != null) arco(c, it, e.puntos, e.hechos, w, h)
        }
        mensaje(c, e, w)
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
        p.color = Color.argb(200, 0, 0, 0)
        c.drawRoundRect(r, 14 * d, 14 * d, p)
        p.color = Color.WHITE
        if (e.detalle.isNotEmpty()) c.drawText(e.detalle, w / 2, y + 60 * d, p)
        p.textSize = td
        p.isFakeBoldText = true
        p.color = if (e.tono == Tono.BIEN) Color.WHITE else color(e.tono)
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
        if (e.px != null && e.py != null) {
            p.style = Paint.Style.FILL
            p.color = Color.argb(140, 0, 0, 0)
            c.drawCircle(e.px, e.py, 9 * d, p)
            p.color = color(Tono.BIEN)
            c.drawCircle(e.px, e.py, 7 * d, p)
        }
    }

    /** Acercarse sube la marca; alejarse la baja. El centro es la distancia inicial. */
    private fun nivel(c: Canvas, s: Estado, dist: Float, w: Float, h: Float) {
        val x = w - 34 * d
        val cy = h / 2
        val mitad = h * .17f
        val tope = .28f
        p.style = Paint.Style.FILL
        r.set(x - 13 * d, cy - mitad - 13 * d, x + 13 * d, cy + mitad + 13 * d)
        p.color = Color.argb(150, 0, 0, 0)
        c.drawRoundRect(r, 13 * d, 13 * d, p)
        fun banda(de: Float, a: Float, t: Tono) {
            p.color = color(t)
            c.drawRect(x - 3 * d, cy + mitad * de / tope, x + 3 * d, cy + mitad * a / tope, p)
        }
        banda(-tope, tope, Tono.MAL)
        banda(-.14f, .14f, Tono.AVISO)
        banda(-.07f, .07f, Tono.BIEN)
        val y = cy + mitad * (s.desvio / dist / tope).coerceIn(-1f, 1f)
        p.color = Color.WHITE
        r.set(x - 17 * d, y - 4 * d, x + 17 * d, y + 4 * d)
        c.drawRoundRect(r, 4 * d, 4 * d, p)
        p.textSize = 14 * d
        p.textAlign = Paint.Align.RIGHT
        val t = "%.2f m".format(dist + s.desvio)
        val a = p.measureText(t)
        p.color = Color.argb(170, 0, 0, 0)
        r.set(x - 30 * d - a, y - 12 * d, x - 20 * d, y + 12 * d)
        c.drawRoundRect(r, 6 * d, 6 * d, p)
        p.color = color(s.tonoDistancia)
        c.drawText(t, x - 25 * d, y + 5 * d, p)
    }

    /** El recorrido visto desde arriba: tú caminas por el arco. */
    private fun arco(c: Canvas, s: Estado, ang: FloatArray, ok: BooleanArray, w: Float, h: Float) {
        val base = h - abajo - 30 * d
        val medio = (w - 60 * d) / 2
        val max = 40f
        val radio = medio / sin(max * PI / 180).toFloat()
        fun en(a: Float): Pair<Float, Float> {
            val g = a.coerceIn(-max, max) * PI / 180
            return Pair(w / 2 + (radio * sin(g)).toFloat(), base - radio * (1 - cos(g)).toFloat())
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 30 * d
        p.strokeCap = Paint.Cap.ROUND
        p.color = Color.argb(150, 0, 0, 0)
        r.set(w / 2 - radio, base - 2 * radio, w / 2 + radio, base)
        c.drawArc(r, 90 - max, 2 * max, false, p)
        p.style = Paint.Style.FILL
        for (i in ang.indices) {
            val (x, y) = en(ang[i])
            p.color = if (ok[i]) color(Tono.BIEN) else Color.argb(170, 255, 255, 255)
            c.drawCircle(x, y, (if (ok[i]) 7 else 4) * d, p)
            if (i == s.siguiente) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.5f * d
                p.color = Color.WHITE
                c.drawCircle(x, y, 10 * d, p)
                p.style = Paint.Style.FILL
            }
        }
        val (x, y) = en(s.angulo)
        p.color = Color.WHITE
        r.set(x - 2.5f * d, y - 20 * d, x + 2.5f * d, y + 20 * d)
        c.drawRoundRect(r, 2 * d, 2 * d, p)
    }
}

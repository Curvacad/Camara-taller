package es.curvacad.planta

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.opengl.Matrix
import android.view.View
import org.json.JSONArray

/**
 * Líneas, puntos, textos y caras dados en metros, dibujados sobre la cámara. Formato (lo manda app.js):
 * ["l",x,y,z,x,y,z,color,grosor,discontinua] ["p",x,y,z,color,radio] ["t",x,y,z,texto] ["f",color,alfa,x,y,z,…]
 */
class Trazos(c: Context) : View(c) {
    @Volatile var lista: JSONArray = JSONArray()
    @Volatile var vp: FloatArray? = null
    private val d = resources.displayMetrics.density
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val lleno = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 16 * d; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        setShadowLayer(4 * d, 0f, 0f, Color.BLACK)
    }
    private val guion = DashPathEffect(floatArrayOf(8 * d, 8 * d), 0f)
    private val camino = Path()

    private fun clip(m: FloatArray, a: JSONArray, i: Int) = FloatArray(4).also {
        Matrix.multiplyMV(it, 0, m, 0, floatArrayOf(a.getDouble(i).toFloat(), a.getDouble(i + 1).toFloat(), a.getDouble(i + 2).toFloat(), 1f), 0)
    }

    private fun x(p: FloatArray) = (p[0] / p[3] + 1) / 2 * width
    private fun y(p: FloatArray) = (1 - p[1] / p[3]) / 2 * height

    /** Punto del segmento a-b que queda justo delante de la cámara. */
    private fun corte(a: FloatArray, b: FloatArray): FloatArray {
        val t = (CERCA - a[3]) / (b[3] - a[3])
        return FloatArray(4) { a[it] + (b[it] - a[it]) * t }
    }

    override fun onDraw(c: Canvas) {
        val m = vp ?: return
        val l = lista
        for (i in 0 until l.length()) {
            val e = l.getJSONArray(i)
            when (e.getString(0)) {
                "l" -> {
                    var a = clip(m, e, 1)
                    var b = clip(m, e, 4)
                    if (a[3] < CERCA && b[3] < CERCA) continue
                    if (a[3] < CERCA) a = corte(a, b) else if (b[3] < CERCA) b = corte(b, a)
                    trazo.color = Color.parseColor(e.getString(7))
                    trazo.strokeWidth = e.getDouble(8).toFloat() * d
                    trazo.pathEffect = if (e.getInt(9) == 1) guion else null
                    c.drawLine(x(a), y(a), x(b), y(b), trazo)
                }
                "p" -> {
                    val a = clip(m, e, 1)
                    if (a[3] < CERCA) continue
                    lleno.color = Color.parseColor(e.getString(4))
                    c.drawCircle(x(a), y(a), e.getDouble(5).toFloat() * d, lleno)
                }
                "t" -> {
                    val a = clip(m, e, 1)
                    if (a[3] >= CERCA) c.drawText(e.getString(4), x(a), y(a) - 8 * d, letra)
                }
                "f" -> {
                    val n = (e.length() - 3) / 3
                    val v = (0 until n).map { clip(m, e, 3 + it * 3) }
                    camino.rewind()
                    var primero = true
                    fun pon(p: FloatArray) { if (primero) camino.moveTo(x(p), y(p)) else camino.lineTo(x(p), y(p)); primero = false }
                    for (k in 0 until n) {
                        val a = v[k]
                        val b = v[(k + 1) % n]
                        if (a[3] >= CERCA) pon(a)
                        if ((a[3] >= CERCA) != (b[3] >= CERCA)) pon(corte(a, b))
                    }
                    if (primero) continue
                    camino.close()
                    lleno.color = Color.parseColor(e.getString(1))
                    lleno.alpha = (e.getDouble(2) * 255).toInt()
                    c.drawPath(camino, lleno)
                }
            }
        }
    }

    private companion object { const val CERCA = .05f }
}

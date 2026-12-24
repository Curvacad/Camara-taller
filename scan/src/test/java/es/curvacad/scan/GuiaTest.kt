package es.curvacad.scan

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GuiaTest {
    private val p = floatArrayOf(1f, 1.4f, -2f)

    /** Móvil a [ang] grados, distancia [d], [subir] metros más alto, apuntando al punto. */
    private fun medida(ang: Float, d: Float = 1.5f, subir: Float = 0f, giro: Float = 170f): Medida {
        val a = (ang + giro) * PI / 180
        val h = kotlin.math.sqrt(d * d - subir * subir)
        val e = floatArrayOf((sin(a) * h).toFloat(), subir, (cos(a) * h).toFloat())
        val cam = FloatArray(3) { p[it] + e[it] }
        val dir = FloatArray(3) { -e[it] / d }
        return Medida.de(cam, dir, p)
    }

    @Test fun pasadaCompletaCruzando180() {
        val g = Guia(medida(0f))
        var disparos = 0
        var a = -40f
        while (a <= 40f) {
            g.evaluar(medida(a), true).listoPara?.let { g.hechos[it] = true; disparos++ }
            a += .5f
        }
        assertEquals(15, disparos)
        assertTrue(g.acabado)
    }

    @Test fun derechaEsPositivo() {
        // Mirando hacia -Z desde +Z, la derecha es +X.
        val o = floatArrayOf(0f, 0f, 0f)
        val c = Medida.de(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f), o)
        val d = Medida.de(floatArrayOf(.5f, 0f, .87f), floatArrayOf(-.5f, 0f, -.87f), o)
        assertTrue(Guia(c).evaluar(d, false).angulo > 25)
    }

    @Test fun mensajes() {
        val g = Guia(medida(0f))
        assertEquals("Empieza a la izquierda · 33°", g.evaluar(medida(-2.4f), false).texto)
        assertEquals("Aléjate 30 cm", g.evaluar(medida(0f, 1.2f), true).texto)
        assertEquals("Acércate 30 cm", g.evaluar(medida(0f, 1.8f), true).texto)
        assertTrue(g.evaluar(medida(0f, 1.5f, .3f), true).texto.startsWith("Baja el móvil"))
        assertNull(g.evaluar(medida(0f, 1.8f), true).listoPara)
        assertNull(g.evaluar(medida(0f), false).listoPara)
        assertEquals(7, g.evaluar(medida(0f), true).listoPara)
    }

    @Test fun quietud() {
        val q = Quietud()
        val d = floatArrayOf(0f, 0f, -1f)
        var ok = false
        for (i in 0..12) ok = q.paso(i * 33_000_000L, floatArrayOf(0f, 0f, 0f), d)
        assertTrue(ok)
        for (i in 13..18) ok = q.paso(i * 33_000_000L, floatArrayOf((i - 12) * .01f, 0f, 0f), d)
        assertFalse(ok)
    }
}

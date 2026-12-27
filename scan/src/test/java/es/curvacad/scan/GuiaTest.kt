package es.curvacad.scan

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GuiaTest {
    private val p = floatArrayOf(1f, 1.4f, -2f)

    /** Móvil en azimut [ang], elevación [el] y distancia [d], apuntando al punto. Cruza ±180° a propósito. */
    private fun medida(ang: Float, el: Float = 0f, d: Float = 1.5f): Medida {
        val a = (ang + 170f) * PI / 180
        val h = el * PI / 180
        val e = floatArrayOf((sin(a) * cos(h) * d).toFloat(), (sin(h) * d).toFloat(), (cos(a) * cos(h) * d).toFloat())
        return Medida.de(FloatArray(3) { p[it] + e[it] }, FloatArray(3) { -e[it] / d }, p)
    }

    /** Recorre lo que pide la guía, haciendo foto donde dice que está listo. */
    private fun recorrer(g: Guia, tomas: MutableList<Pair<Float, Float>>): List<Int> {
        val orden = ArrayList<Int>()
        for ((el, sentido) in g.modo.alturas.toList().zip(listOf(1, -1, 1))) {
            var a = -64f
            while (a <= 64f && !g.cupulaHecha) {
                val m = medida(a * sentido, el)
                g.evaluar(m, 0f, true).listoPara?.let { orden.add(it); tomas.add(g.relativo(m)); g.repartir(tomas) }
                a += .5f
            }
        }
        return orden
    }

    @Test fun cupulaEnZigzag() {
        val g = Guia(medida(0f), Modo.PARED)
        assertEquals(75, g.cupula)
        val orden = recorrer(g, ArrayList())
        assertTrue(g.cupulaHecha)
        assertFalse(g.acabado)
        assertEquals((0 until 75).toList(), orden)
    }

    @Test fun peanaCubre120Grados() {
        val g = Guia(medida(0f), Modo.PEANA)
        assertEquals(93, g.cupula)
        assertEquals(-60f, g.puntos.first().az, 0f)
        assertEquals((0 until 93).toList(), recorrer(g, ArrayList()))
        assertTrue(g.cupulaHecha)
    }

    @Test fun siElArSeCorrigeSePidenSoloLosQueFaltan() {
        val g = Guia(medida(0f), Modo.PARED)
        val tomas = ArrayList<Pair<Float, Float>>()
        recorrer(g, tomas)
        // Las primeras diez fotos estaban en realidad 10 grados más a la izquierda.
        for (i in 0 until 10) tomas[i] = Pair(tomas[i].first - 10f, tomas[i].second)
        val perdidos = g.repartir(tomas)
        assertTrue("perdidos $perdidos", perdidos in 2..4)
        assertFalse(g.acabado)
        assertEquals(0, g.puntos[g.hechos.indexOfFirst { !it }].fila)
    }

    /** Va de punto a punto haciendo caso a lo que dice la pantalla, como lo haría una persona. */
    private fun vuelta(g: Guia, tomas: MutableList<Pair<Float, Float>>, dist: Float): Int {
        var a = 42f
        var e = -18f
        var pasos = 0
        while (!g.acabado && pasos++ < 9000) {
            val m = medida(a, e, dist)
            val s = g.evaluar(m, 0f, true)
            if (s.listoPara != null) { tomas.add(g.relativo(m)); g.repartir(tomas); continue }
            val t = s.texto
            val v = .6f
            when {
                t.startsWith("Sube") -> e += v
                t.startsWith("Baja") -> e -= v
                t.startsWith("A la derecha") -> a += v / cos(e * PI / 180).toFloat()
                t.startsWith("A la izquierda") -> a -= v / cos(e * PI / 180).toFloat()
                else -> fail("No sé qué hacer con: $t en $a $e")
            }
        }
        return pasos
    }

    @Test fun despuesDeLaCupulaDaLaVueltaEntera() {
        // También a menos distancia de la pedida, como pasa junto a la pared.
        for (d in listOf(1.5f, 1.2f)) {
            val g = Guia(medida(0f), Modo.PARED)
            val tomas = ArrayList<Pair<Float, Float>>()
            recorrer(g, tomas)
            assertEquals(129, g.total)
            assertEquals(54, g.faltan)
            vuelta(g, tomas, d)
            assertTrue("faltan ${g.faltan}", g.acabado)
            assertEquals(129, g.cuenta)
            assertTrue("fotos ${tomas.size}", tomas.size <= 131)
            Zona.values().forEach { assertEquals(g.totalEn(it), g.hechosEn(it)) }
        }
    }

    @Test fun losPuntosEstanAlAlcanceUnosDeOtros() {
        // Para encajar las fotos entre sí, ninguna puede quedar lejos de las demás.
        for (m in Modo.values()) {
            val l = Guia(medida(0f), m).puntos
            for (p in l) assertTrue("${p.az} ${p.el}", l.filter { it !== p }.minOf { Guia.entre(p.az, p.el, it.az, it.el) } <= 16f)
            // Y todas unidas a la cúpula por pasos de 17 grados como mucho.
            val v = l.indices.filter { l[it].zona == Zona.CUPULA }.toMutableSet()
            var n = -1
            while (n != v.size) {
                n = v.size
                for (i in l.indices) if (i !in v && v.any { Guia.entre(l[i].az, l[i].el, l[it].az, l[it].el) <= 17f }) v.add(i)
            }
            assertEquals(l.size, v.size)
        }
    }

    @Test fun saltarPuntoYZona() {
        val g = Guia(medida(0f), Modo.PARED)
        g.saltar(true)
        assertEquals("la cúpula no se salta", 129, g.faltan)
        recorrer(g, ArrayList())
        g.saltar(false)
        assertEquals(53, g.faltan)
        g.saltar(true)
        assertEquals(39, g.faltan)
        assertEquals(Zona.ARRIBA, g.puntos[g.siguiente].zona)
        repeat(3) { g.saltar(true) }
        assertTrue(g.acabado)
        assertEquals("Recorrido completo", g.evaluar(medida(0f), 0f, true).texto)
    }

    @Test fun derechaEsPositivo() {
        val o = floatArrayOf(0f, 0f, 0f)
        val c = Medida.de(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f), o)
        val d = Medida.de(floatArrayOf(.5f, 0f, .87f), floatArrayOf(-.5f, 0f, -.87f), o)
        assertTrue(Guia(c, Modo.PARED).evaluar(d, 0f, false).az > 25)
    }

    @Test fun mensajes() {
        val g = Guia(medida(0f), Modo.PARED)
        assertEquals("Empieza a la izquierda · 40°", g.evaluar(medida(-1.9f), 0f, false).texto)
        assertEquals("Aléjate 30 cm", g.evaluar(medida(0f, d = 1.2f), 0f, true).texto)
        assertEquals("Acércate 30 cm", g.evaluar(medida(0f, d = 1.8f), 0f, true).texto)
        assertTrue(g.evaluar(medida(0f, 10f), 0f, true).texto.startsWith("Baja el móvil"))
        assertTrue(g.evaluar(medida(0f), 12f, true).texto.startsWith("Endereza"))
        assertNull(g.evaluar(medida(0f, d = 1.8f), 0f, true).listoPara)
        assertNull(g.evaluar(medida(0f), 0f, false).listoPara)
        assertEquals(12, g.evaluar(medida(0f), 0f, true).listoPara)
        // Con la pasada media hecha, pide subir.
        g.repartir((-12..12).map { Pair(it * 3.5f, 0f) })
        assertTrue(g.evaluar(medida(42f), 0f, true).texto.startsWith("Sube el móvil"))
        assertEquals(25, g.evaluar(medida(42f, 18f), 0f, true).listoPara)
    }

    @Test fun estabilidad() {
        val q = Estabilidad()
        val v = floatArrayOf(0f, 0f, -1f)
        var t = 2_000_000_000L
        var ok = false
        // Andando despacio (10 cm/s) y bien apuntado: vale.
        repeat(12) { i -> t += 33_000_000L; ok = q.paso(t, floatArrayOf(i * .0033f, 0f, 0f), v, 2.5f) }
        assertTrue(ok)
        // El punto se mueve en la imagen: no vale.
        repeat(6) { i ->
            t += 33_000_000L
            val a = (i + 1) * .5 * PI / 180
            ok = q.paso(t, floatArrayOf(.0363f, 0f, 0f), floatArrayOf(sin(a).toFloat(), 0f, -cos(a).toFloat()), 2.5f)
        }
        assertFalse(ok)
        // Un salto de 10 cm en un fotograma se detecta y bloquea el disparo un momento.
        t += 33_000_000L
        assertFalse(q.paso(t, floatArrayOf(.14f, 0f, 0f), v, 2.5f))
        assertEquals(t, q.salto)
    }
}

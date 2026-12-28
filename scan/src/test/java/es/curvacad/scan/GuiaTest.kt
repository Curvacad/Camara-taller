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

    /**
     * Una persona con el móvil en la mano: hace caso a la pantalla, pero le baila la altura y la distancia.
     * Devuelve las fotos hechas, en orden.
     */
    private fun persona(g: Guia, az0: Float = 0f, el0: Float = 0f, d: Float = .8f, temblor: Float = .03f, semilla: Long = 1, hasta: (Guia) -> Boolean, antes: (Int) -> Unit = {}): List<Int> {
        val rnd = java.util.Random(semilla)
        val fotos = ArrayList<Int>()
        var a = az0
        var e = el0
        var q = d
        var n = 0
        while (!hasta(g)) {
            if (n++ > 20000) fail("No acaba: pasada ${g.actual}, faltan ${g.faltan}, en $a $e")
            antes(n)
            // El pulso: hasta unos 5 cm en altura y distancia, que va y viene.
            val v = Math.toDegrees((temblor * sin(n / 23.0) / d)).toFloat() + rnd.nextFloat() * .4f
            val m = medida(a, e + v, q + temblor * sin(n / 31.0).toFloat())
            val s = g.evaluar(m, 0f, true)
            if (s.listoPara != null) { fotos.add(s.listoPara!!); g.marcar(s.listoPara!!, g.relativo(m).first); continue }
            val t = s.texto
            val c = cos(e * PI / 180).toFloat().coerceAtLeast(.2f)
            when {
                t.startsWith("Sube") -> e += .5f
                t.startsWith("Baja") -> e -= .5f
                t.startsWith("A la derecha") -> a += .5f / c
                t.startsWith("A la izquierda") -> a -= .5f / c
                t.startsWith("Aléjate") -> q += .01f
                t.startsWith("Acércate") -> q -= .01f
                else -> fail("No sé qué hacer con: $t")
            }
        }
        return fotos
    }

    @Test fun cadaPasadaDeUnTirónYSinVolver() {
        for (temblor in listOf(0f, .03f, .05f)) for (s in 1L..4L) {
            val g = Guia(medida(0f, d = .8f), Modo.PARED)
            val l = persona(g, temblor = temblor, semilla = s, hasta = { it.acabado })
            assertEquals("ninguna repetida", l.size, l.toSet().size)
            val filas = l.map { g.puntos[it].fila }
            assertEquals("las pasadas no se mezclan", filas.sorted(), filas)
            assertTrue("huecos ${g.huecos}", g.huecos <= 3)
        }
    }

    /** El fallo de la 0.6: el AR se corrige varios centímetros a mitad y pedía otra vez lo hecho. */
    @Test fun siElArSeCorrigeLoHechoSigueHecho() {
        for (giro in listOf(-8f, 5f, 12f)) {
            val g = Guia(medida(0f, d = .8f), Modo.PARED)
            var antes = 0
            var cambiado = false
            val l = persona(g, hasta = { it.acabado }, antes = {
                assertTrue("se ha desmarcado algo", g.cuenta >= antes)
                antes = g.cuenta
                if (g.cuenta == 40 && !cambiado) { cambiado = true; g.recentrar(medida(giro, 4f, .84f)) }
            })
            assertTrue(cambiado)
            assertEquals(l.size, l.toSet().size)
            val filas = l.map { g.puntos[it].fila }
            assertEquals(filas.sorted(), filas)
        }
    }

    @Test fun cupulaAbiertaDe87Fotos() {
        for (m in Modo.values()) {
            val g = Guia(medida(0f, d = 1f), m)
            assertEquals(87, g.total)
            assertEquals(-63f, g.puntos.first().az, 0f)
            persona(g, d = 1f, hasta = { it.acabado })
            assertTrue(g.cuenta >= 84)
        }
        assertEquals(listOf(0f, 20f, -28f), Guia(medida(0f), Modo.PARED).puntos.map { it.el }.distinct())
    }

    /** Sin sitio a un lado: la pasada se cierra con lo que lleve y se sigue por la siguiente. */
    @Test fun sinSitioAUnLado() {
        val g = Guia(medida(0f, d = 1f), Modo.PARED)
        for (fila in 0..2) {
            for (i in g.puntos.indices) if (g.puntos[i].fila == fila && g.puntos[i].az <= 40f) g.marcar(i)
            assertEquals(fila, g.actual)
            g.siguiente()
        }
        assertTrue(g.acabado)
        assertEquals(18, g.huecos)
        assertEquals("Cúpula completa", g.evaluar(medida(0f, d = 1f), 0f, true).texto)
    }

    @Test fun siguienteCierraYRepasarSoloAbreLosHuecos() {
        val g = Guia(medida(0f), Modo.PARED)
        for (i in 0 until 10) g.marcar(i)
        g.siguiente()
        assertEquals(1, g.actual)
        assertEquals(19, g.huecos)
        for (i in 29 until 87) g.marcar(i)
        assertTrue(g.acabado)
        g.repasar()
        assertEquals(0, g.actual)
        for (i in 10 until 28) g.marcar(i)
        assertEquals("repasando no se cierra con huecos", 0, g.actual)
        g.marcar(28)
        assertTrue(g.acabado)
        assertEquals(0, g.huecos)
    }

    @Test fun unHuecoSueltoNoHaceVolver() {
        val g = Guia(medida(0f), Modo.PARED)
        for (i in 0 until 29) if (i != 7 && i != 15) g.marcar(i)
        assertEquals(1, g.actual)
        assertEquals(2, g.huecos)
    }

    @Test fun losPuntosEstanAlAlcanceUnosDeOtros() {
        // Para encajar las fotos entre sí, todas tienen que quedar unidas a la pasada media.
        for (m in Modo.values()) {
            val l = Guia(medida(0f), m).puntos
            val v = l.indices.filter { l[it].fila == 0 }.toMutableSet()
            var n = -1
            while (n != v.size) {
                n = v.size
                for (i in l.indices) if (i !in v && v.any { Guia.entre(l[i].az, l[i].el, l[it].az, l[it].el) <= 28.5f }) v.add(i)
            }
            assertEquals(l.size, v.size)
        }
    }

    @Test fun revisorRepiteLasMalasPeroNoSeAtasca() {
        val r = Revisor()
        repeat(5) { assertNull(r.mirar(1f, 10f, null)) }
        assertEquals("Salió movida", r.mirar(6f, 10f, null))
        assertEquals("Salió borrosa", r.mirar(1f, 3f, null))
        assertEquals("Se salía por arriba", r.mirar(1f, 10f, "por arriba"))
        assertNull("a la cuarta se acepta", r.mirar(6f, 10f, null))
        assertEquals(3, r.repetidas)
        // Una zona con menos detalle, pero no borrosa, vale.
        assertNull(r.mirar(1f, 6f, null))
    }

    @Test fun derechaEsPositivo() {
        val o = floatArrayOf(0f, 0f, 0f)
        val c = Medida.de(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f), o)
        val d = Medida.de(floatArrayOf(.5f, 0f, .87f), floatArrayOf(-.5f, 0f, -.87f), o)
        assertTrue(Guia(c, Modo.PARED).evaluar(d, 0f, false).az > 25)
    }

    @Test fun mensajesYMargenes() {
        val g = Guia(medida(0f), Modo.PARED)
        assertEquals("fuera del último punto, dice por dónde volver", "A la derecha · 5°", g.evaluar(medida(-68f, 0f), 0f, true).texto)
        // Lo que antes obligaba a corregir ahora vale: 6 cm de altura y 12 de distancia.
        val c = Guia(medida(0f, d = .8f), Modo.PARED)
        assertEquals(14, c.evaluar(medida(0f, 4.3f, .8f), 0f, true).listoPara)
        assertEquals(14, c.evaluar(medida(0f, 0f, .69f), 0f, true).listoPara)
        assertEquals(14, c.evaluar(medida(0f, 0f, .91f), 0f, true).listoPara)
        // Más allá, avisa.
        assertEquals("Aléjate 20 cm", c.evaluar(medida(0f, 0f, .6f), 0f, true).texto)
        assertTrue(c.evaluar(medida(0f, 10f, .8f), 0f, true).texto.startsWith("Baja el móvil"))
        assertTrue(c.evaluar(medida(0f, 0f, .8f), 14f, true).texto.startsWith("Endereza"))
        assertNull(c.evaluar(medida(0f, 0f, .8f), 0f, false).listoPara)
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

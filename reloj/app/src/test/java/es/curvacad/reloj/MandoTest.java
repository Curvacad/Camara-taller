package es.curvacad.reloj;

import static org.junit.Assert.*;
import org.junit.Test;

public class MandoTest {
    private final Mando m = new Mando();

    @Test public void homingCompleto() {
        assertEquals(Mando.Resultado.PREPARA, m.pulsar(Mando.Boton.ATRAS, 1000));
        assertEquals("¿HOMING? Pulsa centro", m.titulo());
        assertEquals(Mando.Resultado.CONFIRMA, m.pulsar(Mando.Boton.CENTRO, 8000));
        assertEquals("PROCESANDO HOMING", m.titulo());
        assertTrue(m.avanzar(12000));
        assertEquals("HOMING HECHO", m.titulo());
        assertTrue(m.avanzar(17000));
        assertEquals(Mando.Estado.REPOSO, m.estado());
    }

    @Test public void adelanteDobla() {
        m.pulsar(Mando.Boton.ADELANTE, 1000);
        assertEquals(Mando.Resultado.CONFIRMA, m.pulsar(Mando.Boton.CENTRO, 2500));
        assertEquals(Mando.Accion.DOBLAR, m.accion());
    }

    @Test public void elCentroSoloNuncaEjecuta() {
        for (long t = 1000; t < 60000; t += 1500) {
            assertEquals(Mando.Resultado.NADA_PREPARADO, m.pulsar(Mando.Boton.CENTRO, t));
            assertNotEquals(Mando.Estado.EN_MARCHA, m.estado());
        }
    }

    @Test public void centroTrasTerminarNoRepite() {
        m.pulsar(Mando.Boton.ADELANTE, 1000);
        m.pulsar(Mando.Boton.CENTRO, 2000);
        assertEquals(Mando.Resultado.IGNORADO_EN_MARCHA, m.pulsar(Mando.Boton.CENTRO, 3000));
        assertEquals(Mando.Resultado.NADA_PREPARADO, m.pulsar(Mando.Boton.CENTRO, 7000));
        assertEquals("DOBLAR HECHO", m.titulo());
    }

    @Test public void unToqueDuplicadoNoConfirma() {
        m.pulsar(Mando.Boton.ATRAS, 1000);
        assertEquals(Mando.Resultado.IGNORADO_REBOTE, m.pulsar(Mando.Boton.CENTRO, 1050));
        assertEquals(Mando.Estado.PREPARADO, m.estado());
    }

    @Test public void caducaAunqueNoSalteElTemporizador() {
        m.pulsar(Mando.Boton.ATRAS, 1000);
        assertEquals(Mando.Resultado.NADA_PREPARADO, m.pulsar(Mando.Boton.CENTRO, 11000));
    }

    @Test public void avisaDeQueSeHaCancelado() {
        m.pulsar(Mando.Boton.ATRAS, 1000);
        assertFalse(m.avanzar(10999));
        assertTrue(m.avanzar(11000));
        assertEquals("HOMING CANCELADO", m.titulo());
    }

    @Test public void cambiarDeIdeaPreparaLaNueva() {
        m.pulsar(Mando.Boton.ATRAS, 1000);
        m.pulsar(Mando.Boton.ADELANTE, 2000);
        assertEquals(Mando.Accion.DOBLAR, m.accion());
    }

    @Test public void elHomingRealEsperaALaPlaca() {
        m.homingReal = true;
        m.pulsar(Mando.Boton.ATRAS, 1000);
        m.pulsar(Mando.Boton.CENTRO, 2000);
        assertTrue(m.esperaPlaca());
        assertFalse(m.avanzar(60000));
        assertEquals(Mando.Resultado.IGNORADO_EN_MARCHA, m.pulsar(Mando.Boton.ATRAS, 60000));
        m.terminado("Desvío: 35 pasos", 61000);
        assertEquals("HOMING HECHO", m.titulo());
        assertEquals("Desvío: 35 pasos", m.detalle());
    }

    @Test public void doblarSigueSimulado() {
        m.homingReal = true;
        m.pulsar(Mando.Boton.ADELANTE, 1000);
        m.pulsar(Mando.Boton.CENTRO, 2000);
        assertFalse(m.esperaPlaca());
    }

    @Test public void unFalloInciertoPideMirarLaMaquina() {
        m.homingReal = true;
        m.pulsar(Mando.Boton.ATRAS, 1000);
        m.pulsar(Mando.Boton.CENTRO, 2000);
        m.fallo(true, "La placa no responde", 3000);
        assertEquals("MIRA LA MÁQUINA", m.titulo());
        m.pulsar(Mando.Boton.CENTRO, 4000);
        assertEquals("MIRA LA MÁQUINA", m.titulo());
    }
}

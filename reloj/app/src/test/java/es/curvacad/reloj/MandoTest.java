package es.curvacad.reloj;

import static org.junit.Assert.*;
import org.junit.Test;

public class MandoTest {
    private final Mando m = new Mando();

    @Test public void atrasYPlayHacenHoming() {
        assertEquals(Mando.Resultado.PREPARA, m.pulsar(Mando.Boton.ATRAS, 1000));
        assertEquals("¿Homing? Pulsa play", m.titulo());
        assertEquals(Mando.Resultado.CONFIRMA, m.pulsar(Mando.Boton.PLAY, 2500));
        assertEquals(Mando.Accion.HOMING, m.accion());
    }

    @Test public void adelanteYPlayRepiten() {
        m.pulsar(Mando.Boton.ADELANTE, 1000);
        assertEquals(Mando.Resultado.CONFIRMA, m.pulsar(Mando.Boton.PLAY, 2500));
        assertEquals(Mando.Accion.REPETIR, m.accion());
    }

    @Test public void playSoloNoEjecuta() {
        assertEquals(Mando.Resultado.PREPARA, m.pulsar(Mando.Boton.PLAY, 1000));
        assertEquals(Mando.Accion.EJECUTAR, m.accion());
        assertEquals(Mando.Resultado.CONFIRMA, m.pulsar(Mando.Boton.PLAY, 2500));
    }

    @Test public void unToqueDuplicadoNoConfirma() {
        m.pulsar(Mando.Boton.PLAY, 1000);
        assertEquals(Mando.Resultado.IGNORADO_REBOTE, m.pulsar(Mando.Boton.PLAY, 1050));
        assertEquals(Mando.Estado.PREPARADO, m.estado());
    }

    @Test public void caducaAunqueNoSalteElTemporizador() {
        m.pulsar(Mando.Boton.ATRAS, 1000);
        assertEquals(Mando.Resultado.PREPARA, m.pulsar(Mando.Boton.PLAY, 6000));
        assertEquals(Mando.Accion.EJECUTAR, m.accion());
    }

    @Test public void cambiarDeIdeaPreparaLaNueva() {
        m.pulsar(Mando.Boton.ATRAS, 1000);
        m.pulsar(Mando.Boton.ADELANTE, 2000);
        assertEquals(Mando.Accion.REPETIR, m.accion());
    }

    @Test public void enMarchaIgnoraTodoYLuegoVuelve() {
        m.pulsar(Mando.Boton.ADELANTE, 1000);
        m.pulsar(Mando.Boton.PLAY, 2000);
        for (Mando.Boton b : Mando.Boton.values())
            assertEquals(Mando.Resultado.IGNORADO_EN_MARCHA, m.pulsar(b, 3000));
        assertTrue(m.avanzar(6000));
        assertEquals(Mando.Estado.REPOSO, m.estado());
    }
}

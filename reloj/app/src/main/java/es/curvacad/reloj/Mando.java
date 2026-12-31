package es.curvacad.reloj;

/** Lógica del mando, sin Android. El centro solo confirma: nunca inicia nada por sí mismo. */
final class Mando {
    enum Boton { ATRAS, CENTRO, ADELANTE }

    enum Accion {
        HOMING("HOMING"), DOBLAR("DOBLAR");
        final String nombre;
        Accion(String nombre) { this.nombre = nombre; }
    }

    enum Estado {
        REPOSO(0), PREPARADO(10000), EN_MARCHA(4000), HECHO(5000), CANCELADO(4000), SIN_PREPARAR(4000);
        final long dura;
        Estado(long dura) { this.dura = dura; }
    }

    enum Resultado { PREPARA, CONFIRMA, NADA_PREPARADO, IGNORADO_EN_MARCHA, IGNORADO_REBOTE }

    /** Tiempo mínimo entre preparar y confirmar, por si un toque llega duplicado. */
    static final long REBOTE_MS = 700;

    private Estado estado = Estado.REPOSO;
    private Accion accion;
    private long desde;

    Estado estado() { return estado; }
    Accion accion() { return accion; }

    private void pasar(Estado e, long cuando) { estado = e; desde = cuando; }

    Resultado pulsar(Boton b, long ahora) {
        avanzar(ahora);
        if (estado == Estado.EN_MARCHA) return Resultado.IGNORADO_EN_MARCHA;
        if (b == Boton.CENTRO) {
            if (estado != Estado.PREPARADO) {
                // Justo después de terminar se deja «HECHO» a la vista.
                if (estado != Estado.HECHO) pasar(Estado.SIN_PREPARAR, ahora);
                return Resultado.NADA_PREPARADO;
            }
            if (ahora - desde < REBOTE_MS) return Resultado.IGNORADO_REBOTE;
            pasar(Estado.EN_MARCHA, ahora);
            return Resultado.CONFIRMA;
        }
        accion = b == Boton.ATRAS ? Accion.HOMING : Accion.DOBLAR;
        pasar(Estado.PREPARADO, ahora);
        return Resultado.PREPARA;
    }

    /** Milisegundos hasta el próximo cambio, o -1 si no hay ninguno pendiente. */
    long falta(long ahora) {
        return estado == Estado.REPOSO ? -1 : Math.max(0, desde + estado.dura - ahora);
    }

    /** Aplica los cambios por tiempo. Devuelve true si ha cambiado algo. */
    boolean avanzar(long ahora) {
        boolean cambia = false;
        while (estado != Estado.REPOSO && ahora - desde >= estado.dura) {
            long fin = desde + estado.dura;
            pasar(estado == Estado.PREPARADO ? Estado.CANCELADO
                    : estado == Estado.EN_MARCHA ? Estado.HECHO : Estado.REPOSO, fin);
            cambia = true;
        }
        return cambia;
    }

    String titulo() {
        switch (estado) {
            case PREPARADO: return "¿" + accion.nombre + "? Pulsa centro";
            case EN_MARCHA: return "PROCESANDO " + accion.nombre;
            case HECHO: return accion.nombre + " HECHO";
            case CANCELADO: return accion.nombre + " CANCELADO";
            case SIN_PREPARAR: return "Nada preparado";
            default: return "CurvaCAD listo";
        }
    }

    String detalle() {
        switch (estado) {
            case PREPARADO: return "Se cancela en 10 s";
            case EN_MARCHA: return "Espera… (simulado)";
            case HECHO: return "Completado (simulado)";
            case CANCELADO: return "No se ha hecho nada";
            default: return "⏮ Homing · ⏭ Doblar";
        }
    }
}

package es.curvacad.reloj;

/** Lógica del mando, sin Android: preparar con un botón y confirmar siempre con play. */
final class Mando {
    enum Boton { ATRAS, PLAY, ADELANTE }

    enum Accion {
        HOMING("Homing"), EJECUTAR("Ejecutar"), REPETIR("Repetir");
        final String nombre;
        Accion(String nombre) { this.nombre = nombre; }
    }

    enum Estado { REPOSO, PREPARADO, EN_MARCHA }

    enum Resultado { PREPARA, CONFIRMA, IGNORADO_EN_MARCHA, IGNORADO_REBOTE }

    static final long CADUCA_MS = 5000;
    /** Un mismo toque puede llegar dos veces: no debe preparar y confirmar a la vez. */
    static final long REBOTE_MS = 700;
    static final long SIMULACION_MS = 4000;

    private Estado estado = Estado.REPOSO;
    private Accion accion;
    private long desde;

    Estado estado() { return estado; }
    Accion accion() { return accion; }

    Resultado pulsar(Boton b, long ahora) {
        avanzar(ahora);
        if (estado == Estado.EN_MARCHA) return Resultado.IGNORADO_EN_MARCHA;
        if (b == Boton.PLAY) {
            if (estado == Estado.PREPARADO) {
                if (ahora - desde < REBOTE_MS) return Resultado.IGNORADO_REBOTE;
                estado = Estado.EN_MARCHA;
                desde = ahora;
                return Resultado.CONFIRMA;
            }
            return preparar(Accion.EJECUTAR, ahora);
        }
        return preparar(b == Boton.ATRAS ? Accion.HOMING : Accion.REPETIR, ahora);
    }

    private Resultado preparar(Accion a, long ahora) {
        estado = Estado.PREPARADO;
        accion = a;
        desde = ahora;
        return Resultado.PREPARA;
    }

    /** Aplica caducidad y fin de la simulación. Devuelve true si algo ha cambiado. */
    boolean avanzar(long ahora) {
        long limite = estado == Estado.PREPARADO ? CADUCA_MS : SIMULACION_MS;
        if (estado == Estado.REPOSO || ahora - desde < limite) return false;
        estado = Estado.REPOSO;
        return true;
    }

    String titulo() {
        switch (estado) {
            case PREPARADO: return "¿" + accion.nombre + "? Pulsa play";
            case EN_MARCHA: return accion.nombre + "…";
            default: return "CurvaCAD listo";
        }
    }

    String detalle() {
        switch (estado) {
            case PREPARADO: return "Se cancela en 5 s";
            case EN_MARCHA: return "Simulado";
            default: return "Prueba";
        }
    }
}

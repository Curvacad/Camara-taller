package es.curvacad.reloj;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Cliente mínimo de la dobladora R4 (protocolo curvacad-1). Solo consulta y hace homing.
 * Usa sockets directos: HttpURLConnection puede repetir un POST por su cuenta y aquí
 * una orden de movimiento no se reenvía nunca.
 */
final class Placa {
    interface Conector { Socket abrir(String host, int puerto, int esperaMs) throws IOException; }

    static final class Fallo extends Exception {
        /** true si la orden de movimiento pudo salir: hay que mirar la máquina. */
        final boolean incierto;
        Fallo(String m, boolean incierto) { super(m); this.incierto = incierto; }
    }

    static final class Info {
        final String sesion, nombre, firmware;
        final long piezas;
        final Long desvio;
        Info(JSONObject j) throws JSONException {
            sesion = j.getString("session");
            nombre = j.optString("name", "dobladora");
            firmware = j.optString("firmware", "?");
            piezas = j.optLong("cyclesSinceHome", -1);
            desvio = j.isNull("xSwitchDelta") ? null : (Long) j.getLong("xSwitchDelta");
        }
    }

    private static final int CONECTAR_MS = 2500, LEER_MS = 4000, HOMING_MS = 75000, MAX = 8192;
    /** Una confirmación vieja no debe mover la máquina. */
    static final long VIGENCIA_MS = 5000;

    private final String host;
    private final int puerto;
    private final Conector conector;
    private boolean enviado;

    Placa(String host, int puerto, Conector conector) {
        this.host = host;
        this.puerto = puerto;
        this.conector = conector;
    }

    /** Solo direcciones de red privada o nombres .local. Devuelve null si no es válida. */
    static String normalizar(String s) {
        if (s == null) return null;
        s = s.trim().toLowerCase(Locale.ROOT).replaceFirst("^http://", "").replaceFirst("/$", "");
        if (s.matches("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.local")) return s;
        if (!s.matches("(0|[1-9]\\d{0,2})(\\.(0|[1-9]\\d{0,2})){3}")) return null;
        String[] t = s.split("\\.");
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) if ((n[i] = Integer.parseInt(t[i])) > 255) return null;
        boolean privada = n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] >= 16 && n[1] <= 31;
        return privada ? s : null;
    }

    Info consultar() throws Fallo {
        JSONObject j = pedir("GET", "/api/curvacad/info", null, LEER_MS);
        try {
            if (!"curvacad-1".equals(j.optString("protocol")) || !j.optBoolean("manualLTA")
                    || !"control".equals(j.optString("mode")))
                throw new Fallo("No es la dobladora", false);
            Info i = new Info(j);
            if (!i.sesion.matches("[A-Za-z0-9_-]{1,48}")) throw new Fallo("Respuesta no válida", false);
            return i;
        } catch (JSONException e) {
            throw new Fallo("Respuesta no válida", false);
        }
    }

    /** Un único intento. Vuelve cuando la placa confirma que el homing ha terminado. */
    Info homing() throws Fallo {
        long inicio = System.nanoTime();
        Info antes = consultar();
        String id = UUID.randomUUID().toString();
        JSONObject a = pedir("POST", "/api/curvacad/manual-arm", antes.sesion + ":" + id, LEER_MS);
        if (!antes.sesion.equals(a.optString("session")) || !id.equals(a.optString("id"))
                || !"armed".equals(a.optString("state")))
            throw new Fallo("La placa no lo ha preparado", false);
        if ((System.nanoTime() - inicio) / 1000000 > VIGENCIA_MS)
            throw new Fallo("Tardó demasiado, no enviado", false);
        enviado = false;
        JSONObject r;
        try {
            r = pedir("POST", "/api/curvacad/manual", antes.sesion + ":" + id + "/h", HOMING_MS);
        } catch (Fallo f) {
            throw new Fallo(f.getMessage(), enviado);
        }
        if (!antes.sesion.equals(r.optString("session")) || !"done".equals(r.optString("state"))
                || !(id + "/h").equals(r.optString("id")) && !id.equals(r.optString("id")))
            throw new Fallo("Respuesta inesperada", true);
        try { return consultar(); } catch (Fallo f) { return null; }
    }

    private JSONObject pedir(String metodo, String ruta, String cuerpo, int esperaMs) throws Fallo {
        String texto;
        int codigo;
        try (Socket s = conector.abrir(host, puerto, CONECTAR_MS)) {
            s.setSoTimeout(esperaMs);
            byte[] datos = cuerpo == null ? new byte[0] : cuerpo.getBytes(StandardCharsets.US_ASCII);
            StringBuilder c = new StringBuilder(metodo + " " + ruta + " HTTP/1.1\r\nHost: " + host
                    + "\r\nAccept: application/json\r\nConnection: close\r\n");
            // Igual que la página que sirve la propia placa: solo acepta órdenes de ese origen.
            if (cuerpo != null) c.append("Origin: http://").append(host)
                    .append("\r\nContent-Type: text/plain\r\nContent-Length: ").append(datos.length).append("\r\n");
            ByteArrayOutputStream todo = new ByteArrayOutputStream();
            todo.write(c.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
            todo.write(datos);
            enviado = true;
            s.getOutputStream().write(todo.toByteArray());
            s.getOutputStream().flush();
            String r = leer(s.getInputStream());
            int corte = r.indexOf("\r\n\r\n");
            if (corte < 0 || !r.matches("(?s)HTTP/1\\.[01] \\d{3} .*")) throw new Fallo("Respuesta no válida", false);
            codigo = Integer.parseInt(r.substring(9, 12));
            texto = r.substring(corte + 4);
        } catch (IOException e) {
            throw new Fallo("La placa no responde", false);
        }
        JSONObject j;
        try { j = new JSONObject(texto); } catch (JSONException e) { throw new Fallo("Respuesta no válida", false); }
        if (codigo != 200) throw new Fallo(j.optString("error", "Rechazado (" + codigo + ")"), false);
        return j;
    }

    private static String leer(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] t = new byte[1024];
        int n;
        while ((n = in.read(t)) > 0) {
            b.write(t, 0, n);
            if (b.size() > MAX) throw new IOException("Respuesta demasiado larga");
            String s = b.toString("UTF-8");
            int corte = s.indexOf("\r\n\r\n");
            if (corte < 0) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)\r\ncontent-length: *(\\d{1,5})\r\n").matcher(s.substring(0, corte + 2));
            if (m.find() && s.substring(corte + 4).getBytes(StandardCharsets.UTF_8).length
                    >= Integer.parseInt(m.group(1))) break;
        }
        return b.toString("UTF-8");
    }
}

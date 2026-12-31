package es.curvacad.reloj;

import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.*;

/** Placa simulada con las mismas comprobaciones que la dobladora 029. */
public class PlacaTest {
    private ServerSocket servidor;
    private final List<String> rutas = new CopyOnWriteArrayList<>();
    private volatile int homings;
    private volatile String permiso = "", modo = "";

    @Before public void abrir() throws Exception {
        servidor = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            while (true) try (Socket s = servidor.accept()) { atender(s); }
            catch (IOException e) { if (servidor.isClosed()) return; }
        });
        t.setDaemon(true);
        t.start();
    }
    @After public void cerrar() throws Exception { servidor.close(); }

    private void atender(Socket s) throws IOException {
        InputStream in = s.getInputStream();
        String[] pedido = linea(in).split(" ");
        Map<String, String> h = new HashMap<>();
        for (String l; !(l = linea(in)).isEmpty(); )
            h.put(l.substring(0, l.indexOf(':')).toLowerCase(), l.substring(l.indexOf(':') + 1).trim());
        rutas.add(pedido[1]);
        String ruta = pedido[1].replace("/api/curvacad/", "");
        if (modo.equals("muda:" + ruta)) return;
        if (ruta.equals("info")) {
            if (modo.equals("lenta")) try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
            responder(s, 200, modo.equals("curvadora")
                    ? "{\"protocol\":\"curvacad-1\",\"session\":\"r4-1\",\"mode\":\"control\",\"homeX\":true}"
                    : "{\"protocol\":\"curvacad-1\",\"name\":\"dobladora\",\"session\":\"r4-1\",\"mode\":\"control\","
                    + "\"manualLTA\":true,\"firmware\":\"029\",\"cyclesSinceHome\":0,\"xSwitchDelta\":" + (homings > 0 ? "-35" : "null") + "}");
            return;
        }
        if (!"http://192.168.1.21".equals(h.get("origin"))) { responder(s, 403, "{\"error\":\"Origen no permitido.\"}"); return; }
        if (!"text/plain".equals(h.get("content-type"))) { responder(s, 415, "{\"error\":\"tipo\"}"); return; }
        byte[] b = new byte[Integer.parseInt(h.get("content-length"))];
        new DataInputStream(in).readFully(b);
        String[] c = new String(b, "US-ASCII").split(":");
        assertEquals("r4-1", c[0]);
        if (ruta.equals("manual-arm")) {
            if (modo.equals("ocupada")) { responder(s, 409, "{\"error\":\"maquina ocupada\"}"); return; }
            assertEquals(36, c[1].length());
            permiso = c[1];
            if (modo.equals("lenta")) try { Thread.sleep(2500); } catch (InterruptedException e) { return; }
            responder(s, 200, "{\"session\":\"r4-1\",\"id\":\"" + c[1] + "\",\"state\":\"armed\"}");
        } else {
            assertEquals(permiso + "/h", c[1]);
            homings++;
            if (modo.equals("sinAcuse")) return;
            if (modo.equals("sinFinal")) { responder(s, 409, "{\"error\":\"final X sin confirmar.\"}"); return; }
            responder(s, 200, "{\"session\":\"r4-1\",\"id\":\"" + permiso + "\",\"state\":\"done\"}");
        }
    }
    private static String linea(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) if (c != '\r') b.append((char) c);
        return b.toString();
    }
    private static void responder(Socket s, int codigo, String json) throws IOException {
        s.getOutputStream().write(("HTTP/1.1 " + codigo + " X\r\nContent-Type: application/json\r\nContent-Length: "
                + json.length() + "\r\n\r\n" + json).getBytes("US-ASCII"));
    }
    private Placa placa() {
        return new Placa("192.168.1.21", 80, (host, puerto, ms) -> {
            Socket s = new Socket();
            s.connect(servidor.getLocalSocketAddress(), ms);
            return s;
        });
    }
    private Placa.Fallo falla() {
        try { placa().homing(); fail("Debía fallar"); return null; } catch (Placa.Fallo f) { return f; }
    }

    @Test public void homingCompletoUnaSolaVez() throws Exception {
        assertEquals(Long.valueOf(-35), placa().homing().desvio);
        assertEquals(1, homings);
        assertEquals(Arrays.asList("/api/curvacad/info", "/api/curvacad/manual-arm", "/api/curvacad/manual",
                "/api/curvacad/info"), rutas);
    }
    @Test public void comprobarNoMueve() throws Exception {
        assertEquals("029", placa().consultar().firmware);
        assertNull(placa().consultar().desvio);
        assertEquals(0, homings);
    }
    @Test public void siSePierdeElAcuseNoRepite() {
        modo = "sinAcuse";
        assertTrue(falla().incierto);
        assertEquals(1, homings);
    }
    @Test public void finalNoDetectadoPideMirarLaMaquina() {
        modo = "sinFinal";
        assertTrue(falla().incierto);
        assertEquals(1, homings);
    }
    @Test public void ocupadaNoMueve() {
        modo = "ocupada";
        assertFalse(falla().incierto);
        assertEquals(0, homings);
    }
    @Test public void laCurvadoraSeRechaza() {
        modo = "curvadora";
        assertEquals("No es la dobladora", falla().getMessage());
        assertEquals(1, rutas.size());
    }
    @Test public void unaConfirmacionViejaNoMueve() {
        modo = "lenta";
        assertFalse(falla().incierto);
        assertEquals(0, homings);
    }
    @Test public void sinRespuestaNoMueve() {
        modo = "muda:info";
        assertFalse(falla().incierto);
        assertEquals(1, rutas.size());
    }
    @Test public void soloDireccionesLocales() {
        assertEquals("192.168.1.21", Placa.normalizar(" http://192.168.1.21/ "));
        assertEquals("dobladora.local", Placa.normalizar("Dobladora.local"));
        for (String s : new String[]{"8.8.8.8", "curvacad.es", "192.168.1", "192.168.1.300", "192.168.1.2/x", ""})
            assertNull(s, Placa.normalizar(s));
    }
}

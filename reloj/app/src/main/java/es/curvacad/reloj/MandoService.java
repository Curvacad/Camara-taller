package es.curvacad.reloj;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.session.*;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.view.KeyEvent;
import java.text.SimpleDateFormat;
import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Se presenta ante el móvil (y el reloj) como un reproductor de música y anota cada botón. */
public class MandoService extends Service {
    static final String PULSAR = "es.curvacad.reloj.PULSAR";
    static final String COMPROBAR = "es.curvacad.reloj.COMPROBAR";
    static final String REAL = "es.curvacad.reloj.REAL";
    static final String PARAR = "es.curvacad.reloj.PARAR";
    private static final String CANAL = "mando";

    // Estado que lee la pantalla. Todo ocurre en el hilo principal.
    static boolean activo;
    static final String CEDER = "es.curvacad.reloj.CEDER";
    static boolean real, cedido;
    static String placa = "Sin comprobar";
    static String titulo = "Mando apagado";
    static String detalle = "";
    static final int[] recibidos = new int[3];
    static final ArrayDeque<String> registro = new ArrayDeque<>();
    static Runnable alCambiar;

    private final Handler hilo = new Handler(Looper.getMainLooper());
    private final Mando mando = new Mando();
    private MediaSession sesion;
    private AudioTrack silencio;
    private final ExecutorService red = Executors.newSingleThreadExecutor();
    private final Set<Network> wifis = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private ConnectivityManager.NetworkCallback avisoRed;
    private PowerManager.WakeLock despierto;
    private WifiManager.WifiLock wifiActiva;
    private boolean cerrado;
    private long ultimaVez;
    private final Runnable recuperacion = this::recuperar;
    private final Runnable vigilante = this::vigilar;
    /** Sin el permiso: avisa de que otra app ha empezado a sonar (cambio de canción). */
    private final AudioManager.AudioPlaybackCallback avisoAudio = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> l) {
            // Nuestro propio reinicio también avisa: se descarta para no entrar en bucle.
            if (cedido || SystemClock.elapsedRealtime() - ultimaVez < 1500) return;
            hilo.removeCallbacks(recuperacion);
            hilo.postDelayed(recuperacion, 700);
        }
    };

    private final Runnable tic = this::porTiempo;
    private final Runnable reenviar = this::aplicarSesion;

    private void porTiempo() {
        if (mando.avanzar(SystemClock.elapsedRealtime())) {
            anotar(mando.titulo());
            if (mando.estado() == Mando.Estado.CANCELADO) vibrar(0, 80, 120, 80);
            else if (mando.estado() == Mando.Estado.HECHO) vibrar(0, 80, 100, 80, 100, 80);
            publicar();
        }
        programar();
    }

    private void programar() {
        hilo.removeCallbacks(tic);
        long falta = mando.falta(SystemClock.elapsedRealtime());
        if (falta >= 0) hilo.postDelayed(tic, falta + 20);
    }

    /** Uso de alarma para que vibre también con el móvil en silencio. */
    private void vibrar(long... patron) {
        getSystemService(Vibrator.class).vibrate(VibrationEffect.createWaveform(patron, -1),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CANAL, "Mando del reloj", NotificationManager.IMPORTANCE_LOW));

        sesion = new MediaSession(this, "CurvaCAD");
        sesion.setCallback(new MediaSession.Callback() {
            // Los cascos llegan como tecla y el reloj como orden directa de Huawei Health.
            // Las teclas nunca llegan a la máquina: van a la música.
            @Override public boolean onMediaButtonEvent(Intent i) {
                KeyEvent e = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e != null) aLaMusica(e);
                return true;
            }
            @Override public void onPlay() { orden(Mando.Boton.CENTRO, "play"); }
            @Override public void onPause() { orden(Mando.Boton.CENTRO, "pausa"); }
            @Override public void onSkipToNext() { orden(Mando.Boton.ADELANTE, "siguiente"); }
            @Override public void onSkipToPrevious() { orden(Mando.Boton.ATRAS, "anterior"); }
        }, hilo);
        sesion.setActive(true);
        aplicarSesion();
        startForeground(1, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        sonarSilencio();
        // Sin exigir internet: la Wi-Fi de la placa puede no tenerlo y el móvil usar los datos.
        avisoRed = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { wifis.add(n); }
            @Override public void onLost(Network n) { wifis.remove(n); }
        };
        getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), avisoRed);
        despierto = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "curvacad:homing");
        despierto.setReferenceCounted(false);
        wifiActiva = getSystemService(WifiManager.class)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "curvacad:reloj");
        wifiActiva.acquire();
        cedido = false;
        ultimaVez = SystemClock.elapsedRealtime();
        getSystemService(AudioManager.class).registerAudioPlaybackCallback(avisoAudio, hilo);
        hilo.postDelayed(vigilante, 2000);
        real = false;
        placa = "Sin comprobar";
        activo = true;
        anotar("Mando encendido");
        publicar();
    }

    private void orden(Mando.Boton b, String nombre) {
        String quien = "?";
        try { quien = sesion.getCurrentControllerInfo().getPackageName(); } catch (IllegalStateException e) { }
        if (quien.startsWith("com.huawei.")) pulsar(b, "reloj: " + nombre, true);
        else anotar("Ignorado, no es el reloj: " + nombre + " [" + quien + "]");
    }

    static boolean permisoMusica(Context c) {
        return c.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(c, MusicaListener.class));
    }

    /** Reproductores activos, el prioritario primero. null si falta el permiso. */
    private List<MediaController> reproductores() {
        if (!permisoMusica(this)) return null;
        try {
            return getSystemService(MediaSessionManager.class)
                    .getActiveSessions(new ComponentName(this, MusicaListener.class));
        } catch (SecurityException e) { return null; }
    }

    private void aLaMusica(KeyEvent e) {
        boolean baja = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        String tecla = KeyEvent.keyCodeToString(e.getKeyCode()).replace("KEYCODE_", "");
        List<MediaController> todos = reproductores();
        if (todos == null) {
            if (baja) anotar("Cascos: " + tecla + " ignorado (falta el permiso)");
            return;
        }
        MediaController musica = null;
        for (MediaController c : todos) {
            if (c.getPackageName().equals(getPackageName())) continue;
            PlaybackState p = c.getPlaybackState();
            boolean suena = p != null && p.getState() == PlaybackState.STATE_PLAYING;
            if (musica == null || suena) musica = c;
            if (suena) break;
        }
        if (musica != null) musica.dispatchMediaButtonEvent(e);
        if (baja) anotar("Cascos: " + tecla + (musica == null ? " sin música" : " → música"));
    }

    private boolean puedeRecuperar() {
        return !cerrado && !cedido && mando.estado() != Mando.Estado.EN_MARCHA;
    }

    /** Pasar de pausa a reproducción pone nuestra sesión la primera. No corta la otra música. */
    private void recuperar() {
        if (!puedeRecuperar()) return;
        ultimaVez = SystemClock.elapsedRealtime();
        sesion.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PAUSED, 0, 0f).build());
        silencio.pause();
        silencio.play();
        aplicarSesion();
        hilo.postDelayed(reenviar, 500);
    }

    private void vigilar() {
        List<MediaController> todos = puedeRecuperar() ? reproductores() : null;
        if (todos != null && !todos.isEmpty() && !todos.get(0).getPackageName().equals(getPackageName())) {
            anotar("Recupera el reloj");
            recuperar();
        }
        hilo.postDelayed(vigilante, 2000);
    }

    private void ceder() {
        if (mando.estado() == Mando.Estado.EN_MARCHA) { anotar("Espera a que termine la orden"); return; }
        cedido = !cedido;
        anotar(cedido ? "El reloj controla la música" : "El reloj controla la máquina");
        if (cedido) silencio.pause(); else silencio.play();
        sesion.setActive(!cedido);
        if (!cedido) recuperar();
        avisarPantalla();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (PARAR.equals(a)) {
            if (mando.esperaPlaca()) anotar("No se apaga: el homing está en marcha");
            else stopSelf();
        } else if (CEDER.equals(a)) {
            ceder();
        } else if (COMPROBAR.equals(a)) {
            comprobar(false);
        } else if (REAL.equals(a)) {
            if (mando.estado() == Mando.Estado.PRIMERO || mando.estado() == Mando.Estado.PREPARADO
                    || mando.esperaPlaca())
                anotar("Espera a que termine la orden actual");
            else if (real) { real = false; anotar("Homing SIMULADO"); avisarPantalla(); }
            else comprobar(true);
        } else if (PULSAR.equals(a)) {
            if (real) anotar("Con el homing real, usa el reloj");
            else pulsar(Mando.Boton.values()[i.getIntExtra("b", 0)], "pantalla del móvil", false);
        }
        return START_NOT_STICKY;
    }

    private void pulsar(Mando.Boton b, String origen, boolean externo) {
        // El modo no puede cambiar entre preparar y confirmar.
        mando.homingReal = real;
        Mando.Resultado r = mando.pulsar(b, SystemClock.elapsedRealtime());
        if (externo && r != Mando.Resultado.IGNORADO_REBOTE) recibidos[b.ordinal()]++;
        String que;
        switch (r) {
            case PRIMER_TOQUE: que = "primer toque " + mando.accion().nombre; vibrar(0, 40); break;
            case PREPARA: que = "prepara " + mando.accion().nombre; vibrar(0, 80); break;
            case CONFIRMA: que = "CONFIRMA " + mando.accion().nombre; vibrar(0, 500); break;
            case NADA_PREPARADO: que = "no había nada preparado"; break;
            case IGNORADO_EN_MARCHA: que = "ignorado, en marcha"; break;
            default: que = "ignorado, toque repetido";
        }
        String nombre = b == Mando.Boton.ATRAS ? "Atrás" : b == Mando.Boton.CENTRO ? "Centro" : "Adelante";
        anotar(nombre + " → " + que + "  [" + origen + "]");
        programar();
        publicar();
        if (r == Mando.Resultado.CONFIRMA && mando.esperaPlaca()) homing();
    }

    private void comprobar(boolean activarReal) {
        placa = "Comprobando…";
        avisarPantalla();
        final Placa p = crearPlaca();
        if (p == null) { placa = "Escribe la IP de la dobladora"; avisarPantalla(); return; }
        red.execute(() -> {
            String texto;
            boolean bien = false;
            try {
                Placa.Info i = p.consultar();
                texto = i.nombre + " · versión " + i.firmware
                        + (i.piezas >= 0 ? " · " + i.piezas + " piezas desde el homing" : "");
                bien = true;
            } catch (Placa.Fallo f) { texto = f.getMessage(); }
            final String t = texto;
            final boolean ok = bien;
            hilo.post(() -> {
                if (cerrado) return;
                placa = t;
                anotar("Placa: " + t);
                if (ok && activarReal && mando.estado() != Mando.Estado.PREPARADO
                        && mando.estado() != Mando.Estado.PRIMERO) {
                    real = true;
                    anotar("Homing REAL activado");
                }
                avisarPantalla();
            });
        });
    }

    private void homing() {
        final Placa p = crearPlaca();
        final long confirmado = SystemClock.elapsedRealtime();
        if (p == null) {
            mando.fallo(false, "Falta la IP", confirmado);
            programar();
            publicar();
            return;
        }
        despierto.acquire(100000);
        red.execute(() -> {
            String nota = "Máquina en reposo";
            Placa.Fallo fallo = null;
            try {
                if (SystemClock.elapsedRealtime() - confirmado > 2000)
                    throw new Placa.Fallo("Tardó demasiado", false);
                Placa.Info i = p.homing();
                if (i != null && i.desvio != null) nota = "Desvío: " + i.desvio + " pasos";
            } catch (Placa.Fallo f) { fallo = f; }
            final Placa.Fallo f = fallo;
            final String n = nota;
            hilo.post(() -> {
                despierto.release();
                if (cerrado) return;
                long ahora = SystemClock.elapsedRealtime();
                if (f == null) {
                    mando.terminado(n, ahora);
                    vibrar(0, 80, 100, 80, 100, 80);
                } else {
                    mando.fallo(f.incierto, f.getMessage(), ahora);
                    vibrar(0, 600, 200, 600);
                }
                anotar(mando.titulo() + " · " + mando.detalle());
                programar();
                publicar();
            });
        });
    }

    private Placa crearPlaca() {
        String ip = Placa.normalizar(getSharedPreferences("mando", 0).getString("ip", ""));
        return ip == null ? null : new Placa(ip, 80, this::abrirPorWifi);
    }

    /** Un solo intento de conexión, siempre por Wi-Fi y nunca por los datos móviles. */
    private Socket abrirPorWifi(String host, int puerto, int espera) throws IOException {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network elegida = null;
        InetAddress destino = null;
        for (Network n : wifis) {
            InetAddress d;
            try { d = n.getByName(host); } catch (IOException e) { continue; }
            LinkProperties lp = cm.getLinkProperties(n);
            boolean directa = false;
            if (lp != null) for (RouteInfo r : lp.getRoutes())
                if (!r.isDefaultRoute() && r.matches(d)) directa = true;
            if (elegida == null || directa) { elegida = n; destino = d; }
            if (directa) break;
        }
        if (elegida == null) throw new IOException("Sin Wi-Fi");
        Socket s = elegida.getSocketFactory().createSocket();
        try { s.connect(new InetSocketAddress(destino, puerto), espera); }
        catch (IOException e) { s.close(); throw e; }
        return s;
    }

    private void aplicarSesion() {
        sesion.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, mando.titulo())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, mando.detalle())
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "CurvaCAD")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 60000 + 1000L * mando.estado().ordinal())
                .build());
        // En reposo «suena» para que el reloj acepte los botones. Al procesar pasa a pausa:
        // es la respuesta que el reloj espera al pulsar el centro, y así refresca icono y texto.
        boolean suena = mando.estado() != Mando.Estado.EN_MARCHA;
        sesion.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(suena ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, 0, suena ? 1f : 0f)
                .build());
    }

    private void publicar() {
        aplicarSesion();
        // Se repite por si el reloj descarta el primer cambio mientras atiende el botón.
        hilo.removeCallbacks(reenviar);
        hilo.postDelayed(reenviar, 500);
        hilo.postDelayed(reenviar, 1500);
        titulo = mando.titulo();
        detalle = mando.detalle();
        getSystemService(NotificationManager.class).notify(1, aviso());
        avisarPantalla();
    }

    private Notification aviso() {
        PendingIntent abrir = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CANAL)
                .setSmallIcon(R.drawable.ic_nota)
                .setContentTitle(mando.titulo())
                .setContentText(mando.detalle())
                .setContentIntent(abrir)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(accion(0, "Atrás", android.R.drawable.ic_media_previous))
                .addAction(accion(1, "Confirmar", android.R.drawable.ic_media_pause))
                .addAction(accion(2, "Adelante", android.R.drawable.ic_media_next))
                .setStyle(new Notification.MediaStyle().setMediaSession(sesion.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    private Notification.Action accion(int b, String texto, int icono) {
        Intent i = new Intent(this, MandoService.class).setAction(PULSAR).putExtra("b", b);
        PendingIntent p = PendingIntent.getService(this, 10 + b, i, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, icono), texto, p).build();
    }

    /** Audio mudo en bucle: Android entrega los botones a la última app que ha reproducido algo. */
    private void sonarSilencio() {
        int muestras = 8000;
        silencio = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(8000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(muestras * 2)
                .build();
        silencio.write(new short[muestras], 0, muestras);
        silencio.setLoopPoints(0, muestras, -1);
        silencio.play();
    }

    static void anotar(String s) {
        registro.addFirst(new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + "  " + s);
        while (registro.size() > 60) registro.removeLast();
        avisarPantalla();
    }

    private static void avisarPantalla() { if (alCambiar != null) alCambiar.run(); }

    @Override public void onDestroy() {
        cerrado = true;
        hilo.removeCallbacksAndMessages(null);
        red.shutdown();
        getSystemService(AudioManager.class).unregisterAudioPlaybackCallback(avisoAudio);
        cedido = false;
        if (avisoRed != null) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(avisoRed);
        if (wifiActiva != null) wifiActiva.release();
        real = false;
        placa = "Sin comprobar";
        if (silencio != null) silencio.release();
        sesion.setActive(false);
        sesion.release();
        activo = false;
        titulo = "Mando apagado";
        detalle = "";
        anotar("Mando apagado");
        super.onDestroy();
    }
}

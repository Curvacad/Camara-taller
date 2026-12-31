package es.curvacad.reloj;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.session.*;
import android.os.*;
import android.view.KeyEvent;
import java.text.SimpleDateFormat;
import java.util.*;

/** Se presenta ante el móvil (y el reloj) como un reproductor de música y anota cada botón. */
public class MandoService extends Service {
    static final String PULSAR = "es.curvacad.reloj.PULSAR";
    static final String MODO = "es.curvacad.reloj.MODO";
    static final String PARAR = "es.curvacad.reloj.PARAR";
    private static final String CANAL = "mando";

    // Estado que lee la pantalla. Todo ocurre en el hilo principal.
    static boolean activo;
    static boolean modoB;
    static String titulo = "Mando apagado";
    static String detalle = "";
    static final int[] recibidos = new int[3];
    static final ArrayDeque<String> registro = new ArrayDeque<>();
    static Runnable alCambiar;

    private final Handler hilo = new Handler(Looper.getMainLooper());
    private final Mando mando = new Mando();
    private MediaSession sesion;
    private AudioTrack silencio;

    private final Runnable tic = () -> {
        if (mando.avanzar(SystemClock.elapsedRealtime())) {
            anotar("Vuelve a reposo");
            publicar();
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CANAL, "Mando del reloj", NotificationManager.IMPORTANCE_LOW));

        sesion = new MediaSession(this, "CurvaCAD");
        sesion.setCallback(new MediaSession.Callback() {
            // Se tratan las teclas aquí: Android convertiría un doble play en «siguiente».
            @Override public boolean onMediaButtonEvent(Intent i) {
                KeyEvent e = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e == null) return false;
                Mando.Boton b = boton(e.getKeyCode());
                if (b == null) {
                    if (e.getAction() == KeyEvent.ACTION_DOWN)
                        anotar("Otra tecla: " + KeyEvent.keyCodeToString(e.getKeyCode()));
                    return false;
                }
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0)
                    pulsar(b, KeyEvent.keyCodeToString(e.getKeyCode()).replace("KEYCODE_", ""), true);
                return true;
            }
            @Override public void onPlay() { pulsar(Mando.Boton.PLAY, "orden play", true); }
            @Override public void onPause() { pulsar(Mando.Boton.PLAY, "orden pausa", true); }
            @Override public void onSkipToNext() { pulsar(Mando.Boton.ADELANTE, "orden siguiente", true); }
            @Override public void onSkipToPrevious() { pulsar(Mando.Boton.ATRAS, "orden anterior", true); }
        }, hilo);
        sesion.setActive(true);
        aplicarSesion();
        startForeground(1, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        sonarSilencio();
        activo = true;
        anotar("Mando encendido");
        publicar();
    }

    private static Mando.Boton boton(int tecla) {
        switch (tecla) {
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: return Mando.Boton.ATRAS;
            case KeyEvent.KEYCODE_MEDIA_NEXT: return Mando.Boton.ADELANTE;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK: return Mando.Boton.PLAY;
            default: return null;
        }
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (PARAR.equals(a)) {
            stopSelf();
        } else if (PULSAR.equals(a)) {
            pulsar(Mando.Boton.values()[i.getIntExtra("b", 0)], "pantalla del móvil", false);
        } else if (MODO.equals(a)) {
            modoB = !modoB;
            anotar(modoB ? "Modo B (como si sonara)" : "Modo A (como en pausa)");
            publicar();
        }
        return START_NOT_STICKY;
    }

    private void pulsar(Mando.Boton b, String origen, boolean externo) {
        Mando.Resultado r = mando.pulsar(b, SystemClock.elapsedRealtime());
        if (externo && r != Mando.Resultado.IGNORADO_REBOTE) recibidos[b.ordinal()]++;
        String que;
        switch (r) {
            case PREPARA: que = "prepara " + mando.accion().nombre; break;
            case CONFIRMA: que = "CONFIRMA " + mando.accion().nombre; break;
            case IGNORADO_EN_MARCHA: que = "ignorado, en marcha"; break;
            default: que = "ignorado, toque repetido";
        }
        String simbolo = b == Mando.Boton.ATRAS ? "Atrás" : b == Mando.Boton.PLAY ? "Play" : "Adelante";
        anotar(simbolo + " → " + que + "  [" + origen + "]");
        hilo.removeCallbacks(tic);
        if (r == Mando.Resultado.PREPARA) hilo.postDelayed(tic, Mando.CADUCA_MS + 20);
        else if (mando.estado() == Mando.Estado.EN_MARCHA) hilo.postDelayed(tic, Mando.SIMULACION_MS + 20);
        else if (mando.estado() == Mando.Estado.PREPARADO) hilo.postDelayed(tic, Mando.CADUCA_MS + 20);
        publicar();
    }

    private void aplicarSesion() {
        sesion.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, mando.titulo())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, mando.detalle())
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "CurvaCAD")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 60000)
                .build());
        boolean suena = modoB || mando.estado() == Mando.Estado.EN_MARCHA;
        sesion.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(suena ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, 0, suena ? 1f : 0f)
                .build());
    }

    private void publicar() {
        aplicarSesion();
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
                .addAction(accion(1, "Play", android.R.drawable.ic_media_play))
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
        hilo.removeCallbacksAndMessages(null);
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

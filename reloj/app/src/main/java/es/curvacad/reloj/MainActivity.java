package es.curvacad.reloj;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;

public class MainActivity extends Activity {
    private static final int FONDO = Color.rgb(22, 25, 29), PANEL = Color.rgb(35, 40, 46);
    private static final int TEXTO = Color.rgb(232, 236, 239), SUAVE = Color.rgb(160, 169, 178);
    private static final int VERDE = Color.rgb(76, 194, 122);
    private static final String[] NOMBRES = {"⏮ Atrás", "⏸\uFE0E Centro", "⏭ Adelante"};

    private TextView titulo, detalle, registro;
    private final TextView[] cuentas = new TextView[3];
    private Button encender, real, ceder, permiso;
    private TextView placa;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(FONDO);
        getWindow().setNavigationBarColor(FONDO);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(16), dp(16), dp(16), dp(16));

        v.addView(texto("MANDO RELOJ 0.4 · PRUEBA", 12, SUAVE));
        titulo = texto("", 28, TEXTO);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        titulo.setPadding(0, dp(12), 0, 0);
        v.addView(titulo);
        detalle = texto("", 15, SUAVE);
        v.addView(detalle);

        encender = boton("", () -> {
            if (MandoService.activo) orden(MandoService.PARAR, 0);
            else encender();
        });
        v.addView(encender, ancho(12));
        ceder = boton("", () -> orden(MandoService.CEDER, 0));
        v.addView(ceder, ancho(8));
        permiso = boton("", () -> startActivity(new Intent(
                android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                new android.content.ComponentName(this, MusicaListener.class).flattenToString())));
        v.addView(permiso, ancho(8));

        TextView t = texto("Pulsaciones que llegan del reloj", 14, SUAVE);
        t.setPadding(0, dp(18), 0, dp(6));
        v.addView(t);
        v.addView(fila(i -> cuentas[i] = texto("", 15, TEXTO)));

        TextView q = texto("Dobladora (misma Wi-Fi del taller)", 14, SUAVE);
        q.setPadding(0, dp(18), 0, dp(6));
        v.addView(q);
        EditText ip = new EditText(this);
        ip.setHint("IP, por ejemplo 192.168.1.…");
        ip.setHintTextColor(SUAVE);
        ip.setTextColor(TEXTO);
        ip.setTextSize(17);
        ip.setSingleLine(true);
        ip.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        ip.setText(getSharedPreferences("mando", 0).getString("ip", ""));
        v.addView(ip);
        placa = texto("", 15, TEXTO);
        v.addView(placa);
        v.addView(boton("Comprobar la placa (no mueve nada)", () -> {
            if (guardarIp(ip)) orden(MandoService.COMPROBAR, 0);
        }), ancho(8));
        real = boton("", () -> {
            if (MandoService.real) { orden(MandoService.REAL, 0); return; }
            if (!guardarIp(ip)) return;
            new android.app.AlertDialog.Builder(this).setTitle("¿Activar el homing real?")
                    .setMessage("⏮ ⏮ y centro moverán la dobladora. No se puede parar desde el reloj ni desde "
                            + "el móvil.\n\nSin varilla, con las manos fuera y la seta a mano.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Activar", (d, w) -> orden(MandoService.REAL, 0)).show();
        });
        v.addView(real, ancho(8));

        TextView p = texto("Probar desde el móvil", 14, SUAVE);
        p.setPadding(0, dp(18), 0, dp(6));
        v.addView(p);
        v.addView(fila(i -> boton(NOMBRES[i], () -> orden(MandoService.PULSAR, i))));

        v.addView(boton("Enviar el registro", () -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, informe()), "Enviar el registro"))), ancho(8));

        registro = texto("", 13, SUAVE);
        registro.setTypeface(Typeface.MONOSPACE);
        registro.setPadding(0, dp(16), 0, dp(24));
        v.addView(registro);

        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(FONDO);
        s.setFitsSystemWindows(true);
        s.addView(v);
        setContentView(s);
    }

    private boolean guardarIp(EditText e) {
        String ip = Placa.normalizar(e.getText().toString());
        if (ip == null) {
            Toast.makeText(this, "Escribe la IP que muestra la dobladora", Toast.LENGTH_LONG).show();
            return false;
        }
        String antes = getSharedPreferences("mando", 0).getString("ip", "");
        if (MandoService.real && !ip.equals(antes)) orden(MandoService.REAL, 0);
        getSharedPreferences("mando", 0).edit().putString("ip", ip).apply();
        e.setText(ip);
        return true;
    }

    private void encender() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else startForegroundService(new Intent(this, MandoService.class));
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        if (r.length > 0 && r[0] != PackageManager.PERMISSION_GRANTED)
            MandoService.anotar("Sin permiso de avisos: el reloj quizá no vea el mando");
        startForegroundService(new Intent(this, MandoService.class));
    }

    private void orden(String accion, int b) {
        if (!MandoService.activo) {
            Toast.makeText(this, "Primero enciende el mando", Toast.LENGTH_SHORT).show();
            return;
        }
        startService(new Intent(this, MandoService.class).setAction(accion).putExtra("b", b));
    }

    @Override protected void onStart() {
        super.onStart();
        MandoService.alCambiar = this::pintar;
        pintar();
    }

    @Override protected void onStop() {
        MandoService.alCambiar = null;
        super.onStop();
    }

    private void pintar() {
        titulo.setText(MandoService.titulo);
        detalle.setText(MandoService.detalle);
        encender.setText(MandoService.activo ? "Apagar el mando" : "Encender el mando");
        ceder.setText(MandoService.cedido ? "Recuperar el reloj para la máquina" : "Dejar el reloj a la música");
        permiso.setText(MandoService.permisoMusica(this) ? "Cascos → música: permitido ✓"
                : "Cascos → música: falta el permiso (pulsa)");
        placa.setText(MandoService.placa);
        real.setText(MandoService.real ? "Homing REAL activado (pulsa para simular)" : "Homing simulado (activar real)");
        real.setTextColor(MandoService.real ? Color.rgb(255, 170, 80) : TEXTO);
        for (int i = 0; i < 3; i++) {
            int n = MandoService.recibidos[i];
            cuentas[i].setText(NOMBRES[i] + "\n" + (n > 0 ? "✓ " + n : "–"));
            cuentas[i].setTextColor(n > 0 ? VERDE : TEXTO);
        }
        registro.setText(String.join("\n", MandoService.registro));
    }

    private String informe() {
        int[] r = MandoService.recibidos;
        return "Mando reloj 0.4 · " + Build.MODEL + " · Android " + Build.VERSION.RELEASE
                + "\nAtrás " + r[0] + " · Centro " + r[1] + " · Adelante " + r[2]
                + "\n" + String.join("\n", MandoService.registro);
    }

    private interface Hueco { View crear(int i); }

    private LinearLayout fila(Hueco h) {
        LinearLayout f = new LinearLayout(this);
        for (int i = 0; i < 3; i++) {
            View x = h.crear(i);
            if (!(x instanceof Button)) {
                ((TextView) x).setGravity(Gravity.CENTER);
                x.setPadding(dp(4), dp(12), dp(4), dp(12));
                x.setBackground(fondo());
            }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) p.leftMargin = dp(8);
            f.addView(x, p);
        }
        return f;
    }

    private TextView texto(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button boton(String s, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(TEXTO);
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setMinHeight(dp(52));
        b.setStateListAnimator(null);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), fondo(), null));
        b.setOnClickListener(x -> r.run());
        return b;
    }

    private GradientDrawable fondo() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(8));
        return g;
    }

    private LinearLayout.LayoutParams ancho(int arriba) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(arriba);
        return p;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}

package es.curvacad.scan

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/** Coloca las fotos y mide la pieza dentro del teléfono. Parte de los ZIP de un escaneo, recién hecho o guardado. */
class CalculoActivity : Activity() {
    private lateinit var nube: Nube
    private lateinit var texto: TextView
    private lateinit var detalle: TextView
    private lateinit var barra: ProgressBar
    private lateinit var izq: Button
    private lateinit var der: Button
    @Volatile private var calculo: Calculo? = null
    @Volatile private var parado = false
    @Volatile private var salida: Uri? = null
    private var desde = 0L

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        fun t(sp: Float) = TextView(this).apply { textSize = sp; setTextColor(Capa.TINTA) }
        texto = t(20f)
        detalle = t(14f)
        barra = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        nube = Nube(this)
        izq = boton(false) { finish() }
        der = boton(true) { compartir() }
        der.visibility = View.GONE
        izq.text = "Cancelar"
        der.text = "Compartir"
        val arriba = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(texto)
            addView(barra, LinearLayout.LayoutParams(-1, dp(18)))
            addView(detalle)
        }
        val abajo = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(izq, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) })
            addView(der, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Capa.LAMINA)
            addView(arriba)
            addView(FrameLayout(this@CalculoActivity).apply { addView(nube) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10); bottomMargin = dp(12) })
            addView(abajo)
        }
        raiz.setOnApplyWindowInsetsListener { _, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            arriba.setPadding(dp(20), s.top + dp(12), dp(20), 0)
            abajo.setPadding(dp(20), 0, dp(20), s.bottom + dp(20))
            i
        }
        setContentView(raiz)
        @Suppress("DEPRECATION")
        val u = intent.getParcelableArrayListExtra<Uri>(ZIPS)
        if (u.isNullOrEmpty()) {
            texto.text = "Elige los ZIP del escaneo"
            detalle.text = "Todos los del mismo escaneo a la vez. Están en Descargas/Scan."
            barra.visibility = View.GONE
            if (b == null) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 1)
        } else empezar(u)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(c: Int, r: Int, d: Intent?) {
        val u = ArrayList<Uri>()
        d?.clipData?.let { for (i in 0 until it.itemCount) u += it.getItemAt(i).uri }
        if (u.isEmpty()) d?.data?.let { u += it }
        if (r != RESULT_OK || u.isEmpty()) finish() else empezar(u)
    }

    override fun onDestroy() {
        parado = true
        calculo?.parado = true
        super.onDestroy()
    }

    override fun onPause() { nube.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); nube.onResume() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun boton(lleno: Boolean, f: () -> Unit) = Button(this).apply {
        isAllCaps = false
        textSize = 17f
        maxLines = 1
        stateListAnimator = null
        setTextColor(if (lleno) Capa.AZUL else Capa.TINTA)
        background = GradientDrawable().apply {
            cornerRadius = dp(5).toFloat()
            setColor(if (lleno) Capa.AGUADA else Capa.LAMINA)
            setStroke(dp(1), if (lleno) Capa.AZUL else Capa.BORDE)
        }
        setOnClickListener { f() }
    }

    private fun avisa(t: String, f: Float) = runOnUiThread {
        if (parado || salida != null) return@runOnUiThread
        texto.text = t
        barra.progress = maxOf(barra.progress, (f * 1000).toInt())
        detalle.text = "${(SystemClock.elapsedRealtime() - desde) / 1000} s · no cierres la app"
    }

    private fun empezar(u: List<Uri>) {
        desde = SystemClock.elapsedRealtime()
        barra.visibility = View.VISIBLE
        val dir = File(cacheDir, "calculo_" + System.nanoTime())
        thread(name = "calculo") {
            try {
                cacheDir.listFiles()?.forEach { if (it.name.startsWith("calculo_")) it.deleteRecursively() }
                dir.mkdirs()
                hazlo(u, dir)
            } catch (e: Throwable) {
                val c = if (e is ExecutionException) e.cause ?: e else e
                if (!parado && c !is CancellationException) {
                    Log.e("Scan", "calculo", e)
                    runOnUiThread {
                        texto.text = "No se pudo calcular"
                        detalle.text = if (c is OutOfMemoryError) "Falta memoria. Cierra otras apps y prueba otra vez." else "${c.message ?: c.javaClass.simpleName}\nEl escaneo sigue guardado en Descargas/Scan."
                        barra.visibility = View.GONE
                        izq.text = "Volver"
                    }
                }
            } finally {
                calculo = null
                dir.deleteRecursively()
            }
        }
    }

    private fun hazlo(uris: List<Uri>, dir: File) {
        avisa("Abriendo las fotos", 0f)
        val archivos = HashMap<String, File>()
        val fichas = LinkedHashMap<String, JSONObject>()
        var info: JSONObject? = null
        for (u in uris) ZipInputStream((contentResolver.openInputStream(u) ?: throw IllegalStateException("No se abre un ZIP")).buffered(1 shl 16)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (parado) throw CancellationException()
                val n = e.name.substringAfterLast('/')
                if (n == "scan.json") {
                    val j = JSONObject(String(z.readBytes()))
                    val l = j.getJSONArray("fotos")
                    // el recorte solo está en las fotos que ya se habían preparado al cerrar cada ZIP
                    for (i in 0 until l.length()) l.getJSONObject(i).let { f -> val k = f.getString("archivo"); if (f.has("recorte") || k !in fichas) fichas[k] = f }
                    if (info == null || j.optBoolean("ultimo")) info = j
                } else if (n.endsWith(".jpg")) {
                    // nombre propio: no se usa el del ZIP como ruta
                    val a = File(dir, "${archivos.size}.jpg")
                    a.outputStream().use { z.copyTo(it) }
                    archivos[n] = a
                }
            }
        }
        val j = info ?: throw IllegalStateException("Ese ZIP no es de Scan")
        fun JSONArray.d() = DoubleArray(length()) { getDouble(it) }
        val buenas = fichas.values.filter { it.has("recorte") && it.has("posicion") && it.has("punto") && it.getString("archivo") in archivos }
        if (buenas.size < 15) throw IllegalStateException("Solo hay ${buenas.size} fotos. ¿Están todos los ZIP del escaneo?")
        val tam = buenas[0].getJSONArray("tamano_foto")
        val ancho = tam.getInt(0)
        val alto = tam.getInt(1)
        val focal = buenas[0].getJSONArray("focal_ar").getDouble(0) / buenas[0].getJSONArray("tamano_ar").getInt(0) * maxOf(ancho, alto)
        val fotos = buenas.map { f -> Foto.de(f.getString("archivo"), IntArray(4) { f.getJSONArray("recorte").getInt(it) }, f.getJSONArray("giro_xyzw").d(), f.getJSONArray("posicion").d()) }
        val puntos = buenas.map { it.getJSONArray("punto").d() }
        val punto = DoubleArray(3) { k -> puntos.sumOf { it[k] } / puntos.size }
        val abrir = SystemClock.elapsedRealtime() - desde
        val nucleos = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 6)
        val c = Calculo(fotos, focal, ancho, alto, punto, true, nucleos, { i, e -> lee(archivos.getValue(fotos[i].nombre), fotos[i], e) }, ::avisa)
        calculo = c
        if (parado) c.parado = true
        val r = c.hazlo()
        val total = SystemClock.elapsedRealtime() - desde
        val peana = j.optString("modo") != Modo.PARED.clave
        val nombre = fotos[0].nombre.substringBeforeLast('_')
        val u = guardar(nombre, fotos, r, total, abrir, j)
        val m = r.medidas
        fun s(ms: Long) = String.format(Locale("es"), "%.0f s", ms / 1000.0)
        fun cm(v: Double) = String.format(Locale("es"), "%.1f", v * 100)
        runOnUiThread {
            if (parado) return@runOnUiThread
            salida = u
            barra.visibility = View.GONE
            texto.text = if (m == null) r.motivo else "Ancho ${cm(m.ancho)} · Alto ${cm(m.alto)} · Fondo ${cm(m.fondo)} cm"
            detalle.text = "Tiempo total ${s(total)}: abrir ${s(abrir)} · " + r.tiempos.joinToString(" · ") { "${it.nombre.lowercase()} ${s(it.ms)}" } +
                "\n${fotos.size} fotos (${r.colocadas.porFoto.count { it >= 25 }} bien colocadas) · error ${String.format(Locale("es"), "%.1f", r.colocadas.error)} px · memoria ${r.memoriaMB} MB" +
                if (peana && m != null) "\nEn peana, la medida puede incluir la peana." else ""
            izq.text = "Volver"
            der.visibility = View.VISIBLE
            if (m != null) nube.pon(m.puntos, m.colores, m.pasoMm / 1000)
        }
    }

    /** La foto reducida a [e]; primero a la mitad si cabe, que es más limpio. */
    private fun lee(a: File, f: Foto, e: Float): Imagen {
        val o = BitmapFactory.Options().apply { inSampleSize = if (e <= .25f) 4 else if (e <= .5f) 2 else 1; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val b = BitmapFactory.decodeFile(a.path, o) ?: throw IllegalStateException("No se lee la foto ${f.nombre}")
        val w = (f.w * e).toInt()
        val h = (f.h * e).toInt()
        val d = Bitmap.createScaledBitmap(b, w, h, true)
        if (d !== b) b.recycle()
        val px = IntArray(w * h)
        d.getPixels(px, 0, w, 0, 0, w, h)
        d.recycle()
        return Imagen(w, h, px, f.x.toFloat(), f.y.toFloat(), e)
    }

    private fun guardar(nombre: String, fotos: List<Foto>, r: Resultado, total: Long, abrir: Long, j: JSONObject): Uri {
        fun l(a: DoubleArray) = JSONArray().apply { a.forEach { put(it) } }
        val c = r.colocadas
        val m = r.medidas
        val o = JSONObject().put("version", "0.9").put("escaneo", nombre).put("version_escaneo", j.optString("version")).put("modo", j.optString("modo")).put("movil", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("nucleos", Runtime.getRuntime().availableProcessors()).put("tope_memoria_mb", Runtime.getRuntime().maxMemory() / 1_000_000).put("memoria_mb", r.memoriaMB).put("hilos", r.hilos)
            .put("total_ms", total).put("abrir_ms", abrir).put("tiempos_ms", JSONObject().apply { r.tiempos.forEach { put(it.nombre, it.ms) } })
            .put("error_px", c.error).put("puntos", c.largo.size).put("focal", c.lente.f).put("lente", l(c.lente.k)).put("centro", l(doubleArrayOf(c.lente.cx, c.lente.cy)))
            .put("motivo", r.motivo).put("registro", JSONArray(r.registro))
            .put("fotos", JSONArray(fotos.indices.map { i -> JSONObject().put("archivo", fotos[i].nombre).put("giro", l(c.vistas[i].R)).put("posicion", l(c.vistas[i].c)).put("vistas", c.porFoto[i]) }))
        if (m != null) o.put("medidas_m", JSONObject().put("ancho", m.ancho).put("alto", m.alto).put("fondo", m.fondo).put("duda", m.duda).put("ejes_pared", l(m.pared)).put("origen", l(m.origen)).put("rms_pared", m.rmsPared))
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nombre + "_calculo.zip")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Scan")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException("No se pudo guardar el resultado")
        ZipOutputStream(contentResolver.openOutputStream(u)!!.buffered()).use { z ->
            z.putNextEntry(ZipEntry("calculo.json")); z.write(o.toString(1).toByteArray()); z.closeEntry()
            if (m != null) {
                z.putNextEntry(ZipEntry("nube.ply"))
                val n = m.colores.size
                z.write("ply\nformat ascii 1.0\nelement vertex $n\nproperty float x\nproperty float y\nproperty float z\nproperty uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n".toByteArray())
                val s = StringBuilder()
                for (i in 0 until n) {
                    val k = m.colores[i]
                    s.append(String.format(Locale.US, "%.4f %.4f %.4f %d %d %d\n", m.puntos[3 * i], m.puntos[3 * i + 1], m.puntos[3 * i + 2], k shr 16 and 255, k shr 8 and 255, k and 255))
                    if (s.length > 60000) { z.write(s.toString().toByteArray()); s.setLength(0) }
                }
                z.write(s.toString().toByteArray())
                z.closeEntry()
            }
        }
        contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return u
    }

    private fun compartir() {
        val u = salida ?: return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, u)
            clipData = ClipData.newUri(contentResolver, "Scan", u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Compartir cálculo"))
    }

    companion object { const val ZIPS = "zips" }
}

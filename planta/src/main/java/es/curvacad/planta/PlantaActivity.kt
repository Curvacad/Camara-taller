package es.curvacad.planta

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Planta 0.5. La parte nativa pone la cámara, el AR, las fotos y los archivos; los pasos, las medidas,
 * la planta y el 3D están en assets/app.js, que se puede probar en un navegador (ver pruebas/).
 */
class PlantaActivity : Activity(), GLSurfaceView.Renderer {
    private lateinit var gl: GLSurfaceView
    private lateinit var trazos: Trazos
    private lateinit var web: WebView
    private val fondo = Fondo()
    private val disco = Executors.newSingleThreadExecutor()
    private val base by lazy { File(filesDir, "habitaciones").apply { mkdirs() } }

    private var session: Session? = null
    /** Cambia con cada sesión de AR: las posiciones de una no valen en otra. */
    private val mundo = UUID.randomUUID().toString()
    @Volatile private var quiereAR = false
    @Volatile private var activo = false
    @Volatile private var enPrimerPlano = false
    private var instalarPedido = false
    private var permisoPedido = false
    @Volatile private var texturaPuesta = false

    private var ancho = 1
    private var alto = 1
    private var numero = 0
    private val anclas = HashMap<String, Anchor>() // solo en el hilo de dibujo
    private val tareas = ConcurrentLinkedQueue<() -> Unit>()
    private val fotos = ConcurrentLinkedQueue<Pair<String, String>>()
    @Volatile private var lupa = FloatArray(5)
    @Volatile private var enviando = false
    @Volatile private var habitacion = ""
    private val apagar = Runnable { if (!quiereAR) parar() }

    // ---------------------------------------------------------------- Pantalla

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        gl = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            preserveEGLContextOnPause = true
            setRenderer(this@PlantaActivity)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        trazos = Trazos(this)
        web = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.textZoom = 100
            webViewClient = Local()
            addJavascriptInterface(Puente(), "Nativo")
            loadUrl(ORIGEN + "index.html")
        }
        val raiz = FrameLayout(this)
        raiz.setBackgroundColor(Color.BLACK)
        val todo = { FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        raiz.addView(gl, todo())
        raiz.addView(trazos, todo())
        raiz.addView(web, todo())
        raiz.setOnApplyWindowInsetsListener { _, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val teclado = i.getInsets(WindowInsets.Type.ime()).bottom
            (web.layoutParams as FrameLayout.LayoutParams).let { if (it.bottomMargin != teclado) { it.bottomMargin = teclado; web.layoutParams = it } }
            margenes = Pair(s.top, if (teclado > 0) 0 else s.bottom)
            ponerMargenes()
            WindowInsets.CONSUMED
        }
        setContentView(raiz)
    }

    private var margenes = Pair(0, 0)
    private fun ponerMargenes() {
        val d = resources.displayMetrics.density
        js("window.insetsNativos&&insetsNativos(${margenes.first / d},${margenes.second / d})")
    }

    private fun js(s: String) = web.post { web.evaluateJavascript(s, null) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = web.evaluateJavascript("window.atras?atras():false") { if (it != "true") finish() }

    /** Todo sale del propio móvil: la app no pide nada a internet. */
    private inner class Local : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
            val nada = WebResourceResponse("text/plain", "utf-8", 404, "No", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            val u = r.url.toString()
            if (!u.startsWith(ORIGEN)) return nada
            val p = r.url.path.orEmpty().removePrefix("/")
            return try {
                val t = p.split("/")
                if (t[0] == "fotos" && t.size == 3) WebResourceResponse("image/jpeg", null, File(carpeta(t[1]), limpio(t[2])).inputStream())
                else WebResourceResponse(if (p.endsWith(".html")) "text/html" else "text/javascript", "utf-8", assets.open(p))
            } catch (e: Exception) {
                nada
            }
        }

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
        override fun onPageFinished(v: WebView, u: String) = ponerMargenes()
    }

    private fun limpio(n: String) = n.filter { it.isLetterOrDigit() || it == '.' || it == '_' }.trimStart('.')
    private fun carpeta(id: String) = File(base, limpio(id).ifEmpty { "x" })

    private inner class Puente {
        @JavascriptInterface fun ar(si: Boolean) { runOnUiThread {
            quiereAR = si
            gl.removeCallbacks(apagar)
            // Al mirar la planta el AR sigue ubicándose, para que al volver todo esté en su sitio.
            if (si) arrancar() else gl.postDelayed(apagar, 180_000)
        } }
        /** Las anclas de cada habitación van aparte: sus esquinas repiten nombres. */
        @JavascriptInterface fun habitacion(id: String) { habitacion = id }
        @JavascriptInterface fun dibujar(j: String) { trazos.lista = JSONArray(j); trazos.postInvalidate() }
        @JavascriptInterface fun lupa(x: Float, y: Float, w: Float, h: Float, z: Float) { lupa = floatArrayOf(x, y, w, h, z) }
        @JavascriptInterface fun mundo() = mundo
        @JavascriptInterface fun vibrar(ms: Int) {
            @Suppress("DEPRECATION")
            (getSystemService(VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        }
        @JavascriptInterface fun ancla(id: String, x: Float, y: Float, z: Float) {
            val k = "$habitacion:$id"
            tareas.add {
                anclas.remove(k)?.detach()
                session?.createAnchor(Pose.makeTranslation(x, y, z))?.let { anclas[k] = it }
            }
        }
        @JavascriptInterface fun foto(h: String, f: String) { fotos.add(Pair(h, f)) }

        // Se escribe en un archivo nuevo y se cambia de golpe: un corte no deja una habitación a medias.
        @JavascriptInterface fun guardar(id: String, j: String) {
            try {
                val d = carpeta(id).apply { mkdirs() }
                val n = File(d, "planta.nuevo")
                n.writeText(j)
                if (!n.renameTo(File(d, "planta.json"))) throw java.io.IOException("rename")
            } catch (e: Exception) {
                Log.e("Planta", "guardar", e)
                js("avisar('No se pudo guardar. ¿Queda espacio en el móvil?',6000)")
            }
        }
        @JavascriptInterface fun lista(): String = JSONArray(base.listFiles().orEmpty().mapNotNull { d ->
            try { File(d, "planta.json").takeIf { it.exists() }?.readText() } catch (_: Exception) { null }
        }).toString()
        @JavascriptInterface fun borrar(id: String) { carpeta(id).deleteRecursively() }
    }

    // ---------------------------------------------------------------- Cámara y AR

    override fun onResume() {
        super.onResume()
        enPrimerPlano = true
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        web.onResume()
        gl.onResume()
        if (quiereAR) arrancar()
    }

    override fun onPause() {
        enPrimerPlano = false
        gl.removeCallbacks(apagar)
        parar()
        gl.onPause()
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        session?.close()
        session = null
        disco.shutdown()
        web.destroy()
        super.onDestroy()
    }

    private fun fallo(t: String) {
        val o = JSONObject().put("k", "camara").put("e", t)
        js("window.cuadro&&cuadro($o)")
    }

    private fun arrancar() {
        if (!enPrimerPlano || activo) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!permisoPedido) { permisoPedido = true; requestPermissions(arrayOf(Manifest.permission.CAMERA), 1) }
            else fallo("Falta el permiso de cámara para Planta")
            return
        }
        try {
            val s = session ?: run {
                if (ArCoreApk.getInstance().requestInstall(this, !instalarPedido) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    instalarPedido = true
                    return
                }
                Session(this).also {
                    elegirCamara(it)
                    it.configure(Config(it).apply {
                        focusMode = Config.FocusMode.AUTO
                        updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                        planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                        lightEstimationMode = Config.LightEstimationMode.DISABLED
                    })
                    session = it
                }
            }
            s.resume()
            activo = true
            gl.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        } catch (e: UnavailableUserDeclinedInstallationException) {
            fallo("Hace falta «Servicios de Google Play para RA»")
        } catch (e: Exception) {
            Log.e("Planta", "arrancar", e)
            fallo("Cierra otras apps de cámara y vuelve a entrar (${e.javaClass.simpleName})")
        }
    }

    /** La imagen más grande que ofrezca el AR: la lupa y las fotos salen de ella. */
    private fun elegirCamara(s: Session) {
        try {
            val f = CameraConfigFilter(s).setFacingDirection(CameraConfig.FacingDirection.BACK)
            s.getSupportedCameraConfigs(f).maxByOrNull { it.textureSize.width.toLong() * it.textureSize.height }?.let { s.cameraConfig = it }
        } catch (e: Exception) {
            Log.w("Planta", "configuración de cámara", e)
        }
    }

    private fun parar() {
        if (!activo) return
        activo = false
        gl.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        // La pausa espera a que termine la imagen en curso para no cruzarse con ella.
        synchronized(cerrojo) { try { session?.pause() } catch (e: Exception) { Log.w("Planta", e) } }
    }

    private val cerrojo = Any()

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.isEmpty()) { permisoPedido = false; return }
        if (r[0] == PackageManager.PERMISSION_GRANTED) { if (quiereAR) arrancar() }
        else {
            fallo("Falta el permiso de cámara para Planta")
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    // ---------------------------------------------------------------- Cada imagen

    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        fondo.crear()
        texturaPuesta = false
    }

    override fun onSurfaceChanged(g: GL10?, w: Int, h: Int) {
        ancho = w
        alto = h
        GLES20.glViewport(0, 0, w, h)
    }

    override fun onDrawFrame(g: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        synchronized(cerrojo) {
            val s = session
            if (s == null || !activo) return
            try {
                if (!texturaPuesta) { s.setCameraTextureName(fondo.textura); texturaPuesta = true }
                @Suppress("DEPRECATION")
                s.setDisplayGeometry(windowManager.defaultDisplay.rotation, ancho, alto)
                val f = s.update()
                fondo.dibujar(f)
                paso(s, f, f.camera)
            } catch (e: Exception) {
                Log.w("Planta", "imagen", e)
            }
        }
    }

    private fun lista(a: FloatArray) = JSONArray().apply { a.forEach { put(it.toDouble()) } }

    private fun paso(s: Session, f: Frame, cam: Camera) {
        val sigue = cam.trackingState == TrackingState.TRACKING
        if (sigue) {
            val v = FloatArray(16)
            val p = FloatArray(16)
            val vp = FloatArray(16)
            cam.getViewMatrix(v, 0)
            cam.getProjectionMatrix(p, 0, .05f, 30f)
            Matrix.multiplyMM(vp, 0, p, 0, v, 0)
            while (true) { (tareas.poll() ?: break)() }
            // La foto se saca antes de pintar la lupa encima.
            while (true) { sacar(fotos.poll() ?: break, vp, cam.pose.translation) }
            trazos.vp = vp
        } else trazos.vp = null
        if (!quiereAR) return
        trazos.postInvalidate()
        val l = lupa
        val d = resources.displayMetrics.density
        fondo.lupa((l[0] * d).toInt(), (l[1] * d).toInt(), (l[2] * d).toInt(), (l[3] * d).toInt(), l[4], ancho, alto)

        if (enviando) return
        numero++
        val o = JSONObject()
        if (!sigue) o.put("k", when (cam.trackingFailureReason.name) {
            "INSUFFICIENT_LIGHT" -> "luz"
            "EXCESSIVE_MOTION" -> "rapido"
            "INSUFFICIENT_FEATURES" -> "liso"
            else -> "buscando"
        }) else {
            val z = cam.pose.zAxis
            o.put("k", "").put("p", lista(cam.pose.translation)).put("d", lista(floatArrayOf(-z[0], -z[1], -z[2])))
            trazos.vp?.let { o.put("vp", lista(it)) }
            suelo(s, cam.pose.ty())?.let { o.put("s", it.toDouble()) }
            val suyas = anclas.filterKeys { it.startsWith("$habitacion:") }
            val vistas = suyas.filterValues { it.trackingState == TrackingState.TRACKING }
            o.put("n", suyas.size).put("t", vistas.size)
            if (numero % 10 == 0 && vistas.isNotEmpty()) o.put("a", JSONObject().apply {
                vistas.forEach { (k, a) -> put(k.substringAfter(':'), lista(a.pose.translation)) }
            })
        }
        enviando = true
        web.post { web.evaluateJavascript("window.cuadro&&cuadro($o)") { enviando = false } }
    }

    /**
     * Altura del suelo: de los niveles que quedan bien por debajo del móvil, el más bajo que tenga una superficie
     * apreciable. Así una mesa o un sofá, aunque se vean más, no pasan por suelo.
     */
    private fun suelo(s: Session, ojo: Float): Float? {
        val l = s.getAllTrackables(Plane::class.java).filter {
            it.trackingState == TrackingState.TRACKING && it.subsumedBy == null && it.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                ojo - it.centerPose.ty() in .7f..2.4f && it.extentX * it.extentZ > .08f
        }
        val area = { p: Plane -> (p.extentX * p.extentZ).toDouble() }
        val nivel = { p: Plane -> l.filter { kotlin.math.abs(it.centerPose.ty() - p.centerPose.ty()) < .05f } }
        val total = l.associateWith { p -> nivel(p).sumOf(area) }
        val minimo = maxOf(.3, .12 * (total.values.maxOrNull() ?: return null))
        val m = l.filter { total.getValue(it) >= minimo }.minByOrNull { it.centerPose.ty() } ?: l.maxByOrNull { total.getValue(it) } ?: return null
        val n = nivel(m)
        return (n.sumOf { it.centerPose.ty() * area(it) } / n.sumOf(area)).toFloat()
    }

    private fun sacar(f: Pair<String, String>, vp: FloatArray, pos: FloatArray) {
        val w = ancho
        val h = alto
        val b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
        disco.execute {
            try {
                b.position(0)
                val c = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                c.copyPixelsFromBuffer(b)
                val k = minOf(1f, 1080f / w)
                // OpenGL entrega la imagen de abajo arriba.
                val r = Bitmap.createBitmap(c, 0, 0, w, h, android.graphics.Matrix().apply { setScale(k, -k) }, true)
                val d = carpeta(f.first).apply { mkdirs() }
                File(d, limpio(f.second)).outputStream().use { r.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                js("fotoLista('${limpio(f.second)}',${lista(vp)},${lista(pos)})")
            } catch (e: Throwable) {
                Log.e("Planta", "foto", e)
            }
        }
    }

    private companion object { const val ORIGEN = "https://appassets.androidplatform.net/" }
}

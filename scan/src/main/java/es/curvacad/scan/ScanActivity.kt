package es.curvacad.scan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Session
import com.google.ar.core.SharedCamera
import com.google.ar.core.TrackingState
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

/**
 * Scan 0.1: se marca un punto en la pared, se recorre un arco a la misma distancia y la app
 * dispara sola en cada posición. El AR (ARCore) guía y la foto grande sale de la misma cámara.
 */
class ScanActivity : Activity(), GLSurfaceView.Renderer {
    private enum class Fase { BUSCAR, MARCADO, ESCANEO, FIN }

    private class Foto(val nombre: String, val uri: Uri, val bytes: Long, val datos: JSONObject)

    private lateinit var gl: GLSurfaceView
    private lateinit var capa: Capa
    private lateinit var panel: LinearLayout
    private lateinit var principal: Button
    private lateinit var segundo: Button
    private val fondo = Fondo()
    private val disco = Executors.newSingleThreadExecutor()

    // Cámara y AR
    private var session: Session? = null
    private var shared: SharedCamera? = null
    private var cameraId = ""
    private var hilo: HandlerThread? = null
    private var mano: Handler? = null
    @Volatile private var device: CameraDevice? = null
    @Volatile private var captura: CameraCaptureSession? = null
    @Volatile private var lector: ImageReader? = null
    @Volatile private var arActivo = false
    @Volatile private var hayImagen = false
    @Volatile private var ultimo: TotalCaptureResult? = null
    @Volatile private var texLista = false
    @Volatile private var enPrimerPlano = false
    private var abriendo = false
    private var instalarPedido = false
    private var tamanos: List<Size> = emptyList()
    private var intento = 0
    private var chars: CameraCharacteristics? = null
    @Volatile private var error: String? = null
    @Volatile private var pasoArranque = "Abriendo la cámara"
    @Volatile private var esperaDesde = 0L
    @Volatile private var primeraImagen = false

    // Escaneo (se toca desde el hilo de dibujo)
    @Volatile private var fase = Fase.BUSCAR
    @Volatile private var pedirMarca = false
    @Volatile private var pedirScan = false
    @Volatile private var pedirReinicio = false
    private var ancla: Anchor? = null
    private var guia: Guia? = null
    private val quietud = Quietud()
    private var ancho = 1
    private var alto = 1
    @Volatile private var aviso = ""
    @Volatile private var avisoHasta = 0L

    // Disparo en curso
    @Volatile private var disparando = -1
    @Volatile private var disparoDesde = 0L
    @Volatile private var hecho = -1
    private var datosDisparo = JSONObject()
    private var expFija = 0L
    private var isoFijo = 0
    private val fotos = ArrayList<Foto>()
    private var carpeta = ""
    @Volatile private var generacion = 0
    @Volatile private var zips: List<Uri> = emptyList()
    @Volatile private var preparando = false

    // ---------------------------------------------------------------- Pantalla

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
            setRenderer(this@ScanActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        capa = Capa(this)
        principal = boton(true) { tocarPrincipal() }
        segundo = boton(false) { tocarSegundo() }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(segundo, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(10) })
            addView(principal, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        val raiz = FrameLayout(this)
        raiz.addView(gl, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(panel, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        raiz.setOnApplyWindowInsetsListener { _, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            capa.arriba = s.top
            panel.setPadding(dp(20), 0, dp(20), s.bottom + dp(20))
            capa.abajo = s.bottom + dp(20 + 56)
            i
        }
        setContentView(raiz)
        botones()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun boton(lleno: Boolean, f: () -> Unit) = Button(this).apply {
        isAllCaps = false
        textSize = 18f
        stateListAnimator = null
        setTextColor(if (lleno) Color.BLACK else Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (lleno) Color.WHITE else Color.argb(190, 40, 40, 42))
        }
        setOnClickListener { f() }
    }

    private fun botones() = runOnUiThread {
        principal.text = when (fase) {
            Fase.BUSCAR -> "Marcar punto"
            Fase.MARCADO -> "Scan"
            Fase.ESCANEO -> "Terminar"
            Fase.FIN -> if (preparando) "Preparando…" else "Compartir"
        }
        principal.isEnabled = !(fase == Fase.FIN && preparando)
        principal.alpha = if (principal.isEnabled) 1f else .6f
        segundo.visibility = if (fase == Fase.MARCADO || fase == Fase.FIN) View.VISIBLE else View.GONE
        segundo.text = if (fase == Fase.FIN) "Otro escaneo" else "Marcar de nuevo"
    }

    private fun tocarPrincipal() {
        when (fase) {
            Fase.BUSCAR -> pedirMarca = true
            Fase.MARCADO -> pedirScan = true
            Fase.ESCANEO -> terminar()
            Fase.FIN -> compartir()
        }
    }

    private fun tocarSegundo() {
        pedirReinicio = true
    }

    private fun avisar(t: String, ms: Long = 2500) {
        aviso = t
        avisoHasta = SystemClock.elapsedRealtime() + ms
    }

    // ---------------------------------------------------------------- Ciclo de vida

    override fun onResume() {
        super.onResume()
        enPrimerPlano = true
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        hilo = HandlerThread("camara").also { it.start(); mano = Handler(it.looper) }
        gl.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!permisoNegado) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
            return
        }
        if (error != null) intento = 0
        error = null
        abrir()
    }

    private var permisoNegado = false

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) {
            error = null
            abrir()
        } else if (r.isNotEmpty()) {
            permisoNegado = true
            error = "Scan necesita permiso de cámara"
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    override fun onPause() {
        enPrimerPlano = false
        hayImagen = false
        texLista = false
        gl.onPause()
        cerrarCamara()
        hilo?.quitSafely()
        try { hilo?.join(1500) } catch (_: InterruptedException) {}
        hilo = null
        mano = null
        abriendo = false
        super.onPause()
    }

    override fun onDestroy() {
        ancla?.detach()
        session?.close()
        session = null
        disco.shutdown()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Cámara compartida con el AR

    @SuppressLint("MissingPermission")
    private fun abrir() {
        if (!enPrimerPlano || !texLista || abriendo || device != null) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        try {
            if (session == null) {
                when (ArCoreApk.getInstance().requestInstall(this, !instalarPedido)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { instalarPedido = true; return }
                    else -> {}
                }
                val s = Session(this, EnumSet.of(Session.Feature.SHARED_CAMERA))
                s.configure(Config(s).apply {
                    focusMode = Config.FocusMode.AUTO
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                })
                session = s
                shared = s.sharedCamera
                cameraId = s.cameraConfig.cameraId
                elegirTamanos()
            }
            val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            abriendo = true
            hayImagen = false
            primeraImagen = false
            esperaDesde = SystemClock.elapsedRealtime()
            pasoArranque = "Abriendo la cámara"
            mgr.openCamera(cameraId, shared!!.createARDeviceStateCallback(alAbrir, mano), mano)
        } catch (e: Exception) {
            abriendo = false
            fallo("No se puede iniciar el AR", e)
        }
    }

    private fun fallo(t: String, e: Throwable?) {
        Log.e("Scan", t, e)
        error = t + (e?.let { " (${it.javaClass.simpleName})" } ?: "")
    }

    private fun elegirTamanos() {
        val c = (getSystemService(Context.CAMERA_SERVICE) as CameraManager).getCameraCharacteristics(cameraId)
        chars = c
        val todos = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val orden = todos.sortedByDescending { it.width.toLong() * it.height }
        val cuatroTercios = orden.filter { abs(it.width * 3 - it.height * 4) < 32 }
        // De mayor a menor: si el móvil no admite una con el AR encendido, se prueba la siguiente.
        tamanos = (cuatroTercios.take(3) + orden.filter { it.width <= 1920 }.take(1)).ifEmpty { orden }.distinct()
    }

    private val alAbrir = object : CameraDevice.StateCallback() {
        override fun onOpened(d: CameraDevice) {
            abriendo = false
            device = d
            crearSesion()
        }

        override fun onDisconnected(d: CameraDevice) {
            d.close()
            device = null
        }

        override fun onError(d: CameraDevice, e: Int) {
            d.close()
            device = null
            abriendo = false
            fallo("Error de cámara $e. Cierra otras apps de cámara", null)
        }
    }

    private fun crearSesion() {
        val d = device ?: return
        val s = session ?: return
        val sc = shared ?: return
        val t = tamanos.getOrNull(intento) ?: return fallo("La cámara no admite fotos con el AR encendido", null)
        pasoArranque = "Foto de ${t.width} × ${t.height}: preparando"
        try {
            s.setCameraTextureName(fondo.textura)
            lector?.close()
            val r = ImageReader.newInstance(t.width, t.height, ImageFormat.JPEG, 2)
            r.setOnImageAvailableListener({ llegaFoto(it) }, mano)
            lector = r
            val propias = sc.arCoreSurfaces
            val salidas = ArrayList<Surface>(propias)
            salidas.add(r.surface)
            @Suppress("DEPRECATION")
            d.createCaptureSession(salidas, sc.createARSessionStateCallback(alConfigurar(propias), mano), mano)
        } catch (e: Exception) {
            siguienteTamano(e)
        }
    }

    private fun siguienteTamano(e: Exception?) {
        Log.w("Scan", "No admite ${tamanos.getOrNull(intento)}", e)
        intento++
        if (intento < tamanos.size) mano?.post { crearSesion() }
        else fallo("La cámara no admite fotos con el AR encendido", e)
    }

    private fun alConfigurar(propias: List<Surface>) = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(s: CameraCaptureSession) {
            captura = s
            try {
                val b = s.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                propias.forEach { b.addTarget(it) }
                s.setRepeatingRequest(b.build(), alCapturar, mano)
            } catch (e: Exception) {
                fallo("No arranca la imagen de la cámara", e)
            }
        }

        override fun onActive(s: CameraCaptureSession) {
            if (arActivo || !enPrimerPlano) return
            try {
                session?.resume()
                arActivo = true
                pasoArranque = "AR encendido, esperando imagen"
                shared?.setCaptureCallback(alCapturar, mano)
            } catch (e: Exception) {
                fallo("No arranca el AR", e)
            }
        }

        override fun onConfigureFailed(s: CameraCaptureSession) = siguienteTamano(null)
    }

    private val alCapturar = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, t: TotalCaptureResult) {
            ultimo = t
            // Con el AR encendido, ARCore se queda el aviso de la SurfaceTexture: este es el fiable.
            if (enPrimerPlano) hayImagen = true
        }
    }

    private fun cerrarCamara() {
        if (arActivo) {
            arActivo = false
            try { session?.pause() } catch (e: Exception) { Log.w("Scan", e) }
        }
        try { captura?.close() } catch (_: Exception) {}
        captura = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        lector?.close()
        lector = null
        disparando = -1
    }

    // ---------------------------------------------------------------- Dibujo y guiado

    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        fondo.crear()
        texLista = true
        runOnUiThread { abrir() }
    }

    override fun onSurfaceChanged(g: GL10?, w: Int, h: Int) {
        ancho = w
        alto = h
        GLES20.glViewport(0, 0, w, h)
    }

    override fun onDrawFrame(g: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        error?.let { return mostrar(Escena(it, tono = Tono.MAL)) }
        val s = session
        if (s == null || !arActivo || !hayImagen) return esperar()
        try {
            @Suppress("DEPRECATION")
            s.setDisplayGeometry(windowManager.defaultDisplay.rotation, ancho, alto)
            val f = s.update()
            if (f.timestamp == 0L && !primeraImagen) return esperar()
            primeraImagen = true
            fondo.dibujar(f)
            paso(f, f.camera)
        } catch (e: Exception) {
            if (!arActivo) return
            Log.w("Scan", "fotograma", e)
            if (!primeraImagen) {
                pasoArranque = "Aviso del AR: ${e.javaClass.simpleName}"
                esperar()
            }
        }
    }

    /** Aún no hay imagen: se dice en qué paso está y, si tarda demasiado, se prueba con una foto menor. */
    private fun esperar() {
        mostrar(Escena("Preparando la cámara", pasoArranque, Tono.AVISO))
        if (esperaDesde == 0L || SystemClock.elapsedRealtime() - esperaDesde < 7000) return
        esperaDesde = 0L
        runOnUiThread {
            if (!enPrimerPlano) return@runOnUiThread
            Log.w("Scan", "Sin imagen con ${tamanos.getOrNull(intento)}: $pasoArranque")
            val donde = pasoArranque
            hayImagen = false
            cerrarCamara()
            abriendo = false
            intento++
            if (intento < tamanos.size) abrir() else error = "La cámara no da imagen · $donde"
        }
    }

    private fun mostrar(e: Escena) {
        capa.escena = e
        capa.postInvalidate()
    }

    private fun reiniciar() {
        ancla?.detach()
        ancla = null
        guia = null
        generacion++
        disparando = -1
        hecho = -1
        fase = Fase.BUSCAR
        botones()
    }

    private fun paso(f: Frame, cam: Camera) {
        if (pedirReinicio) { pedirReinicio = false; reiniciar() }
        val extra = if (SystemClock.elapsedRealtime() < avisoHasta) aviso else ""

        if (fase == Fase.FIN) {
            val g = guia
            pedirMarca = false
            pedirScan = false
            return mostrar(Escena(
                "Hecho: ${fotos.size} fotos",
                extra.ifEmpty { if (preparando) "Juntándolas en un archivo" else "Guardadas en DCIM/Scan" },
                puntos = g?.puntos, hechos = g?.hechos
            ))
        }
        if (cam.trackingState != TrackingState.TRACKING) {
            quietud.reiniciar()
            pedirMarca = false
            pedirScan = false
            val t = when (cam.trackingFailureReason.name) {
                "INSUFFICIENT_LIGHT" -> "Falta luz"
                "EXCESSIVE_MOTION" -> "Más despacio"
                "INSUFFICIENT_FEATURES" -> "La pared es muy lisa: pega alguna cinta"
                else -> "Mueve el móvil despacio de lado a lado"
            }
            return mostrar(Escena(t, "Buscando la posición", Tono.AVISO))
        }

        if (pedirMarca) {
            pedirMarca = false
            marcar(f)
        }
        val a = ancla
        if (fase == Fase.BUSCAR || a == null) {
            val hay = golpe(f) != null
            return mostrar(Escena(
                if (hay) "Ponte de frente y marca el centro" else "Mueve el móvil despacio de lado a lado",
                extra.ifEmpty { if (hay) "La pieza entera debe caber en pantalla" else "Buscando la pared" },
                if (hay) Tono.BIEN else Tono.AVISO
            ))
        }

        val pose = cam.pose
        val pos = pose.translation
        val z = pose.zAxis
        val dir = floatArrayOf(-z[0], -z[1], -z[2])
        val punto = a.pose.translation
        val m = Medida.de(pos, dir, punto)
        val quieto = quietud.paso(f.timestamp, pos, dir)
        val (px, py) = proyectar(cam, punto)

        if (fase == Fase.MARCADO) {
            if (pedirScan) {
                pedirScan = false
                if (m.punteria > 8f) avisar("Apunta al punto verde y pulsa Scan")
                else if (m.dist < .3f || m.dist > 4f) avisar("Colócate entre 0,3 y 4 metros")
                else empezar(m)
            }
            if (fase == Fase.MARCADO) return mostrar(Escena(
                "A ${"%.2f".format(m.dist)} m del punto",
                extra.ifEmpty { "Encuadra la pieza de frente y pulsa Scan" }, px = px, py = py
            ))
        }

        val g = guia ?: return
        // La foto ya ha llegado: se apunta como hecha.
        if (hecho >= 0) {
            g.hechos[hecho] = true
            hecho = -1
            if (g.acabado) return terminar()
        }
        val e = g.evaluar(m, quieto)
        val enCurso = disparando >= 0
        if (enCurso && SystemClock.elapsedRealtime() - disparoDesde > 5000) {
            disparando = -1
            avisar("No llegó la foto, se repite")
        } else if (!enCurso && e.listoPara != null) {
            disparar(e.listoPara, m, cam)
        }
        val t = if (disparando >= 0) "Quieto…" else e.texto
        mostrar(Escena(
            t, extra.ifEmpty { "Foto ${g.cuenta} de ${g.total}" }, if (disparando >= 0) Tono.BIEN else e.tono,
            px, py, e, g.distancia, g.puntos, g.hechos
        ))
    }

    private fun golpe(f: Frame) = f.hitTest(ancho / 2f, alto / 2f).firstOrNull {
        val t = it.trackable
        (t is Plane && t.isPoseInExtents(it.hitPose) && it.distance > .2f) ||
            (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL)
    }

    private fun marcar(f: Frame) {
        val h = golpe(f) ?: return avisar("Aún no veo la pared. Muévete un poco de lado a lado")
        ancla?.detach()
        ancla = h.createAnchor()
        fase = Fase.MARCADO
        vibrar(30)
        botones()
    }

    private fun proyectar(cam: Camera, p: FloatArray): Pair<Float?, Float?> {
        val v = FloatArray(16)
        val pr = FloatArray(16)
        val vp = FloatArray(16)
        cam.getViewMatrix(v, 0)
        cam.getProjectionMatrix(pr, 0, .05f, 20f)
        Matrix.multiplyMM(vp, 0, pr, 0, v, 0)
        val o = FloatArray(4)
        Matrix.multiplyMV(o, 0, vp, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
        if (o[3] <= 0f) return Pair(null, null)
        return Pair((o[0] / o[3] + 1) / 2 * ancho, (1 - o[1] / o[3]) / 2 * alto)
    }

    // ---------------------------------------------------------------- Escaneo

    private fun empezar(m: Medida) {
        carpeta = "Scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        synchronized(fotos) { fotos.clear() }
        zips = emptyList()
        generacion++
        disparando = -1
        hecho = -1
        // Misma exposición en todas las fotos.
        val r = ultimo
        expFija = r?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
        isoFijo = r?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
        val maxIso = chars?.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.upper ?: 0
        val limite = 10_000_000L // 1/100 s: menos trepidación y sin parpadeo con luz de 50 Hz
        if (expFija > limite && isoFijo > 0) {
            val iso = (isoFijo * expFija / limite).toInt().coerceAtMost(minOf(maxIso, 1600))
            if (iso > isoFijo) {
                expFija = expFija * isoFijo / iso
                isoFijo = iso
            }
        }
        guia = Guia(m)
        quietud.reiniciar()
        fase = Fase.ESCANEO
        botones()
    }

    private fun admite(k: CameraCharacteristics.Key<IntArray>, v: Int) = chars?.get(k)?.contains(v) == true

    private fun disparar(i: Int, m: Medida, cam: Camera) {
        val s = captura ?: return
        val l = lector ?: return
        val g = guia ?: return
        disparando = i
        disparoDesde = SystemClock.elapsedRealtime()
        val gen = generacion
        val k = cam.imageIntrinsics
        val pose = cam.pose
        datosDisparo = JSONObject()
            .put("indice", i).put("angulo_objetivo", g.puntos[i].toDouble())
            .put("azimut", m.az.toDouble()).put("elevacion", m.el.toDouble()).put("distancia_m", m.dist.toDouble())
            .put("posicion", lista(pose.translation)).put("giro_xyzw", lista(pose.rotationQuaternion))
            .put("punto", lista(ancla!!.pose.translation))
            .put("focal_ar", lista(k.focalLength)).put("centro_ar", lista(k.principalPoint))
            .put("tamano_ar", JSONArray(k.imageDimensions.toList()))
        try {
            val b = s.device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(l.surface)
            b.set(CaptureRequest.JPEG_QUALITY, 95.toByte())
            b.set(CaptureRequest.JPEG_ORIENTATION, chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90)
            // Se mantiene el enfoque que ya lleva el AR.
            ultimo?.get(CaptureResult.CONTROL_AF_MODE)?.let { b.set(CaptureRequest.CONTROL_AF_MODE, it) }
            if (admite(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) && expFija > 0 && isoFijo > 0) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expFija)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, isoFijo)
            }
            if (admite(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY))
                b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            if (admite(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CameraMetadata.EDGE_MODE_HIGH_QUALITY))
                b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
            s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
                    if (gen == generacion) { disparando = -1; avisar("Falló la foto, se repite") }
                }
            }, mano)
        } catch (e: Exception) {
            Log.e("Scan", "disparo", e)
            disparando = -1
            avisar("Falló la foto, se repite")
        }
    }

    private fun lista(a: FloatArray) = JSONArray().apply { a.forEach { put(it.toDouble()) } }

    private fun llegaFoto(r: ImageReader) {
        val img = try { r.acquireNextImage() } catch (_: Exception) { null } ?: return
        val i = disparando
        val gen = generacion
        val w = img.width
        val h = img.height
        val buf = img.planes[0].buffer
        val jpeg = ByteArray(buf.remaining()).also { buf.get(it) }
        img.close()
        if (i < 0 || fase != Fase.ESCANEO) return
        val datos = datosDisparo.put("ancho_sensor", w).put("alto_sensor", h).put("exposicion_ns", expFija).put("iso", isoFijo)
        val dir = carpeta
        vibrar(45)
        disco.execute {
            try {
                val nombre = "%s_%02d.jpg".format(Locale.US, dir, i + 1)
                val u = guardar(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, nombre, "image/jpeg", "DCIM/Scan/$dir") { it.write(jpeg) }
                datos.put("archivo", nombre)
                if (gen == generacion) synchronized(fotos) { fotos.add(Foto(nombre, u, jpeg.size.toLong(), datos)) }
            } catch (e: Exception) {
                Log.e("Scan", "guardar", e)
                avisar("No se pudo guardar una foto", 5000)
            }
        }
        // Después de encolar el guardado, para que el ZIP final siempre incluya la última foto.
        hecho = i
        disparando = -1
    }

    private fun guardar(col: Uri, nombre: String, mime: String, ruta: String, f: (OutputStream) -> Unit): Uri {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, ruta)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val u = contentResolver.insert(col, v) ?: throw IllegalStateException("MediaStore")
        contentResolver.openOutputStream(u)!!.use(f)
        contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return u
    }

    private fun terminar() {
        if (fase != Fase.ESCANEO) return
        fase = Fase.FIN
        preparando = true
        botones()
        val gen = generacion
        val dir = carpeta
        disco.execute {
            try {
                val l = synchronized(fotos) { fotos.sortedBy { it.nombre } }
                val u = if (l.isEmpty()) emptyList() else empaquetar(dir, l)
                if (gen == generacion) zips = u
                if (l.isNotEmpty()) l[0].datos.let {
                    avisar("Fotos de ${it.getInt("alto_sensor")} × ${it.getInt("ancho_sensor")} píxeles", 60_000)
                }
            } catch (e: Exception) {
                Log.e("Scan", "zip", e)
                avisar("No se pudo crear el archivo. Las fotos están en DCIM/Scan", 60_000)
            }
            preparando = false
            botones()
        }
    }

    /** Varios ZIP de menos de 25 MB, para que se puedan mandar sin que nadie reduzca las fotos. */
    private fun empaquetar(dir: String, l: List<Foto>): List<Uri> {
        val info = JSONObject().put("version", "0.1").put("movil", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("camara", cameraId).put("tamanos_probados", JSONArray(tamanos.take(intento + 1).map { it.toString() }))
            .put("fotos", JSONArray(l.map { it.datos })).toString(1).toByteArray()
        val partes = ArrayList<ArrayList<Foto>>()
        var suma = Long.MAX_VALUE / 2
        for (f in l) {
            if (suma + f.bytes > 25_000_000L) { partes.add(ArrayList()); suma = info.size.toLong() }
            partes.last().add(f)
            suma += f.bytes
        }
        return partes.mapIndexed { n, fs ->
            val nombre = if (partes.size == 1) "$dir.zip" else "${dir}_parte${n + 1}de${partes.size}.zip"
            guardar(MediaStore.Downloads.EXTERNAL_CONTENT_URI, nombre, "application/zip", Environment.DIRECTORY_DOWNLOADS + "/Scan") { o ->
                ZipOutputStream(o.buffered()).use { z ->
                    z.setLevel(0)
                    z.putNextEntry(ZipEntry("scan.json")); z.write(info); z.closeEntry()
                    for (f in fs) {
                        z.putNextEntry(ZipEntry(f.nombre))
                        contentResolver.openInputStream(f.uri)!!.use { it.copyTo(z) }
                        z.closeEntry()
                    }
                }
            }
        }
    }

    private fun compartir() {
        val u = ArrayList(zips)
        if (u.isEmpty()) return avisar("No hay nada que compartir")
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/zip"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, u)
            clipData = ClipData.newUri(contentResolver, "Scan", u[0]).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "Compartir escaneo"))
    }

    @Suppress("DEPRECATION")
    private fun vibrar(ms: Long) {
        (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            .vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

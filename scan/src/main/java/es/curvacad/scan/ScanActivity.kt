package es.curvacad.scan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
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
import android.media.ExifInterface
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
import android.view.MotionEvent
import android.view.ScaleGestureDetector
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
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.SharedCamera
import com.google.ar.core.TrackingState
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.asin

/**
 * Scan 0.8: dos modos, pared y peana en pared. En pared se encuadra la pieza entera y la app busca
 * sola su centro y la rodea con una caja; en peana se toca dos veces, de frente y de lado. Después
 * se recorre una cúpula abierta de tres pasadas a la misma distancia; la app dispara sola en cada posición. Cada foto se
 * revisa al llegar (nítida y con la pieza entera); si vale, su punto queda hecho y no se vuelve a pedir.
 */
class ScanActivity : Activity(), GLSurfaceView.Renderer {
    private enum class Fase { ELEGIR, BUSCAR, CRUCE, FIJAR, MARCADO, ESCANEO, MENU, CERCA, FIN }

    /** Una foto. El ancla sigue las correcciones del AR; el archivo se guarda en otro hilo. */
    private class Toma(val indice: Int, val cerca: Boolean, val ns: Long, val datos: JSONObject, var jpeg: ByteArray?, val nitidez: Float) {
        var nombre = ""
        var ancla: Anchor? = null
        /** Lo que se ha recolocado la guía desde que se hizo, en metros. */
        val corregido = FloatArray(3)
        /** Parte de la foto que ocupa la pieza, en la orientación del sensor (0 a 1): x0, y0, x1, y1. */
        var zona: FloatArray? = null
        @Volatile var uri: Uri? = null
    }

    private lateinit var gl: GLSurfaceView
    private lateinit var capa: Capa
    private lateinit var panel: LinearLayout
    private lateinit var principal: Button
    private lateinit var segundo: Button
    private lateinit var tercero: Button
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
    @Volatile private var fase = Fase.ELEGIR
    @Volatile private var modo = Modo.PARED
    /** Primer toque en peana: origen y dirección. */
    private var rayo: Pair<FloatArray, FloatArray>? = null
    /** Toque pendiente, en píxeles de pantalla. */
    @Volatile private var pedirMarca: Pair<Float, Float>? = null
    private val lectura = Lectura()
    private var fijador: Fijador? = null
    private var fijarDesde = 0L
    // Pieza encuadrada: se busca en otro hilo para que la imagen no vaya a tirones.
    private val calculo = Executors.newSingleThreadExecutor()
    @Volatile private var calculando = false
    @Volatile private var localizador: Localizador? = null
    @Volatile private var pedirEncuadre = false
    @Volatile private var pedirTamano = 1f
    private var caja: Caja? = null
    /** Desde dónde se encuadró: es el centro de la cúpula. */
    private var frente: Medida? = null
    private var frentePos = FloatArray(3)
    /** Centro que se dibuja: sigue al bueno sin tirones. */
    private var visible: FloatArray? = null
    // Saltos del AR
    private var seguidor: Seguidor? = null
    private class Comparada(val v: Vista, val centro: FloatArray, val m: Medida, val r: Corrimiento?, val gen: Int)
    private val comparadas = ConcurrentLinkedQueue<Comparada>()
    private var ultimaComparada = 0L
    private var pendiente: FloatArray? = null
    private var saltoVisto = 0L
    private var saltoDesde = 0L
    private var verificado = 0L
    @Volatile private var pedirScan = false
    /** Cerrar la pasada como esté. */
    @Volatile private var pedirSiguiente = false
    @Volatile private var pedirRecolocar = false
    /** Se vuelve a situar la pieza a mitad de escaneo, sin perder lo hecho. */
    @Volatile private var recolocandoTodo = false
    private class Antes(val ancla: Anchor?, val caja: Caja?, val frente: Medida?, val frentePos: FloatArray, val seguidor: Seguidor?)
    private var antes: Antes? = null
    /** Desde dónde se ha vuelto a encuadrar. */
    private var recolocarPos: FloatArray? = null
    /** El AR se ha movido demasiado: no se dispara hasta aclararlo. */
    private var guiaMovida = false
    private var perdidoDesde = 0L
    private var revisor = Revisor()
    @Volatile private var pedirReinicio = false
    @Volatile private var pedirFin = false
    private var ancla: Anchor? = null
    private var guia: Guia? = null
    private val estabilidad = Estabilidad()
    private val poses = ArrayDeque<Pair<Long, Pose>>()
    /** Última pasada anunciada. */
    private var pasadaVista = -2
    private var ultimaCerca: Pose? = null
    private var recorteX = 0f
    private var recorteY = 0f
    private var ancho = 1
    private var alto = 1
    @Volatile private var aviso = ""
    @Volatile private var avisoHasta = 0L

    // Disparo en curso
    @Volatile private var disparando = -1
    @Volatile private var disparoDesde = 0L
    @Volatile private var disparandoCerca = false
    @Volatile private var intrinsecos = JSONObject()
    private val llegadas = ConcurrentLinkedQueue<Toma>()
    private var expFija = 0L
    private var isoFijo = 0
    /** Solo se toca desde el hilo de dibujo. */
    private val tomas = ArrayList<Toma>()
    @Volatile private var numero = 0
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
        tercero = boton(false) { tocarTercero() }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(tercero, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) })
            addView(segundo, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) })
            addView(principal, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        val raiz = FrameLayout(this)
        raiz.addView(gl, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(capa, FrameLayout.LayoutParams(-1, -1))
        var dosDedos = false
        val pellizco = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(g: ScaleGestureDetector): Boolean {
                if (fase == Fase.MARCADO) pedirTamano *= g.scaleFactor
                return true
            }
        })
        capa.setOnTouchListener { v, e ->
            pellizco.onTouchEvent(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) dosDedos = false
            if (e.pointerCount > 1) dosDedos = true
            if (e.actionMasked == MotionEvent.ACTION_UP && !dosDedos) {
                v.performClick()
                if (fase == Fase.BUSCAR || fase == Fase.CRUCE || fase == Fase.MARCADO || fase == Fase.ESCANEO) pedirMarca = Pair(e.x, e.y)
            }
            true
        }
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
        textSize = 17f
        maxLines = 1
        setPadding(dp(6), 0, dp(6), 0)
        stateListAnimator = null
        setTextColor(if (lleno) Capa.AZUL else Capa.TINTA)
        background = GradientDrawable().apply {
            cornerRadius = dp(5).toFloat()
            setColor(if (lleno) Capa.AGUADA else Capa.LAMINA)
            setStroke(dp(1), if (lleno) Capa.AZUL else Capa.BORDE)
        }
        setOnClickListener { f() }
    }

    private fun botones() = runOnUiThread {
        principal.text = when (fase) {
            Fase.ELEGIR -> Modo.PEANA.nombre
            Fase.BUSCAR -> if (modo == Modo.PARED) "Empezar" else "Marcar el centro"
            Fase.CRUCE -> "Marcar el centro"
            Fase.FIJAR -> "Cancelar"
            Fase.MARCADO -> "Scan"
            Fase.ESCANEO -> "Parar"
            Fase.MENU -> "Acabar"
            Fase.CERCA -> "Listo"
            Fase.FIN -> if (preparando) "Preparando…" else "Calcular"
        }
        principal.isEnabled = !(fase == Fase.FIN && preparando)
        principal.alpha = if (principal.isEnabled) 1f else .6f
        val g = guia
        segundo.visibility = if (fase == Fase.ESCANEO || fase == Fase.ELEGIR || fase == Fase.BUSCAR || fase == Fase.CRUCE || fase == Fase.MARCADO || fase == Fase.MENU || (fase == Fase.FIN && !preparando)) View.VISIBLE else View.GONE
        segundo.text = when (fase) {
            Fase.ELEGIR -> Modo.PARED.nombre
            Fase.BUSCAR, Fase.CRUCE -> "Volver"
            Fase.ESCANEO -> "Siguiente"
            Fase.MENU -> "De cerca"
            Fase.FIN -> "Otro escaneo"
            else -> "Repetir"
        }
        tercero.visibility = if (fase == Fase.ESCANEO || fase == Fase.ELEGIR || fase == Fase.FIN && !preparando || fase == Fase.MENU && g != null && (!g.acabado || g.huecos > 0)) View.VISIBLE else View.GONE
        tercero.text = if (fase == Fase.ESCANEO) "Recolocar" else if (fase == Fase.ELEGIR) "Abrir ZIP" else if (fase == Fase.FIN) "Compartir" else if (g?.acabado == true) "Repasar" else "Seguir"
        val letra = if (fase == Fase.ESCANEO || fase == Fase.ELEGIR || fase == Fase.FIN) 15f else 17f
        principal.textSize = letra
        segundo.textSize = letra
        tercero.textSize = letra
    }

    private fun tocarPrincipal() {
        when (fase) {
            Fase.ELEGIR -> elegir(Modo.PEANA)
            Fase.BUSCAR -> if (modo == Modo.PARED) pedirEncuadre = true else pedirMarca = Pair(ancho / 2f, alto / 2f)
            Fase.CRUCE -> pedirMarca = Pair(ancho / 2f, alto / 2f)
            Fase.FIJAR -> if (recolocandoTodo) pedirRecolocar = true else pedirReinicio = true
            Fase.MARCADO -> pedirScan = true
            Fase.ESCANEO, Fase.CERCA -> cambiar(Fase.MENU)
            Fase.MENU -> pedirFin = true
            Fase.FIN -> calcular()
        }
    }

    private fun tocarSegundo() {
        when (fase) {
            Fase.ELEGIR -> elegir(Modo.PARED)
            Fase.MENU -> cambiar(Fase.CERCA)
            Fase.ESCANEO -> pedirSiguiente = true
            else -> if (recolocandoTodo) pedirRecolocar = true else pedirReinicio = true
        }
    }

    private fun elegir(m: Modo) {
        modo = m
        cambiar(Fase.BUSCAR)
    }

    private fun tocarTercero() {
        if (fase == Fase.MENU) {
            if (guia?.acabado == true) guia?.repasar()
            cambiar(Fase.ESCANEO)
        } else if (fase == Fase.ESCANEO) pedirRecolocar = true
        else if (fase == Fase.FIN) compartir()
        else if (fase == Fase.ELEGIR) startActivity(Intent(this, CalculoActivity::class.java))
    }

    private fun cambiar(f: Fase) {
        fase = f
        botones()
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
        lectura.crear(w, h)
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
        soltarTomas()
        ancla?.detach()
        ancla = null
        guia = null
        fijador = null
        localizador = null
        caja = null
        frente = null
        visible = null
        seguidor = null
        comparadas.clear()
        pendiente = null
        pedirEncuadre = false
        pedirTamano = 1f
        rayo = null
        pedirSiguiente = false
        pedirRecolocar = false
        recolocandoTodo = false
        antes?.ancla?.detach()
        antes = null
        guiaMovida = false
        perdidoDesde = 0L
        generacion++
        disparando = -1
        fase = Fase.ELEGIR
        botones()
    }

    private fun soltarTomas() {
        tomas.forEach { it.ancla?.detach() }
        tomas.clear()
        llegadas.clear()
        ultimaCerca = null
    }

    private fun direccion(p: Pose): FloatArray = p.zAxis.let { floatArrayOf(-it[0], -it[1], -it[2]) }

    private fun paso(f: Frame, cam: Camera) {
        if (pedirReinicio) { pedirReinicio = false; reiniciar() }
        if (pedirRecolocar) {
            pedirRecolocar = false
            if (recolocandoTodo) cancelarRecolocado() else if (fase == Fase.ESCANEO) empezarRecolocado()
        }
        val extra = if (SystemClock.elapsedRealtime() < avisoHasta) aviso else ""

        if (fase == Fase.FIN) {
            pedirMarca = null
            pedirScan = false
            return mostrar(Escena(
                "Hecho: $numero fotos",
                extra.ifEmpty { if (preparando) "Preparando el archivo" else "Originales en DCIM/Scan" },
                guia = guia, hechos = guia?.hechos?.clone()
            ))
        }
        if (fase == Fase.ELEGIR) {
            pedirMarca = null
            return mostrar(Escena("¿Qué vas a escanear?", extra.ifEmpty { "Pared: colgada · Peana: apoyada, cerca de la pared" }))
        }
        if (cam.trackingState != TrackingState.TRACKING) {
            estabilidad.reiniciar()
            poses.clear()
            pedirMarca = null
            pedirScan = false
            pedirEncuadre = false
            if (perdidoDesde == 0L) perdidoDesde = SystemClock.elapsedRealtime()
            // Se puede acabar aunque el AR esté perdido.
            if (pedirFin && fase == Fase.MENU) return finalizar()
            val t = when (cam.trackingFailureReason.name) {
                "INSUFFICIENT_LIGHT" -> "Falta luz"
                "EXCESSIVE_MOTION" -> "Más despacio"
                "INSUFFICIENT_FEATURES" -> "Aléjate un poco, que se vea más pared"
                else -> "Mueve el móvil despacio de lado a lado"
            }
            return mostrar(Escena(
                t, if (guia == null) "Buscando la posición" else "El AR se ha perdido. Vuelve hacia donde estabas", Tono.AVISO,
                guia = guia, hechos = guia?.hechos?.clone()
            ))
        }
        if (perdidoDesde != 0L) {
            // Al volver de una pérdida larga, el AR puede haber cambiado de sitio.
            if (guia != null && SystemClock.elapsedRealtime() - perdidoDesde > 1500) sospechar(SystemClock.elapsedRealtime())
            perdidoDesde = 0L
        }
        val pose = cam.pose
        poses.addLast(Pair(f.androidCameraTimestamp, pose))
        while (poses.size > 60) poses.removeFirst()

        if (pedirEncuadre) {
            pedirEncuadre = false
            if (fase == Fase.BUSCAR) encuadrar(f, cam)
        }
        pedirMarca?.let {
            pedirMarca = null
            if (fase == Fase.ESCANEO) { if (guiaMovida) { guiaMovida = false; avisar("Seguimos con la caja donde está") } }
            else if (fase == Fase.MARCADO && caja != null) moverCaja(f, cam, it.first, it.second)
            else if (modo == Modo.PEANA) tocarPeana(f, cam, it.first, it.second) else tocar(f, cam, it.first, it.second)
        }
        if (fase == Fase.CRUCE) return cruzar(cam, extra)
        if (fase == Fase.FIJAR) return fijar(f, cam, extra)
        val a = ancla
        if (fase == Fase.BUSCAR || a == null) {
            return mostrar(Escena(
                if (modo == Modo.PEANA) "De frente, toca el centro de la pieza" else "De frente, mete la pieza entera",
                extra.ifEmpty { if (recolocandoTodo) "Como al principio. Las fotos hechas se quedan" else if (modo == Modo.PEANA) "Luego la tocarás otra vez desde un lado" else "Que llene casi todo el recuadro, y pulsa Empezar" }, marco = true
            ))
        }

        val pos = pose.translation
        val punto = a.pose.translation
        val m = Medida.de(pos, direccion(pose), punto)
        // Dirección del punto dentro de la imagen y posición respecto a él: así se mide la trepidación.
        val enCam = pose.inverse().transformPoint(punto).let { v -> FloatArray(3) { v[it] / m.dist } }
        val rel = FloatArray(3) { pos[it] - punto[it] }
        val estable = estabilidad.paso(f.timestamp, rel, enCam, maxGiro())
        // Lo que se dibuja sigue al centro sin tirones.
        val vis = visible?.let { q -> FloatArray(3) { q[it] + (punto[it] - q[it]) * .16f } } ?: punto.clone()
        visible = vis
        val (px, py) = proyectar(cam, vis)
        if (pedirTamano != 1f) {
            caja = caja?.escalada(pedirTamano.coerceIn(.8f, 1.25f))
            pedirTamano = 1f
        }
        val lineas = caja?.let { dibujoCaja(cam, it, vis) }

        if (fase == Fase.MARCADO && recolocandoTodo) return acabarRecolocado(punto)
        if (fase == Fase.MARCADO) {
            if (pedirScan) {
                pedirScan = false
                val fr = frente
                if (fr != null) empezar(Medida(fr.az, fr.el, fr.dist, 0f), cam)
                else if (m.punteria > 8f) avisar("Apunta al punto verde y pulsa Scan")
                else if (m.dist < .25f || m.dist > 4f) avisar("Colócate entre 0,25 y 4 metros")
                else empezar(m, cam)
            }
            if (fase == Fase.MARCADO) return mostrar(
                if (frente != null) Escena("¿La caja rodea la pieza?", extra.ifEmpty { "Tócala para moverla · pellizca para el tamaño" }, px = px, py = py, caja = lineas)
                else Escena("A ${"%.2f".format(m.dist)} m del punto", extra.ifEmpty { "Vuelve al frente, ajusta al recuadro y pulsa Scan" }, px = px, py = py, marco = true, caja = lineas)
            )
        }

        val g = guia ?: return
        recoger(g, a)
        if (pedirFin) return finalizar()
        val ahora = SystemClock.elapsedRealtime()
        if (disparando >= 0 && ahora - disparoDesde > 5000) {
            disparando = -1
            avisar("No llegó la foto, se repite")
        }
        val recolocando = vigilarSalto(f, cam, punto, m, estable, ahora)

        if (fase == Fase.MENU) {
            val titulo = if (!g.acabado) "Faltan ${g.faltan} fotos" else if (g.huecos > 0) "Cúpula hecha · ${huecos(g.huecos)}" else "Cúpula completa"
            val ayuda = if (!g.acabado) "Sigue por la ${g.nombre(g.actual).lowercase()}" else if (g.huecos > 0) "No hace falta repasarlos: puedes acabar" else "«De cerca» añade fotos de las zonas difíciles"
            return mostrar(Escena(titulo, extra.ifEmpty { ayuda }, px = px, py = py, guia = g, hechos = g.hechos.clone(), caja = lineas))
        }
        if (fase == Fase.CERCA) return deCerca(cam, pose, estable, extra, px, py)

        if (pedirSiguiente) {
            pedirSiguiente = false
            if (disparando < 0) g.siguiente()
        }
        val n = g.actual
        if (n != pasadaVista) {
            val antesEra = pasadaVista
            pasadaVista = n
            if (antesEra >= 0) {
                vibrar(90)
                if (n < 0) return cambiar(Fase.MENU)
                avisar("${g.nombre(antesEra)} hecha · ahora ${g.nombre(n).lowercase()}", 3500)
            }
        }
        if (n < 0) return cambiar(Fase.MENU)
        val giro = -Math.toDegrees(asin(cam.displayOrientedPose.xAxis[1].coerceIn(-1f, 1f)).toDouble()).toFloat()
        val e = g.evaluar(m, giro, estable)
        if (guiaMovida) return mostrar(Escena(
            "¿La caja sigue sobre la pieza?", "Si sí, toca la pantalla. Si no, pulsa Recolocar", Tono.AVISO, px, py, e, g, g.hechos.clone(), caja = lineas
        ))
        // Antes de disparar, la pieza tiene que caber en la foto.
        val fuera = caja?.let { seSale(it, punto, cam.pose, cam.imageIntrinsics, .92f) }
        if (disparando < 0 && e.listoPara != null && fuera == null && !recolocando) disparar(e.listoPara, false, cam)
        val donde = "${g.nombre(n)} · ${g.hechosEn(n)} de ${g.totalEn(n)}"
        mostrar(Escena(
            if (recolocando) "Recolocando la guía" else if (disparando >= 0) "Foto…" else if (fuera != null && e.listoPara != null) "Se sale $fuera" else e.texto,
            if (recolocando) "Quédate un momento quieto" else extra.ifEmpty { donde },
            if (recolocando || (fuera != null && e.listoPara != null)) Tono.AVISO else e.tono, px, py, e, g, g.hechos.clone(), caja = lineas
        ))
    }

    private fun huecos(n: Int) = if (n == 1) "1 hueco" else "$n huecos"

    // ---------------------------------------------------------------- Volver a situar la pieza a mitad de escaneo

    private fun sospechar(ahora: Long) {
        if (guiaMovida) return
        guiaMovida = true
        saltoDesde = ahora
        vibrar(40)
    }

    private fun empezarRecolocado() {
        antes = Antes(ancla, caja, frente, frentePos, seguidor)
        ancla = null
        caja = null
        frente = null
        seguidor = null
        rayo = null
        recolocarPos = null
        disparando = -1
        llegadas.clear()
        comparadas.clear()
        pendiente = null
        recolocandoTodo = true
        cambiar(Fase.BUSCAR)
    }

    private fun cancelarRecolocado() {
        val q = antes ?: return
        ancla?.detach()
        ancla = q.ancla
        caja = q.caja
        frente = q.frente
        frentePos = q.frentePos
        seguidor = q.seguidor
        antes = null
        fijador = null
        localizador = null
        rayo = null
        recolocandoTodo = false
        cambiar(Fase.ESCANEO)
    }

    /** La pieza ya está situada otra vez: la guía parte de aquí y todo lo hecho sigue hecho. */
    private fun acabarRecolocado(c: FloatArray) {
        val q = antes
        val g = guia ?: return
        val o = recolocarPos ?: poses.last().second.translation
        g.recentrar(Medida.de(o, FloatArray(3) { c[it] - o[it] }, c))
        val v = q?.ancla?.pose?.translation
        if (v != null) for (t in tomas) for (i in 0..2) t.corregido[i] += c[i] - v[i]
        q?.ancla?.detach()
        // En peana, o si se ha tocado la pieza, no hay caja nueva: vale la de antes.
        if (caja == null) q?.caja?.let { k -> caja = Caja.de(o, c, k.medios[0], k.medios[1], k.medios[2]) }
        antes = null
        visible = c.clone()
        recolocandoTodo = false
        guiaMovida = false
        pendiente = null
        saltoDesde = 0L
        verificado = SystemClock.elapsedRealtime()
        vibrar(60)
        avisar("Guía recolocada. Sigue donde estabas", 3500)
        cambiar(Fase.ESCANEO)
    }

    /** Grados por segundo que admite la foto para que el punto se corra poco más de un píxel. */
    private fun maxGiro(): Float {
        val exp = (if (expFija > 0) expFija else 10_000_000L) / 1e9f
        return (1.3f / 2800f / exp * 57.3f).coerceIn(.6f, 4f)
    }

    /** Fotos que ya han llegado: se revisan, y solo las buenas se guardan y dan su punto por hecho. */
    private fun recoger(g: Guia, a: Anchor) {
        while (true) {
            val t = llegadas.poll() ?: break
            val jpeg = t.jpeg ?: continue
            t.jpeg = null
            val p = poses.minByOrNull { abs(it.first - t.ns) }
            val desfase = if (p == null) -1.0 else abs(p.first - t.ns) / 1e6
            val c = a.pose.translation
            if (!t.cerca && (p == null || desfase > 150)) {
                // Se perdió el AR justo entonces: no se sabe desde dónde se hizo.
                disparando = -1
                continue
            }
            if (!t.cerca && p != null) {
                val fuera = caja?.let { seSale(it, c, p.second, t.datos, .9f) }
                val motivo = revisor.mirar(corrido(t, c), t.nitidez, fuera)
                if (motivo != null) {
                    avisar("$motivo · la repito", 1800)
                    disparando = -1
                    continue
                }
            }
            numero++
            t.nombre = "%s_%03d.jpg".format(Locale.US, carpeta, numero)
            t.datos.put("archivo", t.nombre).put("desfase_ms", desfase).put("nitidez", t.nitidez.toDouble())
            try {
                t.ancla = session?.createAnchor(p?.second ?: poses.last().second)
            } catch (e: Exception) {
                Log.w("Scan", "ancla", e)
            }
            tomas.add(t)
            if (t.cerca) ultimaCerca = p?.second
            else g.marcar(t.indice, if (p == null) g.puntos[t.indice].az else g.relativo(Medida.de(p.second.translation, direccion(p.second), c)).first)
            val dir = carpeta
            disco.execute {
                try {
                    t.uri = guardar(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, t.nombre, "image/jpeg", "DCIM/Scan/$dir") { it.write(jpeg) }
                } catch (e: Exception) {
                    Log.e("Scan", "guardar", e)
                    avisar("No se pudo guardar una foto. ¿Queda espacio?", 6000)
                }
            }
            disparando = -1
            vibrar(25)
        }
    }

    /** Píxeles que se corrió la pieza dentro de la foto mientras estaba abierto el obturador. */
    private fun corrido(t: Toma, c: FloatArray): Float {
        val q = poses.toList()
        val i = q.indexOfLast { it.first <= t.ns }.coerceIn(0, maxOf(0, q.size - 2))
        val a = q.getOrNull(i) ?: return 0f
        val b = q.getOrNull(i + 1) ?: return 0f
        val dt = (b.first - a.first) / 1e9f
        if (dt <= 0f || dt > .2f) return 0f
        val fo = t.datos.getJSONArray("focal_ar").getDouble(0).toFloat() / t.datos.getJSONArray("tamano_ar").getInt(0) * maxOf(t.datos.getInt("ancho_sensor"), t.datos.getInt("alto_sensor"))
        fun en(p: Pose) = p.inverse().transformPoint(c).let { floatArrayOf(it[0] / -it[2], it[1] / -it[2]) }
        val x = en(a.second)
        val y = en(b.second)
        return kotlin.math.hypot(y[0] - x[0], y[1] - x[1]) / dt * fo * t.datos.getLong("exposicion_ns").coerceAtLeast(1_000_000L) / 1e9f
    }

    /** Detalle del centro de la foto: baja mucho si ha salido desenfocada o movida. */
    private fun nitidez(jpeg: ByteArray, w: Int, h: Int): Float = try {
        @Suppress("DEPRECATION")
        val dec = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, true)
        val l = minOf(w, h) * 2 / 5
        val b = dec?.decodeRegion(Rect(w / 2 - l / 2, h / 2 - l / 2, w / 2 + l / 2, h / 2 + l / 2), null)
        dec?.recycle()
        if (b == null) 0f else {
            val n = b.width
            val m = b.height
            val fila = IntArray(n)
            var s = 0L
            var k = 0
            for (y in 0 until m step 3) {
                b.getPixels(fila, 0, n, 0, y, n, 1)
                for (x in 2 until n - 2 step 2) {
                    fun g(i: Int) = fila[i] shr 8 and 255
                    s += abs(2 * g(x) - g(x - 2) - g(x + 2))
                    k++
                }
            }
            b.recycle()
            s.toFloat() / maxOf(1, k)
        }
    } catch (e: Exception) {
        Log.w("Scan", "nitidez", e)
        0f
    }

    private fun posicion(t: Toma, p: Pose) = p.translation.let { q -> FloatArray(3) { q[it] + t.corregido[it] } }

    /** Fotos sueltas de zonas difíciles: dispara sola cuando te paras en un sitio nuevo. */
    private fun deCerca(cam: Camera, pose: Pose, estable: Boolean, extra: String, px: Float?, py: Float?) {
        val u = ultimaCerca
        val nuevo = u == null || run {
            val d = FloatArray(3) { pose.translation[it] - u.translation[it] }
            val lejos = kotlin.math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            val z = pose.zAxis
            val y = u.zAxis
            lejos > .05f || z[0] * y[0] + z[1] * y[1] + z[2] * y[2] < .994f
        }
        if (nuevo && estable && disparando < 0) disparar(0, true, cam)
        val n = tomas.count { it.cerca }
        mostrar(Escena(
            if (disparando >= 0) "Bien" else if (nuevo) "Quédate quieto y dispara sola" else "Muévete un poco a otro ángulo",
            extra.ifEmpty { "$n fotos de cerca · a unos 40 cm" }, px = px, py = py
        ))
    }

    private fun vista(f: Frame, cam: Camera): Vista? {
        val g = lectura.leer(f, fondo, ancho, alto) ?: return null
        val v = FloatArray(16)
        val pr = FloatArray(16)
        val vp = FloatArray(16)
        cam.getViewMatrix(v, 0)
        cam.getProjectionMatrix(pr, 0, .05f, 20f)
        Matrix.multiplyMM(vp, 0, pr, 0, v, 0)
        return Vista(g, lectura.w, lectura.h, vp, cam.pose.translation)
    }

    // ---------------------------------------------------------------- Arranque en pared

    /** La pieza está dentro del recuadro: se busca y se empieza a medir a qué distancia está. */
    private fun encuadrar(f: Frame, cam: Camera) {
        val v = vista(f, cam) ?: return
        val r = Rect2(v.w * (.5f - Capa.MARCO_X), v.h * (.5f - Capa.MARCO_Y), v.w * (.5f + Capa.MARCO_X), v.h * (.5f + Capa.MARCO_Y))
        val gen = generacion
        calculando = true
        localizador = null
        fijarDesde = SystemClock.elapsedRealtime()
        ancla?.detach()
        ancla = null
        fijador = null
        vibrar(15)
        cambiar(Fase.FIJAR)
        calculo.execute {
            try {
                val l = Localizador(v, r)
                if (gen == generacion && fase == Fase.FIJAR) localizador = l
            } finally {
                calculando = false
            }
        }
    }

    private fun localizar(f: Frame, cam: Camera, extra: String) {
        val l = localizador
        if (l != null && !l.valido || SystemClock.elapsedRealtime() - fijarDesde > 25_000) {
            localizador = null
            avisar("No la distingo bien. Prueba con más luz o toca la pieza", 6000)
            return cambiar(Fase.BUSCAR)
        }
        val c = l?.centro
        val k = l?.caja
        if (l != null && l.listo && c != null && k != null) {
            ancla = session?.createAnchor(Pose.makeTranslation(c[0], c[1], c[2]))
            caja = k
            val v = l.ref
            val d = v.rayo(v.w / 2f, v.h / 2f, invertir(v.vp))
            frentePos = v.pos
            recolocarPos = v.pos
            frente = Medida.de(v.pos, d, c)
            prepararSeguidor(v, c, k, frente!!)
            localizador = null
            vibrar(40)
            return cambiar(Fase.MARCADO)
        }
        if (l != null && !calculando) vista(f, cam)?.let { v ->
            calculando = true
            calculo.execute { try { l.mirar(v) } finally { calculando = false } }
        }
        val t = l?.pieza
        val s = l?.ref
        mostrar(Escena(
            "Muévete despacio a un lado y al otro",
            extra.ifEmpty { "Buscando la pieza · ${((l?.progreso ?: 0f) * 100).toInt()} %" },
            zona = if (t != null && s != null && SystemClock.elapsedRealtime() - fijarDesde < 1200)
                floatArrayOf(t.x0 / s.w * ancho, t.y0 / s.h * alto, t.x1 / s.w * ancho, t.y1 / s.h * alto) else null
        ))
    }

    private fun prepararSeguidor(v: Vista, c: FloatArray, k: Caja, m: Medida) {
        val o = FloatArray(2)
        val e = FloatArray(2)
        if (!v.proyectar(c, o) || !v.proyectar(FloatArray(3) { c[it] + k.derecha[it] * k.medios[0] }, e)) return
        seguidor = Seguidor(v.w, abs(e[0] - o[0]) * .75f).also { it.guardar(v, o[0], o[1], m.az, m.el, m.dist) }
    }

    /** Un toque con la caja puesta: el centro pasa a estar ahí, a la misma distancia. */
    private fun moverCaja(f: Frame, cam: Camera, x: Float, y: Float) {
        val v = vista(f, cam) ?: return
        val a = ancla ?: return
        val k = caja ?: return
        val c = enPantalla(v, a.pose.translation, x / ancho * v.w, y / alto * v.h)
        a.detach()
        ancla = session?.createAnchor(Pose.makeTranslation(c[0], c[1], c[2]))
        if (frente != null) frente = Medida.de(frentePos, FloatArray(3) { c[it] - frentePos[it] }, c)
        prepararSeguidor(v, c, k, Medida.de(v.pos, v.rayo(v.w / 2f, v.h / 2f, invertir(v.vp)), c))
        vibrar(15)
    }

    private fun dibujoCaja(cam: Camera, k: Caja, c: FloatArray): FloatArray? {
        val p = k.esquinas(c).map { proyectar(cam, it) }
        if (p.any { it.first == null }) return null
        val l = FloatArray(Caja.ARISTAS.size * 2)
        Caja.ARISTAS.forEachIndexed { i, n -> l[2 * i] = p[n].first!!; l[2 * i + 1] = p[n].second!! }
        return l
    }

    /** Hueco que ocupan unos puntos en la foto del sensor, de 0 a 1; puede salirse. */
    private fun enFoto(pts: List<FloatArray>, pose: Pose, fx: Float, fy: Float, cx: Float, cy: Float, w: Float, h: Float): FloatArray? {
        val inv = pose.inverse()
        val r = floatArrayOf(9f, 9f, -9f, -9f)
        for (p in pts) {
            val q = inv.transformPoint(p)
            if (q[2] > -.02f) return null
            val x = (cx + fx * q[0] / -q[2]) / w
            val y = (cy - fy * q[1] / -q[2]) / h
            r[0] = minOf(r[0], x); r[1] = minOf(r[1], y); r[2] = maxOf(r[2], x); r[3] = maxOf(r[3], y)
        }
        return r
    }

    private fun zonaEnFoto(pts: List<FloatArray>, pose: Pose, d: JSONObject): FloatArray? {
        val f = d.getJSONArray("focal_ar")
        val c = d.getJSONArray("centro_ar")
        val t = d.getJSONArray("tamano_ar")
        fun n(a: JSONArray, i: Int) = a.getDouble(i).toFloat()
        val r = enFoto(pts, pose, n(f, 0), n(f, 1), n(c, 0), n(c, 1), n(t, 0), n(t, 1)) ?: return null
        val x0 = r[0].coerceIn(0f, 1f)
        val y0 = r[1].coerceIn(0f, 1f)
        val x1 = r[2].coerceIn(0f, 1f)
        val y1 = r[3].coerceIn(0f, 1f)
        return if (x1 - x0 < .1f || y1 - y0 < .1f) null else floatArrayOf(x0, y0, x1, y1)
    }

    /** Por dónde se sale la pieza de la foto, o null si cabe entera. */
    private fun seSale(k: Caja, c: FloatArray, pose: Pose, i: com.google.ar.core.CameraIntrinsics, parte: Float): String? {
        val t = i.imageDimensions
        return borde(enFoto(k.esquinas(c, parte), pose, i.focalLength[0], i.focalLength[1], i.principalPoint[0], i.principalPoint[1], t[0].toFloat(), t[1].toFloat()))
    }

    private fun seSale(k: Caja, c: FloatArray, pose: Pose, d: JSONObject, parte: Float): String? {
        fun n(a: String, i: Int) = d.getJSONArray(a).getDouble(i).toFloat()
        return borde(enFoto(k.esquinas(c, parte), pose, n("focal_ar", 0), n("focal_ar", 1), n("centro_ar", 0), n("centro_ar", 1), n("tamano_ar", 0), n("tamano_ar", 1)))
    }

    private fun borde(r: FloatArray?): String? {
        if (r == null) return null
        // El sensor va tumbado: su izquierda es la parte de arriba del móvil en vertical.
        val girado = (chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) == 90
        val m = .004f
        return when {
            r[1] < m -> if (girado) "por la derecha" else "por la izquierda"
            r[3] > 1 - m -> if (girado) "por la izquierda" else "por la derecha"
            r[0] < m -> if (girado) "por arriba" else "por abajo"
            r[2] > 1 - m -> if (girado) "por abajo" else "por arriba"
            else -> null
        }
    }

    /**
     * Compara lo que se ve con lo que se veía desde el mismo sitio. Si el AR ha saltado, mueve el
     * centro a donde está de verdad. Devuelve true mientras no conviene disparar.
     */
    private fun vigilarSalto(f: Frame, cam: Camera, punto: FloatArray, m: Medida, estable: Boolean, ahora: Long): Boolean {
        val s = seguidor ?: return false
        if (estabilidad.salto != saltoVisto) {
            saltoVisto = estabilidad.salto
            if (saltoVisto != 0L) saltoDesde = ahora
            if (saltoVisto != 0L && estabilidad.tamano > .10f * m.dist) sospechar(ahora)
        }
        while (true) {
            val c = comparadas.poll() ?: break
            if (c.gen != generacion) continue
            val r = c.r ?: continue
            val o = FloatArray(2)
            if (r.hayQueMover(c.v.w) && c.v.proyectar(c.centro, o)) {
                val q = enPantalla(c.v, c.centro, o[0] + r.dx, o[1] + r.dy)
                val d = FloatArray(3) { q[it] - c.centro[it] }
                val l = kotlin.math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
                val p = pendiente
                val igual = p != null && (0..2).sumOf { ((p[it] - d[it]) * (p[it] - d[it])).toDouble() } < (.012 * m.dist) * (.012 * m.dist)
                if (igual && l < .14f * m.dist) {
                    recolocar(d)
                    pendiente = null
                    verificado = ahora
                    guiaMovida = false
                    return true
                }
                pendiente = d
            } else {
                pendiente = null
                if (r.coincide(c.v.w)) {
                    verificado = ahora
                    guiaMovida = false
                }
            }
        }
        val dudoso = (ahora - saltoDesde < 2500 || guiaMovida) && verificado < saltoDesde && s.conoce(m.az, m.el)
        val cada = if (dudoso || pendiente != null) 130L else 450L
        if (!calculando && ahora - ultimaComparada > cada && (estable || dudoso || pendiente != null)) vista(f, cam)?.let { v ->
            ultimaComparada = ahora
            calculando = true
            val gen = generacion
            val c = punto.clone()
            // Solo se aprende una vista nueva si las anteriores cuadran.
            val aprender = pendiente == null && !dudoso && !guiaMovida
            calculo.execute {
                try {
                    val o = FloatArray(2)
                    if (v.proyectar(c, o)) {
                        val r = s.mirar(v, o[0], o[1], m.az, m.el, m.dist)
                        if (aprender && (r == null || r.coincide(v.w))) s.guardar(v, o[0], o[1], m.az, m.el, m.dist)
                        comparadas.add(Comparada(v, c, m, r, gen))
                    }
                } finally {
                    calculando = false
                }
            }
        }
        return dudoso || pendiente != null
    }

    private fun recolocar(d: FloatArray) {
        val a = ancla ?: return
        val c = a.pose.translation
        val n = session?.createAnchor(Pose.makeTranslation(c[0] + d[0], c[1] + d[1], c[2] + d[2])) ?: return
        a.detach()
        ancla = n
        // Las fotos ya hechas estaban bien respecto al centro de antes: se mueven con él.
        for (t in tomas) for (i in 0..2) t.corregido[i] += d[i]
        avisar("Guía recolocada", 1800)
        vibrar(15)
    }

    private fun tocar(f: Frame, cam: Camera, x: Float, y: Float) {
        val v = vista(f, cam) ?: return
        val n = Fijador(v, x / ancho * v.w, y / alto * v.h)
        if (!n.valido) return avisar("Ahí no hay detalle. Toca encima de la pieza")
        fijador = n
        recolocarPos = v.pos
        localizador = null
        caja = null
        frente = null
        seguidor = null
        fijarDesde = SystemClock.elapsedRealtime()
        ancla?.detach()
        ancla = null
        vibrar(15)
        cambiar(Fase.FIJAR)
    }

    /** En peana el centro está dentro de la pieza: se saca cruzando dos toques, de frente y de lado. */
    private fun tocarPeana(f: Frame, cam: Camera, x: Float, y: Float) {
        val v = vista(f, cam) ?: return
        val d = v.rayo(x / ancho * v.w, y / alto * v.h, invertir(v.vp))
        val r = rayo
        if (r == null || fase != Fase.CRUCE) {
            rayo = Pair(v.pos, d)
            recolocarPos = v.pos
            ancla?.detach()
            ancla = null
            vibrar(15)
            return cambiar(Fase.CRUCE)
        }
        val c = cruce(r.first, r.second, v.pos, d) ?: return avisar("Muévete más a un lado y vuelve a tocar")
        val lejos = FloatArray(3) { c.first[it] - v.pos[it] }.let { kotlin.math.sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]) }
        if (c.second > .1f * lejos) return avisar("No coincide. Toca el centro, sobre la línea verde", 4000)
        ancla = session?.createAnchor(Pose.makeTranslation(c.first[0], c.first[1], c.first[2]))
        rayo = null
        vibrar(40)
        cambiar(Fase.MARCADO)
    }

    /** Entre el primer toque y el segundo: una línea enseña por dónde pasa el centro. */
    private fun cruzar(cam: Camera, extra: String) {
        val r = rayo ?: return cambiar(Fase.BUSCAR)
        val l = (0..40).mapNotNull { i ->
            val t = .15f + i * .08f
            val (x, y) = proyectar(cam, FloatArray(3) { r.first[it] + r.second[it] * t })
            if (x != null && y != null) floatArrayOf(x, y) else null
        }
        val linea = if (l.size > 1) floatArrayOf(l.first()[0], l.first()[1], l.last()[0], l.last()[1]) else null
        mostrar(Escena(
            "Ponte a un lado y tócala otra vez",
            extra.ifEmpty { "El centro, sobre la línea verde" }, linea = linea
        ))
    }

    /** Mientras te mueves a los lados, calcula a qué distancia está lo que has tocado. */
    private fun fijar(f: Frame, cam: Camera, extra: String) {
        val n = fijador ?: return localizar(f, cam, extra)
        vista(f, cam)?.let { n.mirar(it) }
        val p = n.punto
        if (n.listo && p != null) {
            ancla = session?.createAnchor(Pose.makeTranslation(p[0], p[1], p[2]))
            fijador = null
            vibrar(40)
            return cambiar(Fase.MARCADO)
        }
        if (SystemClock.elapsedRealtime() - fijarDesde > 25_000) {
            fijador = null
            avisar("No he podido fijarlo. Toca otra zona con más detalle", 5000)
            return cambiar(Fase.BUSCAR)
        }
        val (px, py) = if (p != null) proyectar(cam, p) else Pair(null, null)
        mostrar(Escena(
            "Muévete despacio a un lado y al otro",
            extra.ifEmpty { "Fijando la pieza · ${(n.progreso * 100).toInt()} %" }, px = px, py = py
        ))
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

    private fun empezar(m: Medida, cam: Camera) {
        carpeta = "Scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        soltarTomas()
        numero = 0
        zips = emptyList()
        generacion++
        disparando = -1
        // Lo que abarca el recuadro, para recortar las fotos al compartir.
        val pr = FloatArray(16)
        cam.getProjectionMatrix(pr, 0, .05f, 20f)
        recorteX = 2 * Capa.MARCO_X / pr[0]
        recorteY = 2 * Capa.MARCO_Y / pr[5]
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
        if (caja == null) ancla?.pose?.translation?.let { c ->
            val an = m.dist * recorteX
            caja = Caja.de(cam.pose.translation, c, an, m.dist * recorteY, if (modo == Modo.PEANA) an else an * .3f)
        }
        pendiente = null
        saltoDesde = 0L
        verificado = SystemClock.elapsedRealtime()
        guia = Guia(m, modo)
        pasadaVista = -2
        pedirSiguiente = false
        guiaMovida = false
        revisor = Revisor()
        cambiar(Fase.ESCANEO)
    }

    private fun admite(k: CameraCharacteristics.Key<IntArray>, v: Int) = chars?.get(k)?.contains(v) == true

    private fun disparar(i: Int, cerca: Boolean, cam: Camera) {
        val s = captura ?: return
        val l = lector ?: return
        disparando = i
        disparandoCerca = cerca
        disparoDesde = SystemClock.elapsedRealtime()
        val gen = generacion
        val k = cam.imageIntrinsics
        intrinsecos = JSONObject()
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
        val ns = img.timestamp
        val buf = img.planes[0].buffer
        val jpeg = ByteArray(buf.remaining()).also { buf.get(it) }
        img.close()
        if (i < 0 || (fase != Fase.ESCANEO && fase != Fase.CERCA && fase != Fase.MENU)) return
        val datos = JSONObject(intrinsecos.toString()).put("tipo", if (disparandoCerca) "cerca" else "cupula")
            .put("ancho_sensor", w).put("alto_sensor", h).put("exposicion_ns", expFija).put("iso", isoFijo)
        // El disparo sigue ocupado hasta que se revisa en el hilo de dibujo.
        val cerca = disparandoCerca
        disco.execute {
            val t = Toma(i, cerca, ns, datos, jpeg, nitidez(jpeg, w, h))
            if (gen == generacion && !recolocandoTodo) llegadas.add(t)
        }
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

    /** En el hilo de dibujo: apunta la posición final de cada foto y manda preparar los archivos. */
    private fun finalizar() {
        pedirFin = false
        val a = ancla ?: return
        val g = guia ?: return
        val pa = a.pose
        val todas = tomas.toList()
        for (t in todas) {
            val p = t.ancla?.pose ?: continue
            val pos = posicion(t, p)
            val m = Medida.de(pos, direccion(p), pa.translation)
            val (az, el) = g.relativo(m)
            t.datos.put("posicion", lista(pos)).put("giro_xyzw", lista(p.rotationQuaternion)).put("punto", lista(pa.translation))
                .put("corregido", lista(t.corregido)).put("azimut", az.toDouble()).put("elevacion", el.toDouble()).put("distancia_m", m.dist.toDouble())
            if (!t.cerca) caja?.let { t.zona = zonaEnFoto(it.paraFoto(pa.translation), Pose(pos, p.rotationQuaternion), t.datos) }
            t.ancla?.detach()
            t.ancla = null
        }
        fase = Fase.FIN
        preparando = true
        zips = emptyList()
        botones()
        val gen = generacion
        val dir = carpeta
        val hechos = g.cuenta
        disco.execute {
            try {
                val l = todas.filter { it.uri != null }
                val u = if (l.isEmpty()) emptyList() else empaquetar(dir, l, hechos, g.total)
                if (gen == generacion) zips = u
                avisar(if (u.size == 1) "Listo: 1 archivo" else "Listo: ${u.size} archivos", 60_000)
            } catch (e: Throwable) {
                Log.e("Scan", "zip", e)
                avisar("No se pudo crear el archivo. Las fotos están en DCIM/Scan", 60_000)
            }
            preparando = false
            botones()
        }
    }

    /**
     * La foto para compartir: derecha, y las de la cúpula recortadas a la zona del recuadro.
     * El recorte queda apuntado en scan.json, en píxeles de la foto original ya derecha.
     */
    private fun paraCompartir(t: Toma): ByteArray {
        val jpeg = contentResolver.openInputStream(t.uri!!)!!.use { it.readBytes() }
        val giro = when (ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        @Suppress("DEPRECATION")
        val dec = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false) ?: return jpeg
        val w = dec.width
        val h = dec.height
        val vertical = giro == 90 || giro == 270
        // Focal en píxeles de la foto, a partir de la del AR (misma lente y mismo encuadre a lo ancho).
        val fo = t.datos.getJSONArray("focal_ar").getDouble(0) / t.datos.getJSONArray("tamano_ar").getInt(0) * maxOf(w, h)
        // El margen deja sitio a lo que sobresale al mirar de lado o desde arriba.
        val margen = if (modo == Modo.PEANA) 1.5 else 1.3
        val medioX = if (t.cerca) 1e6 else fo * recorteX * margen
        val medioY = if (t.cerca) 1e6 else fo * recorteY * margen
        val mx = (if (vertical) medioY else medioX).toInt().coerceAtMost(w / 2)
        val my = (if (vertical) medioX else medioY).toInt().coerceAtMost(h / 2)
        // Con caja, el recorte la sigue: aunque se apunte algo desviado, la pieza sale entera y con aire.
        val q = t.zona
        val zona = if (q == null) Rect(w / 2 - mx, h / 2 - my, w / 2 + mx, h / 2 + my)
        else Rect((q[0] * w).toInt().coerceIn(0, w - 64), (q[1] * h).toInt().coerceIn(0, h - 64), (q[2] * w).toInt().coerceIn(64, w), (q[3] * h).toInt().coerceIn(64, h))
        val b = dec.decodeRegion(zona, null)
        dec.recycle()
        val m = android.graphics.Matrix().apply { postRotate(giro.toFloat()) }
        val d = if (giro == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        if (d !== b) b.recycle()
        val anchoD = if (vertical) h else w
        val altoD = if (vertical) w else h
        val izq = when (giro) { 90 -> h - zona.bottom; 180 -> w - zona.right; 270 -> zona.top; else -> zona.left }
        val arr = when (giro) { 90 -> zona.left; 180 -> h - zona.bottom; 270 -> w - zona.right; else -> zona.top }
        t.datos.put("recorte", JSONArray(listOf(izq, arr, d.width, d.height)))
            .put("tamano_foto", JSONArray(listOf(anchoD, altoD)))
        val o = ByteArrayOutputStream()
        d.compress(Bitmap.CompressFormat.JPEG, 88, o)
        d.recycle()
        return o.toByteArray()
    }

    /** ZIP de menos de 25 MB, para que se puedan mandar sin que nadie reduzca las fotos. */
    private fun empaquetar(dir: String, l: List<Toma>, hechos: Int, total: Int): List<Uri> {
        val u = ArrayList<Uri>()
        var bloque = ArrayList<Pair<Toma, ByteArray>>()
        var suma = 0L
        fun cerrar(ultimo: Boolean) {
            val info = JSONObject().put("version", "0.9").put("modo", modo.clave).put("movil", "${Build.MANUFACTURER} ${Build.MODEL}")
                .put("camara", cameraId).put("tamanos_probados", JSONArray(tamanos.take(intento + 1).map { it.toString() }))
                .put("puntos_hechos", hechos).put("puntos_total", total).put("ultimo", ultimo)
                .put("fotos", JSONArray(l.map { it.datos })).toString(1).toByteArray()
            val nombre = "%s_%02d.zip".format(Locale.US, dir, u.size + 1)
            u.add(guardar(MediaStore.Downloads.EXTERNAL_CONTENT_URI, nombre, "application/zip", Environment.DIRECTORY_DOWNLOADS + "/Scan") { o ->
                ZipOutputStream(o.buffered()).use { z ->
                    z.setLevel(0)
                    z.putNextEntry(ZipEntry("scan.json")); z.write(info); z.closeEntry()
                    for ((t, j) in bloque) { z.putNextEntry(ZipEntry(t.nombre)); z.write(j); z.closeEntry() }
                }
            })
            bloque = ArrayList()
            suma = 0
        }
        l.forEachIndexed { n, t ->
            avisar("Foto ${n + 1} de ${l.size}", 20_000)
            val j = paraCompartir(t)
            if (bloque.isNotEmpty() && suma + j.size > 24_000_000L) cerrar(false)
            bloque.add(Pair(t, j))
            suma += j.size
        }
        cerrar(true)
        return u
    }

    private fun calcular() {
        val u = ArrayList(zips)
        if (u.isEmpty()) return avisar("No hay fotos que calcular")
        startActivity(Intent(this, CalculoActivity::class.java).putParcelableArrayListExtra(CalculoActivity.ZIPS, u))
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

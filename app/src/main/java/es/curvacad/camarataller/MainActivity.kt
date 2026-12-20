package es.curvacad.camarataller

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ExifInterface
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Una lente trasera: física (dentro de la cámara lógica) o la propia cámara lógica. */
private class Lens(
    val label: String,
    val physicalId: String?,
    val chars: CameraCharacteristics,
    val zoom: Float
)

/** Un ajuste del visor: nombre, opciones visibles y opción elegida. */
private class Param(val name: String) {
    var labels: List<String> = listOf("-")
    var index = 0
    lateinit var chip: Button
}

/** Oscurece lo que queda fuera de la proporción elegida y dibuja la rejilla de tercios. */
private class FrameMask(ctx: Context) : View(ctx) {
    var ratio = 4f / 3f
    var focusX = -1f
    var focusY = -1f
    var focusColor = Color.WHITE
    private val focusPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        isAntiAlias = true
    }
    private val shade = Paint().apply { color = Color.argb(190, 0, 0, 0) }
    private val line = Paint().apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val target = 1f / ratio   // ancho / alto con el móvil en vertical
        var fw = w
        var fh = h
        if (target < w / h) fw = h * target else fh = w / target
        val l = (w - fw) / 2f
        val t = (h - fh) / 2f
        canvas.drawRect(0f, 0f, w, t, shade)
        canvas.drawRect(0f, t + fh, w, h, shade)
        canvas.drawRect(0f, t, l, t + fh, shade)
        canvas.drawRect(l + fw, t, w, t + fh, shade)
        for (i in 1..2) {
            val x = l + fw * i / 3f
            canvas.drawLine(x, t, x, t + fh, line)
            val y = t + fh * i / 3f
            canvas.drawLine(l, y, l + fw, y, line)
        }
        if (focusX >= 0f) {
            val r = 36f * resources.displayMetrics.density
            focusPaint.color = focusColor
            canvas.drawRect(focusX - r, focusY - r, focusX + r, focusY + r, focusPaint)
            canvas.drawCircle(focusX, focusY, 4f, focusPaint)
        }
    }
}

/** Opción experimental: un ajuste interno de Qualcomm y, si hace falta, un zoom fijo. */
private class LabOpt(val label: String, val key: String?, val value: Int, val zoom: Float?)

private const val QC = "org.codeaurora.qcamera3.sessionParameters."

private class RawMeta(
    val result: TotalCaptureResult,
    val chars: CameraCharacteristics,
    val pid: String?,
    val name: String
)

/**
 * Cámara Taller - Fase 2: visor manual.
 * Lentes físicas, ISO / velocidad / EV / enfoque, y control del procesado
 * (reducción de ruido, nitidez, curva de tono). Guarda JPEG y/o DNG en DCIM/CamaraTaller.
 */
class MainActivity : Activity() {

    private val mp = ViewGroup.LayoutParams.MATCH_PARENT
    private val wc = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var mgr: CameraManager
    private lateinit var texture: TextureView
    private lateinit var status: TextView
    private lateinit var paramLabel: TextView
    private lateinit var seek: SeekBar
    private lateinit var lensRow: LinearLayout
    private lateinit var shutterBtn: Button
    private lateinit var thumb: ImageView
    private lateinit var flash: View
    private lateinit var mask: FrameMask
    private val lensButtons = mutableListOf<Button>()

    private var bgThread: HandlerThread? = null
    @Volatile private var bg: Handler? = null
    private val main = Handler(Looper.getMainLooper())
    private val saver = Executors.newSingleThreadExecutor()
    private val camExecutor = Executor { r -> bg?.post(r) }

    // Cámaras
    private var logicalId: String? = null
    private var logicalChars: CameraCharacteristics? = null
    private val lenses = mutableListOf<Lens>()
    @Volatile private var lensIndex = 0

    // Sesión
    @Volatile private var device: CameraDevice? = null
    @Volatile private var opening = false
    @Volatile private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    @Volatile private var physicalMode = false
    @Volatile private var jpegNativeAspect = true
    private var sessionGen = 0

    // Ajustes
    private val pIso = Param("ISO")
    private val pShutter = Param("Velocidad")
    private val pEv = Param("EV")
    private val pFocus = Param("Enfoque")
    private val pNr = Param("Ruido")
    private val pEdge = Param("Nitidez")
    private val pTone = Param("Tono")
    private val pFormat = Param("Archivo")
    private val pAspect = Param("Proporción")
    private val pSharp = Param("Afilado")
    private val pDenoise = Param("Denoise")
    private val pStack = Param("Apilar")
    private val pMode = Param("Modo lente")
    private val pLab = Param("Laboratorio")
    private val pBurst = Param("Ráfaga")
    private val pTimer = Param("Temporiz.")
    private val pQuality = Param("JPEG")
    private val params = listOf(pIso, pShutter, pEv, pFocus, pAspect, pNr, pDenoise, pStack, pEdge, pSharp, pTone, pMode, pFormat, pBurst, pTimer, pQuality, pLab)
    private var selected: Param? = null

    private var isoValues = listOf(0)          // 0 = auto
    private var shutterValues = listOf(0L)     // 0 = auto
    private var evValues = listOf(0)
    private var evStops = listOf(0.0)
    private var focusValues = listOf(-1f)      // -1 = autoenfoque
    private var nrValues = listOf<Int>()
    private var edgeValues = listOf<Int>()
    private var toneValues = listOf(-1)        // -1 = la del teléfono
    private val burstValues = listOf(1, 4, 8)
    private val denoiseEps = listOf(0f, 16f, 49f, 121f, 256f)
    private val stackValues = listOf(1, 4, 8, 12)
    private val labOpts = listOf(
        LabOpt("Normal", null, 0, null),
        LabOpt("Normal 2x (comparar)", null, 0, 2f),
        LabOpt("Zoom en sensor 2x", QC + "EnableInsensorZoom", 1, 2f),
        LabOpt("Zoom en sensor 2x solo foto", QC + "EnableSnapshotOnlyInsensorZoom", 1, 2f),
        LabOpt("MFNR", QC + "enableMFNR", 1, null),
        LabOpt("Ideal RAW", QC + "EnableIdealRAW", 1, null),
        LabOpt("XCFA", QC + "EnableXCFAOptimization", 1, null),
        LabOpt("Modo sensor 0", QC + "SensorModesInConfig", 0, null),
        LabOpt("Modo sensor 1", QC + "SensorModesInConfig", 1, null),
        LabOpt("Modo sensor 2", QC + "SensorModesInConfig", 2, null),
        LabOpt("Modo sensor 3", QC + "SensorModesInConfig", 3, null),
        LabOpt("Modo sensor 4", QC + "SensorModesInConfig", 4, null),
        LabOpt("Modo sensor 5", QC + "SensorModesInConfig", 5, null)
    )
    @Volatile private var labType = ""
    private val sharpValues = listOf(0f, 0.5f, 1.0f, 1.6f, 2.4f)
    private val aspectValues = listOf(4f / 3f, 1f, 16f / 9f, 3f / 2f)
    private val timerValues = listOf(0, 2, 5, 10)
    private val qualityValues = listOf(100, 95, 90)

    // Lecturas en vivo
    @Volatile private var lastIso = 100
    @Volatile private var lastExp = 10_000_000L
    @Volatile private var autoIso = 100
    @Volatile private var autoExp = 10_000_000L
    @Volatile private var afText = ""
    @Volatile private var modeText = ""
    @Volatile private var message = ""
    @Volatile private var focusRegion: MeteringRectangle? = null
    private var frameCount = 0

    // Disparo
    private val rawImages = ArrayDeque<Image>()
    private val rawMetas = ArrayDeque<RawMeta>()
    private var shotBase = ""
    private var shotCount = 1
    @Volatile private var shotCrop = 0f
    @Volatile private var shotSharp = 0
    @Volatile private var shotDenoise = 0
    @Volatile private var shotStack = false
    private val stackJpegs = mutableListOf<ByteArray>()
    private var rawSum: IntArray? = null
    private var rawW = 0
    private var rawH = 0
    private var rawCount = 0
    private var stackRawResult: TotalCaptureResult? = null
    @Volatile private var focusText = ""
    private var lastFocusColor = Color.WHITE
    private var shotChars: CameraCharacteristics? = null
    private var shotPid: String? = null
    private var jpegIndex = 0
    private var rawIndex = 0
    @Volatile private var lastUri: Uri? = null
    @Volatile private var lastJpegUri: Uri? = null

    // ------------------------------------------------------------ ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        mgr = getSystemService(CAMERA_SERVICE) as CameraManager
        buildUi()

        setOptions(pFormat, listOf("RAW+JPEG", "JPEG", "RAW"))
        setOptions(pAspect, listOf("4:3", "1:1", "16:9", "3:2"))
        setOptions(pSharp, listOf("No", "Suave", "Medio", "Fuerte", "Máximo"))
        setOptions(pDenoise, listOf("No", "Suave", "Medio", "Fuerte", "Máximo"))
        setOptions(pStack, stackValues.map { if (it == 1) "No" else "$it fotos" })
        setOptions(pMode, listOf("Física", "Zoom"))
        setOptions(pLab, labOpts.map { it.label })
        setOptions(pBurst, burstValues.map { if (it == 1) "1 foto" else "$it fotos" })
        setOptions(pTimer, timerValues.map { if (it == 0) "No" else "$it s" })
        setOptions(pQuality, qualityValues.map { "$it" })

        try {
            findCameras()
        } catch (e: Exception) {
            setStatus("Error buscando cámaras: $e")
        }
        select(pIso)

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            cam { tryOpen() }
        } else {
            setStatus("Sin permiso de cámara")
        }
    }

    override fun onResume() {
        super.onResume()
        val t = HandlerThread("camara")
        t.start()
        bgThread = t
        bg = Handler(t.looper)
        cam { tryOpen() }
    }

    override fun onPause() {
        main.removeCallbacksAndMessages(null)
        shutterBtn.isEnabled = true
        shutterBtn.text = ""
        bg?.post {
            sessionGen++
            closeSession()
            device?.close()
            device = null
            opening = false
        }
        bgThread?.quitSafely()
        try {
            bgThread?.join(2000)
        } catch (_: InterruptedException) {
        }
        bgThread = null
        bg = null
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_CAMERA
        ) {
            if ((event?.repeatCount ?: 0) == 0) shoot()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun cam(block: () -> Unit) {
        bg?.post { block() }
    }

    // ------------------------------------------------------------ interfaz

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun smallButton(label: String): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.textSize = 12f
        b.setTextColor(Color.WHITE)
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = 0
        b.minimumHeight = 0
        b.setPadding(dp(10), dp(6), dp(10), dp(6))
        val bgShape = GradientDrawable()
        bgShape.cornerRadius = dp(14).toFloat()
        bgShape.setColor(Color.argb(210, 45, 45, 45))
        b.background = bgShape
        return b
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        val w = resources.displayMetrics.widthPixels
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        texture = TextureView(this)
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                cam { tryOpen() }
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        texture.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                tapFocus(e.x, e.y, v.width.toFloat(), v.height.toFloat())
            }
            true
        }
        val texParams = FrameLayout.LayoutParams(w, w * 4 / 3)
        texParams.topMargin = dp(64)
        root.addView(texture, texParams)

        mask = FrameMask(this)
        val maskParams = FrameLayout.LayoutParams(w, w * 4 / 3)
        maskParams.topMargin = dp(64)
        root.addView(mask, maskParams)

        flash = View(this)
        flash.setBackgroundColor(Color.BLACK)
        flash.alpha = 0f
        val flashParams = FrameLayout.LayoutParams(w, w * 4 / 3)
        flashParams.topMargin = dp(64)
        root.addView(flash, flashParams)

        status = TextView(this)
        status.setTextColor(Color.WHITE)
        status.textSize = 12f
        status.typeface = Typeface.MONOSPACE
        status.setPadding(dp(12), dp(28), dp(12), dp(6))
        status.setBackgroundColor(Color.argb(120, 0, 0, 0))
        status.text = "Abriendo cámara..."
        root.addView(status, FrameLayout.LayoutParams(mp, wc, Gravity.TOP))

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(Color.argb(170, 0, 0, 0))
        panel.setPadding(dp(8), dp(6), dp(8), dp(28))

        val chips = LinearLayout(this)
        chips.orientation = LinearLayout.HORIZONTAL
        for (p in params) {
            val b = smallButton(p.name)
            b.setOnClickListener { select(p) }
            p.chip = b
            val lp = LinearLayout.LayoutParams(wc, wc)
            lp.marginEnd = dp(6)
            chips.addView(b, lp)
        }
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.addView(chips)
        panel.addView(scroll, LinearLayout.LayoutParams(mp, wc))

        paramLabel = TextView(this)
        paramLabel.setTextColor(Color.YELLOW)
        paramLabel.textSize = 14f
        paramLabel.setPadding(dp(8), dp(8), dp(8), 0)
        panel.addView(paramLabel, LinearLayout.LayoutParams(mp, wc))

        seek = SeekBar(this)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val p = selected ?: return
                if (!fromUser) return
                p.index = progress.coerceIn(0, p.labels.size - 1)
                updateChip(p)
                onParamChanged(p)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        val seekLp = LinearLayout.LayoutParams(mp, wc)
        seekLp.topMargin = dp(4)
        seekLp.bottomMargin = dp(4)
        panel.addView(seek, seekLp)

        lensRow = LinearLayout(this)
        lensRow.orientation = LinearLayout.HORIZONTAL
        lensRow.gravity = Gravity.CENTER
        panel.addView(lensRow, LinearLayout.LayoutParams(mp, wc))

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER_VERTICAL
        val info = smallButton("Info lentes")
        info.setOnClickListener { startActivity(Intent(this, DiagnosticActivity::class.java)) }
        shutterBtn = Button(this)
        val ring = GradientDrawable()
        ring.shape = GradientDrawable.OVAL
        ring.setColor(Color.WHITE)
        ring.setStroke(dp(5), Color.GRAY)
        shutterBtn.background = ring
        shutterBtn.setTextColor(Color.BLACK)
        shutterBtn.textSize = 22f
        shutterBtn.setOnClickListener { shoot() }
        thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        val frame = GradientDrawable()
        frame.cornerRadius = dp(12).toFloat()
        frame.setColor(Color.argb(210, 45, 45, 45))
        frame.setStroke(dp(2), Color.WHITE)
        thumb.background = frame
        thumb.clipToOutline = true
        thumb.setPadding(dp(2), dp(2), dp(2), dp(2))
        thumb.setOnClickListener { openLast() }

        val left = FrameLayout(this)
        left.addView(thumb, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER_VERTICAL or Gravity.START))
        val right = FrameLayout(this)
        right.addView(info, FrameLayout.LayoutParams(wc, wc, Gravity.CENTER_VERTICAL or Gravity.END))
        bottom.addView(left, LinearLayout.LayoutParams(0, dp(80), 1f))
        bottom.addView(shutterBtn, LinearLayout.LayoutParams(dp(80), dp(80)))
        bottom.addView(right, LinearLayout.LayoutParams(0, dp(80), 1f))
        bottom.setPadding(dp(12), 0, dp(12), 0)
        val bottomLp = LinearLayout.LayoutParams(mp, wc)
        bottomLp.topMargin = dp(8)
        panel.addView(bottom, bottomLp)

        root.addView(panel, FrameLayout.LayoutParams(mp, wc, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun select(p: Param) {
        if (p === pFocus && focusRegion != null) {
            focusRegion = null
            clearFocusMark()
            cam { updatePreview() }
            toast("Autoenfoque continuo")
        }
        selected = p
        for (q in params) q.chip.setTextColor(if (q === p) Color.YELLOW else Color.WHITE)
        seek.max = (p.labels.size - 1).coerceAtLeast(0)
        seek.progress = p.index
        paramLabel.text = "${p.name}: ${p.labels[p.index]}"
    }

    private fun updateChip(p: Param) {
        p.chip.text = "${p.name}\n${p.labels[p.index]}"
        if (selected === p) {
            seek.max = (p.labels.size - 1).coerceAtLeast(0)
            seek.progress = p.index
            paramLabel.text = "${p.name}: ${p.labels[p.index]}"
        }
    }

    private fun setOptions(p: Param, labels: List<String>, default: Int = 0) {
        val old = p.labels.getOrNull(p.index)
        p.labels = labels
        val keep = labels.indexOf(old)
        p.index = if (keep >= 0) keep else default.coerceIn(0, labels.size - 1)
        updateChip(p)
    }

    private fun clearFocusMark() {
        mask.focusX = -1f
        mask.invalidate()
    }

    private fun onParamChanged(p: Param) {
        if (p === pFocus && p.index > 0) {
            focusRegion = null
            clearFocusMark()
        }
        if (p === pMode || p === pLab) {
            focusRegion = null
            clearFocusMark()
            cam {
                closeSession()
                startSession(firstPlan())
            }
            return
        }
        if (p === pAspect) {
            mask.ratio = aspectValues.getOrElse(p.index) { 4f / 3f }
            mask.invalidate()
            cam {
                closeSession()
                startSession(firstPlan())
            }
            return
        }
        if (p === pFormat || p === pBurst || p === pTimer || p === pSharp || p === pDenoise || p === pStack) return
        cam { updatePreview() }
    }

    private fun buildLensButtons() {
        lensRow.removeAllViews()
        lensButtons.clear()
        lenses.forEachIndexed { i, l ->
            val b = smallButton(l.label)
            b.textSize = 15f
            b.setOnClickListener { switchLens(i) }
            val lp = LinearLayout.LayoutParams(wc, wc)
            lp.setMargins(dp(8), dp(4), dp(8), dp(4))
            lensRow.addView(b, lp)
            lensButtons.add(b)
        }
        highlightLens()
    }

    private fun highlightLens() {
        lensButtons.forEachIndexed { i, b -> b.setTextColor(if (i == lensIndex) Color.YELLOW else Color.WHITE) }
    }

    private fun switchLens(i: Int) {
        if (i == lensIndex) return
        lensIndex = i
        focusRegion = null
        clearFocusMark()
        rebuildOptions()
        highlightLens()
        cam {
            closeSession()
            startSession(firstPlan())
        }
    }

    private fun toast(msg: String) {
        main.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun setStatus(msg: String) {
        message = msg
        refreshStatus()
    }

    private fun refreshStatus() {
        val lens = lenses.getOrNull(lensIndex)
        val manual = lens?.let { manualExposure(it) }
        val expo = if (manual != null) "Foto: ISO ${manual.first}  ${expLabel(manual.second)}"
        else "Auto: ISO $lastIso  ${expLabel(lastExp)}"
        val text = "${lens?.label ?: "-"}  $expo  $afText ($focusText)\n$modeText\n$message"
        main.post { status.text = text }
    }

    private fun expLabel(ns: Long): String =
        if (ns >= 500_000_000L) String.format(Locale.US, "%.1f s", ns / 1e9)
        else "1/${(1e9 / ns.coerceAtLeast(1)).roundToInt()}"

    private fun openLast() {
        val jpeg = lastJpegUri
        val u = jpeg ?: lastUri
        if (u == null) {
            toast("Aún no hay fotos")
            return
        }
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(u, if (jpeg != null) "image/jpeg" else "image/*")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
        } catch (e: Exception) {
            toast("No hay app para abrirla")
        }
    }

    // ------------------------------------------------------------ cámaras y opciones

    private fun eq35(c: CameraCharacteristics): Float {
        val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 0f
        val s = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 0f
        return (f * 43.27 / hypot(s.width.toDouble(), s.height.toDouble())).toFloat()
    }

    private fun sensorArea(c: CameraCharacteristics): Float {
        val s = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 0f
        return s.width * s.height
    }

    private fun zoomLabel(z: Float): String =
        if (z >= 1.95f) "${z.roundToInt()}x"
        else String.format(Locale.US, "%.1fx", z).replace(".0x", "x")

    private fun findCameras() {
        val backs = mgr.cameraIdList.filter {
            mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK
        }
        val logical = backs.firstOrNull { id ->
            mgr.getCameraCharacteristics(id).get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true
        } ?: backs.firstOrNull() ?: run {
            setStatus("No hay cámara trasera")
            return
        }
        logicalId = logical
        val lc = mgr.getCameraCharacteristics(logical)
        logicalChars = lc

        val phys = lc.physicalCameraIds.mapNotNull { pid ->
            try {
                Pair(pid, mgr.getCameraCharacteristics(pid))
            } catch (e: Exception) {
                null
            }
        }
        lenses.clear()
        if (phys.isEmpty()) {
            lenses.add(Lens("1x", null, lc, 1f))
        } else {
            val mainLens = phys.maxByOrNull { sensorArea(it.second) }!!
            val mainEq = eq35(mainLens.second).takeIf { it > 0f } ?: 1f
            for ((pid, c) in phys.sortedBy { eq35(it.second) }) {
                val z = eq35(c) / mainEq
                lenses.add(Lens(zoomLabel(z), pid, c, z))
            }
            lensIndex = lenses.indexOfFirst { abs(it.zoom - 1f) < 0.05f }.coerceAtLeast(0)
        }
        buildLensButtons()
        rebuildOptions()
    }

    /** Recalcula las opciones que dependen de la lente (rangos de ISO, velocidad, etc.). */
    private fun rebuildOptions() {
        val c = lenses.getOrNull(lensIndex)?.chars ?: return

        val isoR = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val iso = mutableListOf(0)
        if (isoR != null) {
            iso.add(isoR.lower)
            listOf(25, 50, 100, 200, 400, 800, 1600, 3200)
                .filter { it > isoR.lower && it <= isoR.upper }
                .forEach { iso.add(it) }
        }
        isoValues = iso
        setOptions(pIso, iso.map { if (it == 0) "Auto" else "$it" })

        val expR = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val speeds = mutableListOf(Pair("Auto", 0L))
        listOf(8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2).forEach { d ->
            val ns = 1_000_000_000L / d
            if (expR == null || (ns >= expR.lower && ns <= expR.upper)) speeds.add(Pair("1/$d", ns))
        }
        shutterValues = speeds.map { it.second }
        setOptions(pShutter, speeds.map { it.first })

        val step = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val evR = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val evs = mutableListOf<Pair<String, Int>>()
        if (step != null && evR != null && step.toDouble() > 0.0) {
            for (i in -6..6) {
                val ev = i / 3.0
                val s = (ev / step.toDouble()).roundToInt()
                if (s >= evR.lower && s <= evR.upper && evs.none { it.second == s }) {
                    evs.add(Pair(String.format(Locale.US, "%+.1f", ev), s))
                }
            }
        }
        if (evs.isEmpty()) evs.add(Pair("0", 0))
        evValues = evs.map { it.second }
        evStops = evs.map { it.second * (step?.toDouble() ?: 0.0) }
        setOptions(pEv, evs.map { it.first }, evs.indexOfFirst { it.second == 0 }.coerceAtLeast(0))

        val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val focus = mutableListOf(-1f)
        val focusLabels = mutableListOf("AF (toca el visor)")
        val calibrated = (c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
            ?: CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED) !=
            CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED
        if (minFocus > 0f) {
            for (i in 0..20) {
                val d = minFocus * (20 - i) / 20f
                focus.add(d)
                focusLabels.add(
                    if (!calibrated) "MF ${i + 1}/21 (${if (i == 0) "cerca" else if (i == 20) "lejos" else "·"})"
                    else if (d <= 0f) "∞" else "${(100f / d).roundToInt()} cm"
                )
            }
        }
        focusValues = focus
        setOptions(pFocus, focusLabels)

        val nrAvail = c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toList() ?: emptyList()
        val nr = listOf(
            Pair("Apagada", CameraMetadata.NOISE_REDUCTION_MODE_OFF),
            Pair("Mínima", CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL),
            Pair("Rápida", CameraMetadata.NOISE_REDUCTION_MODE_FAST),
            Pair("Alta", CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        ).filter { it.second in nrAvail }
        nrValues = nr.map { it.second }
        setOptions(pNr, if (nr.isEmpty()) listOf("—") else nr.map { it.first })

        val edgeAvail = c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toList() ?: emptyList()
        val edge = listOf(
            Pair("Apagada", CameraMetadata.EDGE_MODE_OFF),
            Pair("Normal", CameraMetadata.EDGE_MODE_FAST),
            Pair("Alta", CameraMetadata.EDGE_MODE_HIGH_QUALITY)
        ).filter { it.second in edgeAvail }
        edgeValues = edge.map { it.second }
        setOptions(pEdge, if (edge.isEmpty()) listOf("—") else edge.map { it.first })

        val toneAvail = c.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.toList() ?: emptyList()
        val tone = mutableListOf(Pair("Teléfono", -1))
        listOf(
            Pair("Alta cal.", CameraMetadata.TONEMAP_MODE_HIGH_QUALITY),
            Pair("sRGB", CameraMetadata.TONEMAP_MODE_PRESET_CURVE),
            Pair("Plano γ2.2", CameraMetadata.TONEMAP_MODE_GAMMA_VALUE)
        ).filter { it.second in toneAvail }.forEach { tone.add(it) }
        toneValues = tone.map { it.second }
        setOptions(pTone, tone.map { it.first })
    }

    // ------------------------------------------------------------ apertura y sesión

    @SuppressLint("MissingPermission")
    private fun tryOpen() {
        if (device != null || opening) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        if (!texture.isAvailable) return
        val id = logicalId ?: return
        val h = bg ?: return
        opening = true
        try {
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    opening = false
                    device = d
                    startSession(firstPlan())
                }
                override fun onDisconnected(d: CameraDevice) {
                    opening = false
                    d.close()
                    if (device === d) device = null
                    setStatus("Cámara desconectada")
                }
                override fun onError(d: CameraDevice, error: Int) {
                    opening = false
                    d.close()
                    if (device === d) device = null
                    setStatus("Error de cámara $error")
                }
            }, h)
        } catch (e: Exception) {
            opening = false
            setStatus("No se pudo abrir la cámara: $e")
        }
    }

    private fun closeSession() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        rawImages.forEach { it.close() }
        rawImages.clear()
        rawMetas.clear()
        jpegReader?.close()
        jpegReader = null
        rawReader?.close()
        rawReader = null
        previewSurface?.release()
        previewSurface = null
    }

    private fun biggest(sizes: Array<Size>?): Size? = sizes?.maxByOrNull { it.width.toLong() * it.height }

    private fun choosePreview(sizes: Array<Size>?, ref: Size): Size {
        val all = sizes?.toList() ?: return Size(1440, 1080)
        val aspect = ref.width.toFloat() / ref.height
        val good = all.filter { abs(it.width.toFloat() / it.height - aspect) < 0.02f && it.width <= 1920 }
        return good.maxByOrNull { it.width * it.height }
            ?: all.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height }
            ?: all.first()
    }

    /**
     * Intentos, de mejor a peor:
     * 0 lente física con RAW, 1 lente física sin RAW, 2 zoom lógico con RAW, 3 zoom lógico sin RAW.
     */
    private fun lab(): LabOpt = labOpts.getOrElse(pLab.index) { labOpts[0] }

    private fun firstPlan(): Int = if (pMode.index == 0 && pLab.index == 0) 0 else 2

    /** Escribe un ajuste interno probando tipos (entero, byte, lista). Devuelve el tipo aceptado. */
    private fun setVendor(b: CaptureRequest.Builder, name: String, value: Int): String {
        try {
            b.set(CaptureRequest.Key(name, Int::class.javaObjectType), value)
            return "int"
        } catch (_: Throwable) {
        }
        try {
            b.set(CaptureRequest.Key(name, Byte::class.javaObjectType), value.toByte())
            return "byte"
        } catch (_: Throwable) {
        }
        try {
            b.set(CaptureRequest.Key(name, IntArray::class.java), intArrayOf(value))
            return "int[]"
        } catch (_: Throwable) {
        }
        return "rechazado"
    }

    private fun startSession(plan: Int) {
        val dev = device ?: return
        val lens = lenses.getOrNull(lensIndex) ?: return
        val st = texture.surfaceTexture ?: return
        if (plan > 3) {
            setStatus("No se pudo preparar la lente ${lens.label}")
            return
        }
        val pid = if (plan < 2) lens.physicalId else null
        if (plan < 2 && pid == null) {
            startSession(2)
            return
        }
        val chars = if (pid != null) lens.chars else logicalChars ?: return
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        if (map == null) {
            startSession(plan + 1)
            return
        }
        val withRaw = plan % 2 == 0
        val rawSize = if (withRaw) biggest(map.getOutputSizes(ImageFormat.RAW_SENSOR)) else null
        val allJpeg = map.getOutputSizes(ImageFormat.JPEG)
        val fullJpeg = biggest(allJpeg)
        val want = aspectValues.getOrElse(pAspect.index) { 4f / 3f }
        val aspectJpeg = biggest(allJpeg?.filter { abs(it.width.toFloat() / it.height - want) < 0.02f }?.toTypedArray())
        val jpegSize = aspectJpeg ?: fullJpeg
        if ((withRaw && rawSize == null) || jpegSize == null || fullJpeg == null) {
            startSession(plan + 1)
            return
        }
        val prevSize = choosePreview(map.getOutputSizes(SurfaceTexture::class.java), fullJpeg)

        closeSession()
        val gen = ++sessionGen
        st.setDefaultBufferSize(prevSize.width, prevSize.height)
        val ps = Surface(st)
        previewSurface = ps
        val jr = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 10)
        jr.setOnImageAvailableListener({ r -> onJpeg(r) }, bg)
        jpegReader = jr
        var rr: ImageReader? = null
        if (rawSize != null) {
            val r = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 10)
            r.setOnImageAvailableListener({ reader -> onRaw(reader) }, bg)
            rr = r
        }
        rawReader = rr

        val surfaces = mutableListOf(ps, jr.surface)
        if (rr != null) surfaces.add(rr.surface)
        val outs = surfaces.map { s ->
            val oc = OutputConfiguration(s)
            if (pid != null) oc.setPhysicalCameraId(pid)
            oc
        }
        val labNow = lab()
        val effZoom = labNow.zoom ?: lens.zoom
        val label = (if (pid != null) "lente física $pid" else String.format(Locale.US, "zoom %.1f", effZoom)) +
            (if (rr != null) " · RAW ${rawSize?.width}x${rawSize?.height}" else " · sin RAW") +
            " · JPEG ${jpegSize.width}x${jpegSize.height}" +
            (if (aspectJpeg == null) " (recorte)" else "")

        val cb = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != sessionGen) {
                    s.close()
                    return
                }
                session = s
                physicalMode = pid != null
                jpegNativeAspect = aspectJpeg != null
                modeText = label + labText
                message = ""
                updatePreview()
            }
            override fun onConfigureFailed(s: CameraCaptureSession) {
                if (gen != sessionGen) return
                startSession(plan + 1)
            }
        }
        val cfg = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outs, camExecutor, cb)
        val labKey = labNow.key
        labType = ""
        if (labKey != null && pid == null) {
            try {
                val sp = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                labType = setVendor(sp, labKey, labNow.value)
                cfg.sessionParameters = sp.build()
            } catch (e: Throwable) {
                labType = "error ${e.javaClass.simpleName}"
            }
        }
        val labText = if (pLab.index > 0) "\nLAB: ${labNow.label}" + (if (labKey != null) " [$labType]" else "") else ""
        if (plan < 3) {
            try {
                if (!dev.isSessionConfigurationSupported(cfg)) {
                    startSession(plan + 1)
                    return
                }
            } catch (_: Exception) {
            }
        }
        try {
            dev.createCaptureSession(cfg)
        } catch (e: Exception) {
            startSession(plan + 1)
        }
    }

    // ------------------------------------------------------------ peticiones

    private fun currentPid(): String? = if (physicalMode) lenses.getOrNull(lensIndex)?.physicalId else null

    private fun <T> setKey(b: CaptureRequest.Builder, key: CaptureRequest.Key<T>, value: T, pid: String?) {
        b.set(key, value)
        if (pid != null) {
            try {
                b.setPhysicalCameraKey(key, value, pid)
            } catch (_: Exception) {
            }
        }
    }

    private fun newBuilder(template: Int): CaptureRequest.Builder? {
        val dev = device ?: return null
        val lens = lenses.getOrNull(lensIndex) ?: return null
        val pid = currentPid()
        val b = if (pid != null) {
            try {
                dev.createCaptureRequest(template, setOf(pid))
            } catch (e: Exception) {
                dev.createCaptureRequest(template)
            }
        } else {
            dev.createCaptureRequest(template)
        }
        applySettings(b, lens, pid, template == CameraDevice.TEMPLATE_STILL_CAPTURE)
        return b
    }

    private fun isAutoExposure(): Boolean =
        isoValues.getOrElse(pIso.index) { 0 } == 0 && shutterValues.getOrElse(pShutter.index) { 0L } == 0L

    /**
     * Valores de la foto cuando hay algo manual. Si solo uno es manual, el otro se calcula
     * para mantener el brillo del automático, corregido por el EV.
     * null = todo automático.
     */
    private fun manualExposure(lens: Lens): Pair<Int, Long>? {
        val iso = isoValues.getOrElse(pIso.index) { 0 }
        val exp = shutterValues.getOrElse(pShutter.index) { 0L }
        if (iso == 0 && exp == 0L) return null
        val ev = Math.pow(2.0, evStops.getOrElse(pEv.index) { 0.0 })
        var i: Int
        var t: Long
        if (iso != 0 && exp != 0L) {
            i = iso
            t = exp
        } else if (iso != 0) {
            i = iso
            t = (autoExp.toDouble() * autoIso / iso * ev).toLong()
        } else {
            t = exp
            i = (autoIso.toDouble() * autoExp / exp * ev).roundToInt()
        }
        val isoR = lens.chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expR = lens.chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        if (isoR != null) i = i.coerceIn(isoR.lower, isoR.upper)
        if (expR != null) t = t.coerceIn(expR.lower, expR.upper)
        return Pair(i, t)
    }

    private fun applySettings(b: CaptureRequest.Builder, lens: Lens, pid: String?, still: Boolean) {
        setKey(b, CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO, pid)
        setKey(b, CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO, pid)

        if (pid == null) {
            var z = lab().zoom ?: lens.zoom
            val range = logicalChars?.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) z = z.coerceIn(range.lower, range.upper)
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, z)
        }

        val lk = lab().key
        if (lk != null && pid == null) setVendor(b, lk, lab().value)

        // Enfoque
        val focus = focusValues.getOrElse(pFocus.index) { -1f }
        val region = focusRegion
        if (focus >= 0f) {
            setKey(b, CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF, pid)
            setKey(b, CaptureRequest.LENS_FOCUS_DISTANCE, focus, pid)
        } else if (region != null) {
            setKey(b, CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO, pid)
            setKey(b, CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region), pid)
        } else {
            setKey(b, CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE, pid)
        }

        // Exposición
        val manual = manualExposure(lens)
        if (manual == null) {
            setKey(b, CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON, pid)
            setKey(b, CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evValues.getOrElse(pEv.index) { 0 }, pid)
        } else {
            var i = manual.first
            var t = manual.second
            // En el visor no se pasa de 1/20 s para que vaya fluido: se compensa subiendo el ISO
            // solo en la vista previa. La foto usa los valores reales.
            val previewMax = 50_000_000L
            if (!still && t > previewMax) {
                val isoR = lens.chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                i = (i.toDouble() * t / previewMax).roundToInt()
                if (isoR != null) i = i.coerceIn(isoR.lower, isoR.upper)
                t = previewMax
            }
            setKey(b, CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF, pid)
            setKey(b, CaptureRequest.SENSOR_SENSITIVITY, i, pid)
            setKey(b, CaptureRequest.SENSOR_EXPOSURE_TIME, t, pid)
        }

        // Procesado
        nrValues.getOrNull(pNr.index)?.let { setKey(b, CaptureRequest.NOISE_REDUCTION_MODE, it, pid) }
        edgeValues.getOrNull(pEdge.index)?.let { setKey(b, CaptureRequest.EDGE_MODE, it, pid) }
        when (val tone = toneValues.getOrElse(pTone.index) { -1 }) {
            -1 -> {}
            CameraMetadata.TONEMAP_MODE_GAMMA_VALUE -> {
                setKey(b, CaptureRequest.TONEMAP_MODE, tone, pid)
                setKey(b, CaptureRequest.TONEMAP_GAMMA, 2.2f, pid)
            }
            CameraMetadata.TONEMAP_MODE_PRESET_CURVE -> {
                setKey(b, CaptureRequest.TONEMAP_MODE, tone, pid)
                setKey(b, CaptureRequest.TONEMAP_PRESET_CURVE, CameraMetadata.TONEMAP_PRESET_CURVE_SRGB, pid)
            }
            else -> setKey(b, CaptureRequest.TONEMAP_MODE, tone, pid)
        }

        val q = qualityValues.getOrElse(pQuality.index) { 100 }
        setKey(b, CaptureRequest.JPEG_QUALITY, q.toByte(), pid)
        val orient = lens.chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        setKey(b, CaptureRequest.JPEG_ORIENTATION, orient, pid)
    }

    private fun updatePreview() {
        val s = session ?: return
        val ps = previewSurface ?: return
        try {
            val b = newBuilder(CameraDevice.TEMPLATE_PREVIEW) ?: return
            b.addTarget(ps)
            s.setRepeatingRequest(b.build(), previewCallback, bg)
        } catch (e: Exception) {
            setStatus("Error en el visor: $e")
        }
    }

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, res: TotalCaptureResult) {
            val pid = currentPid()
            val phys: CaptureResult? = if (pid != null) res.physicalCameraResults[pid] else null
            (phys?.get(CaptureResult.SENSOR_SENSITIVITY) ?: res.get(CaptureResult.SENSOR_SENSITIVITY))?.let { lastIso = it }
            (phys?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: res.get(CaptureResult.SENSOR_EXPOSURE_TIME))?.let { lastExp = it }
            if (isAutoExposure()) {
                autoIso = lastIso
                autoExp = lastExp
            }
            val manualFocus = focusValues.getOrElse(pFocus.index) { -1f } >= 0f
            val afState = phys?.get(CaptureResult.CONTROL_AF_STATE) ?: res.get(CaptureResult.CONTROL_AF_STATE)
            val dist = phys?.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: res.get(CaptureResult.LENS_FOCUS_DISTANCE)
            focusText = if (dist == null) "foco ?" else if (dist <= 0.01f) "foco ∞" else "foco ${(100f / dist).roundToInt()} cm"
            if (focusRegion != null) {
                val col = when (afState) {
                    CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED,
                    CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED -> Color.GREEN
                    CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
                    CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> Color.RED
                    else -> Color.WHITE
                }
                if (col != lastFocusColor) {
                    lastFocusColor = col
                    main.post {
                        mask.focusColor = col
                        mask.invalidate()
                    }
                }
            }
            afText = when (afState) {
                CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED,
                CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED -> if (focusRegion != null) "AF fijado ✓" else "AF ✓"
                CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
                CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "AF ✗"
                CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN,
                CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN -> "AF…"
                else -> if (manualFocus) "MF" else "AF"
            }
            frameCount++
            if (frameCount % 10 == 0) refreshStatus()
        }
    }

    // ------------------------------------------------------------ enfoque por toque

    private fun tapFocus(x: Float, y: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val lens = lenses.getOrNull(lensIndex) ?: return
        val c = (if (physicalMode) lens.chars else logicalChars) ?: return
        val a = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val nx = (x / w).coerceIn(0f, 1f)
        val ny = (y / h).coerceIn(0f, 1f)
        val (sx, sy) = when (c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) {
            90 -> Pair(ny, 1f - nx)
            270 -> Pair(1f - ny, nx)
            180 -> Pair(1f - nx, 1f - ny)
            else -> Pair(nx, ny)
        }
        val cx = (sx * a.width()).toInt()
        val cy = (sy * a.height()).toInt()
        val half = a.width() / 16
        val rect = Rect(
            (cx - half).coerceAtLeast(0),
            (cy - half).coerceAtLeast(0),
            (cx + half).coerceAtMost(a.width() - 1),
            (cy + half).coerceAtMost(a.height() - 1)
        )
        focusRegion = MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 1)
        lastFocusColor = Color.WHITE
        mask.focusX = x
        mask.focusY = y
        mask.focusColor = Color.WHITE
        mask.invalidate()
        if (pFocus.index != 0) {
            pFocus.index = 0
            updateChip(pFocus)
        }
        toast("Enfocando aquí (pulsa \"Enfoque\" para volver a AF continuo)")
        cam {
            updatePreview()
            triggerAf()
        }
    }

    private fun triggerAf() {
        val s = session ?: return
        val ps = previewSurface ?: return
        try {
            val b = newBuilder(CameraDevice.TEMPLATE_PREVIEW) ?: return
            b.addTarget(ps)
            setKey(b, CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START, currentPid())
            s.capture(b.build(), null, bg)
        } catch (e: Exception) {
            setStatus("Error al enfocar: $e")
        }
    }

    // ------------------------------------------------------------ disparo

    private fun shoot() {
        if (!shutterBtn.isEnabled) return
        val t = timerValues.getOrElse(pTimer.index) { 0 }
        if (t > 0) {
            shutterBtn.isEnabled = false
            countdown(t)
        } else {
            cam { capture() }
        }
    }

    private fun countdown(sec: Int) {
        if (sec <= 0) {
            shutterBtn.text = ""
            shutterBtn.isEnabled = true
            cam { capture() }
            return
        }
        shutterBtn.text = "$sec"
        main.postDelayed({ countdown(sec - 1) }, 1000)
    }

    private fun capture() {
        val s = session ?: return
        val jr = jpegReader ?: return
        val rr = rawReader
        val lens = lenses.getOrNull(lensIndex) ?: return
        val fmt = pFormat.index
        val wantRaw = fmt != 1 && rr != null
        val wantJpeg = fmt != 2 || !wantRaw
        val stack = stackValues.getOrElse(pStack.index) { 1 }
        val n = if (stack > 1) stack else burstValues.getOrElse(pBurst.index) { 1 }
        shotStack = stack > 1
        shotDenoise = pDenoise.index
        stackJpegs.clear()
        rawSum = null
        rawCount = 0
        stackRawResult = null

        shotBase = "CT_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        shotCount = n
        shotCrop = if (jpegNativeAspect) 0f else aspectValues.getOrElse(pAspect.index) { 0f }
        shotSharp = pSharp.index
        shotChars = if (physicalMode) lens.chars else logicalChars
        shotPid = currentPid()
        jpegIndex = 0
        rawIndex = 0
        try {
            val reqs = (0 until n).map {
                val b = newBuilder(CameraDevice.TEMPLATE_STILL_CAPTURE)!!
                if (wantJpeg) b.addTarget(jr.surface)
                if (wantRaw) b.addTarget(rr!!.surface)
                b.setTag(if (wantRaw) "raw" else "jpeg")
                b.build()
            }
            s.captureBurst(reqs, stillCallback, bg)
            main.post { shutterFeedback() }
            setStatus(if (shotStack) "Apilando $n fotos: no muevas el móvil…" else "Disparando $n…")
        } catch (e: Exception) {
            setStatus("Error al disparar: $e")
        }
    }

    private val stillCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, res: TotalCaptureResult) {
            if (r.tag == "raw" && shotStack) {
                if (stackRawResult == null) stackRawResult = res
                tryFinishRawStack()
                return
            }
            if (r.tag == "raw") {
                val c = shotChars ?: return
                rawMetas.addLast(RawMeta(res, c, shotPid, nextName("dng", rawIndex++)))
                pairRaw()
            }
        }
        override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
            setStatus("Fallo de captura (motivo ${f.reason})")
        }
    }

    private fun shutterFeedback() {
        shutterBtn.animate().cancel()
        shutterBtn.scaleX = 1f
        shutterBtn.scaleY = 1f
        shutterBtn.animate().scaleX(0.78f).scaleY(0.78f).setDuration(80).withEndAction {
            shutterBtn.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }.start()

        flash.animate().cancel()
        flash.alpha = 0.85f
        flash.animate().alpha(0f).setDuration(220).start()

        try {
            @Suppress("DEPRECATION")
            val vib = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            vib?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }

    private fun showThumb(uri: Uri) {
        try {
            val bmp = contentResolver.loadThumbnail(uri, Size(240, 240), null)
            main.post {
                thumb.setImageBitmap(bmp)
                thumb.scaleX = 0.6f
                thumb.scaleY = 0.6f
                thumb.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
            }
        } catch (_: Exception) {
        }
    }

    private fun nextName(ext: String, i: Int): String =
        if (shotCount <= 1 || shotStack) "$shotBase.$ext" else "${shotBase}_${i + 1}.$ext"

    private fun onJpeg(r: ImageReader) {
        val img = try {
            r.acquireNextImage()
        } catch (e: Exception) {
            null
        } ?: return
        val crop = shotCrop
        val sharp = shotSharp
        val dn = shotDenoise
        val q = qualityValues.getOrElse(pQuality.index) { 100 }
        if (shotStack) {
            try {
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                stackJpegs.add(bytes)
            } catch (_: Exception) {
            } finally {
                img.close()
            }
            if (stackJpegs.size >= shotCount) {
                val list = stackJpegs.toList()
                stackJpegs.clear()
                val name = nextName("jpg", 0)
                saver.execute { saveStackedJpeg(list, name, crop, sharp, dn, q) }
            }
            return
        }
        val name = nextName("jpg", jpegIndex++)
        saver.execute { saveJpeg(img, name, crop, sharp, dn, q) }
    }

    private fun onRaw(r: ImageReader) {
        val img = try {
            r.acquireNextImage()
        } catch (e: Exception) {
            null
        } ?: return
        if (shotStack) {
            try {
                accumulateRaw(img)
                rawCount++
            } catch (e: Exception) {
                setStatus("Error apilando RAW: $e")
            } finally {
                img.close()
            }
            tryFinishRawStack()
            return
        }
        rawImages.addLast(img)
        pairRaw()
    }

    private fun pairRaw() {
        while (rawImages.isNotEmpty() && rawMetas.isNotEmpty()) {
            val img = rawImages.removeFirst()
            val meta = rawMetas.removeFirst()
            saver.execute { saveDng(img, meta) }
        }
    }

    // ------------------------------------------------------------ guardar

    private fun writeMedia(name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/CamaraTaller")
        values.put(MediaStore.MediaColumns.IS_PENDING, 1)
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("la galería no aceptó el archivo")
        val out = contentResolver.openOutputStream(uri) ?: throw IllegalStateException("no se pudo escribir")
        out.use { write(it) }
        val done = ContentValues()
        done.put(MediaStore.MediaColumns.IS_PENDING, 0)
        contentResolver.update(uri, done, null, null)
        return uri
    }

    /** Afilado por software (máscara de enfoque sobre la luminancia, radio 1 px). */
    private fun unsharp(bmp: Bitmap, amount: Float) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val lum = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            lum[i] = (((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 150 + (c and 255) * 29) shr 8
        }
        val tmp = IntArray(w * h)
        for (row in 0 until h) {
            val o = row * w
            for (x in 0 until w) {
                val l = if (x > 0) lum[o + x - 1] else lum[o + x]
                val r = if (x < w - 1) lum[o + x + 1] else lum[o + x]
                tmp[o + x] = l + lum[o + x] + r
            }
        }
        val a = (amount * 256).toInt()
        val alpha = 0xFF000000.toInt()
        for (row in 0 until h) {
            val up = if (row > 0) (row - 1) * w else row * w
            val dn = if (row < h - 1) (row + 1) * w else row * w
            val o = row * w
            for (x in 0 until w) {
                val i = o + x
                val blur = (tmp[up + x] + tmp[i] + tmp[dn + x]) / 9
                val d = lum[i] - blur
                if (d > 2 || d < -2) {
                    val add = (d * a) shr 8
                    val c = px[i]
                    val rr = (((c shr 16) and 255) + add).coerceIn(0, 255)
                    val gg = (((c shr 8) and 255) + add).coerceIn(0, 255)
                    val bb = ((c and 255) + add).coerceIn(0, 255)
                    px[i] = alpha or (rr shl 16) or (gg shl 8) or bb
                }
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    // ---------------- apilado RAW

    private fun accumulateRaw(img: Image) {
        val w = img.width
        val h = img.height
        val plane = img.planes[0]
        val sb = plane.buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val rowShorts = plane.rowStride / 2
        val sum: IntArray = rawSum?.takeIf { rawW == w && rawH == h }
            ?: IntArray(w * h).also {
                rawSum = it
                rawW = w
                rawH = h
            }
        for (y in 0 until h) {
            val base = y * rowShorts
            val o = y * w
            for (x in 0 until w) sum[o + x] += sb.get(base + x).toInt() and 0xFFFF
        }
    }

    private fun tryFinishRawStack() {
        if (!shotStack) return
        val res = stackRawResult ?: return
        val sum = rawSum ?: return
        if (rawCount < shotCount) return
        val chars = shotChars ?: return
        val pid = shotPid
        val n = rawCount
        val w = rawW
        val h = rawH
        val name = nextName("dng", 0)
        rawSum = null
        stackRawResult = null
        rawCount = 0
        saver.execute { saveStackedDng(sum, n, w, h, res, chars, pid, name) }
    }

    private fun saveStackedDng(
        sum: IntArray, n: Int, w: Int, h: Int,
        res: TotalCaptureResult, chars: CameraCharacteristics, pid: String?, name: String
    ) {
        try {
            val buf = ByteBuffer.allocateDirect(w * h * 2).order(ByteOrder.nativeOrder())
            val sb = buf.asShortBuffer()
            val half = n / 2
            for (i in 0 until w * h) sb.put(i, ((sum[i] + half) / n).toShort())
            val phys: CaptureResult? = if (pid != null) res.physicalCameraResults[pid] else null
            val creator = try {
                DngCreator(chars, phys ?: res)
            } catch (e: Exception) {
                DngCreator(chars, res)
            }
            creator.setOrientation(exifOrientation(chars))
            val uri = writeMedia(name, "image/x-adobe-dng") { creator.writeByteBuffer(it, Size(w, h), buf, 0L) }
            creator.close()
            lastUri = uri
            if (lastJpegUri == null || pFormat.index == 2) showThumb(uri)
            setStatus("Guardado: $name ($n RAW apilados)")
        } catch (e: Exception) {
            setStatus("Error guardando DNG apilado: $e")
        }
    }

    // ---------------- denoise (guided filter, conserva bordes)

    /** Media en caja de radio r, con bordes recortados. */
    private fun box(src: FloatArray, dst: FloatArray, tmp: FloatArray, w: Int, h: Int, r: Int) {
        for (y in 0 until h) {
            val o = y * w
            var s = 0.0
            for (x in 0..min(r, w - 1)) s += src[o + x]
            for (x in 0 until w) {
                val cnt = min(x + r, w - 1) - max(x - r, 0) + 1
                tmp[o + x] = (s / cnt).toFloat()
                val add = x + r + 1
                if (add < w) s += src[o + add]
                val rem = x - r
                if (rem >= 0) s -= src[o + rem]
            }
        }
        for (x in 0 until w) {
            var s = 0.0
            for (y in 0..min(r, h - 1)) s += tmp[y * w + x]
            for (y in 0 until h) {
                val cnt = min(y + r, h - 1) - max(y - r, 0) + 1
                dst[y * w + x] = (s / cnt).toFloat()
                val add = y + r + 1
                if (add < h) s += tmp[add * w + x]
                val rem = y - r
                if (rem >= 0) s -= tmp[rem * w + x]
            }
        }
    }

    private fun guided(p: FloatArray, w: Int, h: Int, r: Int, eps: Float) {
        val n = w * h
        val mean = FloatArray(n)
        val sq = FloatArray(n)
        val tmp = FloatArray(n)
        val pp = FloatArray(n)
        for (i in 0 until n) pp[i] = p[i] * p[i]
        box(p, mean, tmp, w, h, r)
        box(pp, sq, tmp, w, h, r)
        for (i in 0 until n) {
            val m = mean[i]
            val v = (sq[i] - m * m).coerceAtLeast(0f)
            val a = v / (v + eps)
            pp[i] = a
            sq[i] = m - a * m
        }
        box(pp, mean, tmp, w, h, r)
        box(sq, pp, tmp, w, h, r)
        for (i in 0 until n) p[i] = mean[i] * p[i] + pp[i]
    }

    /** Denoise por franjas: luminancia suave (radio 2), color fuerte (radio 5). */
    private fun denoise(bmp: Bitmap, level: Int) {
        val epsY = denoiseEps.getOrElse(level) { 0f }
        if (epsY <= 0f) return
        val epsC = epsY * 4f
        val rY = 2
        val rC = 5
        val w = bmp.width
        val h = bmp.height
        val margin = 2 * rC + 2
        val stripH = 256
        var y0 = 0
        while (y0 < h) {
            val y1 = min(h, y0 + stripH)
            val a0 = max(0, y0 - margin)
            val a1 = min(h, y1 + margin)
            val sh = a1 - a0
            val n = w * sh
            val px = IntArray(n)
            bmp.getPixels(px, 0, w, 0, a0, w, sh)
            val yy = FloatArray(n)
            val cb = FloatArray(n)
            val cr = FloatArray(n)
            for (i in 0 until n) {
                val c = px[i]
                val r = ((c shr 16) and 255).toFloat()
                val g = ((c shr 8) and 255).toFloat()
                val b = (c and 255).toFloat()
                val l = 0.299f * r + 0.587f * g + 0.114f * b
                yy[i] = l
                cb[i] = b - l
                cr[i] = r - l
            }
            guided(yy, w, sh, rY, epsY)
            guided(cb, w, sh, rC, epsC)
            guided(cr, w, sh, rC, epsC)
            val alpha = 0xFF000000.toInt()
            val from = (y0 - a0) * w
            val to = (y1 - a0) * w
            for (i in from until to) {
                val l = yy[i]
                val r = l + cr[i]
                val b = l + cb[i]
                val g = (l - 0.299f * r - 0.114f * b) / 0.587f
                val ri = r.roundToInt().coerceIn(0, 255)
                val gi = g.roundToInt().coerceIn(0, 255)
                val bi = b.roundToInt().coerceIn(0, 255)
                px[i] = alpha or (ri shl 16) or (gi shl 8) or bi
            }
            bmp.setPixels(px, from, w, 0, y0, w, y1 - y0)
            y0 = y1
        }
    }

    // ---------------- cadena de procesado del JPEG

    private fun exifOf(src: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(src))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun mutable(b: Bitmap): Bitmap {
        if (b.isMutable) return b
        val m = b.copy(Bitmap.Config.ARGB_8888, true)
        b.recycle()
        return m
    }

    /** Girar, recortar proporción, denoise y afilado. Re-comprime el JPEG. */
    private fun processBitmap(input: Bitmap, orient: Int, ratio: Float, sharp: Int, dn: Int, quality: Int): ByteArray {
        var bmp = input
        val deg = when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        if (deg != 0) {
            val m = Matrix()
            m.postRotate(deg.toFloat())
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        if (ratio > 0f && abs(ratio - 4f / 3f) > 0.01f) {
            val w = bmp.width
            val h = bmp.height
            val long = max(w, h)
            val short = min(w, h)
            val cw: Int
            val ch: Int
            if (ratio <= 1.001f) {
                cw = short
                ch = short
            } else {
                val newShort = (long / ratio).roundToInt().coerceAtMost(short)
                if (w >= h) {
                    cw = w
                    ch = newShort
                } else {
                    cw = newShort
                    ch = h
                }
            }
            val cropped = Bitmap.createBitmap(bmp, (w - cw) / 2, (h - ch) / 2, cw, ch)
            if (cropped !== bmp) bmp.recycle()
            bmp = cropped
        }
        if (dn > 0) {
            bmp = mutable(bmp)
            denoise(bmp, dn)
        }
        val amount = sharpValues.getOrElse(sharp) { 0f }
        if (amount > 0f) {
            bmp = mutable(bmp)
            unsharp(bmp, amount)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun processJpeg(src: ByteArray, ratio: Float, sharp: Int, dn: Int, quality: Int): ByteArray {
        val opts = BitmapFactory.Options()
        opts.inMutable = true
        val bmp = BitmapFactory.decodeByteArray(src, 0, src.size, opts) ?: return src
        return processBitmap(bmp, exifOf(src), ratio, sharp, dn, quality)
    }

    /** Promedia varias fotos del mismo encuadre (trípode) para bajar el ruido. */
    private fun saveStackedJpeg(list: List<ByteArray>, name: String, crop: Float, sharp: Int, dn: Int, quality: Int) {
        try {
            setStatus("Apilando ${list.size} fotos…")
            val first = BitmapFactory.decodeByteArray(list[0], 0, list[0].size)
                ?: throw IllegalStateException("no se pudo leer la foto")
            val w = first.width
            val h = first.height
            val acc = ShortArray(w * h * 3)
            val px = IntArray(w * h)
            var count = 0
            fun add(b: Bitmap) {
                b.getPixels(px, 0, w, 0, 0, w, h)
                var j = 0
                for (i in 0 until w * h) {
                    val c = px[i]
                    acc[j] = (acc[j] + ((c shr 16) and 255)).toShort()
                    acc[j + 1] = (acc[j + 1] + ((c shr 8) and 255)).toShort()
                    acc[j + 2] = (acc[j + 2] + (c and 255)).toShort()
                    j += 3
                }
                count++
            }
            add(first)
            first.recycle()
            for (k in 1 until list.size) {
                val b = BitmapFactory.decodeByteArray(list[k], 0, list[k].size) ?: continue
                if (b.width == w && b.height == h) add(b)
                b.recycle()
            }
            val half = count / 2
            val alpha = 0xFF000000.toInt()
            var j = 0
            for (i in 0 until w * h) {
                val r = (acc[j] + half) / count
                val g = (acc[j + 1] + half) / count
                val b = (acc[j + 2] + half) / count
                px[i] = alpha or (r shl 16) or (g shl 8) or b
                j += 3
            }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.setPixels(px, 0, w, 0, 0, w, h)
            val needCrop = crop > 0f && abs(crop - 4f / 3f) > 0.01f
            setStatus("Procesando $name…")
            val bytes = processBitmap(bmp, exifOf(list[0]), if (needCrop) crop else 0f, sharp, dn, quality)
            val uri = writeMedia(name, "image/jpeg") { it.write(bytes) }
            lastJpegUri = uri
            lastUri = uri
            showThumb(uri)
            setStatus("Guardado: $name ($count fotos apiladas)")
        } catch (e: OutOfMemoryError) {
            setStatus("Sin memoria para apilar; prueba con menos fotos")
        } catch (e: Exception) {
            setStatus("Error apilando: $e")
        }
    }

    private fun saveJpeg(img: Image, name: String, crop: Float, sharp: Int, dn: Int, quality: Int) {
        try {
            val buf = img.planes[0].buffer
            val w0 = img.width
            val h0 = img.height
            var bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val needCrop = crop > 0f && abs(crop - 4f / 3f) > 0.01f
            if (needCrop || sharp > 0 || dn > 0) {
                setStatus("Procesando $name…")
                bytes = processJpeg(bytes, if (needCrop) crop else 0f, sharp, dn, quality)
            }
            val uri = writeMedia(name, "image/jpeg") { it.write(bytes) }
            lastJpegUri = uri
            lastUri = uri
            showThumb(uri)
            setStatus("Guardado: $name (${w0}x${h0})")
        } catch (e: Exception) {
            setStatus("Error guardando JPEG: $e")
        } finally {
            img.close()
        }
    }

    private fun exifOrientation(c: CameraCharacteristics): Int =
        when (c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }

    private fun saveDng(img: Image, m: RawMeta) {
        try {
            val pid = m.pid
            val phys: CaptureResult? = if (pid != null) m.result.physicalCameraResults[pid] else null
            val creator = try {
                DngCreator(m.chars, phys ?: m.result)
            } catch (e: Exception) {
                DngCreator(m.chars, m.result)
            }
            creator.setOrientation(exifOrientation(m.chars))
            val uri = writeMedia(m.name, "image/x-adobe-dng") { creator.writeImage(it, img) }
            creator.close()
            lastUri = uri
            if (lastJpegUri == null || pFormat.index == 2) showThumb(uri)
            setStatus("Guardado: ${m.name} (${img.width}x${img.height})")
        } catch (e: Exception) {
            setStatus("Error guardando DNG: $e")
        } finally {
            img.close()
        }
    }
}

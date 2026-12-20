package es.curvacad.camarataller

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.ImageFormat
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Cámara Taller - Fase 1: diagnóstico.
 * Lista las cámaras que Android deja ver a una app de terceros y qué permite cada una:
 * lentes físicas, resoluciones JPEG/RAW, modos de reducción de ruido y de nitidez, etc.
 */
class DiagnosticActivity : Activity() {

    private var report: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        report = try {
            buildReport()
        } catch (e: Exception) {
            "Error al generar el informe: $e"
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 120, 32, 32)
        }
        val copyButton = Button(this).apply {
            text = "Copiar informe"
            setOnClickListener { copyReport() }
        }
        val shareButton = Button(this).apply {
            text = "Compartir informe"
            setOnClickListener { shareReport() }
        }
        val body = TextView(this).apply {
            text = report
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }
        col.addView(copyButton)
        col.addView(shareButton)
        col.addView(body)

        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun copyReport() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("informe-camaras", report))
        Toast.makeText(this, "Informe copiado", Toast.LENGTH_SHORT).show()
    }

    private fun shareReport() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(send, "Compartir informe"))
    }

    // ---------------------------------------------------------------- informe

    private fun buildReport(): String {
        val sb = StringBuilder()
        val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager

        sb.appendLine("CÁMARA TALLER - diagnóstico v0.1")
        sb.appendLine("Dispositivo: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")

        val ids = mgr.cameraIdList
        sb.appendLine("Cámaras visibles para apps: ${ids.joinToString()}")

        for (id in ids) {
            val c = mgr.getCameraCharacteristics(id)
            sb.appendLine()
            sb.appendLine("=== Cámara $id ===")
            describe(sb, c, "")

            val physical = c.physicalCameraIds
            if (physical.isNotEmpty()) {
                sb.appendLine("Cámaras físicas dentro de esta: ${physical.joinToString()}")
                for (pid in physical) {
                    sb.appendLine()
                    sb.appendLine("--- Física $pid (dentro de $id) ---")
                    try {
                        describe(sb, mgr.getCameraCharacteristics(pid), "  ")
                    } catch (e: Exception) {
                        sb.appendLine("  No accesible: ${e.javaClass.simpleName}")
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun describe(sb: StringBuilder, c: CC, p: String) {
        val facing = when (c.get(CC.LENS_FACING)) {
            CC.LENS_FACING_BACK -> "trasera"
            CC.LENS_FACING_FRONT -> "frontal"
            CC.LENS_FACING_EXTERNAL -> "externa"
            else -> "?"
        }
        sb.appendLine("$p Orientación: $facing")

        val level = when (c.get(CC.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CC.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CC.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CC.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CC.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CC.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "?"
        }
        sb.appendLine("$p Nivel Camera2: $level")

        val focal = c.get(CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        sb.appendLine("$p Focal (mm): ${focal?.joinToString()}")

        val sensor = c.get(CC.SENSOR_INFO_PHYSICAL_SIZE)
        sb.appendLine("$p Tamaño del sensor (mm): ${sensor?.width} x ${sensor?.height}")
        if (sensor != null && focal != null && focal.isNotEmpty()) {
            val diag = Math.hypot(sensor.width.toDouble(), sensor.height.toDouble())
            val eq = focal[0] * 43.27 / diag
            sb.appendLine("$p Equivalente en 35 mm: %.1f mm".format(eq))
        }

        val pix = c.get(CC.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        if (pix != null) {
            sb.appendLine("$p Píxeles del sensor: ${pix.width} x ${pix.height} (%.1f MP)".format(pix.width.toLong() * pix.height / 1_000_000.0))
        }

        sb.appendLine("$p Aperturas (f): ${c.get(CC.LENS_INFO_AVAILABLE_APERTURES)?.joinToString()}")
        sb.appendLine("$p Enfoque mínimo (dioptrías): ${c.get(CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE)}")
        sb.appendLine("$p Zoom digital máximo: ${c.get(CC.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)}")
        if (Build.VERSION.SDK_INT >= 30) {
            val zr = c.get(CC.CONTROL_ZOOM_RATIO_RANGE)
            if (zr != null) sb.appendLine("$p Rango de zoom: ${zr.lower} - ${zr.upper}")
        }

        val iso = c.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)
        if (iso != null) sb.appendLine("$p ISO: ${iso.lower} - ${iso.upper}")
        val exp = c.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        if (exp != null) {
            sb.appendLine("$p Exposición: %.6f s - %.2f s".format(exp.lower / 1e9, exp.upper / 1e9))
        }

        val caps = c.get(CC.REQUEST_AVAILABLE_CAPABILITIES)?.toList() ?: emptyList()
        sb.appendLine("$p Capacidades: ${caps.joinToString { capName(it) }}")

        val nr = c.get(CC.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        sb.appendLine("$p Reducción de ruido disponible: ${nr?.joinToString { nrName(it) }}")
        val edge = c.get(CC.EDGE_AVAILABLE_EDGE_MODES)
        sb.appendLine("$p Realce de bordes disponible: ${edge?.joinToString { edgeName(it) }}")

        val map = c.get(CC.SCALER_STREAM_CONFIGURATION_MAP)
        if (map != null) {
            sb.appendLine("$p JPEG máx: ${sizeStr(biggest(map.getOutputSizes(ImageFormat.JPEG)))}")
            sb.appendLine("$p JPEG alta resolución: ${sizeStr(biggest(map.getHighResolutionOutputSizes(ImageFormat.JPEG)))}")
            sb.appendLine("$p RAW máx: ${sizeStr(biggest(map.getOutputSizes(ImageFormat.RAW_SENSOR)))}")
            sb.appendLine("$p RAW alta resolución: ${sizeStr(biggest(map.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR)))}")
            sb.appendLine("$p YUV máx: ${sizeStr(biggest(map.getOutputSizes(ImageFormat.YUV_420_888)))}")
        }

        if (Build.VERSION.SDK_INT >= 31) {
            val mapMax = c.get(CC.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
            if (mapMax != null) {
                sb.appendLine("$p [Modo máxima resolución] JPEG: ${sizeStr(biggest(mapMax.getOutputSizes(ImageFormat.JPEG)))}")
                sb.appendLine("$p [Modo máxima resolución] RAW: ${sizeStr(biggest(mapMax.getOutputSizes(ImageFormat.RAW_SENSOR)))}")
            }
        }
    }

    // ---------------------------------------------------------------- ayudas

    private fun biggest(sizes: Array<Size>?): Size? =
        sizes?.maxByOrNull { it.width.toLong() * it.height }

    private fun sizeStr(s: Size?): String =
        if (s == null) "no disponible"
        else "${s.width}x${s.height} (%.1f MP)".format(s.width.toLong() * s.height / 1_000_000.0)

    private fun nrName(m: Int): String = when (m) {
        0 -> "OFF"
        1 -> "FAST"
        2 -> "HIGH_QUALITY"
        3 -> "MINIMAL"
        4 -> "ZERO_SHUTTER_LAG"
        else -> "?$m"
    }

    private fun edgeName(m: Int): String = when (m) {
        0 -> "OFF"
        1 -> "FAST"
        2 -> "HIGH_QUALITY"
        3 -> "ZERO_SHUTTER_LAG"
        else -> "?$m"
    }

    private fun capName(m: Int): String = when (m) {
        0 -> "BACKWARD_COMPATIBLE"
        1 -> "MANUAL_SENSOR"
        2 -> "MANUAL_POST_PROCESSING"
        3 -> "RAW"
        4 -> "PRIVATE_REPROCESSING"
        5 -> "READ_SENSOR_SETTINGS"
        6 -> "BURST_CAPTURE"
        7 -> "YUV_REPROCESSING"
        8 -> "DEPTH_OUTPUT"
        9 -> "HIGH_SPEED_VIDEO"
        10 -> "MOTION_TRACKING"
        11 -> "LOGICAL_MULTI_CAMERA"
        12 -> "MONOCHROME"
        13 -> "SECURE_IMAGE_DATA"
        14 -> "SYSTEM_CAMERA"
        15 -> "OFFLINE_PROCESSING"
        16 -> "ULTRA_HIGH_RESOLUTION_SENSOR"
        17 -> "REMOSAIC_REPROCESSING"
        18 -> "DYNAMIC_RANGE_TEN_BIT"
        19 -> "STREAM_USE_CASE"
        20 -> "COLOR_SPACE_PROFILES"
        else -> "?$m"
    }
}

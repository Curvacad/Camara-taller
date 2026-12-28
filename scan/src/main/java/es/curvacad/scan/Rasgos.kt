package es.curvacad.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Puntos reconocibles de una foto (x, y en píxeles de la foto entera) y su huella de 128 números. */
class Rasgos(val n: Int, val x: FloatArray, val y: FloatArray, val d: ByteArray)

/**
 * Detector de puntos propio, sin librerías: extremos de diferencia de gaussianas y huella de gradientes.
 * La orientación no se adivina: se usa la vertical que da el móvil, así las varillas repetidas se confunden menos.
 */
class Detector(maxPix: Int = 2_300_000) {
    // Memoria fija: siete capas del tamaño mayor y siete por cada mitad. No crece foto a foto.
    private val cap = IntArray(9) { ((maxPix + 4096) shr (2 * it)) + 4096 }
    private val pool = Array(9) { ArrayDeque<FloatArray>() }
    private fun clase(n: Int): Int { var c = 0; while (c < 8 && cap[c + 1] >= n) c++; return c }
    private fun toma(n: Int): FloatArray { require(n <= cap[0]) { "foto demasiado grande" }; val c = clase(n); return pool[c].removeLastOrNull() ?: FloatArray(cap[c]) }
    private fun deja(a: FloatArray) { pool[cap.indexOf(a.size)].addLast(a) }

    private fun desenfoca(a: FloatArray, w: Int, h: Int, s: Float, out: FloatArray) {
        val r = ceil(s * 3.5f).toInt().coerceAtLeast(1)
        val k = FloatArray(r + 1) { exp(-.5f * it * it / (s * s)) }
        var t = k[0]; for (i in 1..r) t += 2 * k[i]
        for (i in 0..r) k[i] /= t
        val tmp = toma(w * h)
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) {
                var v = a[o + x] * k[0]
                if (x >= r && x < w - r) for (i in 1..r) v += k[i] * (a[o + x - i] + a[o + x + i])
                else for (i in 1..r) v += k[i] * (a[o + max(0, x - i)] + a[o + min(w - 1, x + i)])
                tmp[o + x] = v
            }
        }
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) out[o + x] = tmp[o + x] * k[0]
            for (i in 1..r) {
                val u = max(0, y - i) * w; val v = min(h - 1, y + i) * w; val q = k[i]
                for (x in 0 until w) out[o + x] += q * (tmp[u + x] + tmp[v + x])
            }
        }
        deja(tmp)
    }

    /** [g] brillo 0..1; [giro] ángulo de la vertical en la foto; [esc] y [x0],[y0] pasan a la foto entera. */
    fun extrae(g: FloatArray, w0: Int, h0: Int, giro: Float, esc: Float, x0: Float, y0: Float, maximo: Int, umbral: Float = .0035f): Rasgos {
        val S = 3
        val cx = ArrayList<FloatArray>(8000) // x, y, sigma, respuesta (coordenadas de g)
        val hu = ArrayList<ByteArray>(8000)
        var w = w0; var h = h0
        var base = toma(w * h); desenfoca(g, w, h, sqrt(1.6f * 1.6f - .5f * .5f), base)
        var paso = 1f
        val inc = FloatArray(S + 3) { i -> if (i == 0) 0f else { val a = 1.6f * 2f.pow((i - 1f) / S); val b = 1.6f * 2f.pow(i.toFloat() / S); sqrt(b * b - a * a) } }
        while (min(w, h) >= 40) {
            // solo tres diferencias y dos desenfoques vivos a la vez
            val D = arrayOfNulls<FloatArray>(3); var g0 = base; var gl: FloatArray? = null; var sig: FloatArray? = null; val w2 = w / 2; val h2 = h / 2; val m = w * h
            for (i in 1 until S + 3) {
                val g1 = toma(m); desenfoca(g0, w, h, inc[i], g1)
                val d = if (D[0] != null && D[1] != null && D[2] != null) { val q = D[0]!!; D[0] = D[1]; D[1] = D[2]; q } else toma(m)
                for (j in 0 until m) d[j] = g1[j] - g0[j]
                if (D[0] == null) D[0] = d else if (D[1] == null) D[1] = d else D[2] = d
                // capa del centro = i - 2: su desenfoque es el anterior al anterior
                if (i >= 3) busca(gl!!, D[0]!!, D[1]!!, D[2]!!, i - 2, w, h, paso, giro, umbral, cx, hu)
                if (i == S) { sig = toma(w2 * h2); for (y in 0 until h2) for (x in 0 until w2) sig[y * w2 + x] = g1[2 * y * w + 2 * x] }
                gl?.let { deja(it) }; gl = g0; g0 = g1
            }
            gl?.let { deja(it) }; deja(g0); for (d in D) deja(d!!)
            base = sig!!; w = w2; h = h2; paso *= 2
        }
        deja(base)
        // reparto: los mejores de cada casilla, para no quedarnos solo con la zona más marcada
        val lado = max(w0, h0) / 24f + 1
        val orden = cx.indices.sortedByDescending { cx[it][3] }
        val cuenta = HashMap<Int, Int>(); val sel = ArrayList<Int>(maximo); val resto = ArrayList<Int>()
        val cupo = max(6, maximo / 220)
        for (i in orden) { val c = (cx[i][1] / lado).toInt() * 64 + (cx[i][0] / lado).toInt(); val v = cuenta[c] ?: 0; if (v < cupo && sel.size < maximo) { cuenta[c] = v + 1; sel += i } else resto += i }
        for (i in resto) { if (sel.size >= maximo) break; sel += i }
        val n = sel.size; val x = FloatArray(n); val y = FloatArray(n); val d = ByteArray(n * 128)
        for ((k, i) in sel.withIndex()) { x[k] = (cx[i][0] + .5f) / esc - .5f + x0; y[k] = (cx[i][1] + .5f) / esc - .5f + y0; System.arraycopy(hu[i], 0, d, k * 128, 128) }
        return Rasgos(n, x, y, d)
    }

    private fun busca(G: FloatArray, a: FloatArray, b: FloatArray, c: FloatArray, l0: Int, w: Int, h: Int, paso: Float, giro: Float, um: Float, cx: ArrayList<FloatArray>, hu: ArrayList<ByteArray>) {
        val S = 3; val pre = um * .5f
        for (y in 5 until h - 5) for (x in 5 until w - 5) {
            val i = y * w + x; val v = b[i]
            if (abs(v) < pre) continue
            val maxi = v > 0
            if (maxi) { if (v < b[i - 1] || v <= b[i + 1] || v < b[i - w] || v <= b[i + w]) continue } else if (v > b[i - 1] || v >= b[i + 1] || v > b[i - w] || v >= b[i + w]) continue
            var ok = true
            loop@ for (q in -1..1) for (p in -1..1) {
                val j = i + q * w + p
                if (maxi) { if (a[j] >= v || c[j] >= v || ((p != 0 || q != 0) && b[j] > v)) { ok = false; break@loop } } else if (a[j] <= v || c[j] <= v || ((p != 0 || q != 0) && b[j] < v)) { ok = false; break@loop }
            }
            if (!ok) continue
            // ajuste fino
            var xi = x; var yi = y; var ox = 0f; var oy = 0f; var os = 0f; var val0 = 0f; var bien = false
            for (it in 0 until 5) {
                val A = a; val B = b; val E = c; val k = yi * w + xi
                val dx = (B[k + 1] - B[k - 1]) * .5f; val dy = (B[k + w] - B[k - w]) * .5f; val ds = (E[k] - A[k]) * .5f
                val t = 2 * B[k]; val xx = B[k + 1] + B[k - 1] - t; val yy = B[k + w] + B[k - w] - t; val ss = E[k] + A[k] - t
                val xy = (B[k + w + 1] - B[k + w - 1] - B[k - w + 1] + B[k - w - 1]) * .25f
                val xs = (E[k + 1] - E[k - 1] - A[k + 1] + A[k - 1]) * .25f; val ys = (E[k + w] - E[k - w] - A[k + w] + A[k - w]) * .25f
                val det = xx * (yy * ss - ys * ys) - xy * (xy * ss - ys * xs) + xs * (xy * ys - yy * xs)
                if (abs(det) < 1e-20f) break
                ox = -(dx * (yy * ss - ys * ys) - xy * (dy * ss - ys * ds) + xs * (dy * ys - yy * ds)) / det
                oy = -(xx * (dy * ss - ys * ds) - dx * (xy * ss - ys * xs) + xs * (xy * ds - dy * xs)) / det
                os = -(xx * (yy * ds - dy * ys) - xy * (xy * ds - dy * xs) + dx * (xy * ys - yy * xs)) / det
                if (abs(ox) < .6f && abs(oy) < .6f) {
                    val0 = B[k] + .5f * (dx * ox + dy * oy + ds * os)
                    val tr = xx + yy; val dt = xx * yy - xy * xy
                    bien = abs(os) < .85f && abs(val0) >= um && dt > 0 && tr * tr * 10f < 121f * dt; break
                }
                if (abs(ox) > 3 || abs(oy) > 3 || abs(os) > 3) break
                xi += ox.roundToInt().coerceIn(-1, 1); yi += oy.roundToInt().coerceIn(-1, 1)
                if (xi < 5 || yi < 5 || xi >= w - 5 || yi >= h - 5) break
            }
            if (!bien) continue
            val sg = 1.6f * 2f.pow((l0 + os) / S); val fx = xi + ox; val fy = yi + oy
            val d = huella(G, w, h, fx, fy, sg, giro) ?: continue
            cx += floatArrayOf(fx * paso, fy * paso, sg * paso, abs(val0)); hu += d
        }
    }

    private val hist = FloatArray(6 * 6 * 9)
    private fun huella(g: FloatArray, w: Int, h: Int, x: Float, y: Float, s: Float, giro: Float): ByteArray? {
        val m = 3f * s; val r = (m * 1.4142f * 2.5f + .5f).toInt(); val xi = x.roundToInt(); val yi = y.roundToInt()
        val c = cos(giro); val e = sin(giro); java.util.Arrays.fill(hist, 0f)
        for (j in -r..r) {
            val py = yi + j; if (py < 1 || py >= h - 1) continue
            for (i in -r..r) {
                val px = xi + i; if (px < 1 || px >= w - 1) continue
                val dx = px - x; val dy = py - y
                val u = (c * dx + e * dy) / m; val v = (-e * dx + c * dy) / m
                val bx = u + 1.5f; val by = v + 1.5f
                if (bx <= -1 || bx >= 4 || by <= -1 || by >= 4) continue
                val k = py * w + px; val gx = g[k + 1] - g[k - 1]; val gy = g[k + w] - g[k - w]
                val mag = sqrt(gx * gx + gy * gy); if (mag == 0f) continue
                var an = ((atan2(gy, gx) - giro) / (2 * PI) * 8).toFloat(); an -= floor(an / 8) * 8
                val q = mag * exp(-(u * u + v * v) / 8f)
                val x0 = floor(bx).toInt(); val y0 = floor(by).toInt(); val a0 = floor(an).toInt() and 7; val fx = bx - x0; val fy = by - y0; val fa = an - floor(an)
                for (yy in 0..1) for (xx in 0..1) {
                    val z = q * (if (xx == 0) 1 - fx else fx) * (if (yy == 0) 1 - fy else fy); val o = ((y0 + yy + 1) * 6 + x0 + xx + 1) * 9
                    hist[o + a0] += z * (1 - fa); hist[o + ((a0 + 1) and 7)] += z * fa
                }
            }
        }
        val d = FloatArray(128); var t = 0f; var k = 0
        for (yy in 1..4) for (xx in 1..4) for (a in 0..7) { val z = hist[(yy * 6 + xx) * 9 + a]; d[k++] = z; t += z * z }
        if (t < 1e-12f) return null
        val li = .2f * sqrt(t); var l1 = 0f
        for (i in 0 until 128) { if (d[i] > li) d[i] = li; l1 += d[i] }
        return ByteArray(128) { min(127, (256 * sqrt(d[it] / l1)).roundToInt()).toByte() }
    }
}

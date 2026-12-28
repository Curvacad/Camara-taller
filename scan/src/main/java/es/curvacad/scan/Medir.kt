package es.curvacad.scan

import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Foto reducida: colores 0xRRGGBB, y dónde empieza su recorte en la foto entera. */
class Imagen(val w: Int, val h: Int, val px: IntArray, val x0: Float, val y0: Float, val esc: Float)

/** Pieza medida: ancho, alto y fondo en metros, y puntos de su superficie (x derecha, y abajo, z hacia la pared). */
class Medidas(val ancho: Double, val alto: Double, val fondo: Double, val duda: Double, val puntos: FloatArray, val colores: IntArray, val pared: DoubleArray, val origen: DoubleArray, val pasoMm: Double, val rmsPared: Double)

/** Separa la pieza de la pared por paralaje (no por color) y la mide tallando el espacio que ninguna foto desmiente. */
class Medidor(private val col: Colocadas, private val ancho: Int, private val alto: Int, private val punto: DoubleArray, private val ex: ExecutorService, private val lee: (Int, Float) -> Imagen, private val aviso: (String, Float) -> Unit) {
    private fun <T> todos(l: List<() -> T>): List<T> = l.map { t -> ex.submit(Callable { t() }) }.map { it.get() }
    private val V = col.vistas
    private val L = col.lente

    /** Plano de la pared: el que más puntos junta y mira a las cámaras. */
    private fun pared(): Triple<DoubleArray, DoubleArray, Double> {
        val P = col.puntos; val n = P.size / 3; require(n > 100) { "pocos puntos para encontrar la pared" }
        val cm = DoubleArray(3) { k -> V.sumOf { it.c[k] } / V.size }; val r = Random(3); var mejor = 0; var nb = DoubleArray(3); var pb = DoubleArray(3)
        for (it in 0 until 1500) {
            val a = r.nextInt(n); val b = r.nextInt(n); val c = r.nextInt(n); val u = DoubleArray(3) { P[3 * b + it] - P[3 * a + it] }; val v = DoubleArray(3) { P[3 * c + it] - P[3 * a + it] }
            val q = doubleArrayOf(u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]); val l = Mat.norma(q); if (l < 1e-5) continue
            for (k in 0..2) q[k] /= l
            if (abs(q[1]) > .45) continue // una pared, no un suelo
            var z = 0; for (i in 0 until n) if (abs((P[3 * i] - P[3 * a]) * q[0] + (P[3 * i + 1] - P[3 * a + 1]) * q[1] + (P[3 * i + 2] - P[3 * a + 2]) * q[2]) < .004) z++
            if (z > mejor) { mejor = z; nb = q; pb = DoubleArray(3) { P[3 * a + it] } }
        }
        require(mejor > n / 8) { "no se distingue la pared" }
        var rms = .0
        for (t in doubleArrayOf(.006, .004, .003, .003)) { // ajuste por mínimos: el eje de menor varianza
            val m = DoubleArray(3); var c = 0; val k = (0 until n).filter { i -> abs((P[3 * i] - pb[0]) * nb[0] + (P[3 * i + 1] - pb[1]) * nb[1] + (P[3 * i + 2] - pb[2]) * nb[2]) < t }
            for (i in k) { for (q in 0..2) m[q] += P[3 * i + q]; c++ }; for (q in 0..2) m[q] /= c.toDouble()
            val A = DoubleArray(9); for (i in k) for (x in 0..2) for (y in 0..2) A[x * 3 + y] += (P[3 * i + x] - m[x]) * (P[3 * i + y] - m[y])
            val e = 1e-9 * (A[0] + A[4] + A[8]); for (q in 0..2) A[q * 4] += e
            val I = Mat.inv3(A) ?: break; var v = nb; for (q in 0 until 30) { v = Mat.mv(I, v); val l = Mat.norma(v); for (z in 0..2) v[z] /= l }
            nb = v; pb = m; rms = sqrt(k.sumOf { i -> ((P[3 * i] - m[0]) * v[0] + (P[3 * i + 1] - m[1]) * v[1] + (P[3 * i + 2] - m[2]) * v[2]).let { it * it } } / k.size)
        }
        if ((0..2).sumOf { (cm[it] - pb[it]) * nb[it] } < 0) for (q in 0..2) nb[q] = -nb[q]
        return Triple(nb, pb, rms)
    }

    private fun suaviza(a: FloatArray, w: Int, h: Int, r: Int) { // tres medias móviles
        val t = FloatArray(max(w, h))
        for (vez in 0 until 3) {
            for (y in 0 until h) { var s = 0f; val o = y * w; for (x in -r..r) s += a[o + x.coerceIn(0, w - 1)]; for (x in 0 until w) { t[x] = s / (2 * r + 1); s += a[o + min(w - 1, x + r + 1)] - a[o + max(0, x - r)] }; System.arraycopy(t, 0, a, o, w) }
            for (x in 0 until w) { var s = 0f; for (y in -r..r) s += a[y.coerceIn(0, h - 1) * w + x]; for (y in 0 until h) { t[y] = s / (2 * r + 1); s += a[min(h - 1, y + r + 1) * w + x] - a[max(0, y - r) * w + x] }; for (y in 0 until h) a[y * w + x] = t[y] }
        }
    }

    fun mide(registro: (String) -> Unit = {}): Medidas {
        aviso("Midiendo", 0f); val (n, p0, rms) = pared()
        // ejes de la pared: x a la derecha, y hacia abajo, z hacia dentro. La pieza queda en z negativo.
        val u = doubleArrayOf(n[2], .0, -n[0]).also { val l = Mat.norma(it); for (q in 0..2) it[q] /= l }; val v = doubleArrayOf(-(n[1] * u[2] - n[2] * u[1]), -(n[2] * u[0] - n[0] * u[2]), -(n[0] * u[1] - n[1] * u[0]))
        val B = doubleArrayOf(u[0], u[1], u[2], v[0], v[1], v[2], -n[0], -n[1], -n[2])
        val s = (0..2).sumOf { (punto[it] - p0[it]) * n[it] }; val O = DoubleArray(3) { punto[it] - s * n[it] }
        val cs = Array(V.size) { i -> Mat.mv(B, DoubleArray(3) { V[i].c[it] - O[it] }) }; val Rs = Array(V.size) { Mat.mxt(V[it].R, B) }
        val fiables = V.indices.filter { col.porFoto[it] >= 25 }; require(fiables.size >= 12) { "pocas fotos bien colocadas" }
        val dir = { i: Int -> val l = Mat.norma(cs[i]); -cs[i][2] / l }
        val frente = fiables.maxByOrNull { dir(it) }!!
        // zona: lo que encuadra la foto más de frente, llevada a la pared
        val im0 = lee(frente, .1f); val o2 = DoubleArray(2)
        fun aPared(i: Int, px: Double, py: Double): DoubleArray { L.quita(px, py, o2); val r = Rs[i]; val d = doubleArrayOf(r[0] * o2[0] + r[3] * o2[1] + r[6], r[1] * o2[0] + r[4] * o2[1] + r[7], r[2] * o2[0] + r[5] * o2[1] + r[8]); val t = -cs[i][2] / d[2]; return doubleArrayOf(cs[i][0] + d[0] * t, cs[i][1] + d[1] * t) }
        val fx = im0.x0.toDouble(); val fy = im0.y0.toDouble(); val e = listOf(aPared(frente, fx, fy), aPared(frente, fx + im0.w / im0.esc, fy), aPared(frente, fx, fy + im0.h / im0.esc), aPared(frente, fx + im0.w / im0.esc, fy + im0.h / im0.esc))
        val x0 = e.minOf { it[0] }; val x1 = e.maxOf { it[0] }; val y0 = e.minOf { it[1] }; val y1 = e.maxOf { it[1] }
        val M = min(36, fiables.size); val sel = List(M) { fiables[it * (fiables.size - 1) / (M - 1)] }.distinct()
        val lado = max(x1 - x0, y1 - y0); val mg = lado * .25; val bx0 = x0 - mg; val by0 = y0 - mg; val paso = (lado + 2 * mg) / 760; val bw = ((x1 - x0 + 2 * mg) / paso).toInt() + 1; val bh = ((y1 - y0 + 2 * mg) / paso).toInt() + 1
        val dm = Mat.norma(cs[frente]); val esc = (760 / (lado / dm * L.f)).toFloat().coerceIn(.15f, .5f)
        registro("pared rms ${"%.1f".format(rms * 1000)} mm, zona ${"%.0f".format((x1 - x0) * 100)} x ${"%.0f".format((y1 - y0) * 100)} cm, escala $esc, ${sel.size} fotos")
        // 1) la pared sin la pieza: en el plano de la pared, la pieza cambia de sitio y la pared no
        val hecho = java.util.concurrent.atomic.AtomicInteger(); val N = sel.size; val pila = Array(N) { ByteArray(0) }
        todos(sel.indices.map { k -> {
            val i = sel[k]; val im = lee(i, esc); val b = ByteArray(bw * bh * 3); val q = DoubleArray(2); val R = Rs[i]; val c = cs[i]
            for (y in 0 until bh) for (x in 0 until bw) {
                val X = bx0 + x * paso - c[0]; val Y = by0 + y * paso - c[1]; val Z = -c[2]; val w = R[6] * X + R[7] * Y + R[8] * Z; if (w < .02) continue
                val uu = (R[0] * X + R[1] * Y + R[2] * Z) / w; val vv = (R[3] * X + R[4] * Y + R[5] * Z) / w; if (abs(uu) > 1.1 || abs(vv) > 1.1) continue
                L.pon(uu, vv, q); val ix = ((q[0] - im.x0) * im.esc).toInt(); val iy = ((q[1] - im.y0) * im.esc).toInt(); if (ix < 2 || iy < 2 || ix >= im.w - 2 || iy >= im.h - 2) continue
                val p = im.px[iy * im.w + ix]; val o = (y * bw + x) * 3; b[o] = max(1, p shr 16 and 255).toByte(); b[o + 1] = max(1, p shr 8 and 255).toByte(); b[o + 2] = max(1, p and 255).toByte()
            }
            pila[k] = b; aviso("Midiendo", .30f * hecho.incrementAndGet() / N)
        } })
        val fondo = FloatArray(bw * bh * 3); val trozo = bh / 12 + 1
        todos((0 until bh step trozo).map { a -> { val l = IntArray(N); val t = IntArray(N)
            for (y in a until min(bh, a + trozo)) for (x in 0 until bw) { val o = (y * bw + x) * 3; var c = 0
                for (k in 0 until N) { val r = pila[k][o].toInt() and 255; if (r == 0) continue; l[c++] = r + (pila[k][o + 1].toInt() and 255) + (pila[k][o + 2].toInt() and 255) }
                if (c < 5) continue
                System.arraycopy(l, 0, t, 0, c); java.util.Arrays.sort(t, 0, c); val m = t[c * 6 / 10]; var r = 0f; var g = 0f; var bb = 0f; var z = 0
                for (k in 0 until N) { val rr = pila[k][o].toInt() and 255; if (rr == 0) continue; val gg = pila[k][o + 1].toInt() and 255; val b2 = pila[k][o + 2].toInt() and 255; if (abs(rr + gg + b2 - m) < 48) { r += rr; g += gg; bb += b2; z++ } }
                if (z > 0) { fondo[o] = r / z; fondo[o + 1] = g / z; fondo[o + 2] = bb / z } } } })
        for (k in 0 until N) pila[k] = ByteArray(0)
        // detrás de una pieza maciza la pared no se ve nunca: lo que tiene otro color que la pared de alrededor es pieza
        val borde = ArrayList<Int>(); val gx0 = (mg / paso).toInt(); val anc = (.06 * lado / paso).toInt()
        for (y in 0 until bh) for (x in 0 until bw) if (fondo[(y * bw + x) * 3] > 0f && x in gx0 - anc..bw - gx0 + anc && y in gx0 - anc..bh - gx0 + anc && (x < gx0 || y < gx0 || x > bw - gx0 || y > bh - gx0)) borde += (y * bw + x) * 3
        if (borde.size > 200) { val W = FloatArray(3) { z -> borde.map { fondo[it + z] }.sorted()[borde.size / 2] }; var cam = 0
            for (o in fondo.indices step 3) if (fondo[o] > 0f) { val a = ln((fondo[o] + 4) / (W[0] + 4)); val b = ln((fondo[o + 1] + 4) / (W[1] + 4)); val c = ln((fondo[o + 2] + 4) / (W[2] + 4)); val l = (a + b + c) / 3; if (max(abs(a - l), max(abs(b - l), abs(c - l))) > .14f || l < -1f) { for (z in 0..2) fondo[o + z] = W[z]; cam++ } }
            registro("pared tapada: ${"%.1f".format(cam * 100.0 / (bw * bh))} %") }
        // 2) en cada foto, pieza = lo que no es pared
        val vox = lado / 250; val masc = Array(N) { ByteArray(0) }; val ensancha = DoubleArray(N); val mw = IntArray(N); val mh = IntArray(N); val ox = FloatArray(N); val oy = FloatArray(N); hecho.set(0)
        todos(sel.indices.map { k -> {
            val i = sel[k]; val im = lee(i, esc); val w = im.w; val h = im.h; val d = FloatArray(w * h) { -1f }; val lr = Array(3) { FloatArray(w * h) }; val ok = BooleanArray(w * h); val o = DoubleArray(2); val R = Rs[i]; val c = cs[i]
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                L.quita((x + .5) / im.esc + im.x0, (y + .5) / im.esc + im.y0, o); val dz = R[2] * o[0] + R[5] * o[1] + R[8]; if (dz < 1e-3) continue
                val t = -c[2] / dz; val X = c[0] + (R[0] * o[0] + R[3] * o[1] + R[6]) * t; val Y = c[1] + (R[1] * o[0] + R[4] * o[1] + R[7]) * t
                val gx = (X - bx0) / paso; val gy = (Y - by0) / paso; val ix = gx.toInt(); val iy = gy.toInt(); if (gx < 0 || gy < 0 || ix >= bw - 1 || iy >= bh - 1) continue
                val a = (gx - ix).toFloat(); val b = (gy - iy).toFloat(); val q = (iy * bw + ix) * 3; if (fondo[q] == 0f || fondo[q + 3] == 0f || fondo[q + 3 * bw] == 0f || fondo[q + 3 * bw + 3] == 0f) continue
                val j = y * w + x; ok[j] = true
                for (z in 0..2) { val fo = (fondo[q + z] * (1 - a) + fondo[q + z + 3] * a) * (1 - b) + (fondo[q + z + 3 * bw] * (1 - a) + fondo[q + z + 3 * bw + 3] * a) * b; val sh = 16 - 8 * z
                    val p = ((im.px[j] shr sh and 255) * 2 + (im.px[j - 1] shr sh and 255) + (im.px[j + 1] shr sh and 255) + (im.px[j - w] shr sh and 255) + (im.px[j + w] shr sh and 255)) / 6f; lr[z][j] = ln((p + 4) / (fo + 4)) }
            }
            // luz de esta foto frente a la pared media, por zonas anchas
            val g = 8; val sw = w / g + 1; val sh = h / g + 1; val pe = FloatArray(sw * sh); val co = Array(3) { FloatArray(sw * sh) }
            for (j in ok.indices) if (ok[j] && abs(lr[0][j]) < .22f && abs(lr[1][j]) < .22f && abs(lr[2][j]) < .22f) { val z = (j / w / g) * sw + j % w / g; pe[z] += 1f; for (q in 0..2) co[q][z] += lr[q][j] }
            val rr = max(2, sw / 12); suaviza(pe, sw, sh, rr); for (q in 0..2) suaviza(co[q], sw, sh, rr)
            for (j in ok.indices) if (ok[j]) { val z = (j / w / g) * sw + j % w / g; val pz = pe[z] + .02f; val a = lr[0][j] - co[0][z] / pz; val b = lr[1][j] - co[1][z] / pz; val e2 = lr[2][j] - co[2][z] / pz; val l = (a + b + e2) / 3; val cr = max(abs(a - l), max(abs(b - l), abs(e2 - l))); d[j] = sqrt((l / .16f) * (l / .16f) + (cr / .07f) * (cr / .07f)) }
            // 0 no se sabe, 1 pared, 2 pieza; se ensancha lo que ocupa medio cubito
            val rad = ceil(vox / Mat.norma(c) * L.f * im.esc * .5).toInt().coerceIn(1, 6); val m = ByteArray(w * h); val t = ByteArray(w * h)
            for (j in d.indices) t[j] = if (!ok[j]) 0 else if (d[j] > .85f) 2 else 1
            val t2 = ByteArray(w * h); for (y in 0 until h) for (x in 0 until w) { var q = t[y * w + x]; if (q != 2.toByte()) for (z in max(0, x - rad)..min(w - 1, x + rad)) if (t[y * w + z] == 2.toByte()) { q = 2; break }; t2[y * w + x] = q }
            for (x in 0 until w) for (y in 0 until h) { var q = t2[y * w + x]; if (q != 2.toByte()) for (z in max(0, y - rad)..min(h - 1, y + rad)) if (t2[z * w + x] == 2.toByte()) { q = 2; break }; m[y * w + x] = q }
            masc[k] = m; ensancha[k] = (rad + .7) * Mat.norma(c) / L.f / im.esc; mw[k] = w; mh[k] = h; ox[k] = im.x0; oy[k] = im.y0; aviso("Midiendo", .30f + .35f * hecho.incrementAndGet() / N)
        } })
        // 3) tallado: un cubito es pieza si casi ninguna foto ve pared a través de él
        val nx = ((x1 - x0) / vox).toInt() + 1; val ny = ((y1 - y0) / vox).toInt() + 1; val prof = min(dm * .62, max(lado * .8, .12)); val nz = (prof / vox).toInt() + 1; val G = ByteArray(nx * ny * nz); hecho.set(0)
        todos((0 until nz).map { iz -> { val q = DoubleArray(2); val Z = -(iz + .5) * vox
            for (iy in 0 until ny) for (ix in 0 until nx) { val X = x0 + (ix + .5) * vox; val Y = y0 + (iy + .5) * vox; var si = 0; var no = 0
                for (k in 0 until N) { val i = sel[k]; val R = Rs[i]; val c = cs[i]; val a = X - c[0]; val b = Y - c[1]; val d = Z - c[2]; val w = R[6] * a + R[7] * b + R[8] * d; if (w < .02) continue
                    val uu = (R[0] * a + R[1] * b + R[2] * d) / w; val vv = (R[3] * a + R[4] * b + R[5] * d) / w; if (abs(uu) > 1.1 || abs(vv) > 1.1) continue
                    L.pon(uu, vv, q); val px = ((q[0] - ox[k]) * esc).toInt(); val py = ((q[1] - oy[k]) * esc).toInt(); if (px < 0 || py < 0 || px >= mw[k] || py >= mh[k]) continue
                    when (masc[k][py * mw[k] + px].toInt()) { 2 -> si++; 1 -> { no++; if (no > N * .12) break } } }
                if (si >= N * .45 && no <= .10 * (si + no)) G[(iz * ny + iy) * nx + ix] = 1 }
            aviso("Midiendo", .65f + .30f * hecho.incrementAndGet() / nz) } })
        // 4) el trozo mayor, unido
        val et = IntArray(G.size); var cual = 0; var mejor = 0; var id = 0; val cola = IntArray(G.size)
        for (a in G.indices) { if (G[a] == 0.toByte() || et[a] != 0) continue; id++; var i0 = 0; var i1 = 0; cola[i1++] = a; et[a] = id
            while (i0 < i1) { val p = cola[i0++]; val z = p / (nx * ny); val y = p / nx % ny; val x = p % nx
                for (dz in -1..1) for (dy in -1..1) for (dx in -1..1) { val X = x + dx; val Y = y + dy; val Z = z + dz; if (X < 0 || Y < 0 || Z < 0 || X >= nx || Y >= ny || Z >= nz) continue; val q = (Z * ny + Y) * nx + X; if (G[q] != 0.toByte() && et[q] == 0) { et[q] = id; cola[i1++] = q } } }
            if (i1 > mejor) { mejor = i1; cual = id } }
        require(mejor > 60) { "no se distingue la pieza" }
        // el tallado no ve bien el fondo (las fotos vienen todas de delante): lo ponen los puntos triangulados dentro de la pieza
        val dentro = ArrayList<DoubleArray>(); for (i in 0 until col.puntos.size / 3) { val r = Mat.mv(B, DoubleArray(3) { col.puntos[3 * i + it] - O[it] }); val x = ((r[0] - x0) / vox).toInt(); val y = ((r[1] - y0) / vox).toInt(); val z = (-r[2] / vox).toInt(); if (r[2] < -.004 && x in 0 until nx && y in 0 until ny && z in 0 until nz && et[(z * ny + y) * nx + x] == cual) dentro += r }
        val zs = dentro.map { -it[2] }.sorted(); registro("puntos en la pieza ${zs.size}: fondo " + listOf(.5, .9, .97, .99, .995, .998, 1.0).joinToString { "%.0f%%=%.1f".format(it * 100, (zs.getOrElse(((zs.size - 1) * it).toInt()) { .0 }) * 100) })
        val tallado = (0 until nz).last { z -> (0 until nx * ny).count { et[z * nx * ny + it] == cual } >= 2 }.let { (it + .5) * vox }
        val visto = zs.getOrElse(((zs.size - 1) * .998).toInt()) { .0 }; val sobra = zs.size >= 100 && tallado > visto * 1.2; val hondo = if (sobra) visto else tallado
        if (sobra) { // recorta el aire de delante: cerca de cada punto, la pieza no sale más que los puntos vecinos
            val r = max(2, (lado * .035 / vox).toInt()); val tope = FloatArray(nx * ny); for (d in dentro) { if (-d[2] > hondo) continue; val x = ((d[0] - x0) / vox).toInt(); val y = ((d[1] - y0) / vox).toInt(); for (b in max(0, y - r)..min(ny - 1, y + r)) for (c in max(0, x - r)..min(nx - 1, x + r)) if ((b - y) * (b - y) + (c - x) * (c - x) <= r * r) tope[b * nx + c] = max(tope[b * nx + c], -d[2].toFloat()) }
            for (a in G.indices) if (et[a] == cual) { val t = tope[a % (nx * ny)]; if ((a / (nx * ny)) * vox > (if (t > 0) t.toDouble() + vox else hondo)) et[a] = 0 }
        }
        val hx = IntArray(nx); val hy = IntArray(ny); val sup = ArrayList<Int>()
        for (a in G.indices) if (et[a] == cual) { val z = a / (nx * ny); val y = a / nx % ny; val x = a % nx; hx[x]++; hy[y]++
            if (x == 0 || y == 0 || z == 0 || x == nx - 1 || y == ny - 1 || z == nz - 1 || et[a - 1] != cual || et[a + 1] != cual || et[a - nx] != cual || et[a + nx] != cual || et[a - nx * ny] != cual || et[a + nx * ny] != cual) sup += a }
        val sobrado = ensancha.sorted()[N / 2] // lo que la máscara se ensancha a cada lado
        fun largo(h: IntArray): Double { val a = h.indexOfFirst { it >= 2 }; val b = h.indexOfLast { it >= 2 }; return (b - a + 1) * vox - 2 * sobrado }
        // color para la vista previa: la foto más de frente a cada lado
        val izq = fiables.minByOrNull { cs[it][0] / Mat.norma(cs[it]) }!!; val der = fiables.maxByOrNull { cs[it][0] / Mat.norma(cs[it]) }!!; val tres = listOf(frente, izq, der).map { Pair(it, lee(it, esc)) }
        val salto = max(1, sup.size / 90000); val ss = sup.filterIndexed { i, _ -> i % salto == 0 }; val P = FloatArray(ss.size * 3); val C = IntArray(ss.size); val q = DoubleArray(2)
        for ((k, a) in ss.withIndex()) { val z = a / (nx * ny); val y = a / nx % ny; val x = a % nx; val X = x0 + (x + .5) * vox; val Y = y0 + (y + .5) * vox; val Z = -(z + .5) * vox; P[3 * k] = X.toFloat(); P[3 * k + 1] = Y.toFloat(); P[3 * k + 2] = Z.toFloat(); C[k] = 0x909090
            val at = z < nz - 1 && et[a + nx * ny] == cual; val ord = if (!at) listOf(0) else if (x > 0 && et[a - 1] != cual) listOf(1, 0) else listOf(2, 0)
            for (f in ord) { val (i, im) = tres[f]; val r = Mat.mv(Rs[i], doubleArrayOf(X - cs[i][0], Y - cs[i][1], Z - cs[i][2])); if (r[2] < .02) continue; L.pon(r[0] / r[2], r[1] / r[2], q); val px = ((q[0] - im.x0) * im.esc).toInt(); val py = ((q[1] - im.y0) * im.esc).toInt(); if (px in 0 until im.w && py in 0 until im.h) { C[k] = im.px[py * im.w + px] and 0xffffff; break } } }
        aviso("Listo", 1f)
        registro("pieza $mejor cubitos de ${"%.1f".format(vox * 1000)} mm, ${ss.size} puntos, trozos $id")
        return Medidas(largo(hx), largo(hy), hondo, vox, P, C, B, O, vox * 1000, rms)
    }
}

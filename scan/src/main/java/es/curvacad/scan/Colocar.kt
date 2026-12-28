package es.curvacad.scan

import java.util.Random
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.Callable
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Una foto colocada. R lleva del mundo a la cámara (x derecha, y abajo, z adelante); c es la posición en metros. */
class Vista3(val R: DoubleArray, val c: DoubleArray) { fun copia() = Vista3(R.copyOf(), c.copyOf()) }

/** La misma lente para todas: foco, centro y deformación (k1, k2, p1, p2), en píxeles de la foto entera. */
class Lente(var f: Double, val cx: Double, val cy: Double, val k: DoubleArray = DoubleArray(4)) {
    fun quita(px: Double, py: Double, o: DoubleArray) {
        val x = (px - cx) / f; val y = (py - cy) / f; var u = x; var v = y
        for (i in 0 until 6) { val r = u * u + v * v; val q = 1 + r * (k[0] + r * k[1]); u = (x - 2 * k[2] * u * v - k[3] * (r + 2 * u * u)) / q; v = (y - k[2] * (r + 2 * v * v) - 2 * k[3] * u * v) / q }
        o[0] = u; o[1] = v
    }
    fun pon(u: Double, v: Double, o: DoubleArray) {
        val r = u * u + v * v; val q = 1 + r * (k[0] + r * k[1])
        o[0] = f * (u * q + 2 * k[2] * u * v + k[3] * (r + 2 * u * u)) + cx; o[1] = f * (v * q + k[2] * (r + 2 * v * v) + 2 * k[3] * u * v) + cy
    }
}

class Colocadas(val vistas: Array<Vista3>, val lente: Lente, val puntos: DoubleArray, val largo: IntArray, val error: Double, val porFoto: IntArray, val observaciones: Int)

/** Coloca las fotos: empareja puntos guiándose por la posición del móvil y ajusta todo a la vez. */
class Colocador(private val fotos: List<Rasgos>, inicio: List<Vista3>, private val lente: Lente, private val ancho: Int, private val alto: Int, private val centro: DoubleArray, private val ex: ExecutorService, private val aviso: (String, Float) -> Unit) {
    private val n = fotos.size
    private val ar = inicio.map { it.copia() }
    private val V = Array(n) { inicio[it].copia() }
    private val CEL = 64
    private val gw = ancho / CEL + 1
    private val gh = alto / CEL + 1
    private val rej = fotos.map { r -> // rejilla: comienzo por casilla e índices
        val ini = IntArray(gw * gh + 1); val c = IntArray(r.n) { (r.y[it].toInt() / CEL).coerceIn(0, gh - 1) * gw + (r.x[it].toInt() / CEL).coerceIn(0, gw - 1) }
        for (q in c) ini[q + 1]++
        for (i in 1..gw * gh) ini[i] += ini[i - 1]
        val p = ini.copyOf(); val idx = IntArray(r.n); for (i in 0 until r.n) idx[p[c[i]]++] = i
        Pair(ini, idx)
    }
    private val dist = DoubleArray(n) { i -> sqrt((0..2).sumOf { (V[i].c[it] - centro[it]).let { d -> d * d } }) }

    private fun <T> todos(l: List<() -> T>): List<T> = l.map { t -> ex.submit(Callable { t() }) }.map { it.get() }

    fun parejas(): List<IntArray> {
        val d = Array(n) { i -> DoubleArray(3) { (V[i].c[it] - centro[it]) / dist[i] } }; val s = LinkedHashSet<Int>()
        fun ang(i: Int, j: Int) = acos((d[i][0] * d[j][0] + d[i][1] * d[j][1] + d[i][2] * d[j][2]).coerceIn(-1.0, 1.0))
        for (i in 0 until n) {
            val o = (0 until n).filter { it != i }.sortedBy { ang(i, it) }
            val otra = o.filter { abs(d[it][1] - d[i][1]) > .17 }.take(3)
            for (j in o.take(9) + otra) if (ang(i, j) < .9) s += min(i, j) * n + max(i, j)
        }
        return s.map { intArrayOf(it / n, it % n) }
    }

    private fun punto(a: ByteArray, i: Int, b: ByteArray, j: Int): Int { var s = 0; var p = i * 128; var q = j * 128; val e = p + 128; while (p < e) { s += a[p] * b[q] + a[p + 1] * b[q + 1] + a[p + 2] * b[q + 2] + a[p + 3] * b[q + 3]; p += 4; q += 4 }; return s }

    /** Empareja buscando solo cerca de donde tiene que caer cada punto. Devuelve pares (i, j). */
    private fun empareja(a: Int, b: Int, banda: Float, razon: Float): IntArray {
        val A = fotos[a]; val B = fotos[b]; val va = V[a]; val vb = V[b]; val (ini, idx) = rej[b]
        val mj = IntArray(A.n) { -1 }; val ms = IntArray(A.n); val deB = IntArray(B.n) { -1 }; val sB = IntArray(B.n)
        val o = DoubleArray(2); val e1 = DoubleArray(2); val e2 = DoubleArray(2); val visto = IntArray(gw * gh) { -1 }
        for (i in 0 until A.n) {
            lente.quita(A.x[i].toDouble(), A.y[i].toDouble(), o)
            val r = va.R; val dx = r[0] * o[0] + r[3] * o[1] + r[6]; val dy = r[1] * o[0] + r[4] * o[1] + r[7]; val dz = r[2] * o[0] + r[5] * o[1] + r[8]
            fun cae(z: Double, s: DoubleArray): Boolean {
                val X = va.c[0] + dx * z - vb.c[0]; val Y = va.c[1] + dy * z - vb.c[1]; val Z = va.c[2] + dz * z - vb.c[2]; val q = vb.R
                val w = q[6] * X + q[7] * Y + q[8] * Z; if (w < .05) return false
                lente.pon(((q[0] * X + q[1] * Y + q[2] * Z) / w).coerceIn(-1.5, 1.5), ((q[3] * X + q[4] * Y + q[5] * Z) / w).coerceIn(-1.5, 1.5), s); return true
            }
            if (!cae(dist[a] * .6, e1) || !cae(dist[a] * 1.9, e2)) continue
            val lx = e2[0] - e1[0]; val ly = e2[1] - e1[1]; val L = sqrt(lx * lx + ly * ly).coerceAtLeast(1.0); val ux = lx / L; val uy = ly / L
            var m1 = -1; var m2 = -1; var mk = -1; val rad = (banda / CEL).toInt() + 1; var t = -banda.toDouble()
            while (t <= L + banda) {
                val gx = ((e1[0] + ux * t) / CEL).toInt(); val gy = ((e1[1] + uy * t) / CEL).toInt()
                for (cy in gy - rad..gy + rad) { if (cy !in 0 until gh) continue
                    for (cx in gx - rad..gx + rad) { if (cx !in 0 until gw) continue
                        val c = cy * gw + cx; if (visto[c] == i) continue; visto[c] = i
                        for (p in ini[c] until ini[c + 1]) {
                            val j = idx[p]; val qx = B.x[j] - e1[0]; val qy = B.y[j] - e1[1]; if (abs(qx * uy - qy * ux) > banda) continue
                            val al = qx * ux + qy * uy; if (al < -banda || al > L + banda) continue
                            val s = punto(A.d, i, B.d, j)
                            if (s > m1) { if (mk < 0 || abs(B.x[mk] - B.x[j]) + abs(B.y[mk] - B.y[j]) > 4) m2 = m1; m1 = s; mk = j } else if (s > m2 && abs(B.x[mk] - B.x[j]) + abs(B.y[mk] - B.y[j]) > 4) m2 = s
                        }
                    }
                }
                t += CEL
            }
            if (mk < 0) continue
            val d1 = 131072f - 2 * m1; val d2 = 131072f - 2 * max(m2, 0)
            if (d1 > 52000 || d1 > razon * razon * d2) continue
            mj[i] = mk; ms[i] = m1
            if (deB[mk] < 0 || m1 > sB[mk]) { deB[mk] = i; sB[mk] = m1 }
        }
        val l = ArrayList<Int>(); for (i in 0 until A.n) if (mj[i] >= 0 && deB[mj[i]] == i) { l += i; l += mj[i] }
        return l.toIntArray()
    }

    /** Se queda con los pares que cumplen la geometría entre dos fotos, corrigiendo antes el error del móvil. */
    private fun limpia(a: Int, b: Int, m: IntArray, desde: Double, tope: Double): IntArray {
        val k = m.size / 2; if (k < 12) return IntArray(0)
        val A = fotos[a]; val B = fotos[b]; val p = DoubleArray(4 * k); val o = DoubleArray(2)
        for (i in 0 until k) { lente.quita(A.x[m[2 * i]].toDouble(), A.y[m[2 * i]].toDouble(), o); p[4 * i] = o[0]; p[4 * i + 1] = o[1]; lente.quita(B.x[m[2 * i + 1]].toDouble(), B.y[m[2 * i + 1]].toDouble(), o); p[4 * i + 2] = o[0]; p[4 * i + 3] = o[1] }
        var R = Mat.mxt(V[b].R, V[a].R); val dc = DoubleArray(3) { V[a].c[it] - V[b].c[it] }; var t = Mat.mv(V[b].R, dc); val l0 = Mat.norma(t); if (l0 < 1e-4) return IntArray(0)
        t = DoubleArray(3) { t[it] / l0 }
        val res = DoubleArray(k); val r2 = DoubleArray(k); val J = Array(6) { DoubleArray(k) }
        fun evalua(R: DoubleArray, t: DoubleArray, s: DoubleArray) {
            val E = Mat.mm(doubleArrayOf(.0, -t[2], t[1], t[2], .0, -t[0], -t[1], t[0], .0), R)
            for (i in 0 until k) {
                val x = p[4 * i]; val y = p[4 * i + 1]; val u = p[4 * i + 2]; val v = p[4 * i + 3]
                val a0 = E[0] * x + E[1] * y + E[2]; val a1 = E[3] * x + E[4] * y + E[5]; val a2 = E[6] * x + E[7] * y + E[8]; val b0 = E[0] * u + E[3] * v + E[6]; val b1 = E[1] * u + E[4] * v + E[7]
                s[i] = lente.f * (u * a0 + v * a1 + a2) / sqrt(a0 * a0 + a1 * a1 + b0 * b0 + b1 * b1 + 1e-18)
            }
        }
        var c = desde
        while (true) {
            for (it in 0 until 3) {
                evalua(R, t, res); val H = DoubleArray(36); val g = DoubleArray(6); val h = 1e-6
                for (j in 0 until 6) { val w = DoubleArray(3); val tt = t.copyOf(); if (j < 3) w[j] = h else tt[j - 3] += h; val nt = Mat.norma(tt); for (q in 0..2) tt[q] /= nt; evalua(if (j < 3) Mat.mm(Mat.giro(w), R) else R, tt, r2); for (i in 0 until k) J[j][i] = (r2[i] - res[i]) / h }
                for (i in 0 until k) { val w = 1 / (1 + res[i] * res[i] / (c * c)); for (x in 0 until 6) { val z = J[x][i] * w; g[x] -= z * res[i]; for (y in x until 6) H[x * 6 + y] += z * J[y][i] } }
                for (x in 0 until 6) { for (y in 0 until x) H[x * 6 + y] = H[y * 6 + x]; H[x * 7] += 1e-3 * H[x * 7] + if (x < 3) k * 3e3 * c.coerceAtMost(9.0) / 9 else k * 1e2 }
                val d = Mat.cholesky(H, g, 6) ?: break
                R = Mat.mm(Mat.giro(doubleArrayOf(d[0], d[1], d[2])), R); for (q in 0..2) t[q] += d[3 + q]; val nt = Mat.norma(t); for (q in 0..2) t[q] /= nt
            }
            if (c <= tope) break
            c = max(tope, c * .55)
        }
        evalua(R, t, res); val l = ArrayList<Int>(); for (i in 0 until k) if (abs(res[i]) < tope * 1.6) { l += m[2 * i]; l += m[2 * i + 1] }
        val b2 = l.size / 2; return if (b2 >= 14 && b2 > k * .22) l.toIntArray() else IntArray(0)
    }

    // ---- pistas: el mismo punto en varias fotos
    private var oF = IntArray(0); private var oP = IntArray(0); private var oX = DoubleArray(0); private var oY = DoubleArray(0); private var ini = IntArray(0); private var X = DoubleArray(0); private var viva = BooleanArray(0); private var np = 0
    private fun pistas(l: List<Pair<IntArray, IntArray>>) {
        val base = IntArray(n + 1); for (i in 0 until n) base[i + 1] = base[i] + fotos[i].n
        val pa = IntArray(base[n]) { it }; fun raiz(a: Int): Int { var x = a; while (pa[x] != x) { pa[x] = pa[pa[x]]; x = pa[x] }; return x }
        // se unen primero los pares más parecidos, y nunca dos puntos distintos de la misma foto
        val tot = l.sumOf { it.second.size / 2 }; val ea = IntArray(tot); val eb = IntArray(tot); val or = LongArray(tot); var e = 0
        for ((ab, m) in l) for (i in 0 until m.size / 2) { ea[e] = base[ab[0]] + m[2 * i]; eb[e] = base[ab[1]] + m[2 * i + 1]; or[e] = ((200000L - punto(fotos[ab[0]].d, m[2 * i], fotos[ab[1]].d, m[2 * i + 1])) shl 32) or e.toLong(); e++ }
        or.sort(); val pal = (n + 63) / 64; val con = LongArray(base[n] * pal); for (f in 0 until n) for (i in base[f] until base[f + 1]) con[i * pal + f / 64] = 1L shl (f % 64)
        for (q in or) { val k = (q and 0xffffffffL).toInt(); val x = raiz(ea[k]); val y = raiz(eb[k]); if (x == y) continue
            var choca = false; for (w in 0 until pal) if (con[x * pal + w] and con[y * pal + w] != 0L) { choca = true; break }
            if (choca) continue
            val a = min(x, y); val b = max(x, y); pa[b] = a; for (w in 0 until pal) con[a * pal + w] = con[a * pal + w] or con[b * pal + w] }
        val g = HashMap<Int, ArrayList<Int>>(); for (f in 0 until n) for (i in 0 until fotos[f].n) { val k = base[f] + i; val r = raiz(k); if (r != k || true) g.getOrPut(r) { ArrayList(2) }.add(k) }
        val F = ArrayList<IntArray>()
        for (q in g.values) { if (q.size < 3) continue
            val fs = IntArray(q.size) { i -> var f = base.binarySearch(q[i]); if (f < 0) f = -f - 2; while (base[f + 1] <= q[i]) f++; f }
            val rep = fs.groupBy { it }.filter { it.value.size > 1 }.keys; val k = q.indices.filter { fs[it] !in rep }
            if (k.size >= 3 && rep.size <= k.size / 3) F += k.flatMap { listOf(fs[it], q[it] - base[fs[it]]) }.toIntArray()
        }
        np = F.size; ini = IntArray(np + 1); for (i in 0 until np) ini[i + 1] = ini[i] + F[i].size / 2
        val m = ini[np]; oF = IntArray(m); oP = IntArray(m); oX = DoubleArray(m); oY = DoubleArray(m); viva = BooleanArray(m) { true }; X = DoubleArray(3 * np); var k = 0
        for (i in 0 until np) for (j in 0 until F[i].size / 2) { val f = F[i][2 * j]; val q = F[i][2 * j + 1]; oF[k] = f; oP[k] = i; oX[k] = fotos[f].x[q].toDouble(); oY[k] = fotos[f].y[q].toDouble(); k++ }
    }

    private fun triangula() {
        val o = DoubleArray(2)
        for (p in 0 until np) {
            val A = DoubleArray(9); val b = DoubleArray(3)
            for (k in ini[p] until ini[p + 1]) { if (!viva[k]) continue
                val v = V[oF[k]]; lente.quita(oX[k], oY[k], o); val r = v.R; val d = doubleArrayOf(r[0] * o[0] + r[3] * o[1] + r[6], r[1] * o[0] + r[4] * o[1] + r[7], r[2] * o[0] + r[5] * o[1] + r[8]); val l = Mat.norma(d); for (q in 0..2) d[q] /= l
                for (i in 0..2) for (j in 0..2) { val m = (if (i == j) 1.0 else .0) - d[i] * d[j]; A[i * 3 + j] += m; b[i] += m * v.c[j] }
            }
            for (i in 0..2) { A[i * 4] += 1e-6; b[i] += 1e-6 * centro[i] }
            val s = Mat.cholesky(A, b, 3) ?: centro; for (q in 0..2) X[3 * p + q] = s[q]
        }
    }

    /** Ajuste conjunto de posiciones, lente y puntos. [c] es cuánto se fía de los pares que no cuadran. */
    private fun ajusta(vueltas: Int, c: Double, conLente: Boolean): Double {
        val E = if (conLente) 5 else 0; val N = 6 * n + E; val m = oF.size; val T = 6
        class Suma { val H = DoubleArray(N * N); val g = DoubleArray(N); var coste = .0; var cnt = 0 }
        val trozo = max(1, np / (T * 3) + 1); val pr = 1 / (.03 * .03)
        fun res(v: Vista3, L: Lente, x: Double, y: Double, z: Double, k: Int, J: DoubleArray?, r: DoubleArray): Boolean {
            val R = v.R; val a = x - v.c[0]; val b = y - v.c[1]; val d = z - v.c[2]
            val xc = R[0] * a + R[1] * b + R[2] * d; val yc = R[3] * a + R[4] * b + R[5] * d; val zc = R[6] * a + R[7] * b + R[8] * d; if (zc < .03) return false
            val u = xc / zc; val w = yc / zc; val q = u * u + w * w; val k1 = L.k[0]; val k2 = L.k[1]; val p1 = L.k[2]; val p2 = L.k[3]; val D = 1 + q * (k1 + q * k2)
            val xd = u * D + 2 * p1 * u * w + p2 * (q + 2 * u * u); val yd = w * D + p1 * (q + 2 * w * w) + 2 * p2 * u * w
            r[0] = L.f * xd + L.cx - oX[k]; r[1] = L.f * yd + L.cy - oY[k]
            if (J != null) {
                val dD = 2 * (k1 + 2 * q * k2); val f = L.f
                val xu = f * (D + u * u * dD + 2 * p1 * w + 6 * p2 * u); val xw = f * (u * w * dD + 2 * p1 * u + 2 * p2 * w); val yu = f * (u * w * dD + 2 * p1 * u + 2 * p2 * w); val yw = f * (D + w * w * dD + 6 * p1 * w + 2 * p2 * u)
                val iz = 1 / zc
                for (e in 0..1) { val gu = if (e == 0) xu else yu; val gw_ = if (e == 0) xw else yw
                    val cx = gu * iz; val cy = gw_ * iz; val cz = -(gu * u + gw_ * w) * iz; val o = e * 14
                    // giro a la izquierda: Xc' = Xc + w x Xc
                    J[o] = -cy * zc + cz * yc; J[o + 1] = cx * zc - cz * xc; J[o + 2] = -cx * yc + cy * xc
                    for (j in 0..2) { val dX = cx * R[j] + cy * R[3 + j] + cz * R[6 + j]; J[o + 3 + j] = -dX; J[o + 6 + j] = dX }
                    J[o + 9] = if (e == 0) xd else yd; J[o + 10] = f * (if (e == 0) u else w) * q; J[o + 11] = f * (if (e == 0) u else w) * q * q
                    J[o + 12] = f * (if (e == 0) 2 * u * w else q + 2 * w * w); J[o + 13] = f * (if (e == 0) q + 2 * u * u else 2 * u * w)
                }
            }
            return true
        }
        fun coste(vs: Array<Vista3>, L: Lente, P: DoubleArray): Double {
            val z = todos((0 until np step trozo).map { a -> { var s = .0; val r = DoubleArray(2); for (p in a until min(np, a + trozo)) for (k in ini[p] until ini[p + 1]) if (viva[k]) { s += if (res(vs[oF[k]], L, P[3 * p], P[3 * p + 1], P[3 * p + 2], k, null, r)) Math.log1p((r[0] * r[0] + r[1] * r[1]) / (c * c)) else 12.0 }; s } }).sum()
            var q = .0; for (i in 0 until n) { val e = (0..2).sumOf { (vs[i].c[it] - ar[i].c[it]).let { d -> d * d } }; q += Math.log1p(e * pr) }
            return z + q
        }
        var mu = 1e-4; var act = coste(V, lente, X)
        for (it in 0 until vueltas) {
            val S = todos((0 until np step trozo).map { a -> {
                val s = Suma(); val J = DoubleArray(28); val r = DoubleArray(2)
                val W = ArrayList<DoubleArray>(); val quien = ArrayList<Int>()
                for (p in a until min(np, a + trozo)) {
                    val Hp = DoubleArray(9); val gp = DoubleArray(3); W.clear(); quien.clear(); val WE = DoubleArray(E * 3)
                    for (k in ini[p] until ini[p + 1]) { if (!viva[k] || !res(V[oF[k]], lente, X[3 * p], X[3 * p + 1], X[3 * p + 2], k, J, r)) continue
                        val w = 1 / (1 + (r[0] * r[0] + r[1] * r[1]) / (c * c)) / (c * c); val f = oF[k] * 6; val wc = DoubleArray(18)
                        for (e in 0..1) { val o = e * 14; val rr = r[e] * w
                            for (x in 0..5) { val z = J[o + x] * w; s.g[f + x] -= J[o + x] * rr; for (y in x..5) s.H[(f + x) * N + f + y] += z * J[o + y]; for (y in 0..2) wc[x * 3 + y] += z * J[o + 6 + y]; for (y in 0 until E) s.H[(f + x) * N + 6 * n + y] += z * J[o + 9 + y] }
                            for (x in 0 until E) { val z = J[o + 9 + x] * w; s.g[6 * n + x] -= J[o + 9 + x] * rr; for (y in x until E) s.H[(6 * n + x) * N + 6 * n + y] += z * J[o + 9 + y]; for (y in 0..2) WE[x * 3 + y] += z * J[o + 6 + y] }
                            for (x in 0..2) { gp[x] -= J[o + 6 + x] * rr; for (y in 0..2) Hp[x * 3 + y] += J[o + 6 + x] * w * J[o + 6 + y] }
                        }
                        W += wc; quien += f
                    }
                    if (W.size < 2) continue
                    for (x in 0..2) Hp[x * 4] += mu * Hp[x * 4] + 1e-6
                    val I = Mat.inv3(Hp) ?: continue
                    if (E > 0) { W += WE; quien += 6 * n }
                    val Y = W.map { q -> val z = q.size / 3; DoubleArray(q.size).also { y -> for (x in 0 until z) for (u in 0..2) y[x * 3 + u] = q[x * 3] * I[u] + q[x * 3 + 1] * I[3 + u] + q[x * 3 + 2] * I[6 + u] } }
                    for (x in W.indices) { val y = Y[x]; val dx = y.size / 3; val fx = quien[x]
                        for (u in 0 until dx) s.g[fx + u] -= y[u * 3] * gp[0] + y[u * 3 + 1] * gp[1] + y[u * 3 + 2] * gp[2]
                        for (z in W.indices) { val q = W[z]; val fz = quien[z]; if (fz < fx) continue; val dz = q.size / 3
                            for (u in 0 until dx) for (v in 0 until dz) if (fx + u <= fz + v) s.H[(fx + u) * N + fz + v] -= y[u * 3] * q[v * 3] + y[u * 3 + 1] * q[v * 3 + 1] + y[u * 3 + 2] * q[v * 3 + 2] }
                    }
                }
                s
            } })
            val H = S[0].H; val g = S[0].g; for (q in 1 until S.size) { val h = S[q].H; for (i in H.indices) H[i] += h[i]; for (i in g.indices) g[i] += S[q].g[i] }
            for (i in 0 until n) { val e = (0..2).sumOf { (V[i].c[it] - ar[i].c[it]).let { d -> d * d } }; val w = pr / (1 + e * pr); for (j in 0..2) { H[(6 * i + 3 + j) * (N + 1)] += w; g[6 * i + 3 + j] -= w * (V[i].c[j] - ar[i].c[j]) } }
            for (i in 0 until N) for (j in 0 until i) H[i * N + j] = H[j * N + i]
            for (i in 0 until N) H[i * (N + 1)] += mu * H[i * (N + 1)] + 1e-9
            if (E > 0) { H[(6 * n + 1) * (N + 1)] += 4.0; H[(6 * n + 2) * (N + 1)] += 4.0; H[(6 * n + 3) * (N + 1)] += 1e4; H[(6 * n + 4) * (N + 1)] += 1e4 }
            val d = Mat.cholesky(H, g, N); if (d == null) { mu *= 10; continue }
            val V2 = Array(n) { i -> Vista3(Mat.mm(Mat.giro(doubleArrayOf(d[6 * i], d[6 * i + 1], d[6 * i + 2])), V[i].R), DoubleArray(3) { V[i].c[it] + d[6 * i + 3 + it] }) }
            val L2 = Lente(lente.f, lente.cx, lente.cy, lente.k.copyOf()); if (E > 0) { L2.f += d[6 * n]; for (j in 0..3) L2.k[j] += d[6 * n + 1 + j] }
            // puntos: resolver cada uno con las cámaras nuevas (dos pasos)
            val X2 = X.copyOf()
            todos((0 until np step trozo).map { a -> { val J = DoubleArray(28); val r = DoubleArray(2)
                for (p in a until min(np, a + trozo)) for (q in 0 until 2) { val Hp = DoubleArray(9); val gp = DoubleArray(3); var z = 0
                    for (k in ini[p] until ini[p + 1]) { if (!viva[k] || !res(V2[oF[k]], L2, X2[3 * p], X2[3 * p + 1], X2[3 * p + 2], k, J, r)) continue; z++
                        val w = 1 / (1 + (r[0] * r[0] + r[1] * r[1]) / (c * c)); for (e in 0..1) for (x in 0..2) { gp[x] -= J[e * 14 + 6 + x] * w * r[e]; for (y in 0..2) Hp[x * 3 + y] += J[e * 14 + 6 + x] * w * J[e * 14 + 6 + y] } }
                    if (z < 2) continue; for (x in 0..2) Hp[x * 4] += 1e-3 * Hp[x * 4] + 1e-6; val I = Mat.inv3(Hp) ?: continue; val s = Mat.mv(I, gp); val l = Mat.norma(s); val t = if (l > .05) .05 / l else 1.0; for (x in 0..2) X2[3 * p + x] += s[x] * t } } })
            val nu = coste(V2, L2, X2)
            if (nu < act) { for (i in 0 until n) V[i] = V2[i]; lente.f = L2.f; for (j in 0..3) lente.k[j] = L2.k[j]; X = X2; val mejora = (act - nu) / act; act = nu; mu = max(1e-9, mu * .3); if (mejora < 1e-4) break } else { mu *= 8; if (mu > 1e3) break }
        }
        return act
    }

    private fun residuos(): DoubleArray { val o = DoubleArray(2); return DoubleArray(oF.size) { k -> val v = V[oF[k]]; val p = oP[k]; val q = Mat.mv(v.R, DoubleArray(3) { X[3 * p + it] - v.c[it] }); if (q[2] < .03) 1e6 else { lente.pon(q[0] / q[2], q[1] / q[2], o); val a = o[0] - oX[k]; val b = o[1] - oY[k]; sqrt(a * a + b * b) } } }
    private fun poda(t: Double): Int { val r = residuos(); var c = 0; for (p in 0 until np) { var z = 0; for (k in ini[p] until ini[p + 1]) { viva[k] = r[k] < t; if (viva[k]) z++ }; if (z < 3) for (k in ini[p] until ini[p + 1]) viva[k] = false else c += z }; return c }

    fun coloca(registro: (String) -> Unit = {}): Colocadas {
        val par = parejas(); registro("parejas ${par.size}")
        fun ronda(banda: Float, razon: Float, desde: Double, tope: Double, nombre: String, a0: Float, a1: Float) {
            var h = 0; val z = java.util.concurrent.atomic.AtomicInteger()
            val l = todos(par.map { ab -> { val m = limpia(ab[0], ab[1], empareja(ab[0], ab[1], banda, razon), desde, tope); val k = z.incrementAndGet(); if (k % 12 == 0) aviso(nombre, a0 + (a1 - a0) * k / par.size); Pair(ab, m) } }).filter { it.second.isNotEmpty() }
            h = l.sumOf { it.second.size / 2 }; pistas(l); registro("$nombre: ${l.size} parejas buenas, $h pares, $np puntos, ${oF.size} vistas")
        }
        ronda(120f, .80f, 60.0, 3.0, "Emparejando", 0f, .55f)
        aviso("Ajustando", .55f); triangula(); ajusta(12, 40.0, false); triangula(); ajusta(12, 10.0, false); ajusta(10, 4.0, true)
        poda(12.0); ajusta(10, 2.0, true); registro("primer ajuste: mediana ${"%.2f".format(mediana())} px, foco ${"%.0f".format(lente.f)}")
        for (i in 0 until n) dist[i] = sqrt((0..2).sumOf { (V[i].c[it] - centro[it]).let { d -> d * d } })
        ronda(12f, .84f, 5.0, 2.0, "Afinando", .62f, .88f)
        aviso("Ajustando", .88f); triangula(); ajusta(8, 6.0, true); poda(8.0); ajusta(10, 2.0, true); poda(3.5); ajusta(12, 1.2, true); val m = poda(3.0)
        val cu = IntArray(n); for (k in oF.indices) if (viva[k]) cu[oF[k]]++
        val vis = (0 until np).filter { p -> (ini[p] until ini[p + 1]).any { viva[it] } }
        aviso("Colocadas", 1f)
        return Colocadas(Array(n) { V[it].copia() }, lente, DoubleArray(3 * vis.size) { X[3 * vis[it / 3] + it % 3] }, IntArray(vis.size) { i -> (ini[vis[i]] until ini[vis[i] + 1]).count { viva[it] } }, media(), cu, m)
    }
    private fun media(): Double { val r = residuos(); var s = .0; var c = 0; for (k in r.indices) if (viva[k]) { s += r[k]; c++ }; return if (c > 0) s / c else 99.0 }
    private fun mediana(): Double { val r = residuos().filterIndexed { i, _ -> viva[i] }.sorted(); return if (r.isEmpty()) 99.0 else r[r.size / 2] }
}

/** Cuentas pequeñas con matrices de 3×3 por filas. */
object Mat {
    fun mm(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> val r = i / 3; val c = i % 3; a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c] }
    fun mxt(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> val r = i / 3; val c = i % 3; a[r * 3] * b[c * 3] + a[r * 3 + 1] * b[c * 3 + 1] + a[r * 3 + 2] * b[c * 3 + 2] }
    fun mv(a: DoubleArray, v: DoubleArray) = DoubleArray(3) { a[it * 3] * v[0] + a[it * 3 + 1] * v[1] + a[it * 3 + 2] * v[2] }
    fun norma(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
    fun giro(w: DoubleArray): DoubleArray { val t = norma(w); if (t < 1e-12) return doubleArrayOf(1.0, -w[2], w[1], w[2], 1.0, -w[0], -w[1], w[0], 1.0); val x = w[0] / t; val y = w[1] / t; val z = w[2] / t; val c = cos(t); val s = sin(t); val d = 1 - c; return doubleArrayOf(c + x * x * d, x * y * d - z * s, x * z * d + y * s, y * x * d + z * s, c + y * y * d, y * z * d - x * s, z * x * d - y * s, z * y * d + x * s, c + z * z * d) }
    fun inv3(a: DoubleArray): DoubleArray? { val c0 = a[4] * a[8] - a[5] * a[7]; val c1 = a[5] * a[6] - a[3] * a[8]; val c2 = a[3] * a[7] - a[4] * a[6]; val d = a[0] * c0 + a[1] * c1 + a[2] * c2; if (abs(d) < 1e-30) return null; return doubleArrayOf(c0 / d, (a[2] * a[7] - a[1] * a[8]) / d, (a[1] * a[5] - a[2] * a[4]) / d, c1 / d, (a[0] * a[8] - a[2] * a[6]) / d, (a[2] * a[3] - a[0] * a[5]) / d, c2 / d, (a[1] * a[6] - a[0] * a[7]) / d, (a[0] * a[4] - a[1] * a[3]) / d) }
    /** Resuelve A x = b con A simétrica positiva. Machaca A. */
    fun cholesky(A: DoubleArray, b: DoubleArray, n: Int): DoubleArray? {
        for (j in 0 until n) {
            val oj = j * n; var d = A[oj + j]; for (k in 0 until j) d -= A[oj + k] * A[oj + k]
            if (!(d > 1e-300)) return null
            val l = sqrt(d); A[oj + j] = l
            for (i in j + 1 until n) { val oi = i * n; var s = A[oi + j]; for (k in 0 until j) s -= A[oi + k] * A[oj + k]; A[oi + j] = s / l }
        }
        val x = b.copyOf(n); for (i in 0 until n) { var s = x[i]; for (k in 0 until i) s -= A[i * n + k] * x[k]; x[i] = s / A[i * n + i] }
        for (i in n - 1 downTo 0) { var s = x[i]; for (k in i + 1 until n) s -= A[k * n + i] * x[k]; x[i] = s / A[i * n + i] }
        return x
    }
}

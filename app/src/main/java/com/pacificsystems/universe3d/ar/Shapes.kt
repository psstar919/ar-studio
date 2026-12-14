package com.pacificsystems.universe3d.ar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A triangle mesh (3 vertices per triangle, no index), in metres, with per-vertex normals. */
class Mesh(val pos: FloatArray, val nor: FloatArray) {
    val min = FloatArray(3) { Float.MAX_VALUE }
    val max = FloatArray(3) { -Float.MAX_VALUE }
    init {
        for (i in 0 until pos.size / 3) for (k in 0..2) { min[k] = minOf(min[k], pos[i * 3 + k]); max[k] = maxOf(max[k], pos[i * 3 + k]) }
        if (pos.isEmpty()) for (k in 0..2) { min[k] = 0f; max[k] = 0f }
    }
    fun size(k: Int) = max[k] - min[k]
    val triangles get() = pos.size / 9

    /** Same mesh moved so its bounding-box centre is at 0,0,0. Returns mesh + the centre that was removed. */
    fun centred(): Pair<Mesh, FloatArray> {
        val c = FloatArray(3) { (min[it] + max[it]) / 2f }
        val p = FloatArray(pos.size) { pos[it] - c[it % 3] }
        return Mesh(p, nor.copyOf()) to c
    }
}

/** Growable float list (no boxing). */
private class FBuf(cap: Int = 1024) {
    var a = FloatArray(cap); var n = 0
    fun add(v: Float) { if (n == a.size) a = a.copyOf(a.size * 2); a[n++] = v }
    fun arr() = a.copyOf(n)
}

private class Builder {
    val p = FBuf(); val n = FBuf()
    fun v(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float) { p.add(x); p.add(y); p.add(z); n.add(nx); n.add(ny); n.add(nz) }
    fun v(q: FloatArray, nn: FloatArray) = v(q[0], q[1], q[2], nn[0], nn[1], nn[2])

    /** Flat triangle; the normal is turned to face away from [inside]. */
    fun flat(a: FloatArray, b: FloatArray, c: FloatArray, inside: FloatArray) {
        var nn = norm(cross(sub(b, a), sub(c, a)))
        val cen = floatArrayOf((a[0] + b[0] + c[0]) / 3, (a[1] + b[1] + c[1]) / 3, (a[2] + b[2] + c[2]) / 3)
        if (dot(nn, sub(cen, inside)) < 0) nn = floatArrayOf(-nn[0], -nn[1], -nn[2])
        v(a, nn); v(b, nn); v(c, nn)
    }
    fun quadFlat(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, inside: FloatArray) { flat(a, b, c, inside); flat(a, c, d, inside) }
    fun mesh() = Mesh(p.arr(), n.arr())
}

private fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
private fun norm(a: FloatArray): FloatArray { val l = sqrt(dot(a, a)).coerceAtLeast(1e-9f); return floatArrayOf(a[0] / l, a[1] / l, a[2] / l) }

object Shapes {
    private val O = floatArrayOf(0f, 0f, 0f)

    /** Unit cube, -0.5..0.5. */
    fun box(): Mesh {
        val b = Builder(); val h = 0.5f
        fun p(x: Int, y: Int, z: Int) = floatArrayOf(if (x == 1) h else -h, if (y == 1) h else -h, if (z == 1) h else -h)
        b.quadFlat(p(0, 0, 1), p(1, 0, 1), p(1, 1, 1), p(0, 1, 1), O)
        b.quadFlat(p(1, 0, 0), p(0, 0, 0), p(0, 1, 0), p(1, 1, 0), O)
        b.quadFlat(p(1, 0, 1), p(1, 0, 0), p(1, 1, 0), p(1, 1, 1), O)
        b.quadFlat(p(0, 0, 0), p(0, 0, 1), p(0, 1, 1), p(0, 1, 0), O)
        b.quadFlat(p(0, 1, 1), p(1, 1, 1), p(1, 1, 0), p(0, 1, 0), O)
        b.quadFlat(p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1), O)
        return b.mesh()
    }

    /** Unit sphere (diameter 1), smooth. */
    fun sphere(seg: Int = 40, rings: Int = 20): Mesh {
        val b = Builder()
        fun pt(i: Int, j: Int): FloatArray { val th = PI * i / rings; val ph = 2 * PI * j / seg
            return floatArrayOf((sin(th) * cos(ph)).toFloat(), cos(th).toFloat(), (sin(th) * sin(ph)).toFloat()) }
        for (i in 0 until rings) for (j in 0 until seg) {
            val a = pt(i, j); val c = pt(i + 1, j); val d = pt(i + 1, j + 1); val e = pt(i, j + 1)
            for (q in listOf(a, c, d, a, d, e)) b.v(q[0] * 0.5f, q[1] * 0.5f, q[2] * 0.5f, q[0], q[1], q[2])
        }
        return b.mesh()
    }

    /** Unit cylinder: diameter 1, height 1 (Y), smooth sides. */
    fun cylinder(seg: Int = 48): Mesh {
        val b = Builder(); val h = 0.5f
        for (j in 0 until seg) {
            val a0 = 2 * PI * j / seg; val a1 = 2 * PI * (j + 1) / seg
            val c0 = cos(a0).toFloat(); val s0 = sin(a0).toFloat(); val c1 = cos(a1).toFloat(); val s1 = sin(a1).toFloat()
            val n0 = floatArrayOf(c0, 0f, s0); val n1 = floatArrayOf(c1, 0f, s1)
            val p00 = floatArrayOf(c0 * h, -h, s0 * h); val p01 = floatArrayOf(c0 * h, h, s0 * h)
            val p10 = floatArrayOf(c1 * h, -h, s1 * h); val p11 = floatArrayOf(c1 * h, h, s1 * h)
            b.v(p00, n0); b.v(p10, n1); b.v(p11, n1); b.v(p00, n0); b.v(p11, n1); b.v(p01, n0)
            val up = floatArrayOf(0f, 1f, 0f); val dn = floatArrayOf(0f, -1f, 0f)
            b.v(floatArrayOf(0f, h, 0f), up); b.v(p01, up); b.v(p11, up)
            b.v(floatArrayOf(0f, -h, 0f), dn); b.v(p10, dn); b.v(p00, dn)
        }
        return b.mesh()
    }

    /** Unit cone: base diameter 1 at y=-0.5, tip at y=+0.5. */
    fun cone(seg: Int = 48): Mesh {
        val b = Builder(); val h = 0.5f; val tip = floatArrayOf(0f, h, 0f)
        for (j in 0 until seg) {
            val a0 = 2 * PI * j / seg; val a1 = 2 * PI * (j + 1) / seg; val am = (a0 + a1) / 2
            fun n(a: Double) = norm(floatArrayOf(cos(a).toFloat(), 0.5f, sin(a).toFloat()))
            val p0 = floatArrayOf(cos(a0).toFloat() * h, -h, sin(a0).toFloat() * h); val p1 = floatArrayOf(cos(a1).toFloat() * h, -h, sin(a1).toFloat() * h)
            b.v(p0, n(a0)); b.v(p1, n(a1)); b.v(tip, n(am))
            val dn = floatArrayOf(0f, -1f, 0f); b.v(floatArrayOf(0f, -h, 0f), dn); b.v(p1, dn); b.v(p0, dn)
        }
        return b.mesh()
    }

    /** Square pyramid, base 1 x 1, height 1. */
    fun pyramid(): Mesh {
        val b = Builder(); val h = 0.5f; val tip = floatArrayOf(0f, h, 0f); val inside = floatArrayOf(0f, -0.25f, 0f)
        val c = listOf(floatArrayOf(-h, -h, -h), floatArrayOf(h, -h, -h), floatArrayOf(h, -h, h), floatArrayOf(-h, -h, h))
        for (i in 0..3) b.flat(c[i], c[(i + 1) % 4], tip, inside)
        b.quadFlat(c[0], c[1], c[2], c[3], floatArrayOf(0f, 0f, 0f))
        return b.mesh()
    }

    /** Torus (ring) lying flat: outer diameter 1, tube thickness 0.3. */
    fun torus(seg: Int = 64, sides: Int = 24, major: Float = 0.35f, minor: Float = 0.15f): Mesh {
        val b = Builder()
        fun pt(i: Int, j: Int): Pair<FloatArray, FloatArray> {
            val u = 2 * PI * i / seg; val v = 2 * PI * j / sides
            val nx = (cos(v) * cos(u)).toFloat(); val ny = sin(v).toFloat(); val nz = (cos(v) * sin(u)).toFloat()
            val r = major + minor * cos(v).toFloat()
            return floatArrayOf(r * cos(u).toFloat(), minor * ny, r * sin(u).toFloat()) to floatArrayOf(nx, ny, nz)
        }
        for (i in 0 until seg) for (j in 0 until sides) {
            val a = pt(i, j); val c = pt(i + 1, j); val d = pt(i + 1, j + 1); val e = pt(i, j + 1)
            for (q in listOf(a, c, d, a, d, e)) b.v(q.first, q.second)
        }
        return b.mesh()
    }

    /** A round tube following a 3D path (drawn strokes). */
    fun tube(path: List<FloatArray>, r: Float, sides: Int = 14): Mesh? {
        if (path.size < 2) return null
        val b = Builder()
        // parallel-transport frames
        val tangents = path.indices.map { i ->
            val a = path[maxOf(0, i - 1)]; val c = path[minOf(path.size - 1, i + 1)]; norm(sub(c, a))
        }
        var nrm = norm(cross(tangents[0], if (abs(tangents[0][1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)))
        val rings = ArrayList<Array<Pair<FloatArray, FloatArray>>>()
        for (i in path.indices) {
            val t = tangents[i]
            nrm = norm(sub(nrm, floatArrayOf(t[0] * dot(nrm, t), t[1] * dot(nrm, t), t[2] * dot(nrm, t))))
            val bin = cross(t, nrm)
            rings += Array(sides) { k ->
                val a = 2 * PI * k / sides; val cs = cos(a).toFloat(); val sn = sin(a).toFloat()
                val n = floatArrayOf(nrm[0] * cs + bin[0] * sn, nrm[1] * cs + bin[1] * sn, nrm[2] * cs + bin[2] * sn)
                floatArrayOf(path[i][0] + n[0] * r, path[i][1] + n[1] * r, path[i][2] + n[2] * r) to n
            }
        }
        for (i in 0 until rings.size - 1) for (k in 0 until sides) {
            val a = rings[i][k]; val c = rings[i + 1][k]; val d = rings[i + 1][(k + 1) % sides]; val e = rings[i][(k + 1) % sides]
            for (q in listOf(a, c, d, a, d, e)) b.v(q.first, q.second)
        }
        // end caps
        for ((ri, pi, sgn) in listOf(Triple(0, 0, -1f), Triple(rings.size - 1, path.size - 1, 1f))) {
            val t = tangents[pi]; val n = floatArrayOf(t[0] * sgn, t[1] * sgn, t[2] * sgn)
            for (k in 0 until sides) { b.v(path[pi], n); b.v(rings[ri][k].first, n); b.v(rings[ri][(k + 1) % sides].first, n) }
        }
        return b.mesh()
    }

    /** Solid from a closed outline drawn on the floor (x, z), raised to [height]. */
    fun prism(outline: List<FloatArray>, height: Float): Mesh? {
        var poly = outline.map { floatArrayOf(it[0], it[1]) }
        if (poly.size < 3) return null
        var area = 0f
        for (i in poly.indices) { val a = poly[i]; val c = poly[(i + 1) % poly.size]; area += a[0] * c[1] - c[0] * a[1] }
        if (abs(area) < 1e-7f) return null
        if (area < 0) { poly = poly.reversed(); area = -area }
        val tris = earClip(poly) ?: return null
        val b = Builder(); val up = floatArrayOf(0f, 1f, 0f); val dn = floatArrayOf(0f, -1f, 0f)
        for (t in tris) {
            for (i in t) b.v(floatArrayOf(poly[i][0], height, poly[i][1]), up)
            for (i in t.reversed()) b.v(floatArrayOf(poly[i][0], 0f, poly[i][1]), dn)
        }
        for (i in poly.indices) {
            val a = poly[i]; val c = poly[(i + 1) % poly.size]
            val dx = c[0] - a[0]; val dz = c[1] - a[1]; val l = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-9f)
            val n = floatArrayOf(dz / l, 0f, -dx / l)
            val a0 = floatArrayOf(a[0], 0f, a[1]); val a1 = floatArrayOf(a[0], height, a[1]); val c0 = floatArrayOf(c[0], 0f, c[1]); val c1 = floatArrayOf(c[0], height, c[1])
            b.v(a0, n); b.v(c0, n); b.v(c1, n); b.v(a0, n); b.v(c1, n); b.v(a1, n)
        }
        return b.mesh()
    }

    /** Spin a side profile (r = distance from the axis, y = height) around the Y axis: vases, bottles, rings, knobs. */
    fun lathe(profile: List<FloatArray>, seg: Int = 64): Mesh? {
        if (profile.size < 2) return null
        val m = profile.size
        // smooth 2D normals of the profile, turned to face away from the axis
        val n2 = Array(m) { i ->
            val a = profile[maxOf(0, i - 1)]; val c = profile[minOf(m - 1, i + 1)]
            val dr = c[0] - a[0]; val dy = c[1] - a[1]; val l = sqrt(dr * dr + dy * dy).coerceAtLeast(1e-9f)
            floatArrayOf(dy / l, -dr / l)
        }
        if (n2.sumOf { it[0].toDouble() } < 0) for (v in n2) { v[0] = -v[0]; v[1] = -v[1] }
        val b = Builder()
        for (j in 0 until seg) {
            val a0 = 2 * PI * j / seg; val a1 = 2 * PI * (j + 1) / seg
            val c0 = cos(a0).toFloat(); val s0 = sin(a0).toFloat(); val c1 = cos(a1).toFloat(); val s1 = sin(a1).toFloat()
            for (i in 0 until m - 1) {
                val p = profile[i]; val q = profile[i + 1]; val np = n2[i]; val nq = n2[i + 1]
                val A = floatArrayOf(p[0] * c0, p[1], p[0] * s0); val B = floatArrayOf(q[0] * c0, q[1], q[0] * s0)
                val C = floatArrayOf(q[0] * c1, q[1], q[0] * s1); val D = floatArrayOf(p[0] * c1, p[1], p[0] * s1)
                val nA = floatArrayOf(np[0] * c0, np[1], np[0] * s0); val nB = floatArrayOf(nq[0] * c0, nq[1], nq[0] * s0)
                val nC = floatArrayOf(nq[0] * c1, nq[1], nq[0] * s1); val nD = floatArrayOf(np[0] * c1, np[1], np[0] * s1)
                b.v(A, nA); b.v(B, nB); b.v(C, nC); b.v(A, nA); b.v(C, nC); b.v(D, nD)
            }
        }
        return b.mesh()
    }

    /** Join several meshes into one. */
    fun merge(list: List<Mesh>): Mesh {
        val p = FloatArray(list.sumOf { it.pos.size }); val n = FloatArray(p.size); var o = 0
        for (m in list) { m.pos.copyInto(p, o); m.nor.copyInto(n, o); o += m.pos.size }
        return Mesh(p, n)
    }

    /** Triangulate a counter-clockwise simple polygon. */
    private fun earClip(p: List<FloatArray>): List<IntArray>? {
        val idx = p.indices.toMutableList(); val out = ArrayList<IntArray>()
        fun crossZ(a: FloatArray, b: FloatArray, c: FloatArray) = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
        fun inside(q: FloatArray, a: FloatArray, b: FloatArray, c: FloatArray) = crossZ(a, b, q) >= 0 && crossZ(b, c, q) >= 0 && crossZ(c, a, q) >= 0
        var guard = 0
        while (idx.size > 3 && guard++ < 20000) {
            var clipped = false
            for (k in idx.indices) {
                val i0 = idx[(k - 1 + idx.size) % idx.size]; val i1 = idx[k]; val i2 = idx[(k + 1) % idx.size]
                if (crossZ(p[i0], p[i1], p[i2]) <= 0) continue
                if (idx.any { it != i0 && it != i1 && it != i2 && inside(p[it], p[i0], p[i1], p[i2]) }) continue
                out += intArrayOf(i0, i1, i2); idx.removeAt(k); clipped = true; break
            }
            if (!clipped) { // messy outline: fan the rest
                for (k in 1 until idx.size - 1) out += intArrayOf(idx[0], idx[k], idx[k + 1]); return out
            }
        }
        if (idx.size == 3) out += intArrayOf(idx[0], idx[1], idx[2])
        return out
    }
}

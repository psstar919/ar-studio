package com.pacificsystems.universe3d.ar

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Turns STL (binary / ASCII) and OBJ files into GLB so they can be shown like any glTF model.
 * GLB / GLTF files are used as they are.
 */
object MeshImport {

    fun toGlb(name: String, bytes: ByteArray): ByteArray? {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".glb") || lower.endsWith(".gltf") -> bytes
            lower.endsWith(".stl") -> stl(bytes)?.let { glb(it.first, it.second) }
            lower.endsWith(".obj") -> obj(String(bytes))?.let { glb(it.first, it.second) }
            isGlb(bytes) -> bytes
            else -> stl(bytes)?.let { glb(it.first, it.second) }
        }
    }

    /** STL / OBJ as editable triangles (positions + normals). GLB is not editable here. */
    fun parseMesh(name: String, bytes: ByteArray): Pair<FloatArray, FloatArray>? {
        val lower = name.lowercase()
        if (lower.endsWith(".glb") || lower.endsWith(".gltf") || isGlb(bytes)) return null
        return if (lower.endsWith(".obj")) obj(String(bytes)) else stl(bytes)
    }

    private fun isGlb(b: ByteArray) = b.size > 4 && b[0] == 'g'.code.toByte() && b[1] == 'l'.code.toByte() && b[2] == 'T'.code.toByte() && b[3] == 'F'.code.toByte()

    // ---------- STL
    private fun stl(b: ByteArray): Pair<FloatArray, FloatArray>? {
        val head = String(b, 0, minOf(b.size, 256)).trimStart()
        if (b.size >= 84) {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val n = bb.getInt(80)
            if (n > 0 && 84L + n * 50L == b.size.toLong()) {
                val pos = FloatArray(n * 9); val nor = FloatArray(n * 9)
                for (t in 0 until n) {
                    val o = 84 + t * 50
                    val nx = bb.getFloat(o); val ny = bb.getFloat(o + 4); val nz = bb.getFloat(o + 8)
                    for (v in 0 until 3) {
                        pos[t * 9 + v * 3] = bb.getFloat(o + 12 + v * 12)
                        pos[t * 9 + v * 3 + 1] = bb.getFloat(o + 16 + v * 12)
                        pos[t * 9 + v * 3 + 2] = bb.getFloat(o + 20 + v * 12)
                        nor[t * 9 + v * 3] = nx; nor[t * 9 + v * 3 + 1] = ny; nor[t * 9 + v * 3 + 2] = nz
                    }
                }
                return fixNormals(pos, nor)
            }
        }
        if (!head.startsWith("solid")) return null
        val verts = ArrayList<Float>()
        for (line in String(b).lineSequence()) {
            val t = line.trim()
            if (t.startsWith("vertex")) t.split(Regex("\\s+")).drop(1).take(3).forEach { verts += it.toFloat() }
        }
        if (verts.size < 9) return null
        val pos = verts.toFloatArray()
        return fixNormals(pos, FloatArray(pos.size))
    }

    // ---------- OBJ (triangulates polygons)
    private fun obj(text: String): Pair<FloatArray, FloatArray>? {
        val v = ArrayList<FloatArray>(); val out = ArrayList<Float>()
        for (line in text.lineSequence()) {
            val t = line.trim().split(Regex("\\s+"))
            when (t.firstOrNull()) {
                "v" -> if (t.size >= 4) v += floatArrayOf(t[1].toFloat(), t[2].toFloat(), t[3].toFloat())
                "f" -> {
                    val idx = t.drop(1).map { val i = it.substringBefore('/').toInt(); if (i < 0) v.size + i else i - 1 }
                    for (k in 1 until idx.size - 1) for (i in intArrayOf(idx[0], idx[k], idx[k + 1])) v.getOrNull(i)?.let { out += it.toList() }
                }
            }
        }
        if (out.size < 9) return null
        val pos = out.toFloatArray()
        return fixNormals(pos, FloatArray(pos.size))
    }

    /** Computes flat normals where missing. */
    private fun fixNormals(pos: FloatArray, nor: FloatArray): Pair<FloatArray, FloatArray> {
        for (t in 0 until pos.size / 9) {
            val o = t * 9
            if (nor[o] * nor[o] + nor[o + 1] * nor[o + 1] + nor[o + 2] * nor[o + 2] > 0.5f) continue
            val ax = pos[o + 3] - pos[o]; val ay = pos[o + 4] - pos[o + 1]; val az = pos[o + 5] - pos[o + 2]
            val bx = pos[o + 6] - pos[o]; val by = pos[o + 7] - pos[o + 1]; val bz = pos[o + 8] - pos[o + 2]
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f); nx /= l; ny /= l; nz /= l
            for (v in 0 until 3) { nor[o + v * 3] = nx; nor[o + v * 3 + 1] = ny; nor[o + v * 3 + 2] = nz }
        }
        return pos to nor
    }

    // ---------- simple shapes for games (sphere, box, cylinder) with a colour
    fun sphereGlb(r: Float, rgb: FloatArray, metal: Float = 0.2f, rough: Float = 0.3f, emissive: Boolean = false): ByteArray {
        val seg = 24; val rings = 16; val p = ArrayList<Float>(); val n = ArrayList<Float>()
        fun v(i: Int, j: Int): FloatArray { val th = Math.PI * i / rings; val ph = 2 * Math.PI * j / seg
            return floatArrayOf((kotlin.math.sin(th) * kotlin.math.cos(ph)).toFloat(), kotlin.math.cos(th).toFloat(), (kotlin.math.sin(th) * kotlin.math.sin(ph)).toFloat()) }
        for (i in 0 until rings) for (j in 0 until seg) {
            val a = v(i, j); val b = v(i + 1, j); val c = v(i + 1, j + 1); val d = v(i, j + 1)
            for (q in listOf(a, b, c, a, c, d)) { p += q.map { it * r }; n += q.toList() }
        }
        return glb(p.toFloatArray(), n.toFloatArray(), rgb, metal, rough, emissive)
    }

    fun boxGlb(sx: Float, sy: Float, sz: Float, rgb: FloatArray, metal: Float = 0.1f, rough: Float = 0.4f, emissive: Boolean = false, yOffset: Float = 0f): ByteArray {
        val p = ArrayList<Float>(); val n = ArrayList<Float>()
        val faces = arrayOf(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), floatArrayOf(-1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f),
            floatArrayOf(0f, 1f, 0f, 0f, 0f, 1f, 1f, 0f, 0f), floatArrayOf(0f, -1f, 0f, 0f, 0f, -1f, 1f, 0f, 0f),
            floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f), floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, 1f, 0f))
        for (f in faces) {
            val corners = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (u, w) ->
                floatArrayOf((f[0] + f[3] * u + f[6] * w) * sx / 2, (f[1] + f[4] * u + f[7] * w) * sy / 2 + yOffset, (f[2] + f[5] * u + f[8] * w) * sz / 2) }
            for (k in intArrayOf(0, 1, 2, 0, 2, 3)) { p += corners[k].toList(); n += listOf(f[0], f[1], f[2]) }
        }
        return glb(p.toFloatArray(), n.toFloatArray(), rgb, metal, rough, emissive)
    }

    // ---------- GLB writer (one mesh, one material)
    private fun glb(pos: FloatArray, nor: FloatArray): ByteArray = glb(pos, nor, floatArrayOf(0.86f, 0.88f, 0.92f), 0.85f, 0.25f, false)

    fun glb(pos: FloatArray, nor: FloatArray, rgb: FloatArray, metal: Float, rough: Float, emissive: Boolean): ByteArray {
        val n = pos.size / 3
        val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until n) for (k in 0 until 3) { mn[k] = minOf(mn[k], pos[i * 3 + k]); mx[k] = maxOf(mx[k], pos[i * 3 + k]) }
        val bin = ByteBuffer.allocate(n * 24).order(ByteOrder.LITTLE_ENDIAN)
        for (f in pos) bin.putFloat(f)
        for (f in nor) bin.putFloat(f)
        val binLen = n * 24
        val json = """{"asset":{"version":"2.0","generator":"3D Universe"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],
"meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1},"material":0}]}],
"materials":[{"doubleSided":true,${if (emissive) "\"emissiveFactor\":[${rgb[0]},${rgb[1]},${rgb[2]}]," else ""}"pbrMetallicRoughness":{"baseColorFactor":[${rgb[0]},${rgb[1]},${rgb[2]},1],"metallicFactor":$metal,"roughnessFactor":$rough}}],
"accessors":[{"bufferView":0,"componentType":5126,"count":$n,"type":"VEC3","min":[${mn[0]},${mn[1]},${mn[2]}],"max":[${mx[0]},${mx[1]},${mx[2]}]},
{"bufferView":1,"componentType":5126,"count":$n,"type":"VEC3"}],
"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${n * 12},"target":34962},{"buffer":0,"byteOffset":${n * 12},"byteLength":${n * 12},"target":34962}],
"buffers":[{"byteLength":$binLen}]}""".replace("\n", "")
        var js = json.toByteArray()
        while (js.size % 4 != 0) js += ' '.code.toByte()
        val total = 12 + 8 + js.size + 8 + binLen
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67); out.putInt(2); out.putInt(total)
        out.putInt(js.size); out.putInt(0x4E4F534A); out.put(js)
        out.putInt(binLen); out.putInt(0x004E4942); out.put(bin.array())
        return out.array()
    }
}

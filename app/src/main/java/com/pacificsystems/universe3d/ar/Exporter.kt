package com.pacificsystems.universe3d.ar

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Writes the whole design as STL (for 3D printing / CNC, in millimetres) or GLB (for AR, Blender, web, in metres). */
object Exporter {
    class Part(val name: String, val pos: FloatArray, val nor: FloatArray, val rgb: FloatArray, val metal: Float, val rough: Float, val emissive: Boolean)

    fun stl(parts: List<Part>, unit: Float = 1000f): ByteArray {
        val tris = parts.sumOf { it.pos.size / 9 }
        val bb = ByteBuffer.allocate(84 + tris * 50).order(ByteOrder.LITTLE_ENDIAN)
        val head = "3D Universe Studio - units: mm".toByteArray()
        bb.put(head, 0, minOf(80, head.size)); bb.position(80); bb.putInt(tris)
        for (p in parts) for (t in 0 until p.pos.size / 9) {
            val o = t * 9
            val ax = p.pos[o + 3] - p.pos[o]; val ay = p.pos[o + 4] - p.pos[o + 1]; val az = p.pos[o + 5] - p.pos[o + 2]
            val bx = p.pos[o + 6] - p.pos[o]; val by = p.pos[o + 7] - p.pos[o + 1]; val bz = p.pos[o + 8] - p.pos[o + 2]
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            // keep winding consistent with the stored (outward) normals
            val sx = p.nor[o] + p.nor[o + 3] + p.nor[o + 6]; val sy = p.nor[o + 1] + p.nor[o + 4] + p.nor[o + 7]; val sz = p.nor[o + 2] + p.nor[o + 5] + p.nor[o + 8]
            val flip = nx * sx + ny * sy + nz * sz < 0
            if (flip) { nx = -nx; ny = -ny; nz = -nz }
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-12f)
            bb.putFloat(nx / l); bb.putFloat(-nz / l); bb.putFloat(ny / l)
            val order = if (flip) intArrayOf(0, 2, 1) else intArrayOf(0, 1, 2)
            // STL is Z-up: convert from Y-up
            for (v in order) { val i = o + v * 3; bb.putFloat(p.pos[i] * unit); bb.putFloat(-p.pos[i + 2] * unit); bb.putFloat(p.pos[i + 1] * unit) }
            bb.putShort(0)
        }
        return bb.array()
    }

    fun glb(parts: List<Part>): ByteArray {
        val bin = ByteBuffer.allocate(parts.sumOf { it.pos.size * 8 }).order(ByteOrder.LITTLE_ENDIAN)
        val views = StringBuilder(); val accs = StringBuilder(); val meshes = StringBuilder(); val nodes = StringBuilder(); val mats = StringBuilder()
        var off = 0
        parts.forEachIndexed { i, p ->
            val n = p.pos.size / 3
            val mn = FloatArray(3) { Float.MAX_VALUE }; val mx = FloatArray(3) { -Float.MAX_VALUE }
            for (v in 0 until n) for (k in 0..2) { mn[k] = minOf(mn[k], p.pos[v * 3 + k]); mx[k] = maxOf(mx[k], p.pos[v * 3 + k]) }
            for (f in p.pos) bin.putFloat(f)
            for (f in p.nor) bin.putFloat(f)
            val sep = if (i > 0) "," else ""
            views.append("$sep{\"buffer\":0,\"byteOffset\":$off,\"byteLength\":${n * 12},\"target\":34962},{\"buffer\":0,\"byteOffset\":${off + n * 12},\"byteLength\":${n * 12},\"target\":34962}")
            accs.append("$sep{\"bufferView\":${i * 2},\"componentType\":5126,\"count\":$n,\"type\":\"VEC3\",\"min\":[${mn[0]},${mn[1]},${mn[2]}],\"max\":[${mx[0]},${mx[1]},${mx[2]}]},{\"bufferView\":${i * 2 + 1},\"componentType\":5126,\"count\":$n,\"type\":\"VEC3\"}")
            meshes.append("$sep{\"name\":\"${p.name.replace("\"", "")}\",\"primitives\":[{\"attributes\":{\"POSITION\":${i * 2},\"NORMAL\":${i * 2 + 1}},\"material\":$i}]}")
            nodes.append("$sep{\"name\":\"${p.name.replace("\"", "")}\",\"mesh\":$i}")
            val em = if (p.emissive) "\"emissiveFactor\":[${p.rgb[0]},${p.rgb[1]},${p.rgb[2]}]," else ""
            mats.append("$sep{\"doubleSided\":true,$em\"pbrMetallicRoughness\":{\"baseColorFactor\":[${p.rgb[0]},${p.rgb[1]},${p.rgb[2]},1],\"metallicFactor\":${p.metal},\"roughnessFactor\":${p.rough}}}")
            off += n * 24
        }
        val json = "{\"asset\":{\"version\":\"2.0\",\"generator\":\"3D Universe Studio\"},\"scene\":0,\"scenes\":[{\"nodes\":[${parts.indices.joinToString(",")}]}]," +
            "\"nodes\":[$nodes],\"meshes\":[$meshes],\"materials\":[$mats],\"accessors\":[$accs],\"bufferViews\":[$views],\"buffers\":[{\"byteLength\":$off}]}"
        var js = json.toByteArray()
        while (js.size % 4 != 0) js += ' '.code.toByte()
        val total = 12 + 8 + js.size + 8 + off
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67); out.putInt(2); out.putInt(total)
        out.putInt(js.size); out.putInt(0x4E4F534A); out.put(js)
        out.putInt(off); out.putInt(0x004E4942); out.put(bin.array(), 0, off)
        return out.array()
    }
}

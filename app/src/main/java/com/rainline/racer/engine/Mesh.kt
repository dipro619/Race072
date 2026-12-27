package com.rainline.racer.engine

import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A vertex and index buffer pair on the GPU. */
class GpuMesh(val vertices: VertexBuffer, val indices: IndexBuffer, val indexCount: Int) {
    fun destroy(engine: Engine) {
        engine.destroyVertexBuffer(vertices)
        engine.destroyIndexBuffer(indices)
    }
}

/**
 * Builds the simple procedural geometry (road, buildings, lamps, coins, particles).
 *
 * One interleaved layout serves every material: position (float3), tangent frame packed as a
 * quaternion (short4), uv0 (float2), uv1 (float2).
 */
class MeshBuilder {
    private var data = FloatArray(1024)
    private var vertexCount = 0
    private val indices = ArrayList<Int>()

    val vertices: Int get() = vertexCount

    fun vertex(
        px: Float, py: Float, pz: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float,
        u: Float, v: Float,
        extraX: Float = 0f, extraY: Float = 0f,
    ): Int {
        val o = vertexCount * FLOATS
        if (o + FLOATS > data.size) data = data.copyOf(data.size * 2)
        val nl = 1f / sqrt(nx * nx + ny * ny + nz * nz)
        val n = floatArrayOf(nx * nl, ny * nl, nz * nl)
        // Make the tangent orthogonal to the normal.
        val d = n[0] * tx + n[1] * ty + n[2] * tz
        val t = floatArrayOf(tx - n[0] * d, ty - n[1] * d, tz - n[2] * d)
        val tl = 1f / sqrt(t[0] * t[0] + t[1] * t[1] + t[2] * t[2]).coerceAtLeast(1e-6f)
        for (i in 0..2) t[i] *= tl
        data[o] = px
        data[o + 1] = py
        data[o + 2] = pz
        packFrame(n, t, data, o + 3)
        data[o + 7] = u
        data[o + 8] = v
        data[o + 9] = extraX
        data[o + 10] = extraY
        return vertexCount++
    }

    fun triangle(a: Int, b: Int, c: Int) {
        indices += a
        indices += b
        indices += c
    }

    /** Four corners counter-clockwise from the front. `uv` holds u,v per corner. */
    fun quad(
        a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray,
        uv: FloatArray = UNIT_UV,
        extraX: Float = 0f, extraY: Float = 0f,
    ): MeshBuilder {
        val e1 = floatArrayOf(b[0] - a[0], b[1] - a[1], b[2] - a[2])
        val e2 = floatArrayOf(d[0] - a[0], d[1] - a[1], d[2] - a[2])
        val nx = e1[1] * e2[2] - e1[2] * e2[1]
        val ny = e1[2] * e2[0] - e1[0] * e2[2]
        val nz = e1[0] * e2[1] - e1[1] * e2[0]
        val base = vertexCount
        arrayOf(a, b, c, d).forEachIndexed { i, p ->
            vertex(p[0], p[1], p[2], nx, ny, nz, e1[0], e1[1], e1[2], uv[i * 2], uv[i * 2 + 1], extraX, extraY)
        }
        triangle(base, base + 1, base + 2)
        triangle(base, base + 2, base + 3)
        return this
    }

    fun box(
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        extraY: Float = 0f,
    ): MeshBuilder {
        val x = sx / 2f
        val y = sy / 2f
        val z = sz / 2f
        fun p(dx: Int, dy: Int, dz: Int) = floatArrayOf(cx + dx * x, cy + dy * y, cz + dz * z)
        fun uv(w: Float, h: Float) = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
        quad(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1), uv(sx, sy), 0f, extraY)
        quad(p(1, -1, -1), p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1), uv(sx, sy), 0f, extraY)
        quad(p(1, -1, 1), p(1, -1, -1), p(1, 1, -1), p(1, 1, 1), uv(sz, sy), 0f, extraY)
        quad(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1), uv(sz, sy), 0f, extraY)
        quad(p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), p(-1, 1, -1), uv(sx, sz), 0f, extraY)
        quad(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1), uv(sx, sz), 0f, extraY)
        return this
    }

    enum class Axis { X, Y, Z }

    /**
     * Surface of revolution through `rings` (radius, offset pairs) along [axis]. uv0.y runs from 0 at the
     * first ring to 1 at the last.
     */
    fun tube(
        rings: FloatArray, segments: Int, axis: Axis,
        cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    ): MeshBuilder {
        val base = vertexCount
        val count = rings.size / 2
        for (k in 0 until count) {
            val r = rings[k * 2]
            val o = rings[k * 2 + 1]
            val a = max(0, k - 1)
            val b = min(count - 1, k + 1)
            val run = rings[b * 2 + 1] - rings[a * 2 + 1]
            val slope = -(rings[b * 2] - rings[a * 2]) / if (run == 0f) 1f else run
            for (s in 0..segments) {
                val angle = s.toFloat() / segments * 2f * PI.toFloat()
                val c = cos(angle)
                val d = sin(angle)
                val u = s.toFloat() / segments
                val v = k.toFloat() / (count - 1)
                when (axis) {
                    Axis.X -> vertex(cx + o, cy + c * r, cz + d * r, slope, c, d, 0f, -d, c, u, v)
                    Axis.Y -> vertex(cx + c * r, cy + o, cz + d * r, c, slope, d, -d, 0f, c, u, v)
                    Axis.Z -> vertex(cx + c * r, cy + d * r, cz + o, c, d, slope, -d, c, 0f, u, v)
                }
            }
        }
        val w = segments + 1
        for (k in 0 until count - 1) {
            for (s in 0 until segments) {
                val a = base + k * w + s
                // Around Y the angle runs the other way relative to the axis, so the winding flips.
                if (axis == Axis.Y) {
                    triangle(a, a + w, a + 1)
                    triangle(a + 1, a + w, a + w + 1)
                } else {
                    triangle(a, a + 1, a + w)
                    triangle(a + 1, a + w + 1, a + w)
                }
            }
        }
        return this
    }

    fun build(engine: Engine): GpuMesh {
        val bytes = ByteBuffer.allocateDirect(vertexCount * STRIDE).order(ByteOrder.nativeOrder())
        for (i in 0 until vertexCount) {
            val o = i * FLOATS
            for (k in 0..2) bytes.putFloat(data[o + k])
            for (k in 3..6) bytes.putShort((data[o + k] * 32767f).roundToInt().toShort())
            for (k in 7..10) bytes.putFloat(data[o + k])
        }
        bytes.flip()
        val vb = VertexBuffer.Builder()
            .vertexCount(vertexCount)
            .bufferCount(1)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, STRIDE)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 12, STRIDE)
            .normalized(VertexBuffer.VertexAttribute.TANGENTS)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, STRIDE)
            .attribute(VertexBuffer.VertexAttribute.UV1, 0, VertexBuffer.AttributeType.FLOAT2, 28, STRIDE)
            .build(engine)
        vb.setBufferAt(engine, 0, bytes)

        require(vertexCount <= 65536) { "mesh needs 32-bit indices" }
        val shorts = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder())
        for (i in indices) shorts.putShort(i.toShort())
        shorts.flip()
        val ib = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        ib.setBuffer(engine, shorts)
        return GpuMesh(vb, ib, indices.size)
    }

    companion object {
        private const val FLOATS = 11
        const val STRIDE = 36
        private val UNIT_UV = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

        /** Encodes the frame (t, n x t, n) as a quaternion with positive w (right-handed bitangent). */
        private fun packFrame(n: FloatArray, t: FloatArray, out: FloatArray, at: Int) {
            val b0 = n[1] * t[2] - n[2] * t[1]
            val b1 = n[2] * t[0] - n[0] * t[2]
            val b2 = n[0] * t[1] - n[1] * t[0]
            val trace = t[0] + b1 + n[2]
            var x: Float
            var y: Float
            var z: Float
            var w: Float
            if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                x = (b2 - n[1]) / s
                y = (n[0] - t[2]) / s
                z = (t[1] - b0) / s
                w = s / 4f
            } else if (t[0] > b1 && t[0] > n[2]) {
                val s = sqrt(1f + t[0] - b1 - n[2]) * 2f
                x = s / 4f
                y = (b0 + t[1]) / s
                z = (n[0] + t[2]) / s
                w = (b2 - n[1]) / s
            } else if (b1 > n[2]) {
                val s = sqrt(1f + b1 - t[0] - n[2]) * 2f
                x = (b0 + t[1]) / s
                y = s / 4f
                z = (n[1] + b2) / s
                w = (n[0] - t[2]) / s
            } else {
                val s = sqrt(1f + n[2] - t[0] - b1) * 2f
                x = (n[0] + t[2]) / s
                y = (n[1] + b2) / s
                z = s / 4f
                w = (t[1] - b0) / s
            }
            if (w < 0f) {
                x = -x
                y = -y
                z = -z
                w = -w
            }
            out[at] = x
            out[at + 1] = y
            out[at + 2] = z
            out[at + 3] = max(w, 1f / 32767f)
        }
    }
}

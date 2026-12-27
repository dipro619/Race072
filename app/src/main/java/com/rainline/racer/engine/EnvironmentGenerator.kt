package com.rainline.racer.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Prefiltered cubemap levels (RGB float, faces +X -X +Y -Y +Z -Z) and irradiance harmonics. */
class EnvironmentMaps(val faceSize: Int, val levels: List<ByteBuffer>, val irradiance: FloatArray)

/**
 * Image-based lighting without an image: a night street described as a gradient plus Gaussian light
 * lobes (street lamps, shop fronts, windows).
 *
 * Each mip evaluates the same description with wider lobes. That stands in for GGX prefiltering, needs
 * no float render targets, and behaves the same on every GPU.
 */
object EnvironmentGenerator {
    private class Lobe(x: Float, y: Float, z: Float, val r: Float, val g: Float, val b: Float, val size: Float) {
        private val l = 1f / sqrt(x * x + y * y + z * z)
        val dx = x * l
        val dy = y * l
        val dz = z * l
    }

    private fun cityLobes(): List<Lobe> = buildList {
        val sides = floatArrayOf(-1f, 1f)
        // Street lamps marching away in both directions.
        for (side in sides) for (direction in sides) for (k in 0 until 4) {
            add(Lobe(side * 5.6f, 6.4f, direction * (8f + k * 30f), 9f, 5.8f, 3f, 0.036f / (1f + k * 0.5f)))
        }
        // Shop fronts and neon at street level.
        val neon = arrayOf(
            floatArrayOf(1.9f, 0.6f, 0.2f), floatArrayOf(0.14f, 1.2f, 1.45f), floatArrayOf(1.5f, 0.16f, 0.26f),
            floatArrayOf(1.6f, 1.1f, 0.66f), floatArrayOf(0.2f, 0.7f, 1.65f), floatArrayOf(1.8f, 0.9f, 0.3f),
        )
        var k = 0
        for (side in sides) for (row in 0..8) {
            val c = neon[k % neon.size]
            add(Lobe(side * 12.6f, 1.6f + ((k * 7) % 5) * 1.5f, -46f + row * 11.5f + (k % 3) * 2f, c[0], c[1], c[2], 0.06f))
            k++
        }
        // Lit windows higher up.
        for (side in sides) for (i in 0 until 16) {
            val warm = i % 3 != 0
            add(
                Lobe(
                    side * 13f, 9f + ((i * 13) % 17), -40f + ((i * 29) % 80),
                    if (warm) 1.0f else 0.46f, if (warm) 0.68f else 0.72f, if (warm) 0.42f else 0.95f, 0.03f,
                ),
            )
        }
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun evaluate(lobes: List<Lobe>, x: Float, y: Float, z: Float, blur: Float, out: FloatArray) {
        val up = max(0f, y)
        val horizon = exp(-(y * y) / (0.05f + blur))
        val shade = 1f - 0.7f * smooth(0.05f, -0.45f, y)
        out[0] = (0.012f + horizon * 0.066f + up * 0.006f) * shade
        out[1] = (0.022f + horizon * 0.074f + up * 0.014f) * shade
        out[2] = (0.030f + horizon * 0.072f + up * 0.026f) * shade
        for (l in lobes) {
            val dot = x * l.dx + y * l.dy + z * l.dz
            val variance = l.size * l.size + blur
            // e^-11.5 is below 1e-5. Skipping here avoids about 90 % of the exp() calls.
            if (dot < 1f - 11.5f * variance) continue
            val w = exp((dot - 1f) / variance) * (l.size * l.size / variance)
            out[0] += l.r * w
            out[1] += l.g * w
            out[2] += l.b * w
        }
    }

    /** OpenGL cubemap convention, v pointing down. */
    private fun direction(face: Int, u: Float, v: Float, out: FloatArray) {
        when (face) {
            0 -> { out[0] = 1f; out[1] = -v; out[2] = -u }
            1 -> { out[0] = -1f; out[1] = -v; out[2] = u }
            2 -> { out[0] = u; out[1] = 1f; out[2] = v }
            3 -> { out[0] = u; out[1] = -1f; out[2] = -v }
            4 -> { out[0] = u; out[1] = -v; out[2] = 1f }
            else -> { out[0] = -u; out[1] = -v; out[2] = -1f }
        }
    }

    fun nightCity(faceSize: Int = 128): EnvironmentMaps {
        val lobes = cityLobes()
        val count = Integer.numberOfTrailingZeros(faceSize) - 1 // down to 4x4
        val dir = FloatArray(3)
        val out = FloatArray(3)

        val levels = List(count) { level ->
            val size = faceSize shr level
            // Filament maps lod / (levels - 1) = r (2 - r) for perceptual roughness r.
            val r = 1f - sqrt(1f - level.toFloat() / (count - 1))
            val blur = r.pow(4) * 0.55f + r * r * 0.012f
            val buffer = ByteBuffer.allocateDirect(size * size * 6 * 3 * 4).order(ByteOrder.nativeOrder())
            for (face in 0..5) for (y in 0 until size) for (x in 0 until size) {
                direction(face, (x + 0.5f) / size * 2f - 1f, (y + 0.5f) / size * 2f - 1f, dir)
                val l = 1f / sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2])
                evaluate(lobes, dir[0] * l, dir[1] * l, dir[2] * l, blur, out)
                buffer.putFloat(out[0])
                buffer.putFloat(out[1])
                buffer.putFloat(out[2])
            }
            buffer.flip()
            buffer
        }
        return EnvironmentMaps(faceSize, levels, irradiance(lobes))
    }

    /** Three-band irradiance, already convolved with the cosine lobe and divided by pi. */
    private fun irradiance(lobes: List<Lobe>): FloatArray {
        val k = floatArrayOf(0.282095f, 0.488603f, 0.488603f, 0.488603f, 1.092548f, 1.092548f, 0.315392f, 1.092548f, 0.546274f)
        val a = floatArrayOf(1f, 2f / 3f, 2f / 3f, 2f / 3f, 0.25f, 0.25f, 0.25f, 0.25f, 0.25f)
        val sh = FloatArray(27)
        val basis = FloatArray(9)
        val dir = FloatArray(3)
        val out = FloatArray(3)
        val size = 24
        for (face in 0..5) for (y in 0 until size) for (x in 0 until size) {
            direction(face, (x + 0.5f) / size * 2f - 1f, (y + 0.5f) / size * 2f - 1f, dir)
            val l2 = dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]
            val l = 1f / sqrt(l2)
            val nx = dir[0] * l
            val ny = dir[1] * l
            val nz = dir[2] * l
            val solidAngle = 4f / (size * size) / (l2 * sqrt(l2))
            evaluate(lobes, nx, ny, nz, 0.02f, out)
            basis[0] = 1f
            basis[1] = ny
            basis[2] = nz
            basis[3] = nx
            basis[4] = nx * ny
            basis[5] = ny * nz
            basis[6] = 3f * nz * nz - 1f
            basis[7] = nz * nx
            basis[8] = nx * nx - ny * ny
            for (i in 0..8) for (c in 0..2) sh[i * 3 + c] += out[c] * basis[i] * k[i] * k[i] * a[i] * solidAngle
        }
        return sh
    }
}

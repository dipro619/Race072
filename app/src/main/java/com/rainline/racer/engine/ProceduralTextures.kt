package com.rainline.racer.engine

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** RGBA8 pixels ready for upload. */
class PixelMap(val width: Int, val height: Int, val srgb: Boolean, val pixels: ByteBuffer)

/** Albedo plus matching tangent-space normal map. */
class SurfaceMaps(val albedo: PixelMap, val normal: PixelMap)

private fun smooth(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun toByte(v: Float): Byte = (v * 255f).roundToInt().coerceIn(0, 255).toByte()

/** Small LCG; the same sequence as the browser preview, so both show the same city. */
private class Lcg(private var state: Int) {
    fun next(): Float {
        state = state * 1664525 + 1013904223
        return (state ushr 8) / 16777216f
    }
}

/** Value noise that tiles exactly over `period` cells. */
private class TileNoise(seed: Int) {
    private val table = FloatArray(4096)

    init {
        var s = seed
        for (i in table.indices) {
            s = s * 1664525 + 1013904223
            table[i] = ((s ushr 8) and 0xffff) / 65535f
        }
    }

    private fun cell(x: Int, y: Int) = table[(x * 73 + y * 1181) and 4095]

    fun at(u: Float, v: Float, period: Int): Float {
        val x = u * period
        val y = v * period
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        var fx = x - x0
        var fy = y - y0
        fx = fx * fx * (3f - 2f * fx)
        fy = fy * fy * (3f - 2f * fy)
        val xa = Math.floorMod(x0, period)
        val ya = Math.floorMod(y0, period)
        val xb = (xa + 1) % period
        val yb = (ya + 1) % period
        val a = cell(xa, ya) + (cell(xb, ya) - cell(xa, ya)) * fx
        val b = cell(xa, yb) + (cell(xb, yb) - cell(xa, yb)) * fx
        return a + (b - a) * fy
    }

    fun fbm(u: Float, v: Float, period: Int, octaves: Int): Float {
        var sum = 0f
        var amp = 0.5f
        var total = 0f
        for (i in 0 until octaves) {
            sum += at(u, v, period shl i) * amp
            total += amp
            amp *= 0.55f
        }
        return sum / total
    }
}

/**
 * Every surface map in the game, synthesised at start-up. Nothing is downloaded and nothing but the
 * two GLB models ships as binary art. Runs on background threads; uploading happens on the render
 * thread.
 */
object ProceduralTextures {

    private inline fun image(size: Int, srgb: Boolean, shade: (index: Int, u: Float, v: Float, out: FloatArray) -> Unit): PixelMap {
        val buffer = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
        val out = FloatArray(4)
        for (y in 0 until size) {
            for (x in 0 until size) {
                out[3] = 1f
                shade(y * size + x, (x + 0.5f) / size, (y + 0.5f) / size, out)
                for (c in 0..3) buffer.put(toByte(out[c]))
            }
        }
        buffer.flip()
        return PixelMap(size, size, srgb, buffer)
    }

    private inline fun field(size: Int, fn: (u: Float, v: Float) -> Float): FloatArray {
        val h = FloatArray(size * size)
        for (y in 0 until size) for (x in 0 until size) h[y * size + x] = fn((x + 0.5f) / size, (y + 0.5f) / size)
        return h
    }

    /** Tangent-space normals from a tiling height field; `blue` can carry an extra mask. */
    private fun normals(height: FloatArray, size: Int, strength: Float, blue: FloatArray? = null): PixelMap {
        val buffer = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
        val mask = size - 1
        for (y in 0 until size) {
            for (x in 0 until size) {
                val nx = (height[y * size + ((x - 1) and mask)] - height[y * size + ((x + 1) and mask)]) * strength
                val ny = (height[((y - 1) and mask) * size + x] - height[((y + 1) and mask) * size + x]) * strength
                val l = 1f / sqrt(nx * nx + ny * ny + 1f)
                buffer.put(toByte(nx * l * 0.5f + 0.5f))
                buffer.put(toByte(ny * l * 0.5f + 0.5f))
                buffer.put(if (blue != null) toByte(blue[y * size + x]) else toByte(l * 0.5f + 0.5f))
                buffer.put(-1)
            }
        }
        buffer.flip()
        return PixelMap(size, size, false, buffer)
    }

    /** Wet asphalt. Alpha holds the aggregate height, which also drives roughness in the shader. */
    fun asphalt(size: Int): SurfaceMaps {
        val n = TileNoise(11)
        val height = field(size) { u, v -> n.at(u, v, 128) * 0.5f + n.at(u + 0.37f, v + 0.11f, 64) * 0.3f + n.fbm(u, v, 8, 3) * 0.2f }
        val albedo = image(size, srgb = true) { i, u, v, out ->
            val tar = n.fbm(u + 0.21f, v + 0.43f, 4, 4)
            val chip = smooth(0.7f, 0.86f, n.at(u + 0.13f, v + 0.71f, 128))
            val g = 0.2f + height[i] * 0.1f + tar * 0.07f + chip * 0.12f
            out[0] = g * 0.99f
            out[1] = g
            out[2] = g * 1.04f
            out[3] = height[i]
        }
        return SurfaceMaps(albedo, normals(height, size, 1.5f))
    }

    /** Puddle map: r = where water settles, gb = slow undulation that bends the reflection. */
    fun puddles(size: Int): PixelMap {
        val n = TileNoise(29)
        return image(size, srgb = false) { _, u, v, out ->
            out[0] = smooth(0.24f, 0.74f, n.fbm(u, v, 5, 5))
            out[1] = n.fbm(u + 0.31f, v, 12, 3)
            out[2] = n.fbm(u, v + 0.57f, 12, 3)
        }
    }

    fun brick(size: Int): SurfaceMaps {
        val n = TileNoise(43)
        val rows = 16
        val cols = 8
        fun face(u: Float, v: Float): Float {
            val row = floor(v * rows).toInt()
            val x = u * cols + (row % 2) * 0.5f
            val fx = x - floor(x)
            val fy = v * rows - row
            return smooth(0.045f, 0.12f, min(min(fx, 1f - fx) * 2f, min(fy, 1f - fy)))
        }
        fun id(u: Float, v: Float): Float {
            val row = floor(v * rows).toInt()
            val col = floor(u * cols + (row % 2) * 0.5f).toInt() % cols
            return n.at((col + 0.5f) / 32f, (row + 0.5f) / 32f, 32)
        }
        val height = field(size) { u, v -> face(u, v) * 0.8f + n.at(u, v, 64) * 0.2f }
        val albedo = image(size, srgb = true) { _, u, v, out ->
            val f = face(u, v)
            val k = (0.62f + id(u, v) * 0.55f) * (0.65f + n.fbm(u, v, 4, 4) * 0.6f)
            out[0] = f * 0.46f * k + (1f - f) * 0.30f
            out[1] = f * 0.27f * k + (1f - f) * 0.29f
            out[2] = f * 0.22f * k + (1f - f) * 0.28f
        }
        return SurfaceMaps(albedo, normals(height, size, 1.8f))
    }

    /** Painted steel with rust. Alpha = rust coverage. */
    fun rustyMetal(size: Int): SurfaceMaps {
        val n = TileNoise(71)
        val rust = field(size) { u, v -> smooth(0.5f, 0.68f, n.fbm(u, v, 6, 5)) }
        val height = field(size) { u, v -> n.at(u, v, 64) * 0.3f }
        for (i in height.indices) height[i] += rust[i] * 0.5f
        val albedo = image(size, srgb = true) { i, u, v, out ->
            val r = rust[i]
            val t = n.at(u, v, 48)
            out[0] = (1f - r) * 0.20f + r * (0.42f + t * 0.20f)
            out[1] = (1f - r) * 0.23f + r * (0.22f + t * 0.10f)
            out[2] = (1f - r) * 0.25f + r * (0.12f + t * 0.05f)
            out[3] = r
        }
        return SurfaceMaps(albedo, normals(height, size, 2f))
    }

    /** 2x2 twill carbon. rg = fibre normal, b = brightness. */
    fun carbonWeave(size: Int): PixelMap {
        val cells = 8
        return image(size, srgb = false) { _, u, v, out ->
            val cx = floor(u * cells).toInt()
            val cy = floor(v * cells).toInt()
            val warp = (cx + cy) % 4 < 2
            val bend = ((if (warp) u * cells - cx else v * cells - cy) - 0.5f) * 1.1f
            out[0] = 0.5f + if (warp) bend * 0.5f else 0f
            out[1] = 0.5f + if (warp) 0f else bend * 0.5f
            out[2] = (if (warp) 0.72f else 0.3f) * (1f - abs(bend) * 0.5f)
        }
    }

    /** Beads of water on paint. rg = lens normal, b = coverage. */
    fun droplets(size: Int): PixelMap {
        val height = FloatArray(size * size)
        val cover = FloatArray(size * size)
        val random = Lcg(1234567)
        repeat((size * size / 420f).roundToInt()) {
            val cx = random.next() * size
            val cy = random.next() * size
            val big = random.next()
            val r = (0.004f + 0.017f * big * big * big) * size
            val stretch = 1f + random.next() * 0.5f
            val ry = ceil(r * 1.6f).toInt()
            val rx = ceil(r).toInt()
            for (y in -ry..ry) {
                for (x in -rx..rx) {
                    val q = (x * x + y * y / (stretch * stretch)) / (r * r)
                    if (q >= 1f) continue
                    val o = Math.floorMod(floor(cy + y).toInt(), size) * size + Math.floorMod(floor(cx + x).toInt(), size)
                    height[o] = max(height[o], sqrt(1f - q) * r)
                    cover[o] = max(cover[o], smooth(1f, 0.7f, q))
                }
            }
        }
        return normals(height, size, 0.55f, cover)
    }

    // ---------------------------------------------------------------------------- drawn with Canvas ---

    private class Sign(val text: String, val colour: String, val frame: String)

    private val WIDE = listOf(
        Sign("HOTEL", "#ff9a2e", "#ff4a1c"), Sign("NOODLES", "#ff3b30", "#ffb347"),
        Sign("ARCADE", "#22d6e8", "#ff3d6e"), Sign("GARAGE", "#ffd45c", "#ff8a1c"),
        Sign("24 HOURS", "#35e0c4", "#1f9dff"), Sign("CINEMA", "#ffe2b0", "#ff3b30"),
        Sign("KARAOKE", "#ff4f8b", "#31c9ff"), Sign("PARKING", "#4fb4ff", "#4fb4ff"),
    )
    private val TALL = listOf(
        Sign("BAR", "#ff3b30", "#ff9a2e"), Sign("RAMEN", "#ff9a2e", "#ff3b30"),
        Sign("CLUB", "#31c9ff", "#ff4f8b"), Sign("SUSHI", "#35e0c4", "#ffe2b0"),
        Sign("JAZZ", "#ffb347", "#22d6e8"), Sign("CAFE", "#ffe2b0", "#ff8a1c"),
        Sign("DELI", "#22d6e8", "#35e0c4"), Sign("PAWN", "#ffd45c", "#ff3b30"),
    )

    /** 4x4 atlas of neon signs: rows 0-1 are 2:1 signs, rows 2-3 are 1:2, all in square cells. */
    fun neonAtlas(size: Int): PixelMap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(2, 3, 4))
        val cell = size / 4f
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 9f
        }
        val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        val glow = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL)

        /** Blurred pass first, crisp tube on top. */
        fun lit(paint: Paint, draw: (Paint) -> Unit) {
            paint.maskFilter = glow
            draw(paint)
            draw(paint)
            paint.maskFilter = null
            draw(paint)
        }

        fun fit(paint: Paint, text: String, size: Float, width: Float) {
            paint.textSize = size
            paint.textScaleX = 1f
            val w = paint.measureText(text)
            if (w > width) paint.textScaleX = width / w
        }

        fun draw(index: Int, sign: Sign, tall: Boolean) {
            canvas.save()
            canvas.translate((index % 4) * cell, (index / 4) * cell)
            canvas.clipRect(0f, 0f, cell, cell)
            val w = if (tall) 256f else 512f
            val h = if (tall) 512f else 256f
            canvas.scale(cell / w, cell / h)
            stroke.color = Color.parseColor(sign.frame)
            lit(stroke) { canvas.drawRoundRect(RectF(22f, 22f, w - 22f, h - 22f), 26f, 26f, it) }
            letters.color = Color.parseColor(sign.colour)
            if (tall) {
                val step = 420f / sign.text.length
                sign.text.forEachIndexed { i, ch ->
                    fit(letters, ch.toString(), min(150f, step * 1.12f), 170f)
                    val baseline = 46f + step * (i + 0.54f) - (letters.ascent() + letters.descent()) / 2f
                    lit(letters) { canvas.drawText(ch.toString(), w / 2f, baseline, it) }
                }
            } else {
                fit(letters, sign.text, 150f, w - 96f)
                val baseline = h / 2f + 8f - (letters.ascent() + letters.descent()) / 2f
                lit(letters) { canvas.drawText(sign.text, w / 2f, baseline, it) }
            }
            canvas.restore()
        }

        WIDE.forEachIndexed { i, s -> draw(i, s, tall = false) }
        TALL.forEachIndexed { i, s -> draw(i + 8, s, tall = true) }
        return bitmap.toPixelMap()
    }

    /** Distant towers in haze for the vanishing point. */
    fun skyline(width: Int, height: Int): PixelMap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val paint = Paint()
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xff060a10.toInt(), 0xff0d202a.toInt(), 0xff284a55.toInt(), 0xff4d5f62.toInt(), 0xff66706a.toInt()),
            floatArrayOf(0f, 0.45f, 0.78f, 0.93f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        val random = Lcg(99)
        class Layer(val colour: Int, val low: Float, val high: Float, val step: Float, val lit: Float)
        val layers = listOf(
            Layer(0xff1a333d.toInt(), 0.30f, 0.66f, 0.035f, 0.1f),
            Layer(0xff10232c.toInt(), 0.22f, 0.55f, 0.045f, 0.2f),
            Layer(0xff0a161d.toInt(), 0.12f, 0.36f, 0.055f, 0.3f),
        )
        for (layer in layers) {
            var x = -0.02f
            while (x < 1.02f) {
                val bw = layer.step * (0.6f + random.next())
                // Towers crowd towards the vanishing point.
                val centre = 1f - min(1f, abs(x + bw / 2f - 0.5f) * 2.2f)
                val bh = (layer.low + (layer.high - layer.low) * random.next() * (0.45f + 0.55f * centre)) * h
                val px = (x * w).roundToInt().toFloat()
                val pw = ceil(bw * w) + 1f
                paint.color = layer.colour
                canvas.drawRect(px, h - bh, px + pw, h, paint)
                if (random.next() < 0.3f) canvas.drawRect(px + pw * 0.45f, h - bh - h * 0.05f, px + pw * 0.45f + 2f, h - bh, paint)
                var wy = h - bh + 5f
                while (wy < h - 6f) {
                    var wx = px + 3f
                    while (wx < px + pw - 4f) {
                        if (random.next() <= layer.lit) {
                            val warm = random.next() < 0.72f
                            val alpha = ((0.25f + random.next() * 0.65f) * 255).toInt()
                            paint.color = if (warm) Color.argb(alpha, 255, 190, 120) else Color.argb(alpha, 150, 215, 255)
                            canvas.drawRect(wx, wy, wx + 2f, wy + 3f, paint)
                        }
                        wx += 5f
                    }
                    wy += 6f
                }
                x += bw * (0.75f + random.next() * 0.5f)
            }
        }
        paint.shader = LinearGradient(0f, h * 0.55f, 0f, h, Color.argb(0, 40, 66, 74), Color.argb(224, 92, 104, 102), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h * 0.55f, w, h, paint)

        // Alpha fades the card into the sky. It is written after the fact because Android bitmaps are
        // premultiplied and the shader wants straight colour.
        return bitmap.toPixelMap { x, y ->
            smooth(0f, 0.3f, y / h) * smooth(0f, 0.12f, min(x, width - 1 - x) / w)
        }
    }

    private fun Bitmap.toPixelMap(alpha: ((x: Int, y: Int) -> Float)? = null): PixelMap {
        val argb = IntArray(width * height)
        getPixels(argb, 0, width, 0, 0, width, height)
        val buffer = ByteBuffer.allocateDirect(argb.size * 4).order(ByteOrder.nativeOrder())
        for (i in argb.indices) {
            val c = argb[i]
            buffer.put((c shr 16).toByte())
            buffer.put((c shr 8).toByte())
            buffer.put(c.toByte())
            buffer.put(if (alpha != null) toByte(alpha(i % width, i / width)) else -1)
        }
        buffer.flip()
        val map = PixelMap(width, height, true, buffer)
        recycle()
        return map
    }
}

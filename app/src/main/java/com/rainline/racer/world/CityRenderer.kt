package com.rainline.racer.world

import com.google.android.filament.Box
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import com.rainline.racer.engine.GameTextures
import com.rainline.racer.engine.GpuMesh
import com.rainline.racer.engine.Layers
import com.rainline.racer.engine.MeshBuilder
import com.rainline.racer.engine.SceneContext
import com.rainline.racer.engine.Transform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The street: seven recycled 60 m chunks of road, instanced buildings, neon signs and lamp posts.
 *
 * Per chunk that is one road draw plus five instanced draws per side. A chunk that falls behind the
 * camera moves to the front of the queue and gets a new seed, which gives it new buildings.
 */
class CityRenderer(private val context: SceneContext, textures: GameTextures) {
    val road: MaterialInstance = context.instance("road")

    private class Chunk(val road: Int, val right: IntArray, val left: IntArray, val seeded: List<MaterialInstance>) {
        var index = Int.MIN_VALUE
    }

    private val signs = ArrayList<MaterialInstance>()
    private val chunks: List<Chunk>
    private val lamps: IntArray
    private val pose = Transform()

    init {
        val tiled = context.tiling()
        with(road) {
            val sharp = context.tiling(8f)
            setParameter("asphalt", context.upload(textures.asphalt.albedo), sharp)
            setParameter("asphaltNormal", context.upload(textures.asphalt.normal), sharp)
            setParameter("puddles", context.upload(textures.puddles), tiled)
            setParameter("lampColor", LAMP[0], LAMP[1], LAMP[2])
            setParameter("ripples", 0f)
            setParameter("time", 0f)
        }

        val ground = groundMesh()
        val blocks = buildingMesh()
        val boards = signMesh()
        val posts = lampPostMesh()
        val sprite = spriteMesh()
        val cone = MeshBuilder()
            .tube(floatArrayOf(0.22f, 0f, 0.9f, -2.3f, 1.7f, -4.6f, 2.6f, -6.95f), 28, MeshBuilder.Axis.Y)
            .build(context.engine)

        val brick = context.upload(textures.brick.albedo)
        val brickNormal = context.upload(textures.brick.normal)
        val neon = context.upload(textures.neon)

        val post = context.instance("prop").apply {
            setParameter("metal", context.upload(textures.metal.albedo), tiled)
            setParameter("metalNormal", context.upload(textures.metal.normal), tiled)
            setParameter("spacing", WorldConfig.LAMP_SPACING)
            setParameter("lampColor", LAMP[0], LAMP[1], LAMP[2])
        }
        val halo = context.instance("halo").apply {
            setParameter("offset", 5.65f, 7.05f, 0f)
            setParameter("spacing", WorldConfig.LAMP_SPACING)
            setParameter("size", 2.6f)
            setParameter("color", LAMP[0] * 0.8f, LAMP[1] * 0.8f, LAMP[2] * 0.8f)
        }
        val shaft = context.instance("shaft").apply {
            setParameter("offset", 5.65f, 7.08f, 0f)
            setParameter("spacing", WorldConfig.LAMP_SPACING)
            setParameter("falloff", 1.5f)
            setParameter("color", LAMP[0] * 0.05f, LAMP[1] * 0.05f, LAMP[2] * 0.05f)
        }

        val half = WorldConfig.CHUNK_LENGTH / 2f
        chunks = List(WorldConfig.CHUNK_COUNT) {
            val seeded = ArrayList<MaterialInstance>()
            fun side(sign: Float): IntArray {
                val building = context.instance("building").apply {
                    setParameter("brick", brick, tiled)
                    setParameter("brickNormal", brickNormal, tiled)
                    setParameter("lampColor", LAMP[0], LAMP[1], LAMP[2])
                }
                val board = context.instance("sign").apply {
                    setParameter("atlasMap", neon, context.clamped(4f))
                    setParameter("side", sign)
                    setParameter("intensity", 2.1f)
                }
                seeded += building
                seeded += board
                signs += board
                return intArrayOf(
                    context.renderable(blocks, building, Box(26f, 40f, -half, 15f, 42f, half + 2f), priority = 5, instances = BUILDINGS),
                    context.renderable(boards, board, Box(11.5f, 9f, -half, 3f, 8f, half + 2f), instances = SIGNS),
                    context.renderable(posts, post, Box(7f, 3.8f, -half, 2.5f, 4f, half), instances = LAMPS),
                    context.renderable(sprite, halo, Box(5.6f, 7f, -half, 3f, 3f, half), instances = LAMPS),
                    context.renderable(cone, shaft, Box(5.6f, 3.6f, -half, 3f, 4f, half), layer = Layers.EFFECTS, instances = LAMPS),
                )
            }
            Chunk(
                road = context.renderable(ground, road, Box(0f, 0f, -half, 15f, 1f, half), layer = Layers.ROAD, priority = 6),
                right = side(1f),
                left = side(-1f),
                seeded = seeded,
            )
        }

        val far = context.instance("skyline").apply {
            setParameter("skyline", context.upload(textures.skyline), context.clamped())
            setParameter("intensity", 2.1f)
        }
        val card = MeshBuilder().quad(
            floatArrayOf(-1f, 0f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(1f, 1f, 0f), floatArrayOf(-1f, 1f, 0f),
            floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f),
        ).build(context.engine)
        val skyline = context.renderable(card, far, Box(0f, 0.5f, 0f, 1f, 0.5f, 0.1f), priority = 7, culling = false)
        context.place(skyline, pose.identity().translate(0f, -3f, -372f).scale(230f, 150f, 1f))

        lamps = IntArray(4) {
            context.entity().also { lamp ->
                LightManager.Builder(LightManager.Type.SPOT)
                    .color(LAMP[0], LAMP[1], LAMP[2])
                    .intensity(0f)
                    .position(0f, 7f, 0f)
                    .direction(0f, -1f, 0f)
                    .falloff(15f)
                    .spotLightCone(0.7f, 1.2f)
                    .build(context.engine, lamp)
                context.scene.addEntity(lamp)
            }
        }
    }

    fun update(distance: Double, time: Float, lampLights: Int) {
        val length = WorldConfig.CHUNK_LENGTH.toDouble()
        val count = WorldConfig.CHUNK_COUNT
        val first = floor((distance - 16.0) / length).toInt()
        for (slot in chunks.indices) {
            // Slot k always owns chunks k, k + 7, k + 14 ... so nothing else has to move.
            val index = first + Math.floorMod(slot - first, count)
            val chunk = chunks[slot]
            if (chunk.index != index) {
                chunk.index = index
                chunk.seeded.forEachIndexed { i, m -> m.setParameter("seed", Math.floorMod(index * 4 + i, 997).toFloat()) }
            }
            val z = (distance - index * length).toFloat()
            pose.identity().translate(0f, 0f, z)
            context.place(chunk.road, pose)
            for (e in chunk.right) context.place(e, pose)
            pose.identity().translate(0f, 0f, z - WorldConfig.CHUNK_LENGTH).rotateY(PI.toFloat())
            for (e in chunk.left) context.place(e, pose)
        }
        road.setParameter("time", time)
        for (m in signs) m.setParameter("time", time)
        updateLamps(distance, lampLights)
    }

    /** The four real spot lights hop between the nearest posts and fade out at the hand-over. */
    private fun updateLamps(distance: Double, active: Int) {
        val manager = context.engine.lightManager
        val spacing = WorldConfig.LAMP_SPACING
        val phase = distance - spacing / 2.0
        val nearest = (phase / spacing).roundToInt()
        val next = nearest + if (phase / spacing > nearest) 1 else -1
        for (i in lamps.indices) {
            val post = if (i < 2) nearest else next
            val z = (phase - post * spacing.toDouble()).toFloat()
            val fade = max(0f, 1f - abs(z) / spacing)
            val light = manager.getInstance(lamps[i])
            manager.setPosition(light, if (i % 2 == 1) 5.65f else -5.65f, 7f, z)
            manager.setIntensity(light, if (i < active) 1300f * fade * fade * (3f - 2f * fade) else 0f)
        }
    }

    // ------------------------------------------------------------------------------------ geometry ---

    private fun groundMesh(): GpuMesh {
        val length = WorldConfig.CHUNK_LENGTH
        val m = MeshBuilder()
        fun slab(x0: Float, x1: Float, y: Float) = m.quad(
            floatArrayOf(x0, y, 0f), floatArrayOf(x1, y, 0f), floatArrayOf(x1, y, -length), floatArrayOf(x0, y, -length),
            floatArrayOf(x0, 0f, x1, 0f, x1, length, x0, length),
        )
        slab(-7.6f, 7.6f, 0f)
        slab(-14.5f, -7.6f, 0.16f)
        slab(7.6f, 14.5f, 0.16f)
        // Kerb faces.
        m.quad(
            floatArrayOf(-7.6f, 0f, 0f), floatArrayOf(-7.6f, 0f, -length), floatArrayOf(-7.6f, 0.16f, -length), floatArrayOf(-7.6f, 0.16f, 0f),
            floatArrayOf(-7.62f, 0f, -7.62f, length, -7.78f, length, -7.78f, 0f),
        )
        m.quad(
            floatArrayOf(7.6f, 0f, -length), floatArrayOf(7.6f, 0f, 0f), floatArrayOf(7.6f, 0.16f, 0f), floatArrayOf(7.6f, 0.16f, -length),
            floatArrayOf(7.62f, length, 7.62f, 0f, 7.78f, 0f, 7.78f, length),
        )
        return m.build(context.engine)
    }

    /** Unit box, base at y = 0. uv1.y tells the shader which face it is: 0 street, 1 side, 2 roof. */
    private fun buildingMesh(): GpuMesh {
        fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
        return MeshBuilder()
            .quad(p(-.5f, 0f, -.5f), p(-.5f, 0f, .5f), p(-.5f, 1f, .5f), p(-.5f, 1f, -.5f), extraY = 0f)
            .quad(p(-.5f, 0f, .5f), p(.5f, 0f, .5f), p(.5f, 1f, .5f), p(-.5f, 1f, .5f), extraY = 1f)
            .quad(p(.5f, 0f, -.5f), p(-.5f, 0f, -.5f), p(-.5f, 1f, -.5f), p(.5f, 1f, -.5f), extraY = 1f)
            .quad(p(-.5f, 1f, .5f), p(.5f, 1f, .5f), p(.5f, 1f, -.5f), p(-.5f, 1f, -.5f), extraY = 2f)
            .build(context.engine)
    }

    private fun signMesh(): GpuMesh = MeshBuilder().quad(
        floatArrayOf(-.5f, -.5f, 0f), floatArrayOf(.5f, -.5f, 0f), floatArrayOf(.5f, .5f, 0f), floatArrayOf(-.5f, .5f, 0f),
        floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f),
    ).build(context.engine)

    private fun spriteMesh(): GpuMesh = MeshBuilder().quad(
        floatArrayOf(-1f, -1f, 0f), floatArrayOf(1f, -1f, 0f), floatArrayOf(1f, 1f, 0f), floatArrayOf(-1f, 1f, 0f),
        floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f),
    ).build(context.engine)

    private fun lampPostMesh(): GpuMesh = MeshBuilder()
        .tube(floatArrayOf(0.11f, 0.16f, 0.09f, 1.2f, 0.065f, 7.2f), 8, MeshBuilder.Axis.Y, cx = 8.5f)
        .box(8.5f, 0.4f, 0f, 0.34f, 0.5f, 0.34f)
        .box(7.15f, 7.22f, 0f, 2.8f, 0.09f, 0.09f)
        .box(5.75f, 7.17f, 0f, 1.0f, 0.1f, 0.32f)
        .box(5.65f, 7.1f, 0f, 0.74f, 0.05f, 0.24f, extraY = 1f)
        .build(context.engine)

    companion object {
        /** Sodium-warm street light, linear RGB. */
        val LAMP = floatArrayOf(1.0f, 0.66f, 0.36f)
        private const val BUILDINGS = 8
        private const val SIGNS = 7
        private const val LAMPS = 2
    }
}

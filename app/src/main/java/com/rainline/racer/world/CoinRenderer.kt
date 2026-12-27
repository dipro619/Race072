package com.rainline.racer.world

import com.google.android.filament.Box
import com.rainline.racer.engine.MeshBuilder
import com.rainline.racer.engine.SceneContext
import com.rainline.racer.engine.Transform
import kotlin.math.sin

/**
 * Draws the coin pool. All coins share one mesh and one material instance, so Filament's automatic
 * instancing folds them into a single draw call.
 */
class CoinRenderer(private val context: SceneContext) {
    private val pose = Transform()
    private val entities: IntArray

    init {
        // Disc with a raised rim.
        val mesh = MeshBuilder().tube(
            floatArrayOf(
                0.02f, -0.035f, 0.36f, -0.035f, 0.40f, -0.07f, 0.50f, -0.07f, 0.53f, -0.035f,
                0.53f, 0.035f, 0.50f, 0.07f, 0.40f, 0.07f, 0.36f, 0.035f, 0.02f, 0.035f,
            ),
            28, MeshBuilder.Axis.Z,
        ).build(context.engine)
        val gold = context.instance("solid").apply {
            setParameter("baseColor", 1f, 0.62f, 0.16f)
            setParameter("metallic", 1f)
            setParameter("roughness", 0.26f)
            setParameter("emissive", 1.15f, 0.58f, 0.08f)
        }
        entities = IntArray(WorldConfig.COIN_POOL) {
            context.renderable(mesh, gold, Box(0f, 0f, 0f, 0.6f, 0.6f, 0.6f)).also(context::hide)
        }
    }

    fun update(pool: CoinPool, playerDistance: Double, time: Float) {
        for (i in entities.indices) {
            val coin = pool.coins[i]
            if (!coin.active) {
                context.hide(entities[i])
                continue
            }
            val z = (playerDistance - coin.distance).toFloat()
            pose.identity()
                .translate(coin.x, 1f + sin(time * 3f + i) * 0.07f, z)
                .rotateY(time * 3.2f + i * 0.45f)
            context.place(entities[i], pose)
        }
    }
}

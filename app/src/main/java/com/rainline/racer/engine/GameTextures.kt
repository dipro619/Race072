package com.rainline.racer.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** All generated art, produced in parallel off the main thread before the engine starts. */
class GameTextures(
    val asphalt: SurfaceMaps,
    val puddles: PixelMap,
    val brick: SurfaceMaps,
    val metal: SurfaceMaps,
    val carbon: PixelMap,
    val droplets: PixelMap,
    val neon: PixelMap,
    val skyline: PixelMap,
    val environment: EnvironmentMaps,
) {
    companion object {
        suspend fun generate(): GameTextures = coroutineScope {
            fun <T> work(block: () -> T) = async(Dispatchers.Default) { block() }
            val asphalt = work { ProceduralTextures.asphalt(512) }
            val puddles = work { ProceduralTextures.puddles(512) }
            val brick = work { ProceduralTextures.brick(512) }
            val metal = work { ProceduralTextures.rustyMetal(256) }
            val carbon = work { ProceduralTextures.carbonWeave(256) }
            val droplets = work { ProceduralTextures.droplets(512) }
            val neon = work { ProceduralTextures.neonAtlas(1024) }
            val skyline = work { ProceduralTextures.skyline(1024, 512) }
            val environment = work { EnvironmentGenerator.nightCity() }
            GameTextures(
                asphalt.await(), puddles.await(), brick.await(), metal.await(), carbon.await(),
                droplets.await(), neon.await(), skyline.await(), environment.await(),
            )
        }
    }
}

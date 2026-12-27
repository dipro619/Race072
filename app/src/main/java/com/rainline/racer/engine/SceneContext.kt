package com.rainline.racer.engine

import android.content.res.AssetManager
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/** Visibility layers. The mirror pass draws WORLD only: no road, no rain, no shadow decals. */
object Layers {
    const val WORLD = 1
    const val ROAD = 2
    const val EFFECTS = 4
    const val ALL = WORLD or ROAD or EFFECTS
}

fun ByteArray.toDirectBuffer(): ByteBuffer =
    ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).put(this).apply { flip() }

/** Reads a bundled file, or null when it does not exist. */
fun AssetManager.readOrNull(path: String): ByteBuffer? =
    try {
        open(path).use { it.readBytes() }.toDirectBuffer()
    } catch (_: java.io.IOException) {
        null
    }

/** Shared plumbing for everything that puts objects into the Filament scene. */
class SceneContext(val engine: Engine, val scene: Scene, val assets: AssetManager) {
    private val entities = EntityManager.get()
    private val transforms = engine.transformManager
    private val materials = HashMap<String, Material>()
    private val hidden = Transform().translate(0f, -500f, 0f)

    /** Loads `assets/materials/<name>.filamat` once and hands out instances. */
    fun instance(name: String): MaterialInstance {
        val material = materials.getOrPut(name) {
            val payload = requireNotNull(assets.readOrNull("materials/$name.filamat")) { "missing material $name" }
            Material.Builder().payload(payload, payload.remaining()).build(engine)
        }
        return material.createInstance()
    }

    fun upload(map: PixelMap): Texture {
        val texture = Texture.Builder()
            .width(map.width)
            .height(map.height)
            .levels(32 - Integer.numberOfLeadingZeros(max(map.width, map.height)))
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(if (map.srgb) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8)
            .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE)
            .build(engine)
        texture.setImage(engine, 0, Texture.PixelBufferDescriptor(map.pixels, Texture.Format.RGBA, Texture.Type.UBYTE))
        texture.generateMipmaps(engine)
        return texture
    }

    fun tiling(anisotropy: Float = 4f) = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.REPEAT,
    ).apply { this.anisotropy = anisotropy }

    fun clamped(anisotropy: Float = 1f) = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    ).apply { this.anisotropy = anisotropy }

    fun entity(): Int = entities.create()

    /**
     * Adds a renderable. `instances` draws the mesh several times in one call; the material spreads the
     * copies out using getInstanceIndex().
     */
    fun renderable(
        mesh: GpuMesh,
        material: MaterialInstance,
        bounds: Box,
        layer: Int = Layers.WORLD,
        priority: Int = 4,
        culling: Boolean = true,
        instances: Int = 1,
        indexCount: Int = mesh.indexCount,
        addToScene: Boolean = true,
    ): Int {
        val entity = entities.create()
        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertices, mesh.indices, 0, indexCount)
            .material(0, material)
            .boundingBox(bounds)
            .culling(culling)
            .castShadows(false)
            .receiveShadows(false)
            .priority(priority)
            .layerMask(0xff, layer)
            .instances(instances)
            .build(engine, entity)
        transforms.create(entity)
        if (addToScene) scene.addEntity(entity)
        return entity
    }

    fun place(entity: Int, transform: Transform) {
        transforms.setTransform(transforms.getInstance(entity), transform.m)
    }

    fun place(entity: Int, matrix: FloatArray) {
        transforms.setTransform(transforms.getInstance(entity), matrix)
    }

    /** Parks an entity far below the road, which is cheaper than adding and removing it every time. */
    fun hide(entity: Int) = place(entity, hidden)

    fun parent(child: Int, to: Int) {
        transforms.setParent(transforms.getInstance(child), transforms.getInstance(to))
    }
}

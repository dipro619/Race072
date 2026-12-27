package com.rainline.racer.vehicle

import android.util.Log
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.rainline.racer.engine.GameTextures
import com.rainline.racer.engine.MeshBuilder
import com.rainline.racer.engine.SceneContext
import com.rainline.racer.engine.Transform
import com.rainline.racer.engine.readOrNull

/** Loads GLB files through gltfio's prebuilt materials. */
class GltfLibrary(private val context: SceneContext) {
    private val provider = UbershaderProvider(context.engine)
    val loader = AssetLoader(context.engine, provider, EntityManager.get())
    val resources = ResourceLoader(context.engine)
    private val loaded = ArrayList<FilamentAsset>()

    fun track(asset: FilamentAsset): FilamentAsset = asset.also { loaded += it }

    fun destroy() {
        loaded.forEach(loader::destroyAsset)
        resources.destroy()
        loader.destroy()
        provider.destroyMaterials()
        provider.destroy()
    }
}

class Wheel(val entity: Int, val x: Float, val y: Float, val z: Float, val front: Boolean, rest: FloatArray? = null) {
    /** Rotation and scale of the node as authored, reapplied after steer and spin. */
    val rest: FloatArray? = rest?.copyOf()?.also {
        it[12] = 0f
        it[13] = 0f
        it[14] = 0f
    }
}

/**
 * The parts of a car the rig animates. Model space is metres with +Z forward and +Y up, which is what
 * glTF exporters produce.
 */
class CarModel(
    val root: Int,
    val body: Int,
    val wheels: List<Wheel>,
    /** Exhaust positions in model space. */
    val nozzles: List<FloatArray>,
    private val brakeLights: MaterialInstance?,
    private val brakeParameter: String,
) {
    fun setBrakeLight(level: Float) {
        val k = 1f + level * 2.6f
        brakeLights?.setParameter(brakeParameter, 0.5f * k, 0.006f * k, 0.004f * k)
    }

    companion object {
        private const val PATH = "models/car.glb"
        private const val TAG = "CarModel"

        /** Loads the bundled model, or builds a simple procedural car if the file is missing or broken. */
        fun load(context: SceneContext, gltf: GltfLibrary, textures: GameTextures): CarModel {
            val file = context.assets.readOrNull(PATH)
            val asset = file?.let(gltf.loader::createAsset)
            if (asset == null) {
                Log.w(TAG, "assets/$PATH is missing or unreadable, using the procedural car")
                return ProceduralCar.build(context)
            }
            gltf.track(asset)
            gltf.resources.loadResources(asset)
            asset.releaseSourceData()
            context.scene.addEntities(asset.entities)
            return bind(context, asset, textures)
        }

        private fun bind(context: SceneContext, asset: FilamentAsset, textures: GameTextures): CarModel {
            val transforms = context.engine.transformManager
            fun matrix(entity: Int) = transforms.getTransform(transforms.getInstance(entity), null as FloatArray?)

            val wheels = listOf("wheel_FL", "wheel_FR", "wheel_RL", "wheel_RR").mapNotNull { name ->
                val entity = asset.getFirstEntityByName(name)
                if (entity == 0) return@mapNotNull null
                val m = matrix(entity)
                Wheel(entity, m[12], m[13], m[14], front = name[6] == 'F', rest = m)
            }
            val nozzles = listOf("nozzle_L", "nozzle_R").mapNotNull { name ->
                val entity = asset.getFirstEntityByName(name)
                if (entity == 0) null else matrix(entity).let { floatArrayOf(it[12], it[13], it[14]) }
            }

            // Swap the painted surfaces for the droplet-aware clear-coat material. Models without these
            // material names simply keep the materials they were exported with.
            val droplets = context.upload(textures.droplets)
            val carbon = context.upload(textures.carbon)
            fun coated(r: Float, g: Float, b: Float, metallic: Float, roughness: Float, weave: Float, wetness: Float) =
                context.instance("coated").apply {
                    setParameter("baseColor", r, g, b)
                    setParameter("metallic", metallic)
                    setParameter("roughness", roughness)
                    setParameter("weave", weave)
                    setParameter("wetness", wetness)
                    setParameter("emissive", r * 0.035f, g * 0.035f, b * 0.035f)
                    setParameter("droplets", droplets, context.tiling())
                    setParameter("carbon", carbon, context.tiling())
                }
            val finishes = mapOf(
                "Paint" to coated(1f, 0.5f, 0.012f, 0.35f, 0.36f, 0f, 0.75f),
                "PaintBlack" to coated(0.012f, 0.013f, 0.015f, 0.3f, 0.34f, 0f, 0.75f),
                "Carbon" to coated(0.045f, 0.048f, 0.054f, 0.35f, 0.4f, 1f, 0.5f),
            )
            var tail: MaterialInstance? = null
            val renderables = context.engine.renderableManager
            for (entity in asset.renderableEntities) {
                val instance = renderables.getInstance(entity)
                for (p in 0 until renderables.getPrimitiveCount(instance)) {
                    val material = renderables.getMaterialInstanceAt(instance, p)
                    if (material.name == "TailLight") tail = material
                    finishes[material.name]?.let { renderables.setMaterialInstanceAt(instance, p, it) }
                }
            }

            val body = asset.getFirstEntityByName("body")
            return CarModel(
                root = asset.root,
                body = if (body != 0) body else asset.root,
                wheels = wheels,
                nozzles = nozzles.ifEmpty { ProceduralCar.NOZZLES },
                brakeLights = tail,
                brakeParameter = "emissiveFactor",
            )
        }

        internal fun procedural(root: Int, body: Int, wheels: List<Wheel>, tail: MaterialInstance) =
            CarModel(root, body, wheels, ProceduralCar.NOZZLES, tail, "emissive")
    }
}

/** Stand-in car made of boxes and tubes. Same proportions and rig points as car.glb. */
object ProceduralCar {
    val NOZZLES = listOf(floatArrayOf(0.2f, 0.52f, -2.3f), floatArrayOf(-0.2f, 0.52f, -2.3f))

    fun build(context: SceneContext): CarModel {
        val engine = context.engine
        fun finish(r: Float, g: Float, b: Float, metallic: Float, roughness: Float, glow: Float = 0f) =
            context.instance("solid").apply {
                setParameter("baseColor", r, g, b)
                setParameter("metallic", metallic)
                setParameter("roughness", roughness)
                setParameter("emissive", r * glow, g * glow, b * glow)
            }
        val yellow = finish(1f, 0.5f, 0.012f, 0.3f, 0.3f, glow = 0.03f)
        val black = finish(0.015f, 0.016f, 0.018f, 0.2f, 0.4f)
        val glass = finish(0.01f, 0.013f, 0.016f, 0f, 0.06f)
        val lamps = finish(0.5f, 0.006f, 0.004f, 0f, 0.4f, glow = 1f)

        val transforms = engine.transformManager
        val root = context.entity().also(transforms::create)
        val body = context.entity().also(transforms::create)
        context.parent(body, root)
        val bounds = Box(0f, 0.6f, 0f, 1.1f, 0.8f, 2.5f)
        fun part(material: MaterialInstance, shape: MeshBuilder.() -> Unit) {
            val entity = context.renderable(MeshBuilder().apply(shape).build(engine), material, bounds)
            context.parent(entity, body)
        }
        part(yellow) {
            box(0f, 0.5f, 0.1f, 1.8f, 0.42f, 4.2f)
            box(0f, 0.75f, -1.2f, 1.9f, 0.2f, 1.7f)
            box(0f, 0.62f, 1.5f, 1.8f, 0.16f, 1.1f)
        }
        part(black) {
            box(0f, 0.24f, 0f, 1.86f, 0.14f, 4.3f)
            box(0f, 1.14f, -2.0f, 1.86f, 0.04f, 0.36f)
            box(-0.5f, 1.0f, -1.95f, 0.04f, 0.3f, 0.2f)
            box(0.5f, 1.0f, -1.95f, 0.04f, 0.3f, 0.2f)
            box(0f, 0.72f, -2.06f, 1.6f, 0.3f, 0.04f)
        }
        part(glass) { box(0f, 0.95f, -0.15f, 1.2f, 0.34f, 1.7f) }
        part(lamps) {
            box(0f, 0.78f, -2.1f, 1.6f, 0.03f, 0.03f)
            box(-0.75f, 0.7f, -2.1f, 0.1f, 0.14f, 0.03f)
            box(0.75f, 0.7f, -2.1f, 0.1f, 0.14f, 0.03f)
        }

        val tyre = MeshBuilder()
            .tube(floatArrayOf(0.02f, -0.14f, 0.3f, -0.15f, 0.345f, -0.12f, 0.345f, 0.12f, 0.3f, 0.15f, 0.02f, 0.14f), 28, MeshBuilder.Axis.X)
            .build(engine)
        val wheelBounds = Box(0f, 0f, 0f, 0.4f, 0.4f, 0.4f)
        val wheels = listOf(
            floatArrayOf(0.83f, 1.36f), floatArrayOf(-0.83f, 1.36f), floatArrayOf(0.82f, -1.3f), floatArrayOf(-0.82f, -1.3f),
        ).map { (x, z) ->
            val entity = context.renderable(tyre, black, wheelBounds)
            context.parent(entity, root)
            Wheel(entity, x, 0.345f, z, front = z > 0f)
        }
        context.place(root, Transform())
        return CarModel.procedural(root, body, wheels, lamps)
    }
}

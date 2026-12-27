package com.rainline.racer.engine

import android.content.Context
import android.view.Surface
import android.view.SurfaceView
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.Renderer
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.FilamentHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.Gltfio
import com.rainline.racer.vehicle.CarEffects
import com.rainline.racer.vehicle.CarModel
import com.rainline.racer.vehicle.CarRig
import com.rainline.racer.vehicle.GltfLibrary
import com.rainline.racer.world.CityRenderer
import com.rainline.racer.world.CoinRenderer
import com.rainline.racer.world.GameWorld
import com.rainline.racer.world.Phase
import com.rainline.racer.world.RainRenderer
import com.rainline.racer.world.TrafficRenderer

/**
 * Owns the Filament engine and turns a [GameWorld] into pixels.
 *
 * Main thread only: Filament requires every call from the thread that created the engine. GPU work
 * runs on Filament's own backend thread.
 */
class SceneRenderer(context: Context, textures: GameTextures) {
    private val engine: Engine = Engine.Builder()
        // The bundled .filamat files contain OpenGL ES shaders only.
        .backend(Engine.Backend.OPENGL)
        .build()
    private val renderer: Renderer = engine.createRenderer()
    private val scene = engine.createScene()
    private val view: View = engine.createView()
    private val camera: Camera = engine.createCamera(engine.entityManager.create())
    private val sceneContext = SceneContext(engine, scene, context.assets)
    private val gltf = GltfLibrary(sceneContext)

    private val city: CityRenderer
    private val coins: CoinRenderer
    private val traffic: TrafficRenderer
    private val rain: RainRenderer
    private val car: CarRig
    private val effects: CarEffects
    private val mirror = ReflectionPass(engine, scene)
    private val chase = ChaseCamera()

    private val displayHelper = DisplayHelper(context)
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var surfaceView: SurfaceView? = null
    private var swapChain: SwapChain? = null
    private var quality = QualityPreset.MEDIUM
    private var width = 1
    private var height = 1
    private var time = 0f

    init {
        // Coins and wheels share meshes; let Filament batch them.
        engine.isAutomaticInstancingEnabled = true
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = doubleArrayOf(0.004, 0.008, 0.012, 1.0)
        }
        camera.setExposure(1f)
        view.scene = scene
        view.camera = camera
        view.setVisibleLayers(0xff, Layers.ALL)
        view.setShadowingEnabled(false)
        view.setDynamicLightingOptions(1f, 90f)

        buildAtmosphere(textures.environment)
        city = CityRenderer(sceneContext, textures)
        coins = CoinRenderer(sceneContext)
        traffic = TrafficRenderer(sceneContext, gltf)
        rain = RainRenderer(sceneContext)
        val model = CarModel.load(sceneContext, gltf, textures)
        car = CarRig(sceneContext, model)
        effects = CarEffects(sceneContext, model)
        setQuality(quality)
    }

    private fun buildAtmosphere(environment: EnvironmentMaps) {
        val cube = Texture.Builder()
            .width(environment.faceSize)
            .height(environment.faceSize)
            .levels(environment.levels.size)
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(Texture.InternalFormat.R11F_G11F_B10F)
            .build(engine)
        environment.levels.forEachIndexed { level, faces ->
            val size = environment.faceSize shr level
            val faceBytes = size * size * 3 * Float.SIZE_BYTES
            // The newer 3D overload shrinks a cubemap's face count with each mip and rejects the buffer,
            // so this has to be the cubemap call.
            @Suppress("DEPRECATION")
            cube.setImage(
                engine, level,
                Texture.PixelBufferDescriptor(faces, Texture.Format.RGB, Texture.Type.FLOAT),
                IntArray(6) { it * faceBytes },
            )
        }
        scene.indirectLight = IndirectLight.Builder()
            .reflections(cube)
            .irradiance(3, environment.irradiance)
            .intensity(1f)
            .build(engine)
        scene.skybox = Skybox.Builder().color(0.004f, 0.008f, 0.013f, 1f).build(engine)

        fun fog() = View.FogOptions().apply {
            enabled = true
            distance = 22f
            // The skyline card sits just past the cut-off; its haze is painted in.
            cutOffDistance = 374f
            maximumOpacity = 0.96f
            height = 0f
            heightFalloff = 0.045f
            color = floatArrayOf(0.27f, 0.37f, 0.40f)
            density = 0.0092f
            inScatteringStart = 0f
            inScatteringSize = -1f
        }
        view.fogOptions = fog()
        mirror.view.fogOptions = fog()

        view.vignetteOptions = View.VignetteOptions().apply {
            enabled = true
            midPoint = 0.55f
            roundness = 0.25f
            feather = 0.6f
            color = floatArrayOf(0f, 0.006f, 0.01f, 1f)
        }

        // ACES filmic curve with teal shadows and orange highlights, baked into one lookup table.
        view.colorGrading = ColorGrading.Builder()
            .quality(ColorGrading.QualityLevel.HIGH)
            .toneMapper(ToneMapper.ACES())
            .exposure(0.35f)
            .whiteBalance(-0.04f, 0f)
            .shadowsMidtonesHighlights(
                floatArrayOf(0.90f, 1.02f, 1.10f, 0f),
                floatArrayOf(1f, 1f, 1f, 0f),
                floatArrayOf(1.06f, 1f, 0.92f, 0f),
                floatArrayOf(0f, 0.28f, 0.5f, 1f),
            )
            .contrast(1.04f)
            .vibrance(1.06f)
            .saturation(1.08f)
            .build(engine)
    }

    fun setQuality(preset: QualityPreset) {
        quality = preset
        view.antiAliasing = View.AntiAliasing.FXAA
        view.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply {
            enabled = preset.msaa > 1
            sampleCount = preset.msaa
        }
        view.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
            enabled = true
            homogeneousScaling = true
            minScale = preset.minScale
            maxScale = preset.maxScale
            quality = if (preset == QualityPreset.LOW) View.QualityLevel.LOW else View.QualityLevel.MEDIUM
        }
        view.bloomOptions = View.BloomOptions().apply {
            enabled = preset.bloom
            strength = 0.13f
            resolution = if (preset == QualityPreset.HIGH) 384 else 256
            levels = 6
            // Only emissive surfaces pass the threshold and `highlight` caps their energy, so neon
            // glows without washing out the frame.
            threshold = true
            highlight = 24f
        }
        view.renderQuality = View.RenderQuality().apply { hdrColorBuffer = View.QualityLevel.MEDIUM }
        city.road.setParameter("ripples", preset.ripples)
        rain.setQuality(preset)
        mirror.configure(width, height, preset.reflectionScale, city.road)
    }

    fun jolt() = chase.jolt()

    // ---------------------------------------------------------------------------------- surface ---

    fun attach(target: SurfaceView) {
        surfaceView = target
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let(engine::destroySwapChain)
                swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
                target.display?.let { displayHelper.attach(renderer, it) }
            }

            override fun onDetachedFromSurface() {
                displayHelper.detach()
                swapChain?.let {
                    engine.destroySwapChain(it)
                    // The surface dies when this returns, so wait until the GPU is done with it.
                    engine.flushAndWait()
                    swapChain = null
                }
            }

            override fun onResized(width: Int, height: Int) {
                if (width <= 0 || height <= 0) return
                this@SceneRenderer.width = width
                this@SceneRenderer.height = height
                view.viewport = Viewport(0, 0, width, height)
                mirror.configure(width, height, quality.reflectionScale, city.road)
                FilamentHelper.synchronizePendingFrames(engine)
            }
        }
        uiHelper.attachTo(target)
    }

    fun detach() {
        if (surfaceView == null) return
        uiHelper.detach()
        surfaceView = null
    }

    // ------------------------------------------------------------------------------------ frame ---

    fun render(world: GameWorld, frameTimeNanos: Long, dt: Float) {
        // Wrapped so shader time keeps its precision in long sessions.
        time = (time + dt) % 600f
        val player = world.player
        chase.update(player, world.phase, dt)
        city.update(player.distance, time, quality.lampLights)
        coins.update(world.coins, player.distance, time)
        traffic.update(world.traffic, player.distance, visible = world.phase != Phase.MENU)
        car.update(player, time)
        effects.update(player, car, time)
        rain.update(chase.shot, player.speed, dt)

        val chain = swapChain
        if (chain == null || !uiHelper.isReadyToRender) return
        val shot = chase.shot
        val aspect = width.toDouble() / height
        camera.setProjection(shot.fov, aspect, CameraShot.NEAR, CameraShot.FAR, Camera.Fov.VERTICAL)
        camera.lookAt(
            shot.eyeX, shot.eyeY, shot.eyeZ,
            shot.targetX, shot.targetY, shot.targetZ,
            shot.upX, shot.upY, 0.0,
        )
        mirror.follow(shot, aspect)
        if (renderer.beginFrame(chain, frameTimeNanos)) {
            mirror.render(renderer)
            renderer.render(view)
            renderer.endFrame()
        }
    }

    fun destroy() {
        detach()
        gltf.destroy()
        // Releases everything still alive: materials, meshes, textures, views.
        engine.destroy()
    }

    companion object {
        init {
            Filament.init()
            Gltfio.init()
        }
    }
}

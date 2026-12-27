package com.rainline.racer.engine

import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderTarget
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Planar reflection for the wet road. The scene is drawn a second time, at a fraction of the screen
 * resolution, from a camera mirrored below the road.
 *
 * The mirror camera is an ordinary rigid camera, so face winding stays normal; its image comes out
 * flipped left to right and road.mat flips it back.
 */
class ReflectionPass(private val engine: Engine, scene: Scene) {
    val view: View = engine.createView()
    private val camera: Camera = engine.createCamera(engine.entityManager.create())

    private var colour: Texture? = null
    private var depth: Texture? = null
    private var target: RenderTarget? = null
    private var scale = 0f
    private var width = 0
    private var height = 0

    private val sampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )

    init {
        camera.setExposure(1f)
        view.scene = scene
        view.camera = camera
        view.setVisibleLayers(0xff, Layers.WORLD)
        view.setShadowingEnabled(false)
        // Raw linear HDR output: tone mapping happens once, in the main view.
        view.isPostProcessingEnabled = false
    }

    val enabled: Boolean get() = scale > 0f

    /** Rebuilds the target when the screen or preset changes and points the road material at it. */
    fun configure(screenWidth: Int, screenHeight: Int, scale: Float, road: MaterialInstance) {
        // Presets without the pass still need something bound to the sampler.
        val w = if (scale > 0f) max(2, (screenWidth * scale).roundToInt()) else 2
        val h = if (scale > 0f) max(2, (screenHeight * scale).roundToInt()) else 2
        this.scale = scale
        if (w != width || h != height || target == null) {
            val oldTarget = target
            val oldColour = colour
            val oldDepth = depth
            width = w
            height = h
            colour = Texture.Builder().width(w).height(h).levels(1)
                .usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE)
                .format(Texture.InternalFormat.R11F_G11F_B10F)
                .build(engine)
            depth = Texture.Builder().width(w).height(h).levels(1)
                .usage(Texture.Usage.DEPTH_ATTACHMENT)
                .format(Texture.InternalFormat.DEPTH24)
                .build(engine)
            target = RenderTarget.Builder()
                .texture(RenderTarget.AttachmentPoint.COLOR, colour)
                .texture(RenderTarget.AttachmentPoint.DEPTH, depth)
                .build(engine)
            view.renderTarget = target
            view.viewport = Viewport(0, 0, w, h)
            road.setParameter("reflection", colour!!, sampler)
            oldTarget?.let(engine::destroyRenderTarget)
            oldColour?.let(engine::destroyTexture)
            oldDepth?.let(engine::destroyTexture)
        }
        road.setParameter("planar", if (scale > 0f) 1f else 0f)
    }

    fun follow(shot: CameraShot, aspect: Double) {
        if (!enabled) return
        camera.setProjection(shot.fov, aspect, CameraShot.NEAR, CameraShot.FAR, Camera.Fov.VERTICAL)
        camera.lookAt(
            shot.eyeX, -shot.eyeY, shot.eyeZ,
            shot.targetX, -shot.targetY, shot.targetZ,
            shot.upX, -shot.upY, 0.0,
        )
    }

    fun render(renderer: Renderer) {
        if (enabled) renderer.render(view)
    }
}

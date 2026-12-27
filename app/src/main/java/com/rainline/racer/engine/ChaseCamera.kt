package com.rainline.racer.engine

import com.rainline.racer.vehicle.PlayerVehicle
import com.rainline.racer.vehicle.approach
import com.rainline.racer.world.Phase
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** One frame of camera state in world space (the car sits at z = 0 and drives towards -z). */
class CameraShot {
    var eyeX = 0.0
    var eyeY = 3.0
    var eyeZ = 6.7
    var targetX = 0.0
    var targetY = 0.75
    var targetZ = -9.0
    var upX = 0.0
    var upY = 1.0
    var fov = 62.0

    companion object {
        const val NEAR = 0.1
        const val FAR = 900.0
    }
}

/** Third-person chase camera that blends into a slow sweep around the car while the main menu is open. */
class ChaseCamera {
    val shot = CameraShot()

    private var menuBlend = 1f
    private var sweep = 0.43f
    private var shake = 0f
    private var followX = -1.75f
    private var fov = 62f
    private var time = 0f

    fun jolt() {
        shake = 1f
    }

    fun update(car: PlayerVehicle, phase: Phase, dt: Float) {
        time += dt
        menuBlend += ((if (phase == Phase.MENU) 1f else 0f) - menuBlend) * approach(3.2f, dt)
        // Swings from side to side behind the car, so the city ahead is always the backdrop.
        sweep = (sweep + dt * 0.17f) % (2f * PI.toFloat())
        val orbit = sin(sweep) * 0.95f
        shake *= exp(-dt * 4.5f)
        followX += (car.x * 0.86f - followX) * approach(7f, dt)
        val wide = 62f + min(1f, car.speed / 61f) * 7f + car.boost * 11f - car.brake * 2f
        fov += (wide - fov) * approach(5f, dt)

        val k = menuBlend * menuBlend * (3f - 2f * menuBlend)
        fun mix(chase: Float, menu: Float) = (chase + (menu - chase) * k).toDouble()
        val jitter = shake * 0.24f + car.boost * 0.012f
        val jx = sin(time * 71f) * jitter
        val jy = sin(time * 83f + 1f) * jitter
        val back = 6.7f + car.boost * 0.7f

        shot.eyeX = mix(followX + jx, car.x + sin(orbit) * 6.4f)
        shot.eyeY = mix(3.05f + jy, 1.75f + sin(sweep * 2f) * 0.3f)
        shot.eyeZ = mix(back, cos(orbit) * 6.4f)
        shot.targetX = mix(followX + car.lateral * 0.05f + jx * 0.5f, car.x)
        shot.targetY = mix(0.75f, 0.15f)
        shot.targetZ = mix(-9f, 0f)
        shot.upX = mix(car.roll * 0.35f, 0f)
        shot.fov = mix(fov, 58f)
    }
}

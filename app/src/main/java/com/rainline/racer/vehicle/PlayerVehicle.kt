package com.rainline.racer.vehicle

import com.rainline.racer.world.DriverInput
import com.rainline.racer.world.WorldConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Exponential smoothing factor that does not depend on the step size. */
internal fun approach(rate: Float, dt: Float): Float = 1f - exp(-rate * dt)

/** Player car dynamics. Plain Kotlin, so it runs in JVM unit tests. */
class PlayerVehicle {
    /** Lateral position on the road; 0 is the centre line. */
    var x = WorldConfig.LANES[1]
        private set
    var steer = 0f
        private set
    var lateral = 0f
        private set
    var speed = MENU_SPEED
        private set
    /** Double, so an endless run never loses precision. */
    var distance = 0.0
        private set

    // Visual pose, consumed by CarRig.
    var yaw = 0f
        private set
    var roll = 0f
        private set
    var pitch = 0f
        private set
    var wheelAngle = 0f
        private set

    var nitro = 1f
        private set
    var boosting = false
        private set
    /** Smoothed 0..1 versions of the pedals; these drive flames, field of view and brake lights. */
    var boost = 0f
        private set
    var brake = 0f
        private set

    var runTime = 0f
        private set
    var crashTime = 0f
        private set

    val kmh: Float get() = speed / WorldConfig.KMH_TO_MS

    /** Cruise speed climbs from 90 towards the 220 km/h cap as the run goes on. */
    val cruise: Float
        get() {
            val top = WorldConfig.TOP_SPEED_KMH
            return (top - (top - WorldConfig.START_KMH) * exp(-runTime / 62f)) * WorldConfig.KMH_TO_MS
        }

    fun reset() {
        x = WorldConfig.LANES[1]
        steer = 0f
        lateral = 0f
        speed = 14f
        distance = 0.0
        yaw = 0f
        roll = 0f
        pitch = 0f
        nitro = 1f
        boosting = false
        boost = 0f
        brake = 0f
        runTime = 0f
        crashTime = 0f
    }

    /** Slow roll through the rain behind the main menu. */
    fun idle(dt: Float) {
        speed += (MENU_SPEED - speed) * approach(1.5f, dt)
        x += (WorldConfig.LANES[1] - x) * approach(2f, dt)
        advance(dt)
    }

    fun drive(dt: Float, input: DriverInput) {
        val braking = input.brake
        if (!braking) runTime += dt

        // Nitro needs a small reserve to light, then runs until released or empty.
        val wants = input.nitro && !braking
        boosting = wants && (if (boosting) nitro > 0f else nitro > 0.12f)
        nitro = (nitro + (if (boosting) -NITRO_DRAIN else NITRO_RECHARGE) * dt).coerceIn(0f, 1f)
        boost += ((if (boosting) 1f else 0f) - boost) * approach(if (boosting) 9f else 5f, dt)
        brake += ((if (braking) 1f else 0f) - brake) * approach(12f, dt)

        if (braking) {
            speed = max(speed - 21f * dt, min(speed, WorldConfig.BRAKE_FLOOR_KMH * WorldConfig.KMH_TO_MS))
        } else {
            val target = cruise + if (boosting) WorldConfig.NITRO_BONUS_KMH * WorldConfig.KMH_TO_MS else 0f
            speed = if (speed < target) {
                min(target, speed + (if (boosting) 17f else 8.5f) * dt)
            } else {
                max(target, speed - 6f * dt)
            }
        }

        val command = input.steer.coerceIn(-1f, 1f)
        steer += (command - steer) * approach(8.5f, dt)
        var wanted = steer * (5.6f + speed * 0.085f)
        if (abs(command) < 0.05f) {
            // Lane assist: settle on the lane the car is already heading for.
            val heading = x + lateral * 0.16f
            val lane = WorldConfig.LANES.minByOrNull { abs(it - heading) }!!
            wanted += ((lane - x) * 3f).coerceIn(-2.6f, 2.6f)
        }
        lateral += (wanted - lateral) * approach(11f, dt)
        x += lateral * dt
        if (abs(x) > WorldConfig.ROAD_LIMIT) {
            x = x.coerceIn(-WorldConfig.ROAD_LIMIT, WorldConfig.ROAD_LIMIT)
            lateral = 0f
        }

        val yawTarget = (atan2(lateral, speed + 8f) * 1.15f).coerceIn(-0.3f, 0.3f)
        yaw += (yawTarget - yaw) * approach(10f, dt)
        roll += (lateral * 0.0068f - roll) * approach(7f, dt)
        pitch += (brake * 0.036f - boost * 0.02f - pitch) * approach(7f, dt)
        advance(dt)
    }

    /** `side` is the direction the car bounces towards. Returns the speed at impact. */
    fun crash(side: Float): Float {
        val impact = speed
        crashTime = 0f
        boosting = false
        speed = min(speed * 0.45f, WorldConfig.TRAFFIC_SPEED * 0.8f)
        lateral = 5.5f * side
        return impact
    }

    /** Spin and slide to a halt after a crash. */
    fun slide(dt: Float) {
        crashTime += dt
        speed *= exp(-dt * 2.6f)
        lateral *= exp(-dt * 2.2f)
        x = (x + lateral * dt).coerceIn(-WorldConfig.ROAD_LIMIT, WorldConfig.ROAD_LIMIT)
        yaw += lateral * dt * 0.42f * exp(-crashTime * 1.4f)
        roll *= exp(-dt * 4f)
        pitch *= exp(-dt * 5f)
        boost *= exp(-dt * 8f)
        brake = 1f
        advance(dt)
    }

    fun refillNitro(amount: Float) {
        nitro = min(1f, nitro + amount)
    }

    private fun advance(dt: Float) {
        distance += (speed * dt).toDouble()
        wheelAngle = (wheelAngle + speed / WHEEL_RADIUS * dt) % (2f * PI.toFloat())
    }

    companion object {
        const val HALF_WIDTH = 0.98f
        const val HALF_LENGTH = 2.2f
        const val NITRO_DRAIN = 0.34f
        const val NITRO_RECHARGE = 0.085f
        private const val WHEEL_RADIUS = 0.345f
        private const val MENU_SPEED = 12f
    }
}

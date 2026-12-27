package com.rainline.racer.world

import com.rainline.racer.vehicle.approach
import kotlin.math.abs
import kotlin.random.Random

class TrafficVehicle {
    var active = false
    var type = VehicleType.SALOON
    var colour = 0
    var lane = 0
    var targetLane = 0
    var x = 0f
    var distance = 0.0
    var speed = 0f
    var yaw = 0f
    /** The lane this vehicle's row keeps free. */
    var openLane = 0
}

/** Fixed pool of traffic. Vehicles are switched on and off, never allocated during a run. */
class TrafficPool(size: Int, private val random: Random) {
    val vehicles: List<TrafficVehicle> = List(size) { TrafficVehicle() }

    fun clear() = vehicles.forEach { it.active = false }

    fun claim(): TrafficVehicle? = vehicles.firstOrNull { !it.active }

    fun update(dt: Float, playerDistance: Double, allowLaneChanges: Boolean) {
        for (v in vehicles) {
            if (!v.active) continue
            v.distance += (v.speed * dt).toDouble()
            v.speed += (WorldConfig.TRAFFIC_SPEED - v.speed) * approach(0.8f, dt)

            val goal = WorldConfig.LANES[v.targetLane]
            val step = (goal - v.x).coerceIn(-LANE_CHANGE_SPEED * dt, LANE_CHANGE_SPEED * dt)
            v.x += step
            v.yaw += (step / dt * 0.045f - v.yaw) * approach(5f, dt)
            if (abs(goal - v.x) < 0.01f) v.lane = v.targetLane

            val gap = v.distance - playerDistance
            when {
                gap < -28.0 || gap > 460.0 -> v.active = false
                allowLaneChanges && v.lane == v.targetLane && gap > 70.0 && gap < 190.0 &&
                    v.type.ordinal < VehicleType.VAN.ordinal && random.nextFloat() < dt * 0.05f -> tryLaneChange(v)
            }
        }
    }

    /** Lane changes never enter the lane that keeps a row passable, or a spot another car occupies. */
    private fun tryLaneChange(v: TrafficVehicle) {
        val lane = v.lane + if (random.nextBoolean()) 1 else -1
        if (lane !in 0 until WorldConfig.LANE_COUNT || lane == v.openLane) return
        val blocked = vehicles.any { o ->
            o !== v && o.active && abs(o.distance - v.distance) < 24.0 &&
                (o.lane == lane || o.targetLane == lane || o.openLane == lane)
        }
        if (!blocked) v.targetLane = lane
    }

    private companion object {
        const val LANE_CHANGE_SPEED = 1.7f
    }
}

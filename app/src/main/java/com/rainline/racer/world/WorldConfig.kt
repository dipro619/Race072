package com.rainline.racer.world

/** Everything that defines the road and the rules. Distances are metres, speeds metres per second. */
object WorldConfig {
    /** Lane centres, left to right. Four 3.5 m lanes. */
    val LANES = floatArrayOf(-5.25f, -1.75f, 1.75f, 5.25f)
    const val LANE_COUNT = 4
    const val ROAD_LIMIT = 6.35f

    const val KMH_TO_MS = 1f / 3.6f
    const val START_KMH = 90f
    /** Automatic acceleration tops out here. */
    const val TOP_SPEED_KMH = 220f
    /** Nitro adds this on top of the current cruise speed. */
    const val NITRO_BONUS_KMH = 45f
    const val BRAKE_FLOOR_KMH = 45f

    const val COIN_POINTS = 50

    const val TRAFFIC_POOL = 16
    const val COIN_POOL = 48
    const val TRAFFIC_SPEED = 19f
    const val SPAWN_AHEAD = 330.0

    const val CHUNK_LENGTH = 60f
    const val CHUNK_COUNT = 7
    const val LAMP_SPACING = 30f
}

/** Traffic types. `node` is the matching node name in assets/models/traffic.glb. */
enum class VehicleType(val node: String, val halfWidth: Float, val halfLength: Float) {
    SALOON("saloon", 0.92f, 2.3f),
    TAXI("taxi", 0.93f, 2.35f),
    VAN("van", 1.01f, 2.75f),
    BUS("bus", 1.21f, 4.6f),
}

enum class Phase { MENU, RUNNING, PAUSED, CRASHED }

/** Written by the UI, read by the simulation once per frame. */
class DriverInput {
    /** -1 (left) .. 1 (right). */
    @Volatile var steer = 0f
    @Volatile var brake = false
    @Volatile var nitro = false

    fun release() {
        steer = 0f
        brake = false
        nitro = false
    }
}

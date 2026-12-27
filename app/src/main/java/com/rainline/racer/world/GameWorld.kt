package com.rainline.racer.world

import com.rainline.racer.vehicle.PlayerVehicle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * The rules of the game with no Android or Filament dependency.
 *
 * Call [update] once per frame. The frame delta is clamped and split into equal sub-steps no longer
 * than 1/90 s, so physics behaves the same at 30, 60 and 120 Hz without visible stepping.
 */
class GameWorld(seed: Int = 7) {
    private val random = Random(seed)

    val player = PlayerVehicle()
    val traffic = TrafficPool(WorldConfig.TRAFFIC_POOL, random)
    val coins = CoinPool(WorldConfig.COIN_POOL)

    var phase = Phase.MENU
        private set
    var coinCount = 0
        private set
    var score = 0
        private set

    // One-frame events for sound and camera shake.
    var coinsThisFrame = 0
        private set
    var crashedThisFrame = false
        private set

    /** Where the next traffic row goes. Moves with the traffic. */
    private var frontier = 0.0
    private var openLane = 1
    private val laneOrder = IntArray(WorldConfig.LANE_COUNT - 1)

    fun start() {
        player.reset()
        traffic.clear()
        coins.clear()
        coinCount = 0
        score = 0
        openLane = 1
        frontier = 95.0
        phase = Phase.RUNNING
    }

    fun toMenu() {
        start()
        phase = Phase.MENU
    }

    fun pause() {
        if (phase == Phase.RUNNING) phase = Phase.PAUSED
    }

    fun resume() {
        if (phase == Phase.PAUSED) phase = Phase.RUNNING
    }

    fun update(frameDelta: Float, input: DriverInput) {
        coinsThisFrame = 0
        crashedThisFrame = false
        if (phase == Phase.PAUSED) return
        val dt = frameDelta.coerceIn(0f, MAX_FRAME)
        if (dt <= 0f) return
        val steps = max(1, ceil(dt * 90f).toInt())
        repeat(steps) { step(dt / steps, input) }
    }

    private fun step(dt: Float, input: DriverInput) {
        when (phase) {
            Phase.MENU -> player.idle(dt)
            Phase.CRASHED -> {
                player.slide(dt)
                moveWorld(dt)
            }
            Phase.RUNNING -> {
                player.drive(dt, input)
                moveWorld(dt)
                spawnRows()
                collectCoins()
                score = player.distance.toInt() + coinCount * WorldConfig.COIN_POINTS
                checkCollisions()
            }
            Phase.PAUSED -> Unit
        }
    }

    private fun moveWorld(dt: Float) {
        frontier += (WorldConfig.TRAFFIC_SPEED * dt).toDouble()
        coins.update(dt, player.distance)
        traffic.update(dt, player.distance, allowLaneChanges = phase == Phase.RUNNING)
    }

    /**
     * Traffic arrives in rows. [openLane] takes a random walk of at most one lane per row and is never
     * blocked, so there is always a line through.
     */
    private fun spawnRows() {
        while (frontier - player.distance < WorldConfig.SPAWN_AHEAD) {
            val heat = (player.runTime / 110f).coerceIn(0f, 1f)
            openLane = (openLane + random.nextInt(-1, 2)).coerceIn(0, WorldConfig.LANE_COUNT - 1)

            val roll = random.nextFloat()
            val wanted = when {
                roll < 0.14f + heat * 0.2f -> 3
                roll < 0.58f + heat * 0.2f -> 2
                else -> 1
            }
            var n = 0
            for (lane in 0 until WorldConfig.LANE_COUNT) if (lane != openLane) laneOrder[n++] = lane
            laneOrder.shuffle(random)

            var longest = 0f
            for (i in 0 until wanted) {
                val v = traffic.claim() ?: break
                val pick = random.nextFloat()
                v.type = when {
                    pick < 0.50f -> VehicleType.SALOON
                    pick < 0.68f -> VehicleType.TAXI
                    pick < 0.88f -> VehicleType.VAN
                    else -> VehicleType.BUS
                }
                v.colour = random.nextInt(8)
                v.lane = laneOrder[i]
                v.targetLane = v.lane
                v.x = WorldConfig.LANES[v.lane]
                v.openLane = openLane
                v.speed = WorldConfig.TRAFFIC_SPEED
                v.yaw = 0f
                v.distance = frontier + random.nextFloat() * 5.0
                v.active = true
                longest = max(longest, v.type.halfLength)
            }

            val gap = 62.0 - heat * 20.0 + random.nextFloat() * 18.0
            if (random.nextFloat() < 0.62f) {
                coins.layLine(WorldConfig.LANES[openLane], frontier + longest + 9.0, frontier + gap - 9.0)
            }
            frontier += gap
        }
    }

    private fun collectCoins() {
        val taken = coins.collect(player.x, player.distance)
        if (taken == 0) return
        coinCount += taken
        coinsThisFrame += taken
        player.refillNitro(0.03f * taken)
    }

    private fun checkCollisions() {
        for (v in traffic.vehicles) {
            if (!v.active) continue
            val dx = v.x - player.x
            val dz = v.distance - player.distance
            // Slightly forgiving boxes: brushing a mirror should not end a run.
            val hit = abs(dx) < (v.type.halfWidth + PlayerVehicle.HALF_WIDTH) * 0.90f &&
                abs(dz) < (v.type.halfLength + PlayerVehicle.HALF_LENGTH) * 0.96f
            if (hit) {
                val impact = player.crash(side = if (dx > 0f) -1f else 1f)
                v.speed = min(impact * 0.75f, v.speed + 14f)
                crashedThisFrame = true
                phase = Phase.CRASHED
                return
            }
        }
    }

    companion object {
        const val MAX_FRAME = 1f / 15f
    }
}

package com.rainline.racer

import com.rainline.racer.engine.FrameClock
import com.rainline.racer.vehicle.PlayerVehicle
import com.rainline.racer.world.DriverInput
import com.rainline.racer.world.GameWorld
import com.rainline.racer.world.Phase
import com.rainline.racer.world.WorldConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GameWorldTest {
    private val dt = 1f / 60f

    @Test
    fun `cruise speed climbs towards 220 and never passes it without nitro`() {
        val car = PlayerVehicle().apply { reset() }
        val input = DriverInput()
        var previous = 0f
        repeat(60 * 400) {
            car.drive(dt, input)
            assertTrue(car.kmh <= WorldConfig.TOP_SPEED_KMH + 0.01f)
            assertTrue(car.kmh >= previous - 0.01f)
            previous = car.kmh
        }
        assertTrue("ended at ${car.kmh}", car.kmh > 218f)
    }

    @Test
    fun `nitro drains while held, adds speed, then recharges`() {
        val car = PlayerVehicle().apply { reset() }
        val input = DriverInput()
        repeat(60 * 10) { car.drive(dt, input) }
        val before = car.kmh
        input.nitro = true
        repeat(60) { car.drive(dt, input) }
        assertTrue(car.boosting)
        assertTrue(car.kmh > before + 25f)
        repeat(60 * 4) { car.drive(dt, input) }
        assertFalse("tank should be empty", car.nitro > 0.12f)
        input.nitro = false
        repeat(60 * 13) { car.drive(dt, input) }
        assertEquals(1f, car.nitro, 0.001f)
    }

    @Test
    fun `braking slows the car but never stops it`() {
        val car = PlayerVehicle().apply { reset() }
        val input = DriverInput()
        repeat(60 * 20) { car.drive(dt, input) }
        input.brake = true
        repeat(60 * 6) { car.drive(dt, input) }
        assertEquals(WorldConfig.BRAKE_FLOOR_KMH, car.kmh, 0.5f)
    }

    @Test
    fun `releasing the wheel settles in the middle of a lane`() {
        val car = PlayerVehicle().apply { reset() }
        val input = DriverInput().apply { steer = 1f }
        repeat(25) { car.drive(dt, input) }
        input.steer = 0f
        repeat(120) { car.drive(dt, input) }
        assertTrue(WorldConfig.LANES.any { abs(it - car.x) < 0.05f })
    }

    @Test
    fun `every traffic row leaves a gap the player fits through`() {
        for (seed in 1..12) {
            val world = GameWorld(seed)
            val input = DriverInput()
            world.start()
            var frames = 0
            while (frames < 60 * 240) {
                // Steer for the open lane of the nearest row ahead.
                val next = world.traffic.vehicles
                    .filter { it.active && it.distance > world.player.distance - 8 }
                    .minByOrNull { it.distance }
                val lane = WorldConfig.LANES[next?.openLane ?: 1]
                input.steer = ((lane - world.player.x) * 0.8f).coerceIn(-1f, 1f)
                world.update(dt, input)
                frames++
                assertEquals(
                    "seed $seed crashed after ${frames / 60} s at ${world.player.kmh} km/h",
                    Phase.RUNNING,
                    world.phase,
                )
            }
            assertTrue(world.coinCount > 0)
            assertEquals(world.player.distance.toInt() + world.coinCount * WorldConfig.COIN_POINTS, world.score)
        }
    }

    @Test
    fun `hitting traffic ends the run and freezes the score`() {
        val world = GameWorld(3)
        world.start()
        val input = DriverInput()
        repeat(60 * 240) {
            if (world.phase == Phase.RUNNING) {
                // Aim at whatever is in front.
                val target = world.traffic.vehicles.filter { it.active && it.distance > world.player.distance }.minByOrNull { it.distance }
                input.steer = (((target?.x ?: 0f) - world.player.x) * 0.8f).coerceIn(-1f, 1f)
            }
            world.update(dt, input)
        }
        assertEquals(Phase.CRASHED, world.phase)
        val score = world.score
        repeat(120) { world.update(dt, input) }
        assertEquals(score, world.score)
        assertTrue(world.player.speed < 1f)
    }

    @Test
    fun `pausing stops the world`() {
        val world = GameWorld(5)
        world.start()
        repeat(120) { world.update(dt, DriverInput()) }
        world.pause()
        val at = world.player.distance
        repeat(120) { world.update(dt, DriverInput()) }
        assertEquals(at, world.player.distance, 0.0)
        world.resume()
        world.update(dt, DriverInput())
        assertTrue(world.player.distance > at)
    }

    @Test
    fun `frame clock clamps hitches`() {
        val clock = FrameClock()
        assertEquals(0f, clock.tick(1_000_000_000L), 0f)
        assertEquals(1f / 60f, clock.tick(1_016_666_667L), 0.0001f)
        assertEquals(FrameClock.MAX_DELTA, clock.tick(9_000_000_000L), 0f)
    }
}

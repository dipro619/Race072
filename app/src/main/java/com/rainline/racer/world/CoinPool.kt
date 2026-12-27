package com.rainline.racer.world

import kotlin.math.abs

class Coin {
    var active = false
    var x = 0f
    var distance = 0.0
}

/**
 * Fixed pool of coins. Lines of coins drift along with the traffic that spawned them, so a line laid
 * in the open lane is still in the open lane when the player gets there.
 */
class CoinPool(size: Int) {
    val coins: List<Coin> = List(size) { Coin() }

    fun clear() = coins.forEach { it.active = false }

    fun layLine(x: Float, from: Double, to: Double) {
        var d = from
        var laid = 0
        while (d < to && laid < 6) {
            val coin = coins.firstOrNull { !it.active } ?: return
            coin.active = true
            coin.x = x
            coin.distance = d
            d += 5.0
            laid++
        }
    }

    fun update(dt: Float, playerDistance: Double) {
        for (c in coins) {
            if (!c.active) continue
            c.distance += (WorldConfig.TRAFFIC_SPEED * dt).toDouble()
            if (c.distance < playerDistance - 12.0) c.active = false
        }
    }

    /** Removes every coin the car touches and returns how many there were. */
    fun collect(x: Float, distance: Double): Int {
        var taken = 0
        for (c in coins) {
            if (c.active && abs(c.x - x) < 1.45f && abs(c.distance - distance) < 2.6) {
                c.active = false
                taken++
            }
        }
        return taken
    }
}

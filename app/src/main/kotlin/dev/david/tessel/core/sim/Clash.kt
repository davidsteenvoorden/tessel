package dev.david.tessel.core.sim

import kotlin.math.max

/**
 * Duels only: shots from two different players that meet cancel each other.
 * A shot with pierce left survives a meeting and spends one pierce instead.
 * The test is swept over the last tick, so fast shots cannot slip past each other.
 */
object Clash {
    /** Meets the live shots of [a] against those of [b], which may be the same pool. Spent shots get life 0. */
    fun run(a: BulletPool, b: BulletPool) {
        val same = a === b
        for (i in 0 until a.count) {
            if (a.life[i] <= 0 || a.owner[i] < 0) continue
            for (j in (if (same) i + 1 else 0) until b.count) {
                if (b.life[j] <= 0 || b.owner[j] < 0 || b.owner[j] == a.owner[i]) continue
                if (!met(a, i, b, j)) continue
                spend(a, i)
                spend(b, j)
                if (a.life[i] <= 0) break
            }
        }
    }

    /** Closest approach of the two shots during the last tick, moving in a straight line. */
    private fun met(a: BulletPool, i: Int, b: BulletPool, j: Int): Boolean {
        val reach = a.radius[i] + b.radius[j]
        // Relative position at the end of the tick, and relative step over it.
        val rx = a.x[i] - b.x[j]
        val ry = a.y[i] - b.y[j]
        val sx = (a.vx[i] - b.vx[j]) * TICK_SECONDS
        val sy = (a.vy[i] - b.vy[j]) * TICK_SECONDS
        // Start of the tick is r - s; find t in 0..1 minimising |r - s + s t|.
        val ox = rx - sx
        val oy = ry - sy
        val ss = sx * sx + sy * sy
        val t = if (ss < 1e-6f) 1f else (-(ox * sx + oy * sy) / ss).coerceIn(0f, 1f)
        val cx = ox + sx * t
        val cy = oy + sy * t
        return cx * cx + cy * cy < max(reach, 1f) * max(reach, 1f)
    }

    private fun spend(p: BulletPool, i: Int) {
        if (p.pierce[i] > 0) p.pierce[i]-- else p.life[i] = 0
    }
}

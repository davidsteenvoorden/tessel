package dev.david.tessel.core.sim

import dev.david.tessel.core.content.Upgrades

/** What the host picks for a duel. Every number a player can choose is here. */
class DuelSetup(
    /** Rounds a player has to win. */
    val target: Int,
    /** Health pips everyone starts each round with. */
    val hp: Int,
    /** Upgrade levels each player may spend on their loadout, or [UNLIMITED]. */
    val budget: Int,
) {
    /** Each player's chosen upgrade levels, by player number. Filled in by the lobby before the start. */
    val loadouts = Array(MAX_PLAYERS) { IntArray(Upgrades.count) }

    companion object {
        val TARGETS = intArrayOf(1, 2, 3, 5)
        val HEALTH = intArrayOf(1, 3, 5, 8)
        const val UNLIMITED = -1
        val BUDGETS = intArrayOf(0, 5, 10, 20, 40, UNLIMITED)
        val BUDGET_NAMES = arrayOf("None", "5", "10", "20", "40", "Any")
        val DEFAULT = DuelSetup(target = 2, hp = 5, budget = 10)
    }
}

/** A duel loadout: the upgrades that matter between players, one point per level. */
object Loadout {
    /** Damage, Wealth, Magnet, Critical Hit and Knockback do nothing in a duel, so they are left out. */
    val UPGRADES = intArrayOf(
        Upgrades.FIRE_RATE, Upgrades.MULTISHOT, Upgrades.VELOCITY, Upgrades.PIERCE, Upgrades.RANGE,
        Upgrades.SPEED, Upgrades.MAX_HEALTH, Upgrades.CALIBER, Upgrades.DODGE, Upgrades.REGEN,
    )

    fun allowed(u: Int) = UPGRADES.contains(u)

    fun spent(levels: IntArray): Int {
        var n = 0
        for (u in UPGRADES) n += levels[u]
        return n
    }

    fun left(levels: IntArray, budget: Int) = if (budget == DuelSetup.UNLIMITED) Int.MAX_VALUE else budget - spent(levels)

    /** Drops levels nobody may have here, caps each at its maximum, then trims from the end until it fits [budget]. */
    fun clamp(levels: IntArray, budget: Int) {
        for (u in levels.indices) {
            levels[u] = if (allowed(u)) levels[u].coerceIn(0, Upgrades.of(u).maxLevel) else 0
        }
        if (budget == DuelSetup.UNLIMITED) return
        var over = spent(levels) - budget
        for (k in UPGRADES.indices.reversed()) {
            if (over <= 0) break
            val u = UPGRADES[k]
            val cut = minOf(over, levels[u])
            levels[u] -= cut
            over -= cut
        }
    }
}

/** Where each player starts a round: evenly round an ellipse, facing the middle. [rank] counts the players still in. */
object DuelSpawn {
    private const val RING_X = 560f
    private const val RING_Y = 230f

    private fun angle(rank: Int, n: Int) = rank * 2f * Math.PI.toFloat() / n + Math.PI.toFloat()

    fun x(rank: Int, n: Int) = ARENA_W / 2f + kotlin.math.cos(angle(rank, n)) * RING_X
    fun y(rank: Int, n: Int) = ARENA_H / 2f + kotlin.math.sin(angle(rank, n)) * RING_Y
    fun aimX(rank: Int, n: Int) = -kotlin.math.cos(angle(rank, n))
    fun aimY(rank: Int, n: Int) = -kotlin.math.sin(angle(rank, n))
}

/** State of a duel: no enemies, last player standing takes the round. All zero while a normal run is on. */
class Duel {
    var on = false
    var target = 2
    var round = 1

    /** Rounds won, by player. */
    val wins = IntArray(MAX_PLAYERS)

    /** Ticks left of the pause after a round; the next round or the end follows. */
    var pause = 0

    /** Who took the round that just ended, or -1 for a draw. */
    var roundWinner = -1

    /** Who took the match, or -1 while it is still going. */
    var champion = -1

    fun clear() {
        on = false
        round = 1
        wins.fill(0)
        pause = 0
        roundWinner = -1
        champion = -1
    }
}

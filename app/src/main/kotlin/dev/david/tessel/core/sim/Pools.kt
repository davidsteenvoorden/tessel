package dev.david.tessel.core.sim

import dev.david.tessel.core.content.Balance
import dev.david.tessel.core.content.Elite
import dev.david.tessel.core.content.Perks
import dev.david.tessel.core.content.Upgrades

/** Ticks without a hit before Overclock kicks in. */
const val OVERCLOCK_TICKS = 8 * TICK_HZ

/*
 * Entity storage as parallel arrays. Removal swaps the last entry into the
 * hole, so indices move between ticks; ids do not.
 */

class PlayerState {
    val x = FloatArray(MAX_PLAYERS)
    val y = FloatArray(MAX_PLAYERS)
    val prevX = FloatArray(MAX_PLAYERS)
    val prevY = FloatArray(MAX_PLAYERS)
    val aimX = FloatArray(MAX_PLAYERS)
    val aimY = FloatArray(MAX_PLAYERS)
    val hp = IntArray(MAX_PLAYERS)
    val maxHp = IntArray(MAX_PLAYERS)

    /** Ticks left during which contact does no damage. */
    val invuln = IntArray(MAX_PLAYERS)

    /** Ticks left of the red hit tint. */
    val hurt = IntArray(MAX_PLAYERS)

    /** Seconds until the next shot may leave. */
    val reload = FloatArray(MAX_PLAYERS)

    /** Ticks a partner has spent standing next to this downed player. */
    val revive = IntArray(MAX_PLAYERS)

    /** False for an empty seat, or for a player whose phone left the game. */
    val present = BooleanArray(MAX_PLAYERS)
    /** Coins in hand, spent in the shop. */
    val coins = IntArray(MAX_PLAYERS)

    /** Every coin picked up this run, spent or not. */
    val earned = IntArray(MAX_PLAYERS)
    val kills = IntArray(MAX_PLAYERS)

    /** Score points from kills; see Scoring. */
    val points = IntArray(MAX_PLAYERS)

    /** What took the last health, as a [Cause] code; -1 while standing. */
    val killedBy = IntArray(MAX_PLAYERS) { Cause.NONE }

    // For the run's statistics: bullets fired, damage dealt, hits taken, times downed, teammates revived.
    val fired = IntArray(MAX_PLAYERS)
    val dealt = FloatArray(MAX_PLAYERS)
    val taken = IntArray(MAX_PLAYERS)
    val downs = IntArray(MAX_PLAYERS)
    val revived = IntArray(MAX_PLAYERS)

    /** Shop upgrade levels, indexed by [Upgrades] id. */
    val levels = Array(MAX_PLAYERS) { IntArray(Upgrades.count) }

    fun alive(i: Int) = hp[i] > 0 && present[i]

    /** Upgrade levels bought so far, all kinds together. */
    fun bought(p: Int) = levels[p].sum()

    /** Perks taken, as a mask of [Perks] ids. */
    val perks = IntArray(MAX_PLAYERS)

    /** Second Wind spent this stage. */
    val windUsed = BooleanArray(MAX_PLAYERS)

    /** Ticks since this player was last hit, for Overclock. */
    val sinceHit = IntArray(MAX_PLAYERS)

    /** Ticks left of a surge from an elite. */
    val surge = IntArray(MAX_PLAYERS)

    /** Ticks left of a stun: no moving, no shooting. */
    val stun = IntArray(MAX_PLAYERS)

    fun has(p: Int, perk: Int) = perks[p] shr perk and 1 != 0

    fun damage(p: Int): Float {
        var d = scaled(p, Upgrades.DAMAGE, Balance.BULLET_DAMAGE)
        if (has(p, Perks.HEAVY_ROUNDS)) d *= 1.3f
        if (has(p, Perks.LAST_STAND) && hp[p] in 1..2) d *= 1.5f
        if (surge[p] > 0) d *= Elite.SURGE_DAMAGE
        return d
    }

    fun fireRate(p: Int): Float {
        var r = scaled(p, Upgrades.FIRE_RATE, Balance.FIRE_RATE)
        if (has(p, Perks.OVERCLOCK) && sinceHit[p] >= OVERCLOCK_TICKS) r *= 1.3f
        if (has(p, Perks.HEAVY_ROUNDS)) r *= 0.85f
        if (surge[p] > 0) r *= Elite.SURGE_FIRE
        return r
    }
    fun volley(p: Int) = 1 + levels[p][Upgrades.MULTISHOT]
    fun bulletSpeed(p: Int) = scaled(p, Upgrades.VELOCITY, Balance.BULLET_SPEED)
    fun pierce(p: Int) = levels[p][Upgrades.PIERCE] + if (has(p, Perks.HEAVY_ROUNDS)) 1 else 0
    fun range(p: Int) = scaled(p, Upgrades.RANGE, Balance.BULLET_RANGE)
    fun moveSpeed(p: Int) = scaled(p, Upgrades.SPEED, Balance.PLAYER_SPEED) * if (has(p, Perks.QUICK_FEET)) 1.15f else 1f
    fun wealth(p: Int) = Upgrades.of(Upgrades.WEALTH).step * levels[p][Upgrades.WEALTH]
    fun magnet(p: Int) = scaled(p, Upgrades.MAGNET, Balance.MAGNET_RADIUS) * if (has(p, Perks.MAGNET_CORE)) 2f else 1f
    fun bulletRadius(p: Int) = scaled(p, Upgrades.CALIBER, Balance.BULLET_RADIUS)
    fun critChance(p: Int) = Upgrades.of(Upgrades.CRIT).step * levels[p][Upgrades.CRIT]
    fun knockback(p: Int) = 1f + Upgrades.of(Upgrades.KNOCKBACK).step * levels[p][Upgrades.KNOCKBACK]
    fun dodgeChance(p: Int) = Upgrades.of(Upgrades.DODGE).step * levels[p][Upgrades.DODGE]

    /** Ticks toward the next pip Regeneration heals. */
    val mend = IntArray(MAX_PLAYERS)

    private fun scaled(p: Int, upgrade: Int, base: Float) = base * (1f + Upgrades.of(upgrade).step * levels[p][upgrade])

    /** [bonusHp] comes from the difficulty: Easy starts with more health, Impossible with less. */
    fun reset(count: Int, bonusHp: Int = 0) {
        for (i in 0 until MAX_PLAYERS) {
            // A lone player starts dead centre, a team stands in a row around it.
            x[i] = ARENA_W / 2f + (i - (count - 1) / 2f) * 70f
            y[i] = ARENA_H / 2f
            prevX[i] = x[i]
            prevY[i] = y[i]
            aimX[i] = 1f
            aimY[i] = 0f
            maxHp[i] = (Balance.PLAYER_HP + bonusHp).coerceAtLeast(1)
            hp[i] = if (i < count) maxHp[i] else 0
            invuln[i] = 0
            hurt[i] = 0
            reload[i] = 0f
            revive[i] = 0
            present[i] = i < count
            coins[i] = 0
            earned[i] = 0
            kills[i] = 0
            points[i] = 0
            killedBy[i] = Cause.NONE
            fired[i] = 0
            dealt[i] = 0f
            taken[i] = 0
            downs[i] = 0
            revived[i] = 0
            levels[i].fill(0)
            perks[i] = 0
            windUsed[i] = false
            sinceHit[i] = OVERCLOCK_TICKS
            mend[i] = 0
            surge[i] = 0
            stun[i] = 0
        }
    }

    fun remember() {
        x.copyInto(prevX)
        y.copyInto(prevY)
    }
}

class BulletPool(private val capacity: Int) {
    val id = IntArray(capacity)
    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val prevX = FloatArray(capacity)
    val prevY = FloatArray(capacity)
    val vx = FloatArray(capacity)
    val vy = FloatArray(capacity)
    val life = IntArray(capacity)
    val damage = FloatArray(capacity)
    val radius = FloatArray(capacity)
    val owner = IntArray(capacity)

    /** For enemy shots: the type of enemy that fired it, or -1. */
    val source = IntArray(capacity)

    /** Enemies it may still pass through. */
    val pierce = IntArray(capacity)

    /** Id of the enemy it last went through, so a piercing bullet does not hit the same one twice. */
    val lastHit = IntArray(capacity)

    var count = 0
        private set

    fun add(id: Int, x: Float, y: Float, vx: Float, vy: Float, life: Int, damage: Float, radius: Float, pierce: Int, owner: Int): Int {
        if (count == capacity) return -1
        val i = count++
        this.id[i] = id
        this.x[i] = x
        this.y[i] = y
        prevX[i] = x
        prevY[i] = y
        this.vx[i] = vx
        this.vy[i] = vy
        this.life[i] = life
        this.damage[i] = damage
        this.radius[i] = radius
        this.pierce[i] = pierce
        lastHit[i] = -1
        this.owner[i] = owner
        source[i] = -1
        return i
    }

    fun remember() {
        x.copyInto(prevX, endIndex = count)
        y.copyInto(prevY, endIndex = count)
    }

    /** Drops every bullet whose life ran out. */
    fun sweep() {
        for (i in count - 1 downTo 0) if (life[i] <= 0) removeAt(i)
    }

    fun clear() {
        count = 0
    }

    private fun removeAt(i: Int) {
        val last = --count
        if (i == last) return
        id[i] = id[last]
        x[i] = x[last]
        y[i] = y[last]
        prevX[i] = prevX[last]
        prevY[i] = prevY[last]
        vx[i] = vx[last]
        vy[i] = vy[last]
        life[i] = life[last]
        damage[i] = damage[last]
        radius[i] = radius[last]
        pierce[i] = pierce[last]
        lastHit[i] = lastHit[last]
        owner[i] = owner[last]
        source[i] = source[last]
    }
}

class EnemyPool(private val capacity: Int) {
    val id = IntArray(capacity)
    val type = IntArray(capacity)
    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val prevX = FloatArray(capacity)
    val prevY = FloatArray(capacity)

    /** Knockback velocity, decays every tick. */
    val kx = FloatArray(capacity)
    val ky = FloatArray(capacity)
    val hp = FloatArray(capacity)

    /** Ticks left of the white hit flash. */
    val flash = IntArray(capacity)

    /** Facing in radians; only shapes that are not round use it. */
    val angle = FloatArray(capacity)
    val maxHp = FloatArray(capacity)

    /** Own velocity, for things that keep a heading (bouncers, chargers) or a target point (parkers). */
    val vx = FloatArray(capacity)
    val vy = FloatArray(capacity)

    /** Ticks until the next attack. */
    val timer = IntArray(capacity)

    /** Step in a routine (charging, parked, a boss phase) and ticks spent in it. */
    val mode = IntArray(capacity)
    val modeTicks = IntArray(capacity)

    /** Free per-routine value: orbit direction, spiral angle, children released. */
    val aux = FloatArray(capacity)

    /** 0..1 build-up before an attack, drawn so nothing fires without warning. */
    val cue = FloatArray(capacity)

    /** An [Elite] trait, or 0. */
    val elite = IntArray(capacity)

    var count = 0
        private set

    fun add(id: Int, type: Int, x: Float, y: Float, hp: Float): Int {
        if (count == capacity) return -1
        val i = count++
        this.id[i] = id
        this.type[i] = type
        this.x[i] = x
        this.y[i] = y
        prevX[i] = x
        prevY[i] = y
        kx[i] = 0f
        ky[i] = 0f
        this.hp[i] = hp
        maxHp[i] = hp
        flash[i] = 0
        angle[i] = 0f
        vx[i] = 0f
        vy[i] = 0f
        timer[i] = 0
        mode[i] = 0
        modeTicks[i] = 0
        aux[i] = 0f
        cue[i] = 0f
        elite[i] = 0
        return i
    }

    fun remember() {
        x.copyInto(prevX, endIndex = count)
        y.copyInto(prevY, endIndex = count)
    }

    fun sweep() {
        for (i in count - 1 downTo 0) if (hp[i] <= 0f) removeAt(i)
    }

    fun clear() {
        count = 0
    }

    private fun removeAt(i: Int) {
        val last = --count
        if (i == last) return
        id[i] = id[last]
        type[i] = type[last]
        x[i] = x[last]
        y[i] = y[last]
        prevX[i] = prevX[last]
        prevY[i] = prevY[last]
        kx[i] = kx[last]
        ky[i] = ky[last]
        hp[i] = hp[last]
        maxHp[i] = maxHp[last]
        flash[i] = flash[last]
        angle[i] = angle[last]
        vx[i] = vx[last]
        vy[i] = vy[last]
        timer[i] = timer[last]
        mode[i] = mode[last]
        modeTicks[i] = modeTicks[last]
        aux[i] = aux[last]
        cue[i] = cue[last]
        elite[i] = elite[last]
    }
}

class CoinPool(private val capacity: Int) {
    val id = IntArray(capacity)
    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val prevX = FloatArray(capacity)
    val prevY = FloatArray(capacity)
    val vx = FloatArray(capacity)
    val vy = FloatArray(capacity)
    val value = IntArray(capacity)

    /** Player the coin is flying to, or -1 while it lies on the floor. */
    val target = IntArray(capacity)

    var count = 0
        private set

    fun add(id: Int, x: Float, y: Float, vx: Float, vy: Float, value: Int): Int {
        if (count == capacity) return -1
        val i = count++
        this.id[i] = id
        this.x[i] = x
        this.y[i] = y
        prevX[i] = x
        prevY[i] = y
        this.vx[i] = vx
        this.vy[i] = vy
        this.value[i] = value
        target[i] = -1
        return i
    }

    fun remember() {
        x.copyInto(prevX, endIndex = count)
        y.copyInto(prevY, endIndex = count)
    }

    fun sweep() {
        for (i in count - 1 downTo 0) if (value[i] <= 0) removeAt(i)
    }

    fun clear() {
        count = 0
    }

    private fun removeAt(i: Int) {
        val last = --count
        if (i == last) return
        id[i] = id[last]
        x[i] = x[last]
        y[i] = y[last]
        prevX[i] = prevX[last]
        prevY[i] = prevY[last]
        vx[i] = vx[last]
        vy[i] = vy[last]
        value[i] = value[last]
        target[i] = target[last]
    }
}

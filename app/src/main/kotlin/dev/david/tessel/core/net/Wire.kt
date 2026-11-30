package dev.david.tessel.core.net

import dev.david.tessel.core.content.Looks
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Message framing shared by every phone in a game. Every message starts with
 * 'T' 'S', a protocol version and a type byte. Bump [VERSION] whenever any
 * layout below changes; mismatched phones then refuse each other politely.
 */
object Wire {
    const val VERSION = 15

    const val HELLO = 1
    const val START = 2
    const val SNAPSHOT = 3
    const val INPUT = 4
    const val ACTION = 5
    const val BYE = 6

    /** Host to everyone in the lobby: who is in it. */
    const val ROSTER = 7

    /** Host to a joining phone, through Nearby: where to reach it directly, and the token to say. */
    const val DIRECT_OFFER = 8

    /**
     * Through Nearby, both ways: from here on my messages come through the
     * direct pipe. Everything sent before it came through Nearby.
     */
    const val DIRECT_ON = 9

    /** Joining phone to host, first thing through the direct pipe. */
    const val DIRECT_HELLO = 10

    /** Host to everyone, through Nearby: the game was saved for later and this session is over. */
    const val SAVED = 11

    /**
     * Joining phone to host, through Nearby: no shared network yet ([joined]
     * false), or it has joined the host's phone-to-phone group and can be offered again.
     */
    const val DIRECT_ASK = 12

    /** Host to a joining phone, through Nearby: the name and passphrase of the host's phone-to-phone group. */
    const val GROUP = 13

    /** Joining phone to host, through Nearby, in the lobby: its look, status and loadout. */
    const val PROFILE = 14

    // Actions a client asks the host for.
    const val BUY = 1
    const val HEAL = 2
    const val REROLL = 3
    const val READY = 4
    const val PAUSE = 5
    const val RESUME = 6
    const val RESTART = 7

    /** Save the game for later and stop, for everyone. */
    const val SAVE = 8

    /** Pause for everyone with a break reminder. */
    const val BREAK = 9

    /** Take the perk in this slot of the offer. */
    const val PERK = 10

    /** Positions travel as 16-bit integers in eighths of an arena unit. */
    const val POS_SCALE = 8f

    fun buffer(capacity: Int): ByteBuffer = ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN)

    fun begin(buf: ByteBuffer, type: Int) {
        buf.clear()
        buf.put('T'.code.toByte())
        buf.put('S'.code.toByte())
        buf.put(VERSION.toByte())
        buf.put(type.toByte())
    }

    /** Copies what was written into a fresh array the radio can own while it sends. */
    fun finish(buf: ByteBuffer): ByteArray {
        val out = ByteArray(buf.position())
        buf.flip()
        buf.get(out)
        return out
    }

    /** Message type, or -1 when the bytes are not ours or come from another version. */
    fun typeOf(bytes: ByteArray): Int {
        if (bytes.size < 4 || bytes[0] != 'T'.code.toByte() || bytes[1] != 'S'.code.toByte()) return -1
        if (bytes[2].toInt() != VERSION) return VERSION_MISMATCH
        return bytes[3].toInt()
    }

    const val VERSION_MISMATCH = -2

    fun open(bytes: ByteArray): ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).also { it.position(4) }

    fun putPos(buf: ByteBuffer, v: Float) {
        buf.putShort((v * POS_SCALE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
    }

    fun getPos(buf: ByteBuffer): Float = buf.short / POS_SCALE

    /** A value in -1..1 as a signed byte. */
    fun putUnit(buf: ByteBuffer, v: Float) {
        buf.put((v.coerceIn(-1f, 1f) * 127f).toInt().toByte())
    }

    fun getUnit(buf: ByteBuffer): Float = buf.get() / 127f

    fun putString(buf: ByteBuffer, s: String) {
        val bytes = s.encodeToByteArray()
        val n = minOf(bytes.size, 60)
        buf.put(n.toByte())
        buf.put(bytes, 0, n)
    }

    fun getString(buf: ByteBuffer): String {
        val n = buf.get().toInt() and 0xFF
        val bytes = ByteArray(n)
        buf.get(bytes)
        return bytes.decodeToString()
    }

    fun hello(name: String): ByteArray {
        val buf = buffer(80)
        begin(buf, HELLO)
        putString(buf, name)
        return finish(buf)
    }

    /** A run begins. Tells each phone which player it is and how many there are. */
    fun start(difficulty: Int, you: Int, players: Int): ByteArray {
        val buf = buffer(8)
        begin(buf, START)
        buf.put(difficulty.toByte())
        buf.put(you.toByte())
        buf.put(players.toByte())
        return finish(buf)
    }

    class Start(val difficulty: Int, val you: Int, val players: Int)

    fun readStart(bytes: ByteArray): Start {
        val buf = open(bytes)
        return Start(buf.get().toInt(), buf.get().toInt(), buf.get().toInt())
    }

    /** Everyone in the lobby by player number, host first, with how they look and whether they are ready, and the duel rules. */
    class Roster(
        val names: List<String>,
        val looks: IntArray,
        val statuses: IntArray,
        /** The receiving phone's place in [names]. */
        val you: Int,
        val duel: Boolean,
        val rounds: Int,
        val health: Int,
        val budget: Int,
    )

    fun roster(r: Roster): ByteArray {
        val buf = buffer(16 + r.names.size * 70)
        begin(buf, ROSTER)
        buf.put(r.names.size.toByte())
        for (k in r.names.indices) {
            putString(buf, r.names[k])
            putLook(buf, r.looks[k])
            buf.put(r.statuses[k].toByte())
        }
        buf.put(r.you.toByte())
        buf.put(if (r.duel) 1 else 0)
        buf.put(r.rounds.toByte())
        buf.put(r.health.toByte())
        buf.put(r.budget.toByte())
        return finish(buf)
    }

    fun readRoster(bytes: ByteArray): Roster {
        val buf = open(bytes)
        val n = buf.get().toInt().coerceIn(0, 16)
        val names = ArrayList<String>(n)
        val looks = IntArray(n)
        val statuses = IntArray(n)
        for (k in 0 until n) {
            names += getString(buf)
            looks[k] = getLook(buf)
            statuses[k] = buf.get().toInt()
        }
        return Roster(names, looks, statuses, buf.get().toInt(), buf.get().toInt() != 0, buf.get().toInt(), buf.get().toInt(), buf.get().toInt())
    }

    /** A joining phone's choices in the lobby: its look, whether it is ready, and its duel loadout. */
    class Profile(val look: Int, val status: Int, val loadout: IntArray)

    fun profile(look: Int, status: Int, loadout: IntArray): ByteArray {
        val buf = buffer(10 + loadout.size)
        begin(buf, PROFILE)
        putLook(buf, look)
        buf.put(status.toByte())
        buf.put(loadout.size.toByte())
        for (v in loadout) buf.put(v.coerceIn(0, 127).toByte())
        return finish(buf)
    }

    fun readProfile(bytes: ByteArray, upgrades: Int): Profile {
        val buf = open(bytes)
        val look = getLook(buf)
        val status = buf.get().toInt()
        val n = buf.get().toInt().coerceAtLeast(0)
        val loadout = IntArray(upgrades)
        for (k in 0 until n) {
            val v = buf.get().toInt()
            if (k < upgrades) loadout[k] = v
        }
        return Profile(look, status, loadout)
    }

    private fun putLook(buf: ByteBuffer, look: Int) {
        buf.put(Looks.shape(look).toByte())
        buf.put(Looks.fill(look).toByte())
        buf.put(Looks.outline(look).toByte())
    }

    private fun getLook(buf: ByteBuffer): Int {
        val shape = buf.get().toInt()
        val fill = buf.get().toInt()
        return Looks.pack(shape, fill, buf.get().toInt())
    }

    fun action(kind: Int, arg: Int = 0): ByteArray {
        val buf = buffer(8)
        begin(buf, ACTION)
        buf.put(kind.toByte())
        buf.put(arg.toByte())
        return finish(buf)
    }

    class Offer(val token: Long, val port: Int, val addresses: List<java.net.Inet4Address>)

    fun directOffer(token: Long, port: Int, addresses: List<java.net.Inet4Address>): ByteArray {
        val list = addresses.take(MAX_OFFERED)
        val buf = buffer(16 + list.size * 4)
        begin(buf, DIRECT_OFFER)
        buf.putLong(token)
        buf.putShort(port.toShort())
        buf.put(list.size.toByte())
        for (a in list) buf.put(a.address)
        return finish(buf)
    }

    fun readDirectOffer(bytes: ByteArray): Offer {
        val buf = open(bytes)
        val token = buf.long
        val port = buf.short.toInt() and 0xFFFF
        val n = buf.get().toInt().coerceIn(0, MAX_OFFERED)
        val addresses = List(n) {
            val raw = ByteArray(4)
            buf.get(raw)
            java.net.InetAddress.getByAddress(raw) as java.net.Inet4Address
        }
        return Offer(token, port, addresses)
    }

    fun directOn(token: Long): ByteArray {
        val buf = buffer(12)
        begin(buf, DIRECT_ON)
        buf.putLong(token)
        return finish(buf)
    }

    fun readDirectOn(bytes: ByteArray): Long = open(bytes).long

    class Hello(val token: Long, val seat: Int)

    fun directHello(token: Long, seat: Int): ByteArray {
        val buf = buffer(13)
        begin(buf, DIRECT_HELLO)
        buf.putLong(token)
        buf.put(seat.toByte())
        return finish(buf)
    }

    fun readDirectHello(bytes: ByteArray): Hello {
        val buf = open(bytes)
        return Hello(buf.long, buf.get().toInt())
    }

    private const val MAX_OFFERED = 8

    fun directAsk(joined: Boolean): ByteArray {
        val buf = buffer(5)
        begin(buf, DIRECT_ASK)
        buf.put(if (joined) 1 else 0)
        return finish(buf)
    }

    fun readDirectAsk(bytes: ByteArray): Boolean = open(bytes).get().toInt() != 0

    class Group(val name: String, val passphrase: String)

    fun group(name: String, passphrase: String): ByteArray {
        val buf = buffer(8 + 2 * 64)
        begin(buf, GROUP)
        putString(buf, name)
        putString(buf, passphrase)
        return finish(buf)
    }

    fun readGroup(bytes: ByteArray): Group {
        val buf = open(bytes)
        return Group(getString(buf), getString(buf))
    }

    fun saved(stage: Int): ByteArray {
        val buf = buffer(6)
        begin(buf, SAVED)
        buf.putShort(stage.toShort())
        return finish(buf)
    }

    fun readSaved(bytes: ByteArray): Int = open(bytes).short.toInt()

    fun bye(): ByteArray {
        val buf = buffer(4)
        begin(buf, BYE)
        return finish(buf)
    }
}

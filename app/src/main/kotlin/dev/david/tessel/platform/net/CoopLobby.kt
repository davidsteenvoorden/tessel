package dev.david.tessel.platform.net

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.BandwidthInfo
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import dev.david.tessel.core.content.Difficulty
import dev.david.tessel.core.content.LobbyStatus
import dev.david.tessel.core.content.Looks
import dev.david.tessel.core.content.Upgrades
import dev.david.tessel.core.net.Direct
import dev.david.tessel.core.net.LocalAddress
import dev.david.tessel.core.net.Pipe
import dev.david.tessel.core.net.Wire
import dev.david.tessel.core.sim.Checkpoint
import dev.david.tessel.core.sim.DuelSetup
import dev.david.tessel.core.sim.Loadout
import dev.david.tessel.core.sim.MAX_PLAYERS
import dev.david.tessel.platform.game.GameSurfaceView
import dev.david.tessel.platform.game.Mode
import dev.david.tessel.platform.store.CoopSave
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.net.Inet4Address
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors

/** One person in the lobby, as everyone's phone shows them. */
data class Member(val name: String, val look: Int, val status: Int)

/**
 * The people in the lobby and what they chose, before the game starts. The
 * duel rules come from the host; [myLook], [myStatus] and [myLoadout] are this phone's own.
 */
data class Party(
    val members: List<Member> = emptyList(),
    /** This phone's place in [members]. */
    val me: Int = 0,
    val duel: Boolean = false,
    /** Indexes into [DuelSetup.TARGETS], [DuelSetup.HEALTH] and [DuelSetup.BUDGETS]. */
    val rounds: Int = 1,
    val health: Int = 2,
    val budget: Int = 2,
    val myLook: Int = Looks.starting(0),
    val myStatus: Int = LobbyStatus.NOT_READY,
    val myLoadout: List<Int> = List(Upgrades.count) { 0 },
) {
    val budgetPoints get() = DuelSetup.BUDGETS[budget]

    /** Looks other people have, which this phone may not take. */
    val takenByOthers get() = members.filterIndexed { k, _ -> k != me }.map { it.look }
}

data class FoundGame(val endpointId: String, val name: String, val code: String)

sealed interface LobbyState {
    data object Idle : LobbyState

    /**
     * This phone hosts. [players] are the phones that joined, in seat order. [tapped] is the last phone sent the code by NFC.
     * With [resume] set, it hosts a saved run.
     */
    data class Hosting(
        val code: String,
        val players: List<String>,
        val problem: String? = null,
        val tapped: String? = null,
        val resume: Resume? = null,
    ) : LobbyState

    /** Looking for games. With [invite] set, a tap told us which one, and it joins on its own. */
    data class Searching(val games: List<FoundGame>, val problem: String? = null, val invite: String? = null) : LobbyState
    data class Connecting(val host: String) : LobbyState

    /** In someone's game, waiting for them to start. [players] lists everyone, host first. */
    data class Joined(val host: String, val code: String, val players: List<String>) : LobbyState
    data class Playing(val host: Boolean) : LobbyState

    /** A link dropped mid-game; these are the players being waited for. */
    data class Reconnecting(val names: List<String>, val host: Boolean) : LobbyState
    data class Ended(val message: String, val title: String = "Game over") : LobbyState
}

/** A saved run being hosted again: who played in seats 1 and up last time, and which of those seats are filled now. */
data class Resume(val stage: Int, val difficulty: Difficulty, val names: List<String>, val filled: List<Boolean>)

/**
 * Finds the other phones and keeps the connections, using Nearby Connections:
 * Bluetooth to find each other, then whatever is fastest (usually a direct
 * Wi-Fi link) to play. No router, no internet, no account.
 *
 * One phone hosts and up to seven join it, in a star. The host advertises
 * "name|CODE"; joining phones list what they find and the player taps the
 * code shown on the host, or the two phones are simply held together (see
 * Tap.kt). Callbacks arrive on the main thread.
 *
 * Once a game is on and the phones share a local network, game messages
 * skip Nearby and go through a [Pipe] instead, which is many times quicker.
 * The host offers its addresses through Nearby; the joining phone connects;
 * then each side sends DIRECT_ON through Nearby as its last message there, and
 * holds what comes through the pipe until the other side's DIRECT_ON arrives.
 * So nothing is seen out of order. If the pipe breaks, both fall back to
 * Nearby and the host offers again a little later.
 */
class CoopLobby(private val activity: ComponentActivity, private val game: GameSurfaceView) {
    private val nearby = Nearby.getConnectionsClient(activity.applicationContext)
    private val main = Handler(Looper.getMainLooper())

    private val stateFlow = MutableStateFlow<LobbyState>(LobbyState.Idle)
    val state: StateFlow<LobbyState> = stateFlow

    val myName: String = deviceName()

    private class Seat(var endpoint: String?, val name: String, val id: Long = 0L) {
        var connected = true
        var inFlight = 0L
        var inFlightSince = 0L

        /** The direct pipe, once this host has switched to it. Read on the game thread, so guarded by the seat. */
        var pipe: Pipe? = null
        var token = 0L
        var tries = 0

        /** It was sent this host's phone-to-phone group, so it is not sent again. */
        var grouped = false

        // Its choices in the lobby.
        var look = 0
        var status = LobbyStatus.NOT_READY
        val loadout = IntArray(Upgrades.count)
    }

    // Host side: seats 1..7, by player number once the game starts.
    private val seats = arrayOfNulls<Seat>(MAX_PLAYERS)
    private val waiting = HashMap<Int, Runnable>()

    // Joining side.
    @Volatile private var hostEndpoint: String? = null
    @Volatile private var hostInFlight = 0L
    @Volatile private var hostInFlightSince = 0L
    private var hostName = ""
    private var mySeat = 0
    private var wantCode: String? = null
    private var needsDiscovery = false

    private var hosting = false
    private var code = ""
    private var playing = false
    private var reconnecting = false
    private var resumed = false
    private val found = LinkedHashMap<String, FoundGame>()

    private val tap = TapReader(activity) { result -> onTap(result) }

    /** The co-op run this phone hosted that can be carried on, if any. */
    val save = CoopSave(activity.applicationContext)

    /** Stays with this install, so a saved run can give each phone its own seat back. */
    private val myId: Long = activity.getSharedPreferences("tessel", android.content.Context.MODE_PRIVATE).let { prefs ->
        prefs.getLong(KEY_ID, 0L).takeIf { it != 0L } ?: SecureRandom().nextLong().let { if (it == 0L) 1L else it }.also {
            prefs.edit().putLong(KEY_ID, it).apply()
        }
    }

    // Host: the saved run being hosted again, and who sits where in the run being played (read on the game thread).
    private var resuming: Checkpoint? = null
    @Volatile private var seatIds = LongArray(MAX_PLAYERS)
    @Volatile private var seatNames = Array(MAX_PLAYERS) { "" }

    // Lobby choices. Looks and loadouts are kept on this phone for next time.
    private val prefs = activity.getSharedPreferences("tessel", android.content.Context.MODE_PRIVATE)
    private var myLook = Looks.clean(prefs.getInt(KEY_LOOK, Looks.starting(0)))
    private var myStatus = LobbyStatus.NOT_READY
    private val myLoadout = IntArray(Upgrades.count).also { lv ->
        prefs.getString(KEY_LOADOUT, null)?.split(',')?.forEachIndexed { k, v -> if (k < lv.size) lv[k] = v.toIntOrNull() ?: 0 }
    }

    // Host: the duel rules, as indexes into the [DuelSetup] tables.
    private var duelOn = false
    private var duelRounds = 1
    private var duelHealth = 2
    private var duelBudget = 2

    // Joining side: everyone's looks by player number, from the host's last roster.
    private var lastLooks = IntArray(0)

    private val partyFlow = MutableStateFlow(Party(myLook = myLook, myLoadout = myLoadout.toList()))
    val party: StateFlow<Party> = partyFlow

    // Joining side: everyone's names by player number, from the host's last roster.
    private var lastRoster: List<String> = emptyList()

    /** Debug builds can switch the direct link off, to compare against Nearby alone. */
    var directAllowed = true

    // Direct link. Sockets are opened and closed on [io], never on the main thread.
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "lobby-io").apply { isDaemon = true } }
    private val random = SecureRandom()
    private var listener: Direct.Listener? = null // io thread only
    private val hostLock = Any()
    private var hostPipe: Pipe? = null // guarded by hostLock
    private var pendingPipe: Pipe? = null
    private var pendingToken = 0L
    private var earlyOn = 0L
    private var savedOffer: Wire.Offer? = null

    // Phone-to-phone Wi-Fi, for phones that share no network.
    private val group = P2pGroup(activity)
    private var groupDetails: Wire.Group? = null
    private var groupStarting = false
    private val groupWaiting = ArrayList<Int>()
    /** Joining side: asked the host for its group, so not again this game. */
    private var groupAsked = false

    /**
     * Phone Wi-Fi naps between packets to save power, which adds delay in
     * spikes. While linked to another phone, this asks Android to keep it
     * awake (on Android 10 and later; older ones get the high-performance mode).
     */
    @Suppress("DEPRECATION")
    private val wifiLock = activity.applicationContext.getSystemService(WifiManager::class.java)?.createWifiLock(
        if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF,
        "Tessel co-op",
    )?.apply { setReferenceCounted(false) }

    init {
        game.onCheckpoint = { cp ->
            if (cp == null) {
                save.clear()
            } else {
                val ids = seatIds
                val names = seatNames
                for (p in 0 until cp.players) {
                    cp.ids[p] = ids[p]
                    cp.names[p] = names[p]
                }
                save.write(cp)
            }
        }
        game.onSaved = { cp -> main.post { savedForLater(cp.nextStage) } }
        TapInbox.name = myName
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                resumed = true
                updateTap()
            }

            override fun onPause(owner: LifecycleOwner) {
                resumed = false
                updateTap()
            }
        })
    }

    /** The host's sends to the other players, by player number. */
    val toPlayers = object : HostLink {
        override fun send(player: Int, bytes: ByteArray, latest: Boolean): Boolean {
            val seat = seats.getOrNull(player) ?: return false
            synchronized(seat) {
                seat.pipe?.let { return it.send(bytes, latest) }
                val to = seat.endpoint ?: return false
                if (!seat.connected) return false
                if (latest && seat.inFlight != 0L && SystemClock.elapsedRealtime() - seat.inFlightSince < STALE_MS) return false
                val payload = Payload.fromBytes(bytes)
                if (latest) {
                    seat.inFlight = payload.id
                    seat.inFlightSince = SystemClock.elapsedRealtime()
                }
                nearby.sendPayload(to, payload)
                return true
            }
        }
    }

    /** A joining phone's sends to the host. */
    val toHost = object : Link {
        override fun send(bytes: ByteArray, latest: Boolean): Boolean {
            synchronized(hostLock) {
                hostPipe?.let { return it.send(bytes, latest) }
                val to = hostEndpoint ?: return false
                if (latest && hostInFlight != 0L && SystemClock.elapsedRealtime() - hostInFlightSince < STALE_MS) return false
                val payload = Payload.fromBytes(bytes)
                if (latest) {
                    hostInFlight = payload.id
                    hostInFlightSince = SystemClock.elapsedRealtime()
                }
                nearby.sendPayload(to, payload)
                return true
            }
        }
    }

    /** With [saved] set, hosts that run again instead of a new one. */
    fun host(saved: Checkpoint? = null) {
        reset()
        resuming = saved
        hosting = true
        code = newCode()
        publishHosting()
        broadcastRoster()
        advertise()
        updateTap()
    }

    fun join() {
        reset()
        stateFlow.value = LobbyState.Searching(emptyList())
        discover()
    }

    /** Starts looking if a tap asked to join before this phone was ready to search. */
    fun ensureLooking() {
        if (!needsDiscovery) return
        needsDiscovery = false
        discover()
    }

    fun connect(target: FoundGame) {
        code = target.code
        hostName = target.name
        wantCode = null
        stateFlow.value = LobbyState.Connecting(target.name)
        nearby.requestConnection("$myName|join|$myId", target.endpointId, lifecycle)
            .addOnFailureListener { e ->
                if (statusOf(e) == ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) return@addOnFailureListener
                stateFlow.value = LobbyState.Searching(found.values.toList(), "Could not connect to ${target.name}. Try again.")
            }
    }

    /** Host only: starts the run on every phone. */
    fun start(difficulty: Difficulty) {
        if (!hosting || playing) return
        resuming?.let {
            startSaved(it)
            return
        }
        // Seats are packed so players are numbered 1, 2, 3... with no gaps.
        val taken = seats.filterNotNull().filter { it.connected }
        if (taken.isEmpty()) return
        seats.fill(null)
        taken.forEachIndexed { k, seat -> seats[k + 1] = seat }
        val players = taken.size + 1
        stopLooking()
        playing = true
        updateTap()
        val names = listOf(myName) + taken.map { it.name }
        seatNames = Array(MAX_PLAYERS) { names.getOrElse(it) { "" } }
        seatIds = LongArray(MAX_PLAYERS) { if (it == 0) myId else seats[it]?.id ?: 0L }
        broadcastPlayers(names)
        game.names = names
        game.looks = looksByPlayer(players)
        val duel = if (duelOn) duelSetup().also { d ->
            myLoadout.copyInto(d.loadouts[0])
            for (k in 1 until players) seats[k]?.loadout?.copyInto(d.loadouts[k])
        } else null
        stateFlow.value = LobbyState.Playing(host = true)
        game.startCoopHost(toPlayers, difficulty, players, duel)
        for (k in 1 until players) offerDirect(k)
    }

    /** Carries on the saved run with whoever came back. Seats nobody filled stay empty. */
    private fun startSaved(cp: Checkpoint) {
        val seated = BooleanArray(cp.players) { it == 0 || seats[it]?.connected == true }
        if (seated.count { it } < 2) return
        stopLooking()
        playing = true
        resuming = null
        updateTap()
        val names = List(cp.players) { k -> if (k == 0) myName else seats[k]?.takeIf { seated[k] }?.name ?: cp.names[k] }
        seatNames = Array(MAX_PLAYERS) { names.getOrElse(it) { "" } }
        seatIds = LongArray(MAX_PLAYERS) { k ->
            when {
                k == 0 -> myId
                k < cp.players && seated[k] -> seats[k]?.id ?: 0L
                k < cp.players -> cp.ids[k]
                else -> 0L
            }
        }
        broadcastPlayers(names)
        game.names = names
        game.looks = looksByPlayer(cp.players)
        stateFlow.value = LobbyState.Playing(host = true)
        game.continueCoopHost(toPlayers, cp, seated)
        for (k in 1 until cp.players) if (seated[k]) offerDirect(k)
    }

    /** Throws away the saved run. */
    fun discardSave() = save.clear()

    /** Host only, while waiting on a dropped phone: play on without it. */
    fun continueWithout() {
        for (seat in waiting.keys.toList()) giveUpOn(seat)
    }

    /**
     * Leaving on purpose: tells everyone, then drops everything. A host who
     * [abandons][abandon] a run also throws away its save.
     */
    fun leave(abandon: Boolean = false) {
        if (abandon && hosting && playing) save.clear()
        closePipes()
        val bye = Wire.bye()
        val ends = ArrayList<String>()
        hostEndpoint?.let { ends += it }
        for (s in seats) s?.endpoint?.let { ends += it }
        for (to in ends) nearby.sendPayload(to, Payload.fromBytes(bye))
        // Give the goodbye a moment to go out before the links close.
        main.postDelayed({ ends.forEach { nearby.disconnectFromEndpoint(it) } }, 300)
        hostEndpoint = null
        seats.fill(null)
        reset()
        stateFlow.value = LobbyState.Idle
    }

    /** Back to the start after an ended session has been read. */
    fun dismiss() {
        reset()
        stateFlow.value = LobbyState.Idle
    }

    private fun reset() {
        myStatus = LobbyStatus.NOT_READY
        closePipes()
        resuming = null
        stopLooking()
        hostEndpoint?.let { nearby.disconnectFromEndpoint(it) }
        for (s in seats) s?.endpoint?.let { nearby.disconnectFromEndpoint(it) }
        seats.fill(null)
        hostEndpoint = null
        hostInFlight = 0L
        found.clear()
        hosting = false
        playing = false
        reconnecting = false
        wantCode = null
        needsDiscovery = false
        for (r in waiting.values) main.removeCallbacks(r)
        waiting.clear()
        main.removeCallbacks(hostGone)
        updateTap()
    }

    private fun stopLooking() {
        nearby.stopAdvertising()
        nearby.stopDiscovery()
    }

    private fun advertise() {
        val options = AdvertisingOptions.Builder().setStrategy(STRATEGY).build()
        nearby.startAdvertising("$myName|$code", SERVICE_ID, lifecycle, options)
            .addOnFailureListener { e ->
                if (statusOf(e) == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) return@addOnFailureListener
                if (!playing) publishHosting(problem = describe(e))
            }
    }

    private fun discover() {
        val options = DiscoveryOptions.Builder().setStrategy(STRATEGY).build()
        nearby.startDiscovery(SERVICE_ID, discovery, options)
            .addOnFailureListener { e ->
                if (statusOf(e) == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) return@addOnFailureListener
                if (!reconnecting) stateFlow.value = LobbyState.Searching(found.values.toList(), describe(e))
            }
    }

    private fun publishHosting(problem: String? = null, tapped: String? = null) {
        val names = seats.filterNotNull().filter { it.connected }.map { it.name }
        val resume = resuming?.let { cp ->
            Resume(
                cp.nextStage,
                cp.difficulty,
                names = (1 until cp.players).map { k -> seats[k]?.takeIf { it.connected }?.name ?: cp.names[k] },
                filled = (1 until cp.players).map { k -> seats[k]?.connected == true },
            )
        }
        stateFlow.value = LobbyState.Hosting(code, names, problem, tapped, resume)
    }

    /** Everyone in the lobby, host first, then seats in order: to every phone, and to this phone's own screen. */
    private fun broadcastRoster() {
        val order = ArrayList<Int>()
        order += 0
        for (k in 1 until MAX_PLAYERS) if (seats[k]?.connected == true) order += k
        send(order.map { if (it == 0) myName else seats[it]!!.name }, order)
    }

    /** At the start of a run: [names] by player number, every seat in its place. */
    private fun broadcastPlayers(names: List<String>) = send(names, names.indices.toList())

    private fun send(names: List<String>, order: List<Int>) {
        val looks = IntArray(order.size) { lookOf(order[it]) }
        val statuses = IntArray(order.size) { i -> if (order[i] == 0) LobbyStatus.READY else seats[order[i]]?.status ?: LobbyStatus.NOT_READY }
        for ((i, k) in order.withIndex()) {
            if (k == 0) continue
            val to = seats[k]?.takeIf { it.connected }?.endpoint ?: continue
            val bytes = Wire.roster(Wire.Roster(names, looks, statuses, i, duelOn, duelRounds, duelHealth, duelBudget))
            nearby.sendPayload(to, Payload.fromBytes(bytes))
        }
        if (hosting) {
            partyFlow.value = Party(
                members = names.indices.map { Member(names[it], looks[it], statuses[it]) },
                me = 0,
                duel = duelOn,
                rounds = duelRounds,
                health = duelHealth,
                budget = duelBudget,
                myLook = myLook,
                myStatus = myStatus,
                myLoadout = myLoadout.toList(),
            )
        }
    }

    private fun lookOf(player: Int) = if (player == 0) myLook else seats.getOrNull(player)?.look ?: Looks.starting(player)

    private fun looksByPlayer(players: Int) = IntArray(MAX_PLAYERS) { if (it < players) lookOf(it) else Looks.starting(it) }

    private fun duelSetup() = DuelSetup(DuelSetup.TARGETS[duelRounds], DuelSetup.HEALTH[duelHealth], DuelSetup.BUDGETS[duelBudget])

    // Lobby choices, from this phone's screen.

    /** Takes [look] for this phone's player, or the nearest one nobody else has. */
    fun setLook(look: Int) {
        val taken = if (hosting) (1 until MAX_PLAYERS).mapNotNull { k -> seats[k]?.takeIf { it.connected }?.look } else partyFlow.value.takenByOthers
        myLook = Looks.free(look, taken)
        prefs.edit().putInt(KEY_LOOK, myLook).apply()
        shareChoices()
    }

    fun setStatus(status: Int) {
        if (myStatus == status) return
        myStatus = status
        shareChoices()
    }

    /** Sets one upgrade of this phone's duel loadout, kept within the budget. */
    fun setLoadout(upgrade: Int, level: Int) {
        if (!Loadout.allowed(upgrade)) return
        val budget = DuelSetup.BUDGETS[if (hosting) duelBudget else partyFlow.value.budget]
        val before = myLoadout[upgrade]
        myLoadout[upgrade] = level.coerceIn(0, Upgrades.of(upgrade).maxLevel)
        if (Loadout.left(myLoadout, budget) < 0) myLoadout[upgrade] = before
        prefs.edit().putString(KEY_LOADOUT, myLoadout.joinToString(",")).apply()
        shareChoices()
    }

    /** Host only: the duel switch and its rules, as indexes into the [DuelSetup] tables. */
    fun setDuel(on: Boolean, rounds: Int, health: Int, budget: Int) {
        if (!hosting || playing) return
        duelOn = on
        duelRounds = rounds.coerceIn(0, DuelSetup.TARGETS.size - 1)
        duelHealth = health.coerceIn(0, DuelSetup.HEALTH.size - 1)
        duelBudget = budget.coerceIn(0, DuelSetup.BUDGETS.size - 1)
        Loadout.clamp(myLoadout, DuelSetup.BUDGETS[duelBudget])
        for (s in seats) s?.let { Loadout.clamp(it.loadout, DuelSetup.BUDGETS[duelBudget]) }
        broadcastRoster()
    }

    /** Host: everyone sees the change. Joining phone: tells the host, and shows it here at once. */
    private fun shareChoices() {
        if (playing) return
        if (hosting) {
            broadcastRoster()
            return
        }
        val now = partyFlow.value
        val members = now.members.mapIndexed { k, m -> if (k == now.me) m.copy(look = myLook, status = myStatus) else m }
        partyFlow.value = now.copy(members = members, myLook = myLook, myStatus = myStatus, myLoadout = myLoadout.toList())
        val to = hostEndpoint ?: return
        nearby.sendPayload(to, Payload.fromBytes(Wire.profile(myLook, myStatus, myLoadout)))
    }

    /** Host: a joining phone's choices. Its look is kept only if nobody else has it. */
    private fun profileFrom(seatNo: Int, p: Wire.Profile) {
        val seat = seats.getOrNull(seatNo) ?: return
        if (playing) return
        val taken = (0 until MAX_PLAYERS).filter { it != seatNo && (it == 0 || seats[it]?.connected == true) }.map { lookOf(it) }
        seat.look = Looks.free(p.look, taken)
        seat.status = p.status.coerceIn(LobbyStatus.NOT_READY, LobbyStatus.READY)
        p.loadout.copyInto(seat.loadout)
        Loadout.clamp(seat.loadout, DuelSetup.BUDGETS[duelBudget])
        broadcastRoster()
    }

    /** Joining side: the host's roster, with this phone's look as the host settled it. */
    private fun rosterIn(r: Wire.Roster) {
        lastRoster = r.names
        lastLooks = r.looks
        if (playing) return
        val mine = r.looks.getOrNull(r.you)
        if (mine != null && mine != myLook) {
            myLook = mine
            prefs.edit().putInt(KEY_LOOK, myLook).apply()
        }
        val budget = r.budget.coerceIn(0, DuelSetup.BUDGETS.size - 1)
        val before = myLoadout.copyOf()
        Loadout.clamp(myLoadout, DuelSetup.BUDGETS[budget])
        partyFlow.value = Party(
            members = r.names.indices.map { Member(r.names[it], r.looks[it], r.statuses[it]) },
            me = r.you,
            duel = r.duel,
            rounds = r.rounds.coerceIn(0, DuelSetup.TARGETS.size - 1),
            health = r.health.coerceIn(0, DuelSetup.HEALTH.size - 1),
            budget = budget,
            myLook = myLook,
            myStatus = myStatus,
            myLoadout = myLoadout.toList(),
        )
        if (!before.contentEquals(myLoadout)) shareChoices()
    }

    private fun seatOf(endpointId: String): Int {
        for (k in 1 until MAX_PLAYERS) if (seats[k]?.endpoint == endpointId) return k
        return -1
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val name = info.endpointName.substringBefore('|')
            val theirCode = info.endpointName.substringAfter('|', "")
            if (reconnecting) {
                if (theirCode == code) nearby.requestConnection("$myName|back|$mySeat", endpointId, lifecycle)
                return
            }
            val game = FoundGame(endpointId, name, theirCode)
            found[endpointId] = game
            if (wantCode != null && theirCode == wantCode) {
                connect(game)
                return
            }
            val now = stateFlow.value
            if (now is LobbyState.Searching) stateFlow.value = now.copy(games = found.values.toList())
        }

        override fun onEndpointLost(endpointId: String) {
            found.remove(endpointId)
            val now = stateFlow.value
            if (now is LobbyState.Searching) stateFlow.value = now.copy(games = found.values.toList())
        }
    }

    // Seats being filled, by endpoint, between the knock and the connection result.
    private val arriving = HashMap<String, Int>()

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (!hosting) {
                // A joining phone only ever accepts the host it asked for.
                nearby.acceptConnection(endpointId, payloads)
                return
            }
            val parts = info.endpointName.split('|')
            val name = parts.getOrElse(0) { "Player" }
            val id = if (parts.getOrNull(1) == "join") parts.getOrNull(2)?.toLongOrNull() ?: 0L else 0L
            val saved = resuming
            val free = { k: Int -> seats[k] == null && k !in arriving.values }
            val seat = if (parts.getOrNull(1) == "back") {
                // A phone that dropped out mid-game, coming back to its own seat.
                val s = parts.getOrNull(2)?.toIntOrNull() ?: -1
                if (playing && s in waiting.keys) s else -1
            } else if (playing) {
                -1
            } else if (saved != null) {
                // A saved run: each phone gets its own seat back; another phone may take a seat nobody came back to.
                (1 until saved.players).firstOrNull { free(it) && id != 0L && saved.ids[it] == id }
                    ?: (1 until saved.players).firstOrNull { k -> free(k) && !comingBack(saved, k) }
                    ?: -1
            } else {
                (1 until MAX_PLAYERS).firstOrNull(free) ?: -1
            }
            if (seat < 0) {
                nearby.rejectConnection(endpointId)
                return
            }
            arriving[endpointId] = seat
            if (seats[seat] == null) seats[seat] = Seat(null, name, id).apply {
                connected = false
                val taken = (0 until MAX_PLAYERS).filter { it == 0 || seats[it]?.connected == true }.map { lookOf(it) }
                look = Looks.free(Looks.starting(seat), taken)
            }
            nearby.acceptConnection(endpointId, payloads)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val ok = result.status.statusCode == ConnectionsStatusCodes.STATUS_OK
            if (hosting) {
                val seat = arriving.remove(endpointId) ?: return
                val s = seats[seat] ?: return
                if (!ok) {
                    if (!playing) seats[seat] = null
                    return
                }
                s.endpoint = endpointId
                s.connected = true
                s.inFlight = 0L
                updateTap()
                if (playing) {
                    waiting.remove(seat)?.let { main.removeCallbacks(it) }
                    game.linkRestored(seat)
                    s.tries = 0
                    offerDirect(seat)
                    if (waiting.isEmpty()) {
                        stopLooking()
                        stateFlow.value = LobbyState.Playing(host = true)
                    } else {
                        publishWaiting()
                    }
                } else {
                    publishHosting()
                    broadcastRoster()
                }
                return
            }

            if (!ok) {
                if (reconnecting) return
                stateFlow.value = LobbyState.Searching(found.values.toList(), "That did not connect. Try again.")
                return
            }
            hostEndpoint = endpointId
            hostInFlight = 0L
            stopLooking()
            updateTap()
            if (reconnecting) {
                reconnecting = false
                main.removeCallbacks(hostGone)
                game.linkRestored(0)
                stateFlow.value = LobbyState.Playing(host = false)
            } else {
                stateFlow.value = LobbyState.Joined(hostName, code, listOf(hostName, myName))
                myStatus = LobbyStatus.NOT_READY
                shareChoices()
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (hosting) {
                val seat = seatOf(endpointId)
                if (seat < 0) return
                val s = seats[seat] ?: return
                closePipe(seat)
                s.connected = false
                s.endpoint = null
                updateTap()
                if (playing) {
                    // Hold the game for a while in case the phone comes back.
                    val giveUp = Runnable { giveUpOn(seat) }
                    waiting[seat] = giveUp
                    main.postDelayed(giveUp, RECONNECT_MS)
                    game.linkLost(seat)
                    publishWaiting()
                    advertise()
                } else {
                    seats[seat] = null
                    publishHosting()
                    broadcastRoster()
                }
                return
            }
            if (endpointId != hostEndpoint) return
            closeHostPipes()
            hostEndpoint = null
            updateTap()
            if (playing) {
                reconnecting = true
                stateFlow.value = LobbyState.Reconnecting(listOf(hostName), host = false)
                game.linkLost(0)
                discover()
                main.postDelayed(hostGone, RECONNECT_MS)
            } else {
                end("$hostName closed the game.")
            }
        }

        override fun onBandwidthChanged(endpointId: String, info: BandwidthInfo) {
            Log.d(TAG, "link quality ${info.quality}")
            val quality = when (info.quality) {
                BandwidthInfo.Quality.HIGH -> 3
                BandwidthInfo.Quality.MEDIUM -> 2
                BandwidthInfo.Quality.LOW -> 1
                else -> 0
            }
            game.setLinkQuality(if (hosting) seatOf(endpointId) else 0, quality)
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val bytes = payload.asBytes() ?: return
            when (Wire.typeOf(bytes)) {
                Wire.ROSTER -> {
                    val roster = Wire.readRoster(bytes)
                    rosterIn(roster)
                    val now = stateFlow.value
                    if (now is LobbyState.Joined) stateFlow.value = now.copy(players = roster.names)
                }
                Wire.PROFILE -> if (hosting) profileFrom(seatOf(endpointId), Wire.readProfile(bytes, Upgrades.count))
                Wire.START -> {
                    if (playing) {
                        // Play Again on the host: same game, new run.
                        game.deliver(0, bytes)
                        return
                    }
                    val start = Wire.readStart(bytes)
                    mySeat = start.you
                    playing = true
                    game.names = lastRoster
                    game.looks = IntArray(MAX_PLAYERS) { lastLooks.getOrElse(it) { Looks.starting(it) } }
                    stateFlow.value = LobbyState.Playing(host = false)
                    game.startCoopClient(toHost, start.you, start.players)
                    savedOffer?.let {
                        savedOffer = null
                        dial(it)
                    }
                }
                Wire.SAVED -> if (!hosting) {
                    end("$hostName saved the game. It carries on at stage ${Wire.readSaved(bytes)} when they host it again and you join.", SAVED_TITLE)
                }
                Wire.DIRECT_OFFER -> {
                    if (hosting || !directAllowed) return
                    val offer = Wire.readDirectOffer(bytes)
                    // The offer can overtake the start; then it waits for it.
                    if (playing) dial(offer) else savedOffer = offer
                }
                Wire.DIRECT_ON -> {
                    val token = Wire.readDirectOn(bytes)
                    if (hosting) {
                        val s = seats.getOrNull(seatOf(endpointId)) ?: return
                        // The joining phone's last message through Nearby: let its pipe messages through now.
                        if (token == s.token) s.pipe?.open()
                    } else {
                        hostSwitched(token)
                    }
                }
                Wire.BYE -> {
                    if (hosting) {
                        val seat = seatOf(endpointId)
                        if (seat < 0) return
                        if (playing) {
                            giveUpOn(seat)
                        } else {
                            seats[seat] = null
                            publishHosting()
                            broadcastRoster()
                        }
                    } else {
                        end("$hostName left the game.")
                    }
                }
                Wire.DIRECT_ASK -> if (hosting && playing) {
                    val seat = seatOf(endpointId)
                    if (seat < 0) return
                    if (Wire.readDirectAsk(bytes)) offerDirect(seat) else offerGroup(seat)
                }
                Wire.GROUP -> if (!hosting && playing && directAllowed) joinGroup(Wire.readGroup(bytes))
                Wire.VERSION_MISMATCH -> end("These phones have different versions of Tessel. Install the same one on all of them.")
                -1, Wire.HELLO -> Unit
                else -> game.deliver(if (hosting) seatOf(endpointId) else 0, bytes)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            if (update.status == PayloadTransferUpdate.Status.IN_PROGRESS) return
            if (update.payloadId == hostInFlight) hostInFlight = 0L
            for (s in seats) if (s != null && s.inFlight == update.payloadId) s.inFlight = 0L
        }
    }

    /** Host: a dropped phone did not come back in time, or left. Its player is gone for this run. */
    private fun giveUpOn(seat: Int) {
        closePipe(seat)
        waiting.remove(seat)?.let { main.removeCallbacks(it) }
        seats[seat]?.endpoint?.let { nearby.disconnectFromEndpoint(it) }
        seats[seat] = null
        game.dropPlayer(seat)
        if (seats.none { it != null }) {
            end("Everyone else left.")
            return
        }
        if (waiting.isEmpty()) {
            stopLooking()
            stateFlow.value = LobbyState.Playing(host = true)
        } else {
            publishWaiting()
        }
    }

    private fun publishWaiting() {
        stateFlow.value = LobbyState.Reconnecting(waiting.keys.sorted().mapNotNull { seats[it]?.name }, host = true)
    }

    private val hostGone = Runnable { end("Lost the connection to $hostName.") }

    private fun end(message: String, title: String = "Game over") {
        reset()
        stateFlow.value = LobbyState.Ended(message, title)
        game.partnerGone()
    }

    /**
     * Host: a seat in a saved run is kept for its own phone while that phone
     * might still turn up, as long as there is another empty seat for a
     * newcomer. Only the last free seats go to other phones.
     */
    private fun comingBack(cp: Checkpoint, k: Int): Boolean {
        if (cp.ids[k] == 0L) return false
        val open = (1 until cp.players).count { seats[it] == null && it !in arriving.values }
        val awaited = (1 until cp.players).count { j -> seats[j] == null && j !in arriving.values && cp.ids[j] != 0L }
        return open > 0 && awaited < open
    }

    /** Host: the run is saved, to carry on at [stage]. Tells everyone, then ends the session; the game screen is already home. */
    private fun savedForLater(stage: Int) {
        val note = Wire.saved(stage)
        val ends = seats.mapNotNull { it?.endpoint }
        closePipes()
        for (to in ends) nearby.sendPayload(to, Payload.fromBytes(note))
        // Give the message a moment to go out before the links close.
        main.postDelayed({ ends.forEach { nearby.disconnectFromEndpoint(it) } }, 300)
        seats.fill(null)
        reset()
        stateFlow.value = LobbyState.Ended(
            "The game is saved and carries on at stage $stage. To play on, open Play Together and tap Continue. The others join the usual way.",
            SAVED_TITLE,
        )
    }

    // Direct link, host side.

    /** Tells the phone in [seatNo] how to reach this one directly, if this phone is on a local network. */
    private fun offerDirect(seatNo: Int) {
        if (!directAllowed || !hosting || !playing) return
        val seat = seats.getOrNull(seatNo) ?: return
        if (!seat.connected || seat.endpoint == null || seat.pipe != null) return
        val token = random.nextLong().let { if (it == 0L) 1L else it }
        seat.token = token
        seat.tries++
        io.execute {
            val l = listener ?: try {
                Direct.Listener { s, t, socket -> main.post { attach(s, t, socket) } }.also {
                    it.start()
                    listener = it
                }
            } catch (e: IOException) {
                Log.d(TAG, "direct: cannot listen: ${e.message}")
                return@execute
            }
            val addresses = localAddresses().map { it.address }
            if (addresses.isEmpty()) {
                Log.d(TAG, "direct: not on a local network")
                main.post { offerGroup(seatNo) }
                return@execute
            }
            val offer = Wire.directOffer(token, l.port, addresses)
            main.post {
                val s = seats.getOrNull(seatNo) ?: return@post
                if (s.token != token || !playing) return@post
                s.endpoint?.let { nearby.sendPayload(it, Payload.fromBytes(offer)) }
                Log.d(TAG, "direct: offered seat $seatNo ${addresses.joinToString { it.hostAddress ?: "" }} port ${l.port}")
            }
        }
    }

    /** A joining phone connected and said hello. If its token is right, this host switches to the pipe. */
    private fun attach(seatNo: Int, token: Long, socket: Socket) {
        val seat = seats.getOrNull(seatNo)
        val to = seat?.endpoint
        if (seat == null || to == null || !seat.connected || !playing || token == 0L || token != seat.token || seat.pipe != null) {
            io.execute { runCatching { socket.close() } }
            return
        }
        lateinit var pipe: Pipe
        pipe = Pipe(socket, { bytes -> fromPipe(seatNo, bytes) }, { main.post { pipeClosed(seatNo, pipe) } })
        pipe.start()
        synchronized(seat) {
            // The last message through Nearby; everything after this goes through the pipe.
            nearby.sendPayload(to, Payload.fromBytes(Wire.directOn(token)))
            seat.pipe = pipe
        }
        game.setDirect(seatNo, true)
        Log.d(TAG, "direct: seat $seatNo on")
    }

    /** Only game messages travel through a pipe, so they all go straight to the game thread. */
    private fun fromPipe(seatNo: Int, bytes: ByteArray) {
        if (Wire.typeOf(bytes) >= 0) game.deliver(seatNo, bytes)
    }

    private fun pipeClosed(seatNo: Int, pipe: Pipe) {
        val seat = seats.getOrNull(seatNo) ?: return
        synchronized(seat) {
            if (seat.pipe !== pipe) return
            seat.pipe = null
        }
        game.setDirect(seatNo, false)
        Log.d(TAG, "direct: seat $seatNo off, back on Nearby")
        if (seat.tries < DIRECT_TRIES) main.postDelayed({ offerDirect(seatNo) }, DIRECT_RETRY_MS)
    }

    private fun closePipe(seatNo: Int) {
        val seat = seats.getOrNull(seatNo) ?: return
        val pipe = synchronized(seat) { seat.pipe.also { seat.pipe = null } }
        game.setDirect(seatNo, false)
        if (pipe != null) io.execute { pipe.close() }
    }

    // Phone-to-phone group, host side.

    /** The phone in [seatNo] shares no network with this one: make a group (once) and send it the details. */
    private fun offerGroup(seatNo: Int) {
        if (!directAllowed || !hosting || !playing || !group.supported) return
        val seat = seats.getOrNull(seatNo) ?: return
        if (!seat.connected || seat.pipe != null || seat.grouped) return
        seat.grouped = true
        groupDetails?.let { return sendGroup(seatNo, it) }
        groupWaiting += seatNo
        if (groupStarting) return
        groupStarting = true
        group.host(
            onReady = { name, passphrase ->
                groupStarting = false
                val details = Wire.Group(name, passphrase)
                groupDetails = details
                for (k in groupWaiting) sendGroup(k, details)
                groupWaiting.clear()
            },
            onFail = { why ->
                groupStarting = false
                groupWaiting.clear()
                Log.d(TAG, "group: $why")
            },
        )
    }

    private fun sendGroup(seatNo: Int, details: Wire.Group) {
        if (!playing) return
        val to = seats.getOrNull(seatNo)?.endpoint ?: return
        nearby.sendPayload(to, Payload.fromBytes(Wire.group(details.name, details.passphrase)))
        Log.d(TAG, "group: sent to seat $seatNo")
    }

    // Phone-to-phone group, joining side.

    /** No shared network with the host: ask it for its group, once a game. */
    private fun askForGroup() {
        val to = hostEndpoint ?: return
        if (hosting || !playing || groupAsked || !group.supported) return
        groupAsked = true
        nearby.sendPayload(to, Payload.fromBytes(Wire.directAsk(joined = false)))
    }

    private fun joinGroup(details: Wire.Group) {
        group.join(
            details.name,
            details.passphrase,
            onJoined = {
                val to = hostEndpoint
                if (to != null && playing) nearby.sendPayload(to, Payload.fromBytes(Wire.directAsk(joined = true)))
            },
            onFail = { why -> Log.d(TAG, "group: $why") },
        )
    }

    // Direct link, joining side.

    /** Tries the host's addresses that share a network with this phone. Off the main thread. */
    private fun dial(offer: Wire.Offer) {
        val seat = mySeat
        io.execute {
            val targets = Direct.reachable(offer.addresses, localAddresses())
            if (targets.isEmpty()) {
                Log.d(TAG, "direct: no shared network with the host")
                main.post { askForGroup() }
                return@execute
            }
            val socket = Direct.dial(targets, offer.port, offer.token, seat, ::socketFor)
            if (socket == null) {
                Log.d(TAG, "direct: the host did not answer")
                // Some hotspots keep their guests apart; the phones' own group gets round that.
                main.post { askForGroup() }
                return@execute
            }
            main.post { attachHost(offer.token, socket) }
        }
    }

    private fun attachHost(token: Long, socket: Socket) {
        if (hosting || !playing || hostEndpoint == null) {
            io.execute { runCatching { socket.close() } }
            return
        }
        lateinit var pipe: Pipe
        pipe = Pipe(socket, { bytes -> fromPipe(0, bytes) }, { main.post { hostPipeClosed(pipe) } })
        pipe.start()
        pendingPipe?.let { old -> io.execute { old.close() } }
        pendingPipe = pipe
        pendingToken = token
        // The host's switch can come through Nearby before this phone has finished connecting.
        if (earlyOn == token) {
            earlyOn = 0L
            hostSwitched(token)
            return
        }
        // The host has switched already, and its word through Nearby can get stuck while the
        // phones' Wi-Fi changes. Waiting on it for good would freeze the game, so stop waiting.
        main.postDelayed({
            if (pendingPipe === pipe && !pipe.isClosed) {
                Log.d(TAG, "direct: no word from the host through Nearby, switching anyway")
                hostSwitched(token)
            }
        }, Pipe.HOLD_MS)
    }

    /** The host's last message through Nearby. Take its pipe messages from here on, and switch this side too. */
    private fun hostSwitched(token: Long) {
        val pipe = pendingPipe
        if (pipe == null || token != pendingToken) {
            earlyOn = token
            return
        }
        pendingPipe = null
        pipe.open()
        val to = hostEndpoint
        synchronized(hostLock) {
            if (to != null) nearby.sendPayload(to, Payload.fromBytes(Wire.directOn(token)))
            hostPipe = pipe
        }
        game.setDirect(0, true)
        Log.d(TAG, "direct: on")
    }

    private fun hostPipeClosed(pipe: Pipe) {
        if (pendingPipe === pipe) pendingPipe = null
        synchronized(hostLock) {
            if (hostPipe !== pipe) return
            hostPipe = null
        }
        game.setDirect(0, false)
        Log.d(TAG, "direct: off, back on Nearby")
    }

    private fun closeHostPipes() {
        val active = synchronized(hostLock) { hostPipe.also { hostPipe = null } }
        val pending = pendingPipe
        pendingPipe = null
        earlyOn = 0L
        game.setDirect(0, false)
        io.execute {
            active?.close()
            pending?.close()
        }
    }

    private fun closePipes() {
        for (k in 1 until MAX_PLAYERS) closePipe(k)
        closeHostPipes()
        savedOffer = null
        group.close()
        groupDetails = null
        groupStarting = false
        groupWaiting.clear()
        groupAsked = false
        for (s in seats) s?.grouped = false
        io.execute {
            listener?.close()
            listener = null
        }
    }

    /** This phone's addresses on local networks: from the interfaces, and from Android's own list. */
    @Suppress("DEPRECATION")
    private fun localAddresses(): List<LocalAddress> {
        val out = ArrayList(Direct.localAddresses())
        val cm = activity.getSystemService(ConnectivityManager::class.java) ?: return out
        try {
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n)
                if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val lp = cm.getLinkProperties(n) ?: continue
                for (la in lp.linkAddresses) {
                    val ip = la.address as? Inet4Address ?: continue
                    if (!Direct.isLocal(ip) || out.any { it.address == ip }) continue
                    out += LocalAddress(ip, la.prefixLength)
                }
            }
        } catch (_: SecurityException) {
        }
        return out
    }

    /** A socket tied to the network the host is on, so Android does not send it out over mobile data. */
    @Suppress("DEPRECATION")
    private fun socketFor(target: Inet4Address): Socket {
        val socket = Socket()
        val cm = activity.getSystemService(ConnectivityManager::class.java) ?: return socket
        try {
            for (n in cm.allNetworks) {
                val lp = cm.getLinkProperties(n) ?: continue
                val shared = lp.linkAddresses.any { la ->
                    val a = la.address
                    a is Inet4Address && Direct.sameSubnet(a, target, la.prefixLength)
                }
                if (shared) {
                    n.bindSocket(socket)
                    break
                }
            }
        } catch (_: SecurityException) {
        } catch (_: IOException) {
        }
        return socket
    }

    // NFC. The host reads; everyone else can be read while they are not busy in a run.

    private fun updateTap() {
        val linked = hostEndpoint != null || seats.any { it?.connected == true }
        wifiLock?.let { if (linked && resumed) it.acquire() else if (it.isHeld) it.release() }

        val canRead = resumed && hosting && !playing
        tap.set(canRead, code, myName)
        val canAnswer = resumed && !hosting && !playing && hostEndpoint == null
        TapInbox.listener = if (canAnswer) { c, h -> onInvite(c, h) } else null
    }

    private fun onTap(result: TapResult) {
        if (!hosting || playing) return
        when (result) {
            is TapResult.Invited -> publishHosting(tapped = result.name)
            TapResult.Busy -> publishHosting(problem = "That phone needs Tessel open on its home or Play Together screen.")
        }
    }

    private fun onInvite(theirCode: String, host: String): Boolean {
        if (game.mode.value != Mode.HOME || theirCode.isEmpty()) return false
        // Already listed on the Join screen? Go straight there.
        val known = found.values.firstOrNull { it.code == theirCode }
        reset()
        hostName = host
        if (known != null) {
            connect(known)
            return true
        }
        wantCode = theirCode
        stateFlow.value = LobbyState.Searching(emptyList(), invite = host.ifEmpty { theirCode })
        if (readyToSearch()) {
            discover()
        } else {
            // The lobby screen starts the search once permissions and radios are in order.
            needsDiscovery = true
        }
        return true
    }

    private fun readyToSearch() = Readiness.missingPermissions(activity).isEmpty() &&
        Readiness.bluetoothOn(activity) && Readiness.wifiOn(activity) && Readiness.locationOk(activity)

    private fun statusOf(e: Exception) = (e as? ApiException)?.statusCode ?: -1

    private fun describe(e: Exception): String {
        val status = statusOf(e)
        return when {
            status == ConnectionsStatusCodes.STATUS_BLUETOOTH_ERROR -> "Bluetooth is not working. Turn it off and on again."
            status in 8030..8049 -> "Tessel needs permission to find nearby devices."
            else -> "Could not start (error $status). Check that Bluetooth and Wi-Fi are on."
        }
    }

    private fun newCode(): String = String(CharArray(4) { CODE_LETTERS.random() })

    private fun deviceName(): String {
        val named = if (Build.VERSION.SDK_INT >= 25) Settings.Global.getString(activity.contentResolver, Settings.Global.DEVICE_NAME) else null
        return (named ?: Build.MODEL ?: "Player").replace("|", " ").take(24)
    }

    private companion object {
        const val TAG = "Tessel"
        const val KEY_ID = "player_id"
        const val SAVED_TITLE = "Saved for later"

        /** Fixed rather than the package name: debug builds carry a suffix and must still find release builds. */
        const val SERVICE_ID = "dev.david.tessel.coop"

        /**
         * One host, up to seven others: a star. The host keeps a link to each
         * phone; the others never talk to each other.
         */
        val STRATEGY: Strategy = Strategy.P2P_STAR

        /** No letters that read as digits (O, I, L) and no digits that read as letters (0, 1). */
        const val CODE_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        /**
         * A latest-only message waits for the one before it to finish sending.
         * This is only a safety net for a transfer report that never comes;
         * any shorter and a slow link piles up a queue of stale snapshots,
         * which is exactly what makes a joining phone lag behind.
         */
        const val STALE_MS = 1000L
        const val RECONNECT_MS = 20_000L

        /** A broken direct link is offered again after this long, a few times per connection. */
        const val DIRECT_RETRY_MS = 3000L
        const val KEY_LOOK = "look"
        const val KEY_LOADOUT = "duel_loadout"
        const val DIRECT_TRIES = 4
    }
}

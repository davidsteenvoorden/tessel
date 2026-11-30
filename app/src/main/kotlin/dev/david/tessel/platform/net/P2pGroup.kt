package dev.david.tessel.platform.net

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.david.tessel.core.net.Direct
import java.net.Inet4Address
import java.security.SecureRandom

/**
 * A Wi-Fi Direct group, for phones that share no Wi-Fi network. The host makes
 * one with a name and passphrase it picks, sends them through Nearby, and the
 * other phone joins with them, so nobody sees an invite dialog. Then the usual
 * direct link runs over it. Needs Android 10 or later on both phones.
 * Everything here runs on the main thread.
 */
class P2pGroup(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(WifiP2pManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    private var channel: WifiP2pManager.Channel? = null

    /** This phone made or joined a group that it should take down again. */
    private var mine = false

    /** Bumped by [close], so callbacks from an older attempt do nothing. */
    private var round = 0

    val supported: Boolean
        get() = Build.VERSION.SDK_INT >= 29 && manager != null &&
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    private fun channel(): WifiP2pManager.Channel? {
        val m = manager ?: return null
        return channel ?: runCatching { m.initialize(app, Looper.getMainLooper(), null) }.getOrNull()?.also { channel = it }
    }

    /** Host: makes a group and hands its name and passphrase to [onReady]. */
    @SuppressLint("MissingPermission", "NewApi")
    fun host(onReady: (name: String, passphrase: String) -> Unit, onFail: (String) -> Unit) {
        val m = manager
        val c = channel()
        if (!supported || m == null || c == null) return onFail("unsupported")
        val name = "DIRECT-" + pick(LETTERS, 2) + SUFFIX
        val passphrase = pick(LETTERS + DIGITS, PASSPHRASE_LENGTH)
        val config = WifiP2pConfig.Builder()
            .setNetworkName(name)
            .setPassphrase(passphrase)
            .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
            .build()
        val r = round
        fun create(tries: Int) {
            try {
                m.createGroup(c, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (r != round) return
                        mine = true
                        Log.d(TAG, "group: made $name")
                        onReady(name, passphrase)
                    }

                    override fun onFailure(reason: Int) {
                        if (r != round) return
                        if (reason == WifiP2pManager.BUSY && tries < BUSY_TRIES) {
                            main.postDelayed({ if (r == round) create(tries + 1) }, BUSY_WAIT_MS)
                        } else {
                            onFail("cannot make a group ($reason)")
                        }
                    }
                })
            } catch (e: SecurityException) {
                onFail("not allowed: ${e.message}")
            }
        }
        // This phone can be in one group at a time, and Nearby may be using one to carry the game
        // already. Taking that down would cut the phones off from each other, so a group this
        // phone leads is shared as it is. Only one of ours left from an earlier game is replaced.
        val clear = object : WifiP2pManager.ActionListener {
            override fun onSuccess() = create(0)
            override fun onFailure(reason: Int) = create(0)
        }
        try {
            m.requestGroupInfo(c) { g ->
                if (r != round) return@requestGroupInfo
                val ownName = g?.networkName
                val ownPass = g?.passphrase
                when {
                    g == null -> create(0)
                    g.isGroupOwner && ownName != null && ownPass != null && !ownName.endsWith(SUFFIX) -> {
                        Log.d(TAG, "group: sharing the one already up")
                        onReady(ownName, ownPass)
                    }
                    g.isGroupOwner && ownName != null && ownName.endsWith(SUFFIX) -> runCatching { m.removeGroup(c, clear) }.onFailure { create(0) }
                    else -> onFail("this phone is in another group")
                }
            }
        } catch (e: SecurityException) {
            onFail("not allowed: ${e.message}")
        }
    }

    /** Joining phone: joins the host's group, and calls [onJoined] once this phone has an address in it. */
    @SuppressLint("MissingPermission", "NewApi")
    fun join(name: String, passphrase: String, onJoined: () -> Unit, onFail: (String) -> Unit) {
        val m = manager
        val c = channel()
        if (!supported || m == null || c == null) return onFail("unsupported")
        val config = runCatching {
            WifiP2pConfig.Builder()
                .setNetworkName(name)
                .setPassphrase(passphrase)
                .build()
        }.getOrElse { return onFail("bad group details") }
        val r = round
        val started = System.nanoTime()
        fun waitForAddress() {
            if (r != round) return
            m.requestConnectionInfo(c) { info ->
                if (r != round) return@requestConnectionInfo
                val owner = info?.groupOwnerAddress as? Inet4Address
                val ready = info != null && info.groupFormed && !info.isGroupOwner && owner != null &&
                    Direct.localAddresses().any { Direct.sameSubnet(it.address, owner, it.prefix) }
                when {
                    ready -> {
                        Log.d(TAG, "group: joined $name")
                        onJoined()
                    }
                    System.nanoTime() - started > JOIN_TIMEOUT_NANOS -> onFail("joining timed out")
                    else -> main.postDelayed(::waitForAddress, POLL_MS)
                }
            }
        }
        fun connect(tries: Int) {
            try {
                m.connect(c, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (r != round) return
                        mine = true
                        main.postDelayed(::waitForAddress, POLL_MS)
                    }

                    override fun onFailure(reason: Int) {
                        if (r != round) return
                        if (reason == WifiP2pManager.BUSY && tries < BUSY_TRIES) {
                            main.postDelayed({ if (r == round) connect(tries + 1) }, BUSY_WAIT_MS)
                        } else {
                            onFail("cannot join ($reason)")
                        }
                    }
                })
            } catch (e: SecurityException) {
                onFail("not allowed: ${e.message}")
            }
        }
        connect(0)
    }

    /** Takes down whatever group this phone made or joined. Safe to call any time. */
    fun close() {
        round++
        main.removeCallbacksAndMessages(null)
        val m = manager
        val c = channel
        if (mine && m != null && c != null) {
            runCatching { m.cancelConnect(c, null) }
            runCatching { m.removeGroup(c, null) }
            Log.d(TAG, "group: closed")
        }
        mine = false
    }

    private fun pick(from: String, n: Int) = buildString { repeat(n) { append(from[random.nextInt(from.length)]) } }

    private companion object {
        const val TAG = "Tessel"
        const val SUFFIX = "-Tessel"
        const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        const val DIGITS = "23456789"
        const val PASSPHRASE_LENGTH = 12
        const val BUSY_TRIES = 3
        const val BUSY_WAIT_MS = 600L
        const val POLL_MS = 400L
        const val JOIN_TIMEOUT_NANOS = 20_000_000_000L
    }
}

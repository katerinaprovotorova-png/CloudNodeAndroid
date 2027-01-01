package io.nekohasekai.sagernet.bg

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.*
import android.widget.Toast
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.bg.proto.ProxyInstance
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.utils.DefaultNetworkListener
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import libcore.Libcore
import moe.matsuri.nb4a.Protocols
import moe.matsuri.nb4a.utils.Util
import java.net.UnknownHostException

class BaseService {

    enum class State(
        val canStop: Boolean = false,
        val started: Boolean = false,
        val connected: Boolean = false,
    ) {
        /**
         * Idle state is only used by UI and will never be returned by BaseService.
         */
        Idle, Connecting(true, true, false), Connected(true, true, true), Stopping, Stopped,
    }

    interface ExpectedException

    class Data internal constructor(private val service: Interface) {
        var state = State.Stopped
        var proxy: ProxyInstance? = null
        var notification: ServiceNotification? = null

        val receiver = broadcastReceiver { ctx, intent ->
            when (intent.action) {
                Intent.ACTION_SHUTDOWN -> service.persistStats()
                Action.RELOAD -> service.reload()
                // Action.SWITCH_WAKE_LOCK -> runOnDefaultDispatcher { service.switchWakeLock() }
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        if (SagerNet.power.isDeviceIdleMode) {
                            proxy?.box?.sleep()
                        } else {
                            proxy?.box?.wake()
                            if (DataStore.wakeResetConnections) {
                                Libcore.resetAllConnections(true)
                            }
                        }
                    }
                }

                Action.RESET_UPSTREAM_CONNECTIONS -> runOnDefaultDispatcher {
                    Libcore.resetAllConnections(true)
                    runOnMainDispatcher {
                        Util.collapseStatusBar(ctx)
                        Toast.makeText(ctx, "Reset upstream connections done", Toast.LENGTH_SHORT)
                            .show()
                    }
                }

                else -> service.stopRunner()
            }
        }
        var closeReceiverRegistered = false

        val binder = Binder(this)
        var connectingJob: Job? = null
        private val premiumSessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var premiumSessionJob: Job? = null
        private var cloudNodeAccessMonitorJob: Job? = null

        private fun startCloudNodeAccessMonitor(prefs: android.content.SharedPreferences) {
            cloudNodeAccessMonitorJob?.cancel()
            if (!prefs.getBoolean("api_session_active", false) ||
                prefs.getBoolean("api_session_premium", false) ||
                prefs.getBoolean("external_profile_active", false)
            ) return

            cloudNodeAccessMonitorJob = premiumSessionScope.launch {
                val api = io.nekohasekai.sagernet.CloudNodeApi(SagerNet.application)
                while (isActive && state == State.Connected) {
                    try {
                        val adminLinked = prefs.getBoolean("admin_link_active", false) ||
                            prefs.getBoolean("api_session_admin_link", false)
                        val access = withContext(Dispatchers.IO) {
                            api.get(if (adminLinked) "/api/v1/admin-link/status" else "/api/v1/access/status")
                        }
                        val session = withContext(Dispatchers.IO) {
                            api.get("/api/v1/session/status")
                        }

                        val sessionActive = session.optBoolean("active", false)
                        val remainingSeconds = if (sessionActive) {
                            session.optLong("remaining_seconds", access.optLong("remaining_seconds", 0L))
                        } else {
                            access.optLong("remaining_seconds", 0L)
                        }.coerceAtLeast(0L)
                        val trafficLimit = access.optLong("traffic_limit_bytes", 0L).coerceAtLeast(0L)
                        val trafficUsed = access.optLong("traffic_used_bytes", 0L).coerceAtLeast(0L)
                        val grantExpired = remainingSeconds <= 0L ||
                            (trafficLimit > 0L && trafficUsed >= trafficLimit)

                        prefs.edit()
                            .remove("cloudnode_api_check_failed_since")
                            .putLong("cloudnode_api_last_success_at", System.currentTimeMillis())
                            .apply()

                        if (grantExpired) {
                            prefs.edit()
                                .putBoolean("free_access_expired_prompt_pending", true)
                                .putBoolean("free_access_expiry_confirmed", true)
                                .putBoolean("cloudnode_api_check_failed_since", false)
                                .apply()
                            // Stop the local Android VPN immediately after the server confirms
                            // expiry. Server-side cleanup runs independently and cannot delay it.
                            service.stopRunner(false, "Бесплатный доступ завершён")
                            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                                try {
                                    api.post("/api/v1/session/stop")
                                    prefs.edit()
                                        .putBoolean("api_session_active", false)
                                        .putBoolean("api_session_premium", false)
                                        .putBoolean("api_session_admin_link", false)
                                        .putBoolean("api_session_connect_requested", false)
                                        .putBoolean("api_session_local_connected", false)
                                        .putBoolean("api_session_cleanup_pending", false)
                                        .apply()
                                } catch (e: Exception) {
                                    android.util.Log.w("CloudNodeSession", "Expired session cleanup will be retried", e)
                                }
                            }
                            break
                        }
                    } catch (e: Exception) {
                        if (prefs.getLong("cloudnode_api_check_failed_since", 0L) == 0L) {
                            prefs.edit()
                                .putLong("cloudnode_api_check_failed_since", System.currentTimeMillis())
                                .apply()
                        }
                        android.util.Log.w("CloudNodeSession", "Background access check failed; VPN remains active pending authoritative status", e)
                    }
                    delay(5_000L)
                }
            }
        }

        fun changeState(s: State, msg: String? = null) {
            if (state == s && msg == null) return
            state = s
            DataStore.serviceState = s

            val prefs = SagerNet.application.getSharedPreferences("cloudnode_session", Context.MODE_PRIVATE)
            if (s == State.Connected) {
                premiumSessionJob?.cancel()
                startCloudNodeAccessMonitor(prefs)
                val premiumAccess = prefs.getBoolean("premium_access_confirmed", false)
                // A third-party session is armed only by MainActivity after a
                // completed rewarded ad. Start its local one-hour clock here,
                // inside the VPN service, so it keeps running if the Activity closes.
                val externalProfileAccess =
                    prefs.getBoolean("external_profile_active", false) &&
                    prefs.getBoolean("external_profile_session_pending", false)
                if (premiumAccess || externalProfileAccess) {
                    val limitMs = 60L * 60L * 1000L
                    val now = System.currentTimeMillis()
                    val expiryKey = if (externalProfileAccess) {
                        "external_profile_session_expires_at"
                    } else {
                        "premium_session_expires_at"
                    }
                    val savedExpiry = prefs.getLong(expiryKey, 0L)
                    val expiresAt = if (savedExpiry > 0L) savedExpiry else now + limitMs
                    prefs.edit()
                        .putLong(expiryKey, expiresAt)
                        .putBoolean("external_profile_session_pending", false)
                        .putBoolean("external_profile_access_confirmed", externalProfileAccess)
                        .apply()
                    premiumSessionJob = premiumSessionScope.launch {
                        while (isActive) {
                            val remaining = expiresAt - System.currentTimeMillis()
                            if (remaining <= 0L) break
                            delay(minOf(remaining, 1_000L))
                        }
                        if (state == State.Connected) {
                            prefs.edit()
                                .putBoolean(
                                    if (externalProfileAccess) "external_profile_session_expired"
                                    else "premium_session_expired",
                                    true
                                )
                                .putBoolean("external_profile_access_confirmed", false)
                                .putBoolean("external_profile_session_pending", false)
                                .remove(expiryKey)
                                .apply()
                            service.stopRunner(
                                false,
                                if (externalProfileAccess) "Время стороннего VPN-сеанса завершено"
                                else "Время Premium-сеанса завершено"
                            )
                        }
                    }
                }
            } else if (s == State.Stopping || s == State.Stopped) {
                premiumSessionJob?.cancel()
                premiumSessionJob = null
                cloudNodeAccessMonitorJob?.cancel()
                cloudNodeAccessMonitorJob = null
                if (s == State.Stopped) {
                    prefs.edit()
                        .remove("premium_session_expires_at")
                        .remove("external_profile_session_expires_at")
                        .putBoolean("external_profile_access_confirmed", false)
                        .putBoolean("external_profile_session_pending", false)
                        .apply()
                }
            }

            binder.stateChanged(s, msg)
        }
    }

    class Binder(private var data: Data? = null) : ISagerNetService.Stub(), CoroutineScope,
        AutoCloseable {
        private val callbacks = object : RemoteCallbackList<ISagerNetServiceCallback>() {
            override fun onCallbackDied(callback: ISagerNetServiceCallback?, cookie: Any?) {
                super.onCallbackDied(callback, cookie)
            }
        }

        val callbackIdMap = mutableMapOf<ISagerNetServiceCallback, Int>()

        override val coroutineContext = Dispatchers.Main.immediate + Job()

        override fun getState(): Int = (data?.state ?: State.Idle).ordinal
        override fun getProfileName(): String = data?.proxy?.displayProfileName ?: "Idle"

        override fun registerCallback(cb: ISagerNetServiceCallback, id: Int) {
            if (id == SagerConnection.CONNECTION_ID_RESTART_BG) {
                Runtime.getRuntime().exit(0)
                return
            }
            if (!callbackIdMap.contains(cb)) {
                callbacks.register(cb)
            }
            callbackIdMap[cb] = id
        }

        private val broadcastMutex = Mutex()

        suspend fun broadcast(work: (ISagerNetServiceCallback) -> Unit) {
            broadcastMutex.withLock {
                val count = callbacks.beginBroadcast()
                try {
                    repeat(count) {
                        try {
                            work(callbacks.getBroadcastItem(it))
                        } catch (_: RemoteException) {
                        } catch (_: Exception) {
                        }
                    }
                } finally {
                    callbacks.finishBroadcast()
                }
            }
        }

        override fun unregisterCallback(cb: ISagerNetServiceCallback) {
            callbackIdMap.remove(cb)
            callbacks.unregister(cb)
        }

        override fun urlTest(): Int {
            if (data?.proxy?.box == null) {
                error("core not started")
            }
            try {
                return Libcore.urlTest(
                    data!!.proxy!!.box, DataStore.connectionTestURL, 3000
                )
            } catch (e: Exception) {
                error(Protocols.genFriendlyMsg(e.readableMessage))
            }
        }

        fun stateChanged(s: State, msg: String?) = launch {
            val profileName = profileName
            broadcast { it.stateChanged(s.ordinal, profileName, msg) }
        }

        fun missingPlugin(pluginName: String) = launch {
            val profileName = profileName
            broadcast { it.missingPlugin(profileName, pluginName) }
        }

        override fun close() {
            callbacks.kill()
            cancel()
            data = null
        }
    }

    interface Interface {
        val data: Data
        val tag: String
        fun createNotification(profileName: String): ServiceNotification

        fun onBind(intent: Intent): IBinder? =
            if (intent.action == Action.SERVICE) data.binder else null

        fun reload() {
            if (DataStore.selectedProxy == 0L) {
                stopRunner(false, (this as Context).getString(R.string.profile_empty))
            }
            if (canReloadSelector()) {
                val ent = SagerDatabase.proxyDao.getById(DataStore.selectedProxy)
                val tag = data.proxy!!.config.profileTagMap[ent?.id] ?: ""
                if (tag.isNotBlank() && ent != null) {
                    // select from GUI
                    data.proxy!!.box.selectOutbound(tag)
                    // or select from webui
                    // => selector_OnProxySelected
                }
                return
            }
            val s = data.state
            when {
                s == State.Stopped -> startRunner()
                s.canStop -> stopRunner(true)
                else -> Logs.w("Illegal state $s when invoking use")
            }
        }

        fun canReloadSelector(): Boolean {
            if ((data.proxy?.config?.selectorGroupId ?: -1L) < 0) return false
            val ent = SagerDatabase.proxyDao.getById(DataStore.selectedProxy) ?: return false
            val tmpBox = ProxyInstance(ent)
            tmpBox.buildConfigTmp()
            if (tmpBox.lastSelectorGroupId == data.proxy?.lastSelectorGroupId) {
                return true
            }
            return false
        }

        suspend fun startProcesses() {
            data.proxy!!.launch()
        }

        fun startRunner() {
            this as Context
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(Intent(this, javaClass))
            else startService(Intent(this, javaClass))
        }

        fun killProcesses() {
            data.proxy?.close()
            wakeLock?.apply {
                release()
                wakeLock = null
            }
            runOnDefaultDispatcher {
                DefaultNetworkListener.stop(this)
            }
        }

        fun stopRunner(restart: Boolean = false, msg: String? = null) {
            DataStore.baseService = null
            DataStore.vpnService = null

            if (data.state == State.Stopping) return
            data.notification?.destroy()
            data.notification = null
            this as Service

            data.changeState(State.Stopping)

            runOnMainDispatcher {
                data.connectingJob?.cancelAndJoin() // ensure stop connecting first
                // we use a coroutineScope here to allow clean-up in parallel
                coroutineScope {
                    killProcesses()
                    val data = data
                    if (data.closeReceiverRegistered) {
                        unregisterReceiver(data.receiver)
                        data.closeReceiverRegistered = false
                    }
                    data.proxy = null
                }

                // change the state
                data.changeState(State.Stopped, msg)
                // stop the service if nothing has bound to it
                if (restart) startRunner() else {
                    stopSelf()
                }
            }
        }

        fun persistStats() {
            // TODO NEW save app stats?
        }

        // networks
        var upstreamInterfaceName: String?

        suspend fun preInit() {
            DefaultNetworkListener.start(this) {
                SagerNet.connectivity.getLinkProperties(it)?.also { link ->
                    SagerNet.underlyingNetwork = it
                    DataStore.vpnService?.updateUnderlyingNetwork()
                    //
                    val oldName = upstreamInterfaceName
                    if (oldName != link.interfaceName) {
                        upstreamInterfaceName = link.interfaceName
                    }
                    if (oldName != null && upstreamInterfaceName != null && oldName != upstreamInterfaceName) {
                        Logs.d("Network changed: $oldName -> $upstreamInterfaceName")
                        if (DataStore.networkChangeResetConnections) {
                            Libcore.resetAllConnections(true)
                        }
                    }
                }
            }
        }

        var wakeLock: PowerManager.WakeLock?
        fun acquireWakeLock()

        suspend fun lateInit() {
            wakeLock?.apply {
                release()
                wakeLock = null
            }

            if (DataStore.acquireWakeLock) {
                acquireWakeLock()
                data.notification?.postNotificationWakeLockStatus(true)
            } else {
                data.notification?.postNotificationWakeLockStatus(false)
            }
        }

        fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
            DataStore.baseService = this

            val data = data
            if (data.state != State.Stopped) return Service.START_NOT_STICKY
            val profile = SagerDatabase.proxyDao.getById(DataStore.selectedProxy)
            this as Context
            if (profile == null) { // gracefully shutdown: https://stackoverflow.com/q/47337857/2245107
                data.notification = createNotification("")
                stopRunner(false, getString(R.string.profile_empty))
                return Service.START_NOT_STICKY
            }

            val proxy = ProxyInstance(profile, this)
            data.proxy = proxy
            BootReceiver.enabled = DataStore.persistAcrossReboot
            if (!data.closeReceiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(Action.RELOAD)
                    addAction(Intent.ACTION_SHUTDOWN)
                    addAction(Action.CLOSE)
                    // addAction(Action.SWITCH_WAKE_LOCK)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                    }
                    addAction(Action.RESET_UPSTREAM_CONNECTIONS)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(
                        data.receiver,
                        filter,
                        "$packageName.SERVICE",
                        null,
                        Context.RECEIVER_EXPORTED
                    )
                } else {
                    registerReceiver(
                        data.receiver,
                        filter,
                        "$packageName.SERVICE",
                        null
                    )
                }
                data.closeReceiverRegistered = true
            }

            data.changeState(State.Connecting)
            runOnMainDispatcher {
                try {
                    data.notification = createNotification(ServiceNotification.genTitle(profile))

                    Executable.killAll()    // clean up old processes
                    preInit()
                    proxy.init()
                    DataStore.currentProfile = profile.id

                    proxy.processes = GuardedProcessPool {
                        Logs.w(it)
                        stopRunner(false, it.readableMessage)
                    }

                    startProcesses()
                    data.changeState(State.Connected)

                    lateInit()
                } catch (_: CancellationException) { // if the job was cancelled, it is canceller's responsibility to call stopRunner
                } catch (_: UnknownHostException) {
                    stopRunner(false, getString(R.string.invalid_server))
                } catch (e: PluginManager.PluginNotFoundException) {
                    Toast.makeText(this@Interface, e.readableMessage, Toast.LENGTH_SHORT).show()
                    Logs.w(e)
                    data.binder.missingPlugin(e.plugin)
                    stopRunner(false, null)
                } catch (exc: Throwable) {
                    if (exc.javaClass.name.endsWith("proxyerror")) {
                        // error from golang
                        Logs.w(exc.readableMessage)
                    } else {
                        Logs.w(exc)
                    }
                    stopRunner(
                        false, "${getString(R.string.service_failed)}: ${exc.readableMessage}"
                    )
                } finally {
                    data.connectingJob = null
                }
            }
            return Service.START_NOT_STICKY
        }
    }

}
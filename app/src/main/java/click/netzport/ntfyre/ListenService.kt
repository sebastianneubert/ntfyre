package click.netzport.ntfyre

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Holds one streaming connection per topic (ntfy /json endpoint). */
class ListenService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val connections = Connections()

    override fun onBind(intent: Intent?): IBinder? = null

    private var network: Network? = null

    /** On another network the old connections are dead: do not sit out the backoff. */
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(available: Network) {
            val before = network
            network = available
            if (before == null || before == available) return
            stayAwake()
            History.add(this@ListenService, "network changed, Wi-Fi: ${if (Watch.network.connected(this@ListenService)) "yes" else "no"}")
            // The new network gets the same time to connect as a fresh start.
            since = Clock.now()
            jobs.keys.toList().forEach(::drop)
            follow()
            Watch.evaluate(this@ListenService)
        }
    }

    /** Stops listening for the location switch of the device. */
    private var forgetLocation = {}

    private var wakeLock: PowerManager.WakeLock? = null
    private var awakeUntil = 0L

    /**
     * Keeps the phone awake long enough to connect. While it sleeps, neither the pause between
     * two attempts nor the timeout of a dead connection runs on.
     */
    private fun stayAwake(millis: Long = AWAKE_MILLIS) {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ntfyre:reconnect")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        val now = SystemClock.elapsedRealtime()
        // Asking again must not cut short what somebody else still needs.
        awakeUntil = maxOf(awakeUntil, now + millis)
        lock.acquire(awakeUntil - now)
    }

    private fun label(id: String, ack: Boolean) = if (ack) "$id (response channel)" else id

    /** Opens the silent connections anew and looks again when they have had their time. */
    private fun reconnect() {
        // A server that is out of reach on purpose is silent for a good reason.
        val here = jobs.keys.filterNot { Watch.outOfReach(this, it.substringBefore(' '), " ack:" in it) }
        val now = Clock.now()
        val silent = silentJobs(here, { topic, back -> Watch.lastSeen(this, topic, back) }, now)
            // One that is still connecting keeps its time: it must not be put off again and again.
            .filterNot { isReconnecting(it.substringBefore(' '), " ack:" in it) }
        if (silent.isEmpty()) return
        stayAwake()
        silent.forEach {
            reconnecting[it.substringBefore(' ') to (" ack:" in it)] = now + RECONNECT_GRACE_MILLIS
            History.add(this, "silent, opening anew: ${label(it.substringBefore(' '), " ack:" in it)}")
            drop(it)
        }
        follow()
        Handler(mainLooper).postDelayed({ Watch.evaluate(applicationContext) }, RECONNECT_GRACE_MILLIS + 500)
    }

    /**
     * The last attempt before the app says that it receives nothing: opens the alerts of [topics] anew, without
     * waiting for the pause between two attempts to end, and looks again when that has had its time.
     */
    private fun lastTry(topics: Set<String>) {
        val time = Timing.current.lastTry
        stayAwake(time + 5_000)
        jobs.keys.filter { " alerts " in it && it.substringBefore(' ') in topics }
            // Opened anew just now, see [reconnect]: it goes on trying by itself.
            .filter { Clock.now() - (reconnecting[it.substringBefore(' ') to false] ?: 0) > time }
            .forEach {
                History.add(this, "trying once more before the alert: ${it.substringBefore(' ')}")
                drop(it)
            }
        follow()
        Handler(mainLooper).postDelayed({ Watch.evaluate(applicationContext) }, time + 500)
    }

    override fun onCreate() {
        super.onCreate()
        running = this
        History.add(this, "service started")
        since = Clock.now()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networks, Handler(mainLooper))
        forgetLocation = Wifi.watchLocation(this) {
            if (Store.state.value.homeWifi.isNotEmpty()) Watch.evaluate(this)
        }
        scope.launch {
            Watch.health.map { it.level }.distinctUntilChanged().drop(1).collect { foreground() }
        }
        scope.launch {
            // What came over a back channel before the app was stopped.
            BackChannel.drain(this@ListenService)
            while (true) {
                delay(Timing.current.check)
                // A publish can fail while the streams stay up.
                if (Store.state.value.outbox.isNotEmpty()) BackChannel.flush(this@ListenService)
                if (Updates.due(Store.state.value, Clock.now())) Updates.check(this@ListenService)
                Watch.evaluate(this@ListenService)
            }
        }
    }

    private fun foreground() {
        val notification = NotificationCompat.Builder(this, Notifier.SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(Watch.title(this, Watch.health.value.reasons))
            .setContentText(getString(R.string.service_hint))
            .build()
        // A number the compiler puts in; older versions read the same one from the manifest.
        @SuppressLint("InlinedApi")
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.load(this)
        Notifications.current.createChannels(this)
        foreground()
        Alerts.wake(this, onStart = true)
        follow()
        Watch.schedule(this)
        Watch.evaluate(this)
        if (intent?.getBooleanExtra(RESTARTED, false) == true && Store.state.value.interrupted().isNotEmpty()) {
            stayAwake()
            scope.launch { ringOn() }
        }
        return START_STICKY
    }

    /**
     * After a restart, the siren goes on for what it went for before. Somebody may have taken or closed
     * that meanwhile, so what waited on the server comes first; a server that cannot be reached
     * does not hold it up for long.
     */
    private suspend fun ringOn() {
        val until = SystemClock.elapsedRealtime() + RECONNECT_GRACE_MILLIS
        while (!heardAll(Store.state.value) && SystemClock.elapsedRealtime() < until) delay(250)
        delay(CATCH_UP_MILLIS)
        Alerts.ringOn(this)
    }

    /** Whether the streams that can tell about the interrupted alerts are open. The app's own alert is about all of them. */
    private fun heardAll(state: State): Boolean {
        val about = state.interrupted().map { it.topicId }.toSet()
        return state.active().topics.filter { it.id in about || OWN_TOPIC in about }.all {
            it.id in connected.value && (it.ackTopic.isEmpty() || it.id in backConnected.value)
        }
    }

    private fun drop(job: String) {
        connections.drop(job) { jobs.remove(job)?.cancel() }?.let { scope.launch { it.disconnect() } }
        val id = job.substringBefore(' ')
        if (" ack:" in job) backConnected.update { it - id } else connected.update { it - id }
    }

    /** Opens and closes connections until they match the topics. */
    private fun follow() {
        val state = Store.state.value
        // A job is identified by topic, stream and login, so that a change reconnects at once.
        val wanted = state.active().topics.flatMap { topic ->
            val ackJob = "${topic.id} ack:${topic.ackHost}/${topic.ackTopic} ${state.logins[topic.ackHost].hashCode()}"
            listOfNotNull(
                "${topic.id} alerts ${state.logins[topic.server].hashCode()}" to (topic.id to false),
                (ackJob to (topic.id to true)).takeIf { topic.ackTopic.isNotEmpty() },
            )
        }.toMap()
        (jobs.keys - wanted.keys).toList().forEach { job ->
            drop(job)
            if (" alerts " in job) errors.update { it - job.substringBefore(' ') }
        }
        (wanted.keys - jobs.keys).forEach { job ->
            val (id, ack) = wanted.getValue(job)
            jobs[job] = scope.launch { listen(job, id, ack) }
        }
        if (wanted.isEmpty()) stopSelf()
    }

    /** Follows the alerts of a topic, or with [ack] its back channel. */
    private suspend fun CoroutineScope.listen(job: String, id: String, ack: Boolean) {
        var wait = 1_000L
        // A server out of reach fails every minute: written down once, until something changes.
        var failure: String? = null
        while (true) {
            ensureActive()
            val topic = Store.state.value.topics.find { it.id == id } ?: return
            val name = if (ack) topic.ackTopic else topic.name
            val server = if (ack) topic.ackHost else topic.server
            try {
                val url = URL("$server/$name/json?since=${if (!ack) topic.since else topic.ackLast.ifEmpty { topic.ackSince.toString() }}")
                val connection = Http.open(
                    url, Store.state.value.logins[server],
                    onOpen = { connections.register(job, it) { isActive } },
                    setup = {
                        it.connectTimeout = 15_000
                        it.readTimeout = 100_000 // server sends a keepalive every 45 s
                    },
                )
                val code = connection.responseCode
                // Dropped while connecting: it must not report itself as connected.
                ensureActive()
                if (code != 200) {
                    if (!ack) errors.update { it + (id to code) }
                    Watch.evaluate(this@ListenService)
                    throw java.io.IOException("HTTP $code")
                }
                connection.inputStream.bufferedReader().use { reader ->
                    if (!ack) {
                        connectedAt[id] = Clock.now()
                        connected.update { it + id }
                        errors.update { it - id }
                        rememberAccount(topic.server)
                    } else {
                        backConnected.update { it + id }
                        Pinger.retest(id)
                    }
                    History.add(this@ListenService, "connected: ${label(id, ack)}")
                    failure = null
                    Watch.seen(this@ListenService, id, ack)
                    // The messages that waited come first: judged before them, a sender would look quiet.
                    launch {
                        delay(BACKLOG_MILLIS)
                        Watch.evaluate(this@ListenService)
                    }
                    BackChannel.flush(this@ListenService)
                    wait = 1_000L
                    while (true) {
                        val line = reader.readLine() ?: break
                        ensureActive()
                        // Keepalives count too: they prove that the connection still works.
                        Watch.seen(this@ListenService, id, ack)
                        // One bad message must not make the connection start over and fetch it again, for ever.
                        skipping({ android.util.Log.w("Ntfyre", "skipped a message of $job: ${it.message}") }) {
                            if (ack) BackChannel.receive(this@ListenService, topic, JSONObject(line))
                            else Alerts.receive(this@ListenService, topic, JSONObject(line))
                        }
                    }
                    ensureActive()
                    History.add(this@ListenService, "closed by the server: ${label(id, ack)}")
                }
            } catch (e: Exception) {
                android.util.Log.w("Ntfyre", "connection to $job failed: ${e.message}")
                // A dropped connection fails too, which is no news.
                ensureActive()
                val why = (e as? java.net.ConnectException)?.let { Http.whyNotConnected(URL(server), it) }
                ensureActive()
                val error = if (why == null) "$e" else "$e ($why)"
                val kind = failureKind(error)
                if (kind != failure) History.add(this@ListenService, "failed: ${label(id, ack)}: $error")
                failure = kind
            }
            ensureActive()
            if (ack) backConnected.update { it - id } else connected.update { it - id }
            val pausedAt = SystemClock.elapsedRealtime()
            delay(wait)
            // A server only reachable at home is tried less often elsewhere; not never, a VPN may lead
            // there. Asking again after every pause notices the way home without a change of network.
            var pauses = 1
            while (pauses < AWAY_PAUSES && Watch.outOfReach(this@ListenService, id, ack)) {
                delay(wait)
                pauses++
            }
            latePause(wait * pauses, SystemClock.elapsedRealtime() - pausedAt)?.let {
                History.add(this@ListenService, "$it: ${label(id, ack)}")
            }
            wait = (wait * 2).coerceAtMost(60_000L)
        }
    }

    private fun rememberAccount(server: String) {
        val state = Store.state.value
        val header = state.logins[server] ?: return
        if (!header.startsWith("Bearer ") || server in state.accounts) return
        quietly {
            val connection = Http.open(URL("$server/v1/account"), header, setup = {
                it.connectTimeout = 10_000
                it.readTimeout = 10_000
            })
            val name = JSONObject(connection.inputStream.bufferedReader().readText()).getString("username")
            Store.update(this) { it.copy(accounts = it.accounts + (server to name)) }
        }
    }

    override fun onDestroy() {
        since = 0
        running = null
        History.add(this, "service stopped")
        reconnecting.clear()
        wakeLock?.takeIf { it.isHeld }?.release()
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
        forgetLocation()
        scope.cancel()
        val open = connections.all()
        // Closing a connection may touch the network, which the main thread must not do.
        Background.scope.launch { open.forEach { it.disconnect() } }
        connected.value = emptySet()
        backConnected.value = emptySet()
        errors.value = emptyMap()
    }

    companion object {
        private const val AWAKE_MILLIS = 30_000L
        /** How many pauses make one while the server is out of reach: about five minutes at the longest. */
        private const val AWAY_PAUSES = 5
        private const val BACKLOG_MILLIS = 2_000L
        /** Longer than [BACKLOG_MILLIS], after which the app closes its own alert; with [RECONNECT_GRACE_MILLIS] shorter than [AWAKE_MILLIS]. */
        private const val CATCH_UP_MILLIS = 3_000L
        private const val RESTARTED = "restarted"
        /** A little more than the timeout for connecting; shorter than [AWAKE_MILLIS]. */
        private const val RECONNECT_GRACE_MILLIS = 20_000L
        private val reconnecting = java.util.concurrent.ConcurrentHashMap<Pair<String, Boolean>, Long>()

        fun isReconnecting(topic: String, back: Boolean) = (reconnecting[topic to back] ?: 0) > Clock.now()
        /** Only touched on the main thread, like the connections of the service. */
        private var running: ListenService? = null

        /** For an alarm that woke the phone, see [reconnect]. */
        fun revive() {
            running?.reconnect()
        }

        /** See [lastTry]. May be called from any thread. */
        fun tryOnceMore(topics: Set<String>) {
            Handler(Looper.getMainLooper()).post { running?.lastTry(topics) }
        }

        /** When the running service started, 0 if it is not running. */
        @Volatile
        var since = 0L
            private set
        val connected = MutableStateFlow(emptySet<String>())
        /** Topic id -> since when its connection has been open; only valid while in [connected]. */
        val connectedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
        /** Topics whose back channel is connected. */
        val backConnected = MutableStateFlow(emptySet<String>())
        /** Topic id -> HTTP status of the last refused connection. */
        val errors = MutableStateFlow(emptyMap<String, Int>())

        /** [restarted]: the phone or the app has just started anew, which ended the siren. */
        fun sync(context: Context, restarted: Boolean = false) {
            Store.load(context)
            val intent = Intent(context, ListenService::class.java).putExtra(RESTARTED, restarted)
            if (Store.state.value.active().topics.isEmpty()) {
                context.stopService(intent)
                Watch.stop(context)
            } else context.startForegroundService(intent)
        }
    }
}

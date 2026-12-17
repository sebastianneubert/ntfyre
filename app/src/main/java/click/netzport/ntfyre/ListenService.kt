package click.netzport.ntfyre

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.IBinder
import androidx.core.app.NotificationCompat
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
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Holds one streaming connection per topic (ntfy /json endpoint). */
class ListenService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val connections = ConcurrentHashMap<String, HttpURLConnection>()

    override fun onBind(intent: Intent?): IBinder? = null

    private var network: Network? = null

    /** On another network the old connections are dead: do not sit out the backoff. */
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(available: Network) {
            val before = network
            network = available
            if (before == null || before == available) return
            // The new network gets the same time to connect as a fresh start.
            since = System.currentTimeMillis()
            jobs.keys.toList().forEach(::drop)
            follow()
            Watch.evaluate(this@ListenService)
        }
    }

    override fun onCreate() {
        super.onCreate()
        since = System.currentTimeMillis()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networks, Handler(mainLooper))
        scope.launch {
            Watch.health.map { it.level }.distinctUntilChanged().drop(1).collect { foreground() }
        }
        scope.launch {
            while (true) {
                delay(Timing.current.check)
                // A publish can fail while the streams stay up.
                if (Store.state.value.outbox.isNotEmpty()) BackChannel.flush(this@ListenService)
                Watch.evaluate(this@ListenService)
            }
        }
    }

    private fun foreground() {
        val notification = NotificationCompat.Builder(this, Notifier.SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(Watch.title(Watch.health.value.reasons))
            .setContentText("Press and hold to hide this notification.")
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.load(this)
        Notifier.createChannels(this)
        foreground()
        Alerts.wake(this)
        follow()
        Watch.schedule(this)
        Watch.evaluate(this)
        return START_STICKY
    }

    private fun drop(job: String) {
        jobs.remove(job)?.cancel()
        connections.remove(job)?.let { scope.launch { it.disconnect() } }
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
        while (true) {
            ensureActive()
            val topic = Store.state.value.topics.find { it.id == id } ?: return
            val name = if (ack) topic.ackTopic else topic.name
            val server = if (ack) topic.ackHost else topic.server
            try {
                val url = URL("$server/$name/json?since=${if (ack) topic.ackSince else topic.since}")
                val connection = url.openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 100_000 // server sends a keepalive every 45 s
                Store.state.value.logins[server]?.let {
                    // A redirect must not take the login to another host.
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("Authorization", it)
                }
                connections[job] = connection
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
                        connectedAt[id] = System.currentTimeMillis()
                        connected.update { it + id }
                        errors.update { it - id }
                        rememberAccount(topic.server)
                    } else {
                        backConnected.update { it + id }
                        Pinger.retest(id)
                    }
                    Watch.seen(this@ListenService, id, ack)
                    Watch.evaluate(this@ListenService)
                    BackChannel.flush(this@ListenService)
                    wait = 1_000L
                    while (true) {
                        val line = reader.readLine() ?: break
                        ensureActive()
                        // Keepalives count too: they prove that the connection still works.
                        Watch.seen(this@ListenService, id, ack)
                        // One bad message must not make the connection start over and fetch it again, for ever.
                        try {
                            if (ack) BackChannel.receive(this@ListenService, topic, JSONObject(line))
                            else Alerts.receive(this@ListenService, topic, JSONObject(line))
                        } catch (e: Exception) {
                            android.util.Log.w("Ntfyre", "skipped a message of $job: ${e.message}")
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("Ntfyre", "connection to $job failed: ${e.message}")
            }
            ensureActive()
            if (ack) backConnected.update { it - id } else connected.update { it - id }
            delay(wait)
            wait = (wait * 2).coerceAtMost(60_000L)
        }
    }

    private fun rememberAccount(server: String) {
        val state = Store.state.value
        val header = state.logins[server] ?: return
        if (!header.startsWith("Bearer ") || server in state.accounts) return
        runCatching {
            val connection = URL("$server/v1/account").openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", header)
            val name = JSONObject(connection.inputStream.bufferedReader().readText()).getString("username")
            Store.update(this) { it.copy(accounts = it.accounts + (server to name)) }
        }
    }

    override fun onDestroy() {
        since = 0
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
        scope.cancel()
        val open = connections.values.toList()
        Thread { open.forEach { it.disconnect() } }.start()
        connected.value = emptySet()
        backConnected.value = emptySet()
        errors.value = emptyMap()
    }

    companion object {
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

        fun sync(context: Context) {
            Store.load(context)
            val intent = Intent(context, ListenService::class.java)
            if (Store.state.value.active().topics.isEmpty()) {
                context.stopService(intent)
                Watch.stop(context)
            } else context.startForegroundService(intent)
        }
    }
}

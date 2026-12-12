package click.netzport.ntfyre

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.load(this)
        Notifier.createChannels(this)
        val notification = NotificationCompat.Builder(this, Notifier.SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle("Ntfyre is listening")
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)

        Alerts.wake(this)
        val state = Store.state.value
        // A job is identified by topic, stream and login, so that a change reconnects at once.
        val wanted = state.topics.flatMap { topic ->
            val ackJob = "${topic.id} ack:${topic.ackHost}/${topic.ackTopic} ${state.logins[topic.ackHost].hashCode()}"
            listOfNotNull(
                "${topic.id} alerts ${state.logins[topic.server].hashCode()}" to (topic.id to false),
                (ackJob to (topic.id to true)).takeIf { topic.ackTopic.isNotEmpty() },
            )
        }.toMap()
        (jobs.keys - wanted.keys).toList().forEach { job ->
            jobs.remove(job)?.cancel()
            connections.remove(job)?.let { scope.launch { it.disconnect() } }
            if (" alerts " in job) {
                val id = job.substringBefore(' ')
                connected.update { it - id }
                errors.update { it - id }
            }
        }
        (wanted.keys - jobs.keys).forEach { job ->
            val (id, ack) = wanted.getValue(job)
            jobs[job] = scope.launch { listen(job, id, ack) }
        }
        if (wanted.isEmpty()) stopSelf()
        return START_STICKY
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
                Store.state.value.logins[server]?.let { connection.setRequestProperty("Authorization", it) }
                connections[job] = connection
                val code = connection.responseCode
                if (code != 200) {
                    ensureActive()
                    if (!ack) errors.update { it + (id to code) }
                    throw java.io.IOException("HTTP $code")
                }
                connection.inputStream.bufferedReader().use { reader ->
                    if (!ack) {
                        connected.update { it + id }
                        errors.update { it - id }
                        rememberAccount(topic.server)
                    }
                    BackChannel.flush(this@ListenService)
                    wait = 1_000L
                    while (true) {
                        val line = reader.readLine() ?: break
                        ensureActive()
                        if (ack) BackChannel.receive(this@ListenService, topic, JSONObject(line))
                        else Alerts.receive(this@ListenService, topic, JSONObject(line))
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("Ntfyre", "connection to $job failed: ${e.message}")
            }
            if (!ack) connected.update { it - id }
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
            connection.setRequestProperty("Authorization", header)
            val name = JSONObject(connection.inputStream.bufferedReader().readText()).getString("username")
            Store.update(this) { it.copy(accounts = it.accounts + (server to name)) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        val open = connections.values.toList()
        Thread { open.forEach { it.disconnect() } }.start()
        connected.value = emptySet()
    }

    companion object {
        val connected = MutableStateFlow(emptySet<String>())
        /** Topic id -> HTTP status of the last refused connection. */
        val errors = MutableStateFlow(emptyMap<String, Int>())

        fun sync(context: Context) {
            Store.load(context)
            val intent = Intent(context, ListenService::class.java)
            if (Store.state.value.topics.isEmpty()) context.stopService(intent)
            else context.startForegroundService(intent)
        }
    }
}

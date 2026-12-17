package click.netzport.ntfyre

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class Status { OPEN, WORKING, DONE, MUTED }

const val FOREVER = Long.MAX_VALUE

data class Topic(
    val server: String,
    val name: String,
    val color: Int,
    val symbol: Int,
    val since: Long,
    val tone: Int = 0,
    /** Topic with write access for sharing acknowledgements; empty means there is no "Ack". */
    val ackTopic: String = "",
    val ackSince: Long = 0,
    /** How the user is called in this topic; empty means the general name. */
    val myName: String = "",
    /** Server of the back channel; empty means the same as the alerts. */
    val ackServer: String = "",
    /** Minutes between signs of life the sender promises; 0 expects none. */
    val beatEvery: Int = 0,
    /** When the last one was sent. */
    val lastBeat: Long = 0,
    /** The one before [lastBeat], 0 if there was none. */
    val prevBeat: Long = 0,
    /** How many have arrived, and when the first of them was sent. */
    val beats: Int = 0,
    val firstBeat: Long = 0,
    /** Ids and times of the messages that asking for [since] again would bring back. */
    val seen: Map<String, Long> = emptyMap(),
    /** A name of the user's own choosing; empty shows [name]. */
    val label: String = "",
    /** URL of a back channel somebody offered over the alerts; empty once answered. */
    val invite: String = "",
    /** Switched off, the app behaves as if the topic did not exist. */
    val enabled: Boolean = true,
) {
    val shownName get() = label.ifEmpty { name }
    val ackHost get() = ackServer.ifEmpty { server }
    val id get() = topicId(server, name)
}

data class Alert(
    val key: String,
    val topicId: String,
    val title: String,
    val message: String,
    val priority: Int,
    val time: Long,
    val count: Int,
    val status: Status,
    val mutedUntil: Long,
    val lastId: String,
    /** When this alert last made a sound. */
    val rangAt: Long = 0,
    /** Came back after it had been done. */
    val reopened: Boolean = false,
    /** Who took it on. */
    val ackBy: String = "",
    /** When it was raised; [time] is the latest message. */
    val openedAt: Long = time,
    val ackAt: Long = 0,
    /** Set when closed or muted forever. */
    val closedAt: Long = 0,
    val closedBy: String = "",
    /** [ackAt] belongs to whoever works on it now; this one to the first who acknowledged. */
    val firstAckAt: Long = ackAt,
    val takenFrom: String = "",
    /** Set when someone handed it back; older acknowledgements no longer count. */
    val releasedAt: Long = 0,
    val releasedBy: String = "",
    /** Acknowledged on this phone. */
    val mine: Boolean = false,
    /** Raised before the statistics were reset. */
    val uncounted: Boolean = false,
    /** For the app's own alert: the one topic it is about, empty if there is none. */
    val about: String = "",
    /** The message is written in Markdown. */
    val markdown: Boolean = false,
    /** The sender gave the alert a title; otherwise it is called after the topic. */
    val titled: Boolean = true,
) {
    /** The topic whose icon, color and name this alert shows. */
    val look get() = about.ifEmpty { topicId }
}

/** One received message, kept for 30 days. */
data class Event(val time: Long, val priority: Int, val topicId: String, val silent: Boolean = false, val title: String = "")

/** A message still to be sent over a back channel. */
data class Outgoing(val server: String, val topic: String, val body: String, val key: String = "")

data class State(
    val topics: List<Topic> = emptyList(),
    val alerts: List<Alert> = emptyList(),
    /** Server URL -> value of the Authorization header. */
    val logins: Map<String, String> = emptyMap(),
    val history: List<Event> = emptyList(),
    /** Display name chosen by the user; empty means the account name. */
    val name: String = "",
    /** Server URL -> account name, for logins with an access token. */
    val accounts: Map<String, String> = emptyMap(),
    /** The flood card was swiped away; only silencing after this brings it back. */
    val floodDismissedAt: Long = 0,
    val outbox: List<Outgoing> = emptyList(),
    /** Server -> the only Wi-Fi it can be reached on. */
    val homeWifi: Map<String, String> = emptyMap(),
    /** As typed by the user: where a topic given by name alone is looked for. */
    val defaultServer: String = "",
    /** Index into [dateFormats]. */
    val dateFormat: Int = 0,
) {
    /** The account signed in on a server, if the login tells or the server has told. */
    fun account(server: String): String? {
        val header = logins[server] ?: return null
        if (!header.startsWith("Basic ")) return accounts[server]
        return String(Base64.decode(header.removePrefix("Basic "), Base64.NO_WRAP)).substringBefore(':')
    }

    /** The name shown on an acknowledged alert. */
    fun userName(topic: Topic? = null): String = topic?.myName?.trim().orEmpty().ifEmpty { name.trim() }.ifEmpty {
        topic?.server?.let(::account) ?: logins.keys.firstNotNullOfOrNull(::account) ?: "me"
    }
}

/** Single source of truth, persisted as JSON in SharedPreferences. */
object Store {
    val state = MutableStateFlow(State())
    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        if (context.resources.getBoolean(R.bool.fast_timing)) Timing.current = Timing.FAST
        val raw = prefs(context).getString("state", null) ?: return
        // A state that cannot be read must not make the app crash at every start: keep it aside and begin anew.
        val read = runCatching { parse(raw) }
        if (read.isFailure) {
            android.util.Log.e("Ntfyre", "stored state unreadable: ${read.exceptionOrNull()?.message}")
            prefs(context).edit().putString("state_unreadable", raw).remove("state").apply()
            return
        }
        val (json, loadedState) = read.getOrThrow()
        state.value = loadedState
        // Logins saved by earlier versions were not encrypted yet: write them again.
        val stored = json.optJSONObject("logins")
        if (stored != null && stored.keys().asSequence().any { !Secret.isEncrypted(stored.getString(it)) }) update(context, force = true) { it }
    }

    private fun parse(raw: String): Pair<JSONObject, State> {
        val json = JSONObject(raw)
        val parsed = State(
            json.getJSONArray("topics").objects().map {
                Topic(it.getString("server"), it.getString("name"), it.getInt("color"), it.getInt("symbol"), it.getLong("since"), it.optInt("tone"), it.optString("ackTopic"), it.optLong("ackSince"), it.optString("myName"), it.optString("ackServer"), it.optInt("beatEvery"), it.optLong("lastBeat"),
                    seen = it.optJSONObject("seen")?.let { o -> o.keys().asSequence().associateWith { id -> o.getLong(id) } }.orEmpty())
                    .let { topic -> if (json.has("plainLooks")) topic else topic.withPlainLook() }
                    .copy(prevBeat = it.optLong("prevBeat"), beats = it.optInt("beats"), firstBeat = it.optLong("firstBeat"), label = it.optString("label"), invite = it.optString("invite"), enabled = it.optBoolean("enabled", true))
            },
            json.getJSONArray("alerts").objects().map {
                Alert(
                    it.getString("key"), it.getString("topicId"), it.getString("title"), it.getString("message"),
                    it.getInt("priority"), it.getLong("time"), it.getInt("count"),
                    Status.valueOf(it.getString("status")), it.getLong("mutedUntil"), it.getString("lastId"), it.optLong("rangAt"), it.optBoolean("reopened"), it.optString("ackBy"), it.optLong("openedAt", it.getLong("time")), it.optLong("ackAt"),
                    it.optLong("closedAt"), it.optString("closedBy"),
                    it.optLong("firstAckAt", it.optLong("ackAt")), it.optString("takenFrom"), it.optLong("releasedAt"), it.optString("releasedBy"), it.optBoolean("mine"), it.optBoolean("uncounted"), it.optString("about"), it.optBoolean("markdown"), it.optBoolean("titled", true),
                )
            },
            json.optJSONObject("logins")?.let { o ->
                o.keys().asSequence().mapNotNull { server -> Secret.decrypt(o.getString(server))?.let { server to it } }.toMap()
            }.orEmpty(),
            json.optJSONArray("history")?.objects()?.map { Event(it.getLong("time"), it.getInt("priority"), it.getString("topicId"), it.optBoolean("silent"), it.optString("title")) }
                // Before there was a history, the cards are the best record available.
                ?: json.getJSONArray("alerts").objects().map { Event(it.getLong("time"), it.getInt("priority"), it.getString("topicId")) },
            json.optString("name"),
            json.optJSONObject("accounts")?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } }.orEmpty(),
            json.optLong("floodDismissedAt"),
            json.optJSONArray("outbox")?.objects()?.map { Outgoing(it.getString("server"), it.getString("topic"), it.getString("body"), it.optString("key")) }.orEmpty(),
            json.optJSONObject("homeWifi")?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } }.orEmpty(),
            json.optString("defaultServer"),
        ).copy(dateFormat = json.optInt("dateFormat")).normalized()
        return json to parsed
    }

    @Synchronized
    fun update(context: Context, force: Boolean = false, change: (State) -> State) {
        load(context)
        val next = change(state.value).normalized().let { s -> s.copy(
            alerts = s.alerts.limited(),
            history = s.history.filter { it.time > System.currentTimeMillis() - 30L * 86_400_000 }.takeLast(3000),
        ) }
        // Nothing changed: no need to write everything again.
        if (!force && next == state.value) return
        state.value = next
        val json = JSONObject()
            .put("logins", JSONObject(next.logins.mapValues { Secret.encrypt(it.value) }))
            .put("name", next.name)
            .put("plainLooks", true)
            .put("homeWifi", JSONObject(next.homeWifi))
            .put("floodDismissedAt", next.floodDismissedAt)
            .put("defaultServer", next.defaultServer)
            .put("dateFormat", next.dateFormat)
            .put("outbox", JSONArray(next.outbox.map {
                JSONObject().put("server", it.server).put("topic", it.topic).put("body", it.body).put("key", it.key)
            }))
            .put("accounts", JSONObject(next.accounts))
            .put("history", JSONArray(next.history.map {
                JSONObject().put("time", it.time).put("priority", it.priority).put("topicId", it.topicId).put("silent", it.silent).put("title", it.title)
            }))
            .put("topics", JSONArray(next.topics.map {
                JSONObject().put("server", it.server).put("name", it.name).put("color", it.color)
                    .put("symbol", it.symbol).put("since", it.since).put("tone", it.tone).put("ackTopic", it.ackTopic).put("ackSince", it.ackSince).put("myName", it.myName).put("ackServer", it.ackServer).put("beatEvery", it.beatEvery).put("lastBeat", it.lastBeat)
                    .put("prevBeat", it.prevBeat).put("beats", it.beats).put("firstBeat", it.firstBeat)
                    .put("seen", JSONObject(it.seen)).put("label", it.label).put("invite", it.invite).put("enabled", it.enabled)
            }))
            .put("alerts", JSONArray(next.alerts.map {
                JSONObject().put("about", it.about).put("key", it.key).put("topicId", it.topicId).put("title", it.title)
                    .put("message", it.message).put("priority", it.priority).put("time", it.time)
                    .put("count", it.count).put("status", it.status.name).put("mutedUntil", it.mutedUntil)
                    .put("lastId", it.lastId).put("rangAt", it.rangAt).put("reopened", it.reopened).put("ackBy", it.ackBy).put("openedAt", it.openedAt).put("ackAt", it.ackAt)
                    .put("closedAt", it.closedAt).put("closedBy", it.closedBy)
                    .put("firstAckAt", it.firstAckAt).put("takenFrom", it.takenFrom)
                    .put("releasedAt", it.releasedAt).put("releasedBy", it.releasedBy).put("mine", it.mine).put("uncounted", it.uncounted).put("markdown", it.markdown).put("titled", it.titled)
            }))
        prefs(context).edit().putString("state", json.toString()).apply()
    }

    /** Without a back channel there is no acknowledging, so nothing can be "in progress". */
    private fun State.normalized(): State {
        val shared = topics.filter { it.ackTopic.isNotEmpty() }.map { it.id }.toSet()
        return copy(homeWifi = homeWifi.filterKeys(::homeWifiPossible), alerts = alerts.map {
            if (it.status == Status.WORKING && it.topicId !in shared && it.topicId != OWN_TOPIC) it.copy(status = Status.OPEN, ackBy = "", ackAt = 0, firstAckAt = 0, takenFrom = "")
            else it
        })
    }

    private fun prefs(context: Context) = context.getSharedPreferences("ntfyre", Context.MODE_PRIVATE)

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
}

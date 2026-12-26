package click.netzport.ntfyre

import org.json.JSONArray
import org.json.JSONObject

/*
 * One row of the stored state as JSON, and back. Written to be read by every later version: a
 * field that is missing gets its default, so that a new field needs no migration. Free of Android
 * code, so that tests can try it.
 */
object Codec {
    fun topic(it: Topic): JSONObject = JSONObject().put("server", it.server).put("name", it.name).put("color", it.color)
        .put("symbol", it.symbol).put("since", it.since).put("tone", it.tone).put("ackTopic", it.ackTopic).put("ackSince", it.ackSince).put("ackLast", it.ackLast).put("ackSeen", it.ackSeen)
        .put("myName", it.myName).put("ackServer", it.ackServer).put("beatEvery", it.beatEvery).put("lastBeat", it.lastBeat)
        .put("prevBeat", it.prevBeat).put("beats", it.beats).put("firstBeat", it.firstBeat)
        .put("seen", JSONObject(it.seen)).put("label", it.label).put("invite", it.invite).put("enabled", it.enabled)

    fun topic(o: JSONObject) = Topic(
        server = o.getString("server"), name = o.getString("name"), color = o.getInt("color"), symbol = o.getInt("symbol"), since = o.getLong("since"),
        tone = o.optInt("tone"), ackTopic = o.optString("ackTopic"), ackSince = o.optLong("ackSince"), ackLast = o.optString("ackLast"), ackSeen = o.optString("ackSeen"), myName = o.optString("myName"),
        ackServer = o.optString("ackServer"), beatEvery = o.optInt("beatEvery"), lastBeat = o.optLong("lastBeat"),
        prevBeat = o.optLong("prevBeat"), beats = o.optInt("beats"), firstBeat = o.optLong("firstBeat"),
        seen = o.optJSONObject("seen")?.let { s -> s.keys().asSequence().associateWith { id -> s.getLong(id) } }.orEmpty(),
        label = o.optString("label"), invite = o.optString("invite"), enabled = o.optBoolean("enabled", true),
    )

    fun alert(it: Alert): JSONObject = JSONObject().put("about", it.about).put("key", it.key).put("topicId", it.topicId).put("title", it.title)
        .put("message", it.message).put("priority", it.priority).put("time", it.time)
        .put("count", it.count).put("status", it.status.name).put("mutedUntil", it.mutedUntil)
        .put("lastId", it.lastId).put("rangAt", it.rangAt).put("reopened", it.reopened).put("ackBy", it.ackBy).put("openedAt", it.openedAt).put("ackAt", it.ackAt)
        .put("closedAt", it.closedAt).put("closedBy", it.closedBy)
        .put("firstAckAt", it.firstAckAt).put("takenFrom", it.takenFrom)
        .put("releasedAt", it.releasedAt).put("releasedBy", it.releasedBy).put("awaiting", it.awaiting).put("mine", it.mine).put("uncounted", it.uncounted)
        .put("markdown", it.markdown).put("titled", it.titled).put("rings", it.rings)

    fun alert(o: JSONObject) = Alert(
        key = o.getString("key"), topicId = o.getString("topicId"), title = o.getString("title"), message = o.getString("message"),
        priority = o.getInt("priority"), time = o.getLong("time"), count = o.getInt("count"),
        status = Status.valueOf(o.getString("status")), mutedUntil = o.getLong("mutedUntil"), lastId = o.getString("lastId"),
        rangAt = o.optLong("rangAt"), reopened = o.optBoolean("reopened"), ackBy = o.optString("ackBy"),
        openedAt = o.optLong("openedAt", o.getLong("time")), ackAt = o.optLong("ackAt"),
        closedAt = o.optLong("closedAt"), closedBy = o.optString("closedBy"),
        firstAckAt = o.optLong("firstAckAt", o.optLong("ackAt")), takenFrom = o.optString("takenFrom"),
        releasedAt = o.optLong("releasedAt"), releasedBy = o.optString("releasedBy"), awaiting = o.optBoolean("awaiting"),
        mine = o.optBoolean("mine"),
        uncounted = o.optBoolean("uncounted"), about = o.optString("about"), markdown = o.optBoolean("markdown"),
        titled = o.optBoolean("titled", true), rings = o.optBoolean("rings"),
    )

    fun event(it: Event): JSONObject =
        JSONObject().put("time", it.time).put("priority", it.priority).put("topicId", it.topicId).put("silent", it.silent).put("title", it.title)

    fun event(o: JSONObject) = Event(o.getLong("time"), o.getInt("priority"), o.getString("topicId"), o.optBoolean("silent"), o.optString("title"))

    fun outgoing(it: Outgoing): JSONObject = JSONObject().put("server", it.server).put("topic", it.topic).put("body", it.body).put("key", it.key)

    fun outgoing(o: JSONObject) = Outgoing(o.getString("server"), o.getString("topic"), o.getString("body"), o.optString("key"))

    fun incoming(it: Incoming): JSONObject = JSONObject().put("topicId", it.topicId).put("incident", it.incident).put("body", it.body).put("time", it.time)

    fun incoming(o: JSONObject) = Incoming(o.getString("topicId"), o.getString("incident"), o.getString("body"), o.optLong("time"))

    fun <T> list(items: List<T>, one: (T) -> JSONObject) = JSONArray(items.map(one))

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun JSONObject.strings() = keys().asSequence().associateWith { getString(it) }

    /** The settings, each as the text kept for it; [encrypt] protects the logins. */
    fun settings(state: State, encrypt: (String) -> String = { it }): Map<String, String> = mapOf(
        "name" to state.name,
        "floodDismissedAt" to state.floodDismissedAt.toString(),
        "checkUpdates" to state.checkUpdates.toString(),
        "newVersion" to state.newVersion,
        "updateDismissed" to state.updateDismissed,
        "updateCheckedAt" to state.updateCheckedAt.toString(),
        "defaultServer" to state.defaultServer,
        "dateFormat" to state.dateFormat.toString(),
        "homeWifi" to JSONObject(state.homeWifi).toString(),
        "accounts" to JSONObject(state.accounts).toString(),
        "logins" to JSONObject(state.logins.mapValues { encrypt(it.value) }).toString(),
        "outbox" to list(state.outbox, ::outgoing).toString(),
        "inbox" to list(state.inbox, ::incoming).toString(),
    )

    /**
     * The state from what is stored. A row that cannot be read is left out and reported to [skipped]:
     * one bad row must not take the rest with it.
     */
    fun assemble(
        topics: List<String>, alerts: List<String>, events: List<String>, settings: Map<String, String>,
        decrypt: (String) -> String? = { it },
        skipped: (String, Throwable) -> Unit = { _, _ -> },
    ): State {
        fun <T> rows(what: String, texts: List<String>, one: (JSONObject) -> T) = texts.mapNotNull { text ->
            runCatching { one(JSONObject(text)) }.onFailure { skipped(what, it) }.getOrNull()
        }
        fun setting(key: String, otherwise: String = "") = settings[key] ?: otherwise
        fun <T> parsed(key: String, otherwise: T, one: (String) -> T) = runCatching { one(setting(key)) }.getOrElse { skipped(key, it); otherwise }
        return State(
            topics = rows("topic", topics, ::topic),
            alerts = rows("alert", alerts, ::alert),
            logins = parsed("logins", emptyMap()) { text ->
                if (text.isEmpty()) emptyMap() else JSONObject(text).strings().mapNotNull { (server, value) -> decrypt(value)?.let { server to it } }.toMap()
            },
            history = rows("event", events, ::event),
            name = setting("name"),
            accounts = parsed("accounts", emptyMap()) { if (it.isEmpty()) emptyMap() else JSONObject(it).strings() },
            floodDismissedAt = setting("floodDismissedAt", "0").toLongOrNull() ?: 0,
            checkUpdates = setting("checkUpdates") == "true",
            newVersion = setting("newVersion"),
            updateDismissed = setting("updateDismissed"),
            updateCheckedAt = setting("updateCheckedAt", "0").toLongOrNull() ?: 0,
            outbox = parsed("outbox", emptyList()) { if (it.isEmpty()) emptyList() else JSONArray(it).objects().map(::outgoing) },
            inbox = parsed("inbox", emptyList()) { if (it.isEmpty()) emptyList() else JSONArray(it).objects().map(::incoming) },
            homeWifi = parsed("homeWifi", emptyMap()) { if (it.isEmpty()) emptyMap() else JSONObject(it).strings() },
            defaultServer = setting("defaultServer"),
            dateFormat = setting("dateFormat", "0").toIntOrNull() ?: 0,
        )
    }

    /** What earlier versions kept as one text in the preferences. Read once, to move it into the database. */
    fun legacy(raw: String, decrypt: (String) -> String? = { it }): State {
        val json = JSONObject(raw)
        val plain = json.has("plainLooks")
        val topics = json.getJSONArray("topics").objects().map {
            // Before the colors and icons were stored as chosen, they came from the topic name.
            topic(it).let { topic -> if (plain) topic else topic.withPlainLook() }
        }
        val history = json.optJSONArray("history")?.objects()?.map(::event)
            // Before there was a history, the cards are the best record available.
            ?: json.getJSONArray("alerts").objects().map { Event(it.getLong("time"), it.getInt("priority"), it.getString("topicId")) }
        return State(
            topics = topics,
            alerts = json.getJSONArray("alerts").objects().map(::alert),
            logins = json.optJSONObject("logins")?.strings()?.mapNotNull { (server, value) -> decrypt(value)?.let { server to it } }?.toMap().orEmpty(),
            history = history,
            name = json.optString("name"),
            accounts = json.optJSONObject("accounts")?.strings().orEmpty(),
            floodDismissedAt = json.optLong("floodDismissedAt"),
            outbox = json.optJSONArray("outbox")?.objects()?.map(::outgoing).orEmpty(),
            homeWifi = json.optJSONObject("homeWifi")?.strings().orEmpty(),
            defaultServer = json.optString("defaultServer"),
            dateFormat = json.optInt("dateFormat"),
        )
    }
}

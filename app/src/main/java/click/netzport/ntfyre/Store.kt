package click.netzport.ntfyre

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow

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
    /** Id of the last message read from the back channel; the stream goes on from there. */
    val ackLast: String = "",
    /** Ids, comma between, of the messages read in the second of [ackSince]: the server hands those on again. */
    val ackSeen: String = "",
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
    /**
     * This phone acknowledged or released and has not yet seen its own message come back in the
     * stream of the back channel. What comes before it was sent before it, and is overruled.
     */
    val awaiting: Boolean = false,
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
    /** The siren goes for it, or did when the app was stopped: nobody has silenced or handled it since it last rang. */
    val rings: Boolean = false,
) {
    /** The topic whose icon, color and name this alert shows. */
    val look get() = about.ifEmpty { topicId }
}

/** One received message, kept for 30 days. */
data class Event(val time: Long, val priority: Int, val topicId: String, val silent: Boolean = false, val title: String = "")

/** A message still to be sent over a back channel. */
data class Outgoing(val server: String, val topic: String, val body: String, val key: String = "")

/** A message of the back channel that is not yet applied to its alert: it may come before the alert, or the app may stop. */
data class Incoming(val topicId: String, val incident: String, val body: String, val time: Long = 0)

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
    /** Asks once a day which release is the latest. Off until the user switches it on. */
    val checkUpdates: Boolean = false,
    /** The latest release if it is newer than this app; empty if there is none or it is not known. */
    val newVersion: String = "",
    /** The version the user sent away; the next one is shown again. */
    val updateDismissed: String = "",
    val updateCheckedAt: Long = 0,
    val outbox: List<Outgoing> = emptyList(),
    /** What came over a back channel and waits for its alert, in the order of the stream. */
    val inbox: List<Incoming> = emptyList(),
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

/** Single source of truth: the state lives here in memory and is kept in a [StateStorage], row by row. */
object Store {
    val state = MutableStateFlow(State())
    private var loaded = false

    /** Where problems with the stored state are reported; tests put something else here, as Android's log is not there. */
    internal var report: (String) -> Unit = { android.util.Log.e("Ntfyre", it) }

    /** Where the state is kept; set before the first [load] to use another place, as tests do. */
    var storage: StateStorage? = null

    /** How logins are stored; tests put something else here, which needs no Keystore. */
    var cipher: LoginCipher = Secret

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        if (context.resources.getBoolean(R.bool.fast_timing)) Timing.current = Timing.FAST
        val app = context.applicationContext
        val prefs = prefs(app)
        // A database that cannot be opened must not make the app crash at every start: it runs without one.
        val kept = storage ?: runCatching { SqliteStorage(app) }.onFailure { report("the database could not be opened: ${it.message}") }.getOrNull()
        val legacy = prefs.getString("state", null)
        var failed = false
        val stored = open(kept, legacy, cipher::decrypt, cipher::encrypt) { raw ->
            // A state that cannot be read must not make the app crash at every start: keep it aside and begin anew.
            failed = true
            prefs.edit { putString("state_unreadable", raw) }
        }
        // What earlier versions kept as one text goes only once the database holds the state, or when
        // the text is kept aside as unreadable; else it is the only copy and the next start tries again.
        if (legacy != null && (stored || failed)) prefs.edit { if (!failed) putString("state_imported", legacy); remove("state") }
    }

    /**
     * Reads the stored state. A storage that has none yet takes over what earlier versions kept as one
     * text ([legacy]); a text that cannot be read goes to [unreadable].
     * Returns whether the state is safely in the storage, so that the old text is no longer needed.
     */
    internal fun open(
        kept: StateStorage?, legacy: String?,
        decrypt: (String) -> String? = { it }, encrypt: (String) -> String = { it },
        unreadable: (String) -> Unit = {},
    ): Boolean {
        storage = kept
        val rows = kept?.read()
        if (rows != null) {
            state.value = Codec.assemble(
                rows.topics, rows.alerts, rows.events, rows.settings, decrypt,
                skipped = { what, error -> report("a stored $what could not be read: ${error.message}") },
            ).normalized()
            return true
        }
        val imported = legacy?.let { raw ->
            runCatching { Codec.legacy(raw, decrypt).normalized() }.onFailure {
                report("stored state unreadable: ${it.message}")
                unreadable(raw)
            }.getOrNull()
        }
        state.value = imported ?: State()
        // Written whole; that also puts down the mark that tells the next start that there is a state.
        return write(null, state.value, encrypt)
    }

    /** Set when writing failed: what is in memory is then ahead of what is stored. */
    private var unsaved = false

    /** Writes the changes; true if they are stored. Without a storage, nothing is. */
    private fun write(before: State?, after: State, encrypt: (String) -> String): Boolean {
        val kept = storage ?: return false
        // A full disk must not take the app down: the state stays in memory, and the next change writes it all.
        val failed = runCatching { kept.apply(Changes.between(before, after, encrypt)) }
            .onFailure { report("the state could not be stored: ${it.message}") }.isFailure
        unsaved = failed
        return !failed
    }

    @Synchronized
    fun update(context: Context, force: Boolean = false, change: (State) -> State) {
        load(context)
        commit(force, cipher::encrypt, change)
    }

    /** Changes the state and writes what differs; with [force], everything. */
    internal fun commit(force: Boolean = false, encrypt: (String) -> String = { it }, change: (State) -> State) {
        val before = state.value
        val next = change(before).normalized().let { s -> s.copy(
            alerts = s.alerts.limited(),
            history = s.history.filter { it.time > Clock.now() - 30L * 86_400_000 }.takeLast(3000),
        ) }
        // After a failed write the stored rows may differ from what the comparison with [before] assumes.
        val whole = force || unsaved
        // Nothing changed: nothing to write.
        if (!whole && next == before) return
        state.value = next
        write(if (whole) null else before, next, encrypt)
    }

    /** Without a back channel there is no acknowledging, so nothing can be "in progress". */
    private fun State.normalized(): State {
        val shared = topics.filter { it.ackTopic.isNotEmpty() }.map { it.id }.toSet()
        return copy(homeWifi = homeWifi.filterKeys(::homeWifiPossible), inbox = inbox.filter { i -> topics.any { it.id == i.topicId } }.takeLast(INBOX_LIMIT), alerts = alerts.map {
            if (it.topicId !in shared && it.topicId != OWN_TOPIC) it.withoutBackChannel() else it
        })
    }

    private fun prefs(context: Context) = context.getSharedPreferences("ntfyre", Context.MODE_PRIVATE)

}

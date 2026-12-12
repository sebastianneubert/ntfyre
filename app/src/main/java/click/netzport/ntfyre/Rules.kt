package click.netzport.ntfyre

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Random

/*
 * What happens to an alert, and whether a message from the back channel counts. Free of
 * Android code, so that whole courses of events can be simulated in tests.
 */

fun Alert.acknowledgedBy(by: String, at: Long, mine: Boolean) = copy(
    status = Status.WORKING,
    mutedUntil = 0,
    closedAt = 0,
    closedBy = "",
    ackBy = by,
    ackAt = at,
    firstAckAt = if (firstAckAt > 0) firstAckAt else at,
    releasedBy = "",
    mine = mine,
    takenFrom = if (status == Status.WORKING && ackBy != by) ackBy else "",
)

/** Nobody is on it any more. [rang] is when this phone made that heard. */
fun Alert.handedBack(by: String, at: Long, rang: Long) = copy(
    status = Status.OPEN, ackBy = "", ackAt = 0, takenFrom = "", releasedAt = at, releasedBy = by, rangAt = rang,
)

/** Closing and muting; muting forever counts as closing. */
fun Alert.changedTo(status: Status, mutedUntil: Long, by: String, now: Long): Alert {
    val closes = status == Status.DONE || mutedUntil == FOREVER
    return copy(status = status, mutedUntil = mutedUntil, closedAt = if (closes) now else 0, closedBy = if (closes) by else "")
}

/** A mute has run out. */
fun Alert.woken(now: Long) = copy(status = Status.OPEN, mutedUntil = 0, rangAt = now)

/**
 * A message arrived, [time] in the server's seconds. The next connection asks for everything
 * since then, which includes this message and any other of the same second.
 */
fun Topic.heard(id: String, time: Long) = copy(since = time, seen = (seen + (id to time)).filterValues { it >= time })

/**
 * The topic listens to another [server] or [name]; its alerts and history come along. What was
 * sent there before [now], in seconds, is not fetched. A back channel that lived on the server
 * left behind is switched off, as nothing says that it may be written on the new one.
 */
fun State.moved(id: String, server: String, name: String, now: Long): State {
    val old = topics.find { it.id == id } ?: return this
    val keepsBack = !old.losesBackChannel(server)
    val next = old.copy(
        server = server, name = name, since = now, seen = emptyMap(), lastBeat = 0,
        ackTopic = if (keepsBack) old.ackTopic else "",
        ackServer = if (keepsBack && old.ackServer != server) old.ackServer else "",
        ackSince = if (keepsBack) old.ackSince else 0,
    )
    if (next.id == id || topics.any { it.id == next.id }) return this
    return copy(
        topics = topics.map { if (it.id == id) next else it },
        alerts = alerts.map { if (it.topicId == id) it.copy(topicId = next.id, key = next.id + it.key.removePrefix(id)) else it },
        history = history.map { if (it.topicId == id) it.copy(topicId = next.id) else it },
    )
}

fun Topic.losesBackChannel(newServer: String) = ackTopic.isNotEmpty() && ackServer.isEmpty() && newServer != server

/** Whether a message has been dealt with before, even if its alert is gone by now. */
fun State.isReplay(topicId: String, key: String, id: String) =
    alerts.any { it.key == key && it.lastId == id } || topics.any { it.id == topicId && id in it.seen }

/** Removes the closed alerts. Those muted forever stay, or they would ring again. */
fun State.withoutClosed(): State {
    val (closed, kept) = alerts.partition { it.status == Status.DONE }
    return copy(
        alerts = kept,
        // Alerts from before [Topic.seen] existed must not come back either.
        topics = topics.map { topic ->
            val again = closed.filter { it.topicId == topic.id && it.time / 1000 >= topic.since }
            topic.copy(seen = topic.seen + again.associate { it.lastId to it.time / 1000 })
        },
    )
}

/** Statistics start afresh; alerts and topics stay. Alert times are whole seconds, so [now] is cut to one. */
fun State.withStatsReset(now: Long) = copy(history = emptyList(), statsSince = now / 1000 * 1000)

enum class Verdict { IGNORE, ACK, RELEASE }

/** Whether an acknowledgement or release, [sentAt] by the server's clock, changes this alert. */
fun Alert.judge(release: Boolean, by: String, at: Long, sentAt: Long): Verdict = when {
    // An older message belongs to an earlier round of the same incident.
    status == Status.DONE || sentAt < openedAt -> Verdict.IGNORE
    // Only the current holder's release counts.
    release -> if (status == Status.WORKING && by == ackBy && at > ackAt) Verdict.RELEASE else Verdict.IGNORE
    at <= releasedAt -> Verdict.IGNORE
    // Someone taking over is newer than the ack we know; echoes and replays are not.
    status == Status.WORKING && (by == ackBy || at <= ackAt) -> Verdict.IGNORE
    else -> Verdict.ACK
}

/**
 * How an alert is named on the back channel. [id] is derived from the title or sequence id,
 * so when the back channel is on another server than the alerts, only a hash goes there.
 */
fun incidentName(server: String, ackServer: String, id: String): String {
    if (ackServer == server) return id
    val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
    return "sha256:" + hash.take(16).joinToString("") { "%02x".format(it) }
}

const val OWN_TOPIC = "ntfyre"

/** Without the letters and digits that are easily mistaken for each other. */
private const val UNMISTAKABLE = "abcdefghjkmnpqrstuvwxyz23456789"

/** A back channel name for the public server: whoever knows it may write there, so nobody may guess it. */
fun publicBackChannel(topic: String, random: Random = SecureRandom()) =
    "ack-${topic.take(23)}-" + String(CharArray(12) { UNMISTAKABLE[random.nextInt(UNMISTAKABLE.length)] })

const val PUBLIC_SERVER = "https://ntfy.sh"

/** Home Wi-Fi is for servers that exist only there; the public one is reachable from anywhere. */
fun homeWifiPossible(server: String) = server != PUBLIC_SERVER

/** The app's alert about receiving nothing: a new one, or the current one moved up to [priority]. */
fun outageAlert(old: Alert?, priority: Int, message: String, now: Long, title: String = "Not receiving alerts"): Alert =
    if (old == null || old.status == Status.DONE) Alert(
        key = Alerts.CONNECTION, topicId = OWN_TOPIC, title = title, message = message,
        priority = priority, time = now, count = 1, status = Status.OPEN, mutedUntil = 0, lastId = "",
        rangAt = now, openedAt = now,
    ) else old.copy(title = title, priority = priority, message = message, time = now, rangAt = now)

/**
 * A sign of life: tagged "heartbeat" and of the lowest priority. It raises no alert and counts
 * nowhere. Anything more urgent with that tag is a real message.
 */
fun isHeartbeat(priority: Int, tags: List<String>) = priority == 1 && "heartbeat" in tags

/** "server" or "https://server" -> the server's URL, or null if it is none. Empty means ntfy.sh. */
fun serverUrl(input: String): String? {
    val host = input.trim().removePrefix("https://").removeSuffix("/").ifEmpty { "ntfy.sh" }
    if (':' == host.last() || "//" in host || host.any { it.isWhitespace() }) return null
    return "https://$host"
}

/**
 * "name", "server/name" or "https://server/name" -> server and topic name. A name on its own
 * is looked for on [defaultServer]; if that is no server, there is no telling where to go.
 */
fun parseTopic(input: String, defaultServer: String): Pair<String, String>? {
    val text = input.trim().removeSuffix("/").removePrefix("https://")
    val name = text.substringAfterLast('/')
    if (!name.matches(Regex("[-_A-Za-z0-9]{1,64}"))) return null
    val server = serverUrl(if ('/' in text) text.substringBeforeLast('/') else defaultServer)
    return server?.let { it to name }
}

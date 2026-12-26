package click.netzport.ntfyre

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Random

/*
 * What happens to an alert, and whether a message from the back channel counts. Free of
 * Android code, so that whole courses of events can be simulated in tests.
 */

/** [mine]: this phone does it, and waits for its message to come back, see [Alert.awaiting]. */
fun Alert.acknowledgedBy(by: String, at: Long, mine: Boolean) = copy(
    status = Status.WORKING,
    mutedUntil = 0,
    closedAt = 0,
    closedBy = "",
    ackBy = by,
    ackAt = at,
    firstAckAt = if (firstAckAt > 0) firstAckAt else at,
    releasedBy = "",
    awaiting = mine,
    mine = mine,
    takenFrom = if (status == Status.WORKING && ackBy != by) ackBy else "",
    rings = false,
)

/** Nobody is on it any more. [rang] is when this phone made that heard. */
fun Alert.handedBack(by: String, at: Long, rang: Long, mine: Boolean = false) = copy(
    status = Status.OPEN, ackBy = "", ackAt = 0, takenFrom = "", releasedAt = at, releasedBy = by, rangAt = rang,
    awaiting = mine, rings = priority == 5,
)

/**
 * Nobody can acknowledge without a back channel, so nothing is "in progress", and a message this
 * phone sent will not come back: waiting for it would make a later back channel ignore the others.
 */
fun Alert.withoutBackChannel() =
    if (status == Status.WORKING) copy(status = Status.OPEN, ackBy = "", ackAt = 0, firstAckAt = 0, takenFrom = "", awaiting = false)
    else copy(awaiting = false)

/** The message this phone sent has come back: from here on the stream decides again. */
fun Alert.confirmed() = copy(awaiting = false)

/** Closing and muting; muting forever counts as closing. */
fun Alert.changedTo(status: Status, mutedUntil: Long, by: String, now: Long): Alert {
    val closes = status == Status.DONE || mutedUntil == FOREVER
    return copy(
        status = status, mutedUntil = mutedUntil, closedAt = if (closes) now else 0, closedBy = if (closes) by else "",
        // Done is final for the round: no message of this phone that comes back changes it any more. Muted forever is
        // not: the echo is still to come, and would be taken for a new ack that ends the mute if nothing waited for it.
        awaiting = awaiting && status != Status.DONE,
        rings = false,
    )
}

/** A mute has run out. */
fun Alert.woken(now: Long) = copy(status = Status.OPEN, mutedUntil = 0, rangAt = now, rings = priority == 5)

/** What the siren went for when the app was stopped, by a restart of the phone or an update, and still has to go for. */
fun State.interrupted(): List<Alert> = active().alerts.filter { it.rings && it.status == Status.OPEN }

/** A mute that ended longer ago than this is not news: the alert opens again, but nothing rings. */
const val LATE_WAKE_MILLIS = 5 * 60_000L

/** An alert that is open again after its mute, and whether it comes [late], so that it makes no sound. */
data class Waking(val alert: Alert, val late: Boolean)

/**
 * Every muted alert whose mute has run out, the most urgent first. One that ended more than
 * [lateAfter] ago is late; the system alarm that ends a mute may itself come late, so only the
 * start of the service, which finds mutes that ended unseen, asks for a limit.
 */
fun State.waking(now: Long, lateAfter: Long = Long.MAX_VALUE): List<Waking> =
    active().alerts.filter { it.status == Status.MUTED && it.mutedUntil <= now }
        .sortedByDescending { it.priority }
        .map {
            val late = now - it.mutedUntil > lateAfter
            // What did not ring has not rung: the flood rules count only real sounds.
            Waking(if (late) it.woken(now).copy(rangAt = it.rangAt, rings = false) else it.woken(now), late)
        }

/**
 * A message arrived, [time] in the server's seconds. The next connection asks for everything
 * since then, which includes this message and any other of the same second.
 */
fun Topic.heard(id: String, time: Long) = copy(since = time, seen = (seen + (id to time)).filterValues { it >= time }.newest())

/** Far more than one second brings, but a limit: every entry is saved with every change. */
const val SEEN_LIMIT = 500

private fun Map<String, Long>.newest() =
    if (size <= SEEN_LIMIT) this else entries.toList().takeLast(SEEN_LIMIT).associate { it.key to it.value }

/**
 * The topic listens to another [server] or [name]; its alerts and history come along. What was
 * sent there before [now], in seconds, is not fetched. A back channel that lived on the server
 * left behind is switched off, as nothing says that it may be written on the new one.
 */
fun State.moved(id: String, server: String, name: String, now: Long): State {
    val old = topics.find { it.id == id } ?: return this
    val keepsBack = !old.losesBackChannel(server)
    val next = old.copy(
        server = server, name = name, since = now, seen = emptyMap(), lastBeat = 0, prevBeat = 0, beats = 0, firstBeat = 0, invite = "",
        ackTopic = if (keepsBack) old.ackTopic else "",
        ackServer = if (keepsBack && old.ackServer != server) old.ackServer else "",
        ackSince = if (keepsBack) old.ackSince else 0,
        ackLast = if (keepsBack) old.ackLast else "",
        ackSeen = if (keepsBack) old.ackSeen else "",
    )
    if (next.id == id || topics.any { it.id == next.id } || isBackChannel(server, name)) return this
    return copy(
        topics = topics.map { if (it.id == id) next else it },
        alerts = alerts.map { if (it.topicId == id) it.copy(topicId = next.id, key = next.id + it.key.removePrefix(id)) else it },
        history = history.map { if (it.topicId == id) it.copy(topicId = next.id) else it },
        outbox = outbox.map { if (it.key.startsWith("$id#")) it.copy(key = next.id + it.key.removePrefix(id)) else it },
        inbox = inbox.map { if (it.topicId == id) it.copy(topicId = next.id) else it },
    )
}

/** Subscribing to it would show the acknowledgements as alerts. A channel a move switches off does not count. */
fun State.isBackChannel(server: String, name: String) = topics.any { it.ackHost == server && it.ackTopic == name }

fun Topic.losesBackChannel(newServer: String) = ackTopic.isNotEmpty() && ackServer.isEmpty() && newServer != server

fun State.isOff(topicId: String) = topics.any { it.id == topicId && !it.enabled }

/** What there is to see and hear: without the switched-off topics, their alerts and history. */
fun State.active(): State {
    if (topics.all { it.enabled }) return this
    return copy(
        topics = topics.filter { it.enabled },
        alerts = alerts.filterNot { isOff(it.topicId) },
        history = history.filterNot { isOff(it.topicId) },
    )
}

/**
 * Switches a topic off or on again, at [now] in milliseconds. What was sent while it was off is
 * not fetched. Alerts are kept, and mutes that ran out meanwhile end without a sound. A siren that
 * went when it was switched off is over.
 */
fun State.switched(id: String, on: Boolean, now: Long): State {
    val old = topics.find { it.id == id }?.takeIf { it.enabled != on } ?: return this
    val next = if (on) old.copy(enabled = true, since = now / 1000, seen = emptyMap(), lastBeat = 0, prevBeat = 0, beats = 0, firstBeat = 0) else old.copy(enabled = false)
    return copy(
        topics = topics.map { if (it.id == id) next else it },
        alerts = alerts.map {
            when {
                it.topicId != id -> it
                on && it.status == Status.MUTED && it.mutedUntil <= now -> it.woken(now).copy(rings = false)
                else -> it.copy(rings = false)
            }
        },
    )
}

/**
 * Without a topic, and without all that would still ring, show or be sent for it. Its history stays
 * for the statistics.
 */
fun State.removed(id: String) = copy(
    topics = topics.filterNot { it.id == id },
    alerts = alerts.filterNot { it.topicId == id },
    outbox = outbox.filterNot { it.key.startsWith("$id#") },
    inbox = inbox.filterNot { it.topicId == id },
)

/** Whether a message has been dealt with before, even if its alert is gone by now. */
fun State.isReplay(topicId: String, key: String, id: String) =
    alerts.any { it.key == key && it.lastId == id } || topics.any { it.id == topicId && id in it.seen }

/** Removes the closed alerts. Those muted forever stay, or they would ring again. */
fun State.withoutClosed(): State {
    val (closed, kept) = alerts.partition { it.status == Status.DONE && !isOff(it.topicId) }
    return copy(
        alerts = kept,
        // Alerts from before [Topic.seen] existed must not come back either.
        topics = topics.map { topic ->
            val again = closed.filter { it.topicId == topic.id && it.time / 1000 >= topic.since }
            topic.copy(seen = (topic.seen + again.associate { it.lastId to it.time / 1000 }).newest())
        },
    )
}

/**
 * Statistics start afresh; alerts and topics stay. The alerts raised so far are marked instead
 * of comparing times, as theirs come from the server's clock.
 */
fun State.withStatsReset() = copy(history = emptyList(), alerts = alerts.map { it.copy(uncounted = true) })

const val ALERT_LIMIT = 300

/** The newest first. Beyond [limit] closed alerts go before any that still wait for somebody. */
fun List<Alert>.limited(limit: Int = ALERT_LIMIT): List<Alert> {
    val newest = sortedByDescending { it.time }
    if (newest.size <= limit) return newest
    return newest.sortedBy { it.status == Status.DONE }.take(limit).sortedByDescending { it.time }
}

/**
 * The alert a sender takes back by deleting or clearing [sequence], if it is still to be closed.
 * A message without a sequence id of its own is known by its message id.
 */
fun State.withdrawn(topicId: String, sequence: String): Alert? =
    alerts.find { it.topicId == topicId && (it.key == "$topicId#$sequence" || it.lastId == sequence) }
        ?.takeIf { it.status != Status.DONE }

/** Whether an ack or release of [alert] still waits to reach the back channel of its topic. */
fun State.unsent(alert: Alert): Boolean {
    val topic = topics.find { it.id == alert.topicId } ?: return false
    return outbox.any { it.key == alert.key && it.server == topic.ackHost && it.topic == topic.ackTopic }
}

/** A message as it came from the server; [time] is in its seconds. */
data class Message(
    val id: String,
    val sequence: String,
    val time: Long,
    val title: String,
    val text: String,
    val priority: Int,
    /** The sender wrote the text in Markdown. */
    val markdown: Boolean = false,
)

/** [ring] is the alert to announce, if any; [silent] if flood protection takes its sound. */
data class Received(val state: State, val ring: Alert? = null, val silent: Boolean = false)

/** A title as Grafana and Alertmanager write it: "[FIRING:1] name" or "[RESOLVED] name", maybe after an emoji. */
data class StateTitle(val resolved: Boolean, val name: String)

private val stateTitle = Regex("""[^\p{L}\p{N}\[]*\[(FIRING|RESOLVED)(?::\d+)?(?:, RESOLVED(?::\d+)?)?]\s+(.+)""")

/** Null for any other title. A group with something still firing is not resolved. */
fun stateTitle(title: String): StateTitle? =
    stateTitle.matchEntire(title.trim())?.destructured?.let { (state, name) -> StateTitle(state == "RESOLVED", name) }

/**
 * Updates share a sequence id; plain repeats are recognised by identical title. Without a
 * sequence id, what only differs in its firing state is the same alert.
 */
fun alertKey(topicId: String, message: Message): String {
    if (message.sequence != message.id) return "$topicId#${message.sequence}"
    val name = stateTitle(message.title)?.name ?: message.title.ifEmpty { message.text }
    return "$topicId#$name"
}

/** A message that says a problem is over. It is remembered, so that it cannot close a later round. */
data class Resolved(val state: State, val close: Alert? = null)

/**
 * What a "resolved" message does: nothing is raised, and the alert it names is to be closed.
 * One that was muted forever stays, or its next round would ring again.
 */
fun State.resolved(topicId: String, message: Message): Resolved {
    val topic = topics.find { it.id == topicId && it.enabled } ?: return Resolved(this)
    if (message.id in topic.seen) return Resolved(this)
    val key = alertKey(topicId, message)
    val alert = alerts.find { it.key == key }
        ?.takeIf { it.status != Status.DONE && it.mutedUntil != FOREVER }
    return Resolved(copy(topics = topics.map { if (it.id == topicId) it.heard(message.id, message.time) else it }), alert)
}

/** What a message does to the alerts. */
fun State.received(topicId: String, message: Message, now: Long): Received {
    // A connection may still deliver while its topic is being removed, moved or switched off.
    val topic = topics.find { it.id == topicId && it.enabled } ?: return Received(this)
    val (id, sequence) = message.id to message.sequence
    val key = alertKey(topicId, message)
    if (isReplay(topicId, key, id)) return Received(this)

    val time = message.time * 1000
    val title = message.title.ifEmpty { topic.shownName }
    val old = alerts.find { it.key == key }
    // Muted was the lesser problem, for a while: that it has become urgent is news. Forever means forever.
    val urgent = old != null && message.priority == 5 && old.priority < 5 && old.mutedUntil != FOREVER
    val muted = old?.status == Status.MUTED && old.mutedUntil > now && !urgent
    val status = when {
        muted -> Status.MUTED
        old?.status == Status.WORKING -> Status.WORKING
        else -> Status.OPEN
    }
    // A done alert that returns is reopened. Its return is news, so it may ring at once.
    val reopened = old?.status == Status.DONE
    val lastRang = if (old == null || reopened) 0 else old.rangAt
    val others = alerts.filterNot { it.key == key }
    val silent = status == Status.OPEN && Flood.silences(
        message.priority,
        lastRang,
        others.filter { it.topicId == topicId }.map { it.rangAt },
        now,
    )
    val alert = Alert(
        key = key,
        topicId = topicId,
        title = title,
        message = message.text,
        priority = message.priority,
        time = time,
        count = (old?.count ?: 0) + 1,
        status = status,
        mutedUntil = if (muted) old.mutedUntil else 0,
        lastId = id,
        rangAt = if (status == Status.OPEN && !silent) now else lastRang,
        reopened = reopened || old?.reopened == true,
        ackBy = if (status == Status.WORKING) old?.ackBy.orEmpty() else "",
        openedAt = if (old == null || reopened) time else old.openedAt,
        ackAt = if (status == Status.WORKING) old?.ackAt ?: 0 else 0,
        // Muted forever stays filed, however often it repeats.
        closedAt = if (status == Status.MUTED) old?.closedAt ?: 0 else 0,
        closedBy = if (status == Status.MUTED) old?.closedBy.orEmpty() else "",
        firstAckAt = if (reopened) 0 else old?.firstAckAt ?: 0,
        takenFrom = if (status == Status.WORKING) old?.takenFrom.orEmpty() else "",
        releasedAt = if (reopened) 0 else old?.releasedAt ?: 0,
        awaiting = !reopened && old?.awaiting == true,
        releasedBy = if (reopened || status == Status.WORKING) "" else old?.releasedBy.orEmpty(),
        mine = status == Status.WORKING && old?.mine == true,
        uncounted = !reopened && old?.uncounted == true,
        markdown = message.markdown,
        titled = message.title.isNotEmpty(),
        rings = status == Status.OPEN && message.priority == 5,
    )
    val next = copy(
        alerts = others + alert,
        history = history + Event(time, message.priority, topicId, silent, title),
        topics = topics.map { if (it.id == topicId) it.heard(id, message.time) else it },
    )
    return Received(next, alert.takeIf { status == Status.OPEN }, silent)
}

enum class Verdict { IGNORE, ACK, RELEASE, CONFIRM, CLOSE }

/**
 * What a message of the back channel does to this alert: [type] is "ack", "release" or "close". The stream is
 * the one history all phones read, so its order decides, and no clock does. What this phone did itself is
 * already applied; messages that come before its echo were sent before it and lose. Muting is no message: the
 * echo of what came before it still counts as such, and leaves the mute alone. A close is final for
 * the round, whatever came before it on this phone.
 */
fun Alert.judge(type: String, by: String): Verdict = when {
    status == Status.DONE -> Verdict.IGNORE
    type == "close" -> Verdict.CLOSE
    type == "release" -> when {
        awaiting && status != Status.WORKING && by == releasedBy -> Verdict.CONFIRM
        awaiting -> Verdict.IGNORE
        // Only the current holder's release counts.
        status == Status.WORKING && by == ackBy -> Verdict.RELEASE
        else -> Verdict.IGNORE
    }
    awaiting && status != Status.OPEN && by == ackBy -> Verdict.CONFIRM
    awaiting -> Verdict.IGNORE
    // Nothing new to the one who holds it already.
    status == Status.WORKING && by == ackBy -> Verdict.IGNORE
    else -> Verdict.ACK
}

/** Where a message of the back channel stands to the round of an alert, see [roundOf]. */
enum class Round { PAST, CURRENT, COMING }

/**
 * An alert that comes back after it was done is a new round. A phone knows where a round began only if it saw
 * the alert come back ([Alert.reopened]); otherwise [Alert.openedAt] is merely when it first saw the alert,
 * which may be later than the start, so that proves nothing. When this cannot be told apart, a message does not count. A message names the round its sender
 * knows ([round], when the sender [fresh]ly saw it begin) and when the server took it ([sentAt]).
 */
fun Alert.roundOf(round: Long, fresh: Boolean, sentAt: Long) = when {
    // The sender has seen a round begin that this phone has not seen yet.
    fresh && round > openedAt -> Round.COMING
    // The sender saw a round begin that is not the one this phone is in. Seen for the first time, this phone may
    // be in the same round that began earlier, but it cannot tell that from a new round: not to apply is the safe
    // way, as a stale close or ack must not silence a new alarm.
    fresh -> if (round == openedAt) Round.CURRENT else Round.PAST
    // Nothing of this phone is known to be earlier.
    !reopened -> Round.CURRENT
    // The sender does not know where its round began: it counts if the server took it after this round began.
    sentAt >= openedAt -> Round.CURRENT
    else -> Round.PAST
}

/** Closed by another phone: final, so nothing is awaited any more. */
fun Alert.closedByOther(by: String, now: Long) = changedTo(Status.DONE, 0, by, now)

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

/** Messages of back channels kept for alerts that are not there yet; the oldest go first. */
const val INBOX_LIMIT = 200

/** Messages kept that no alert waits for any more, see [queued]; the oldest go first. */
const val OUTBOX_LIMIT = 200

/** The state with a message in its outbox, and how many others had to go for it without being sent. */
data class Queued(val state: State, val lost: Int)

private fun Outgoing.type() = runCatching { JSONObject(body).optString("ntfyre") }.getOrDefault("")

/**
 * Puts [message] into the outbox. It takes the place of what still waits there about the same alert, as the
 * others end up the same without it: an ack holds whatever came before, and a release or a close needs only
 * what came since the last ack. That leaves three messages for an alert at the most. What tells about an alert that is not closed
 * is never dropped, or this phone would show, and wait for, what the others never hear of. The limit
 * is for the rest: alerts that are closed or gone, and channels no longer in use.
 */
fun State.queued(message: Outgoing): Queued {
    val (same, others) = outbox.partition { it.key == message.key && it.server == message.server && it.topic == message.topic }
    val before = if (message.type() == "ack") emptyList() else same.drop(same.indexOfLast { it.type() == "ack" }.coerceAtLeast(0))
    val waiting = others + before + message
    val pending = alerts.filter { it.status != Status.DONE }.associateBy { it.key }
    val channels = topics.associate { it.id to (it.ackHost to it.ackTopic) }
    fun needed(entry: Outgoing) = pending[entry.key]?.let { channels[it.topicId] == entry.server to entry.topic } == true
    var surplus = waiting.count { !needed(it) } - OUTBOX_LIMIT
    val kept = waiting.filter { needed(it) || surplus-- <= 0 }
    return Queued(copy(outbox = kept), waiting.size - kept.size)
}

/** What a server answered to a message; [retryAfter] in seconds, if it said when to come back. */
data class Reply(val code: Int, val retryAfter: Long? = null)

/** What "Retry-After" asks for, which is a number of seconds or a date; null if it is neither. [now] in milliseconds. */
fun secondsToWait(retryAfter: String?, now: Long): Long? {
    val text = retryAfter?.trim() ?: return null
    text.toLongOrNull()?.let { return it }
    val date = runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME) }.getOrNull() ?: return null
    return date.toEpochSecond() - now / 1000
}

/**
 * A back channel that refused a message with [code]: nothing is sent there before [until], unless the
 * login has changed since. Of that only the hash code is kept.
 */
data class Refusal(val code: Int, val login: Int, val wait: Long, val until: Long) {
    fun holds(now: Long, login: Int) = now < until && login == this.login
}

private const val FIRST_REFUSAL_MILLIS = 60_000L
private const val LONGEST_REFUSAL_MILLIS = 60 * 60_000L

/** Waits twice as long after every refusal, up to an hour; longer than that not even if the server asks for it. */
fun refusal(before: Refusal?, reply: Reply, login: Int, now: Long): Refusal {
    val wait = before?.takeIf { it.login == login }?.let { (it.wait * 2).coerceAtMost(LONGEST_REFUSAL_MILLIS) } ?: FIRST_REFUSAL_MILLIS
    val asked = (reply.retryAfter ?: 0).coerceIn(0, LONGEST_REFUSAL_MILLIS / 1000) * 1000
    return Refusal(reply.code, login, wait, now + maxOf(wait, asked))
}

/** Without the letters and digits that are easily mistaken for each other. */
private const val UNMISTAKABLE = "abcdefghjkmnpqrstuvwxyz23456789"

/** A back channel name for the public server: whoever knows it may write there, so nobody may guess it. */
fun publicBackChannel(topic: String, random: Random = SecureRandom()) =
    "ack-${topic.take(23)}-" + String(CharArray(12) { UNMISTAKABLE[random.nextInt(UNMISTAKABLE.length)] })

const val PUBLIC_SERVER = "https://ntfy.sh"

/** Home Wi-Fi is for servers that exist only there; the public one is reachable from anywhere. */
fun homeWifiPossible(server: String) = !isPublic(server)

/** The app's alert about receiving nothing: a new one, or the current one moved up to [priority]. */
fun outageAlert(
    old: Alert?, priority: Int, message: String, now: Long, title: String = "Not receiving alerts", about: String = "",
): Alert =
    if (old == null || old.status == Status.DONE) Alert(
        key = Alerts.CONNECTION, topicId = OWN_TOPIC, title = title, message = message,
        priority = priority, time = now, count = 1, status = Status.OPEN, mutedUntil = 0, lastId = "",
        rangAt = now, openedAt = now, about = about, rings = priority == 5,
    ) else old.copy(title = title, priority = priority, message = message, time = now, rangAt = now, about = about, rings = priority == 5)

/**
 * A sign of life: tagged "heartbeat" and of the lowest priority. It raises no alert and counts
 * nowhere. Anything more urgent with that tag is a real message.
 */
fun isHeartbeat(priority: Int, tags: List<String>) = priority == 1 && "heartbeat" in tags

/** Marks a message that offers a back channel to the others reading the alerts. */
const val INVITE_TAG = "ntfyre-invite"

/** Like a sign of life: anything more urgent with that tag is a real message. */
fun isInvite(priority: Int, tags: List<String>) = priority == 1 && INVITE_TAG in tags

/** The text of an invitation, readable in any ntfy client. The channel comes last. */
fun inviteText(server: String, name: String) =
    "Ntfyre: to see who takes these alerts, join the response channel ${topicId(server, name)}"

/**
 * The back channel an invitation offers to [topic], or null if it must not be asked about.
 * Anyone who may write alerts can send one, so only the server of the alerts and ntfy.sh count.
 */
fun State.offered(topic: Topic, url: String): Pair<String, String>? {
    if (!url.startsWith("https://")) return null
    val name = url.substringAfterLast('/')
    val named = serverUrl(url.substringBeforeLast('/')) ?: return null
    val server = when (named) {
        serverUrl(topic.server) -> topic.server
        PUBLIC_SERVER -> PUBLIC_SERVER
        else -> return null
    }
    // A subscribed topic cannot be a back channel, and the one in use needs no joining.
    if (!isTopicName(name) || topics.any { it.id == topicId(server, name) }) return null
    if (topic.ackHost == server && topic.ackTopic == name) return null
    return server to name
}

/** An invitation arrived. It raises no alert and counts nowhere; a usable one waits for an answer. */
fun State.invited(topicId: String, id: String, time: Long, text: String): State {
    val topic = topics.find { it.id == topicId && it.enabled } ?: return this
    // Answered before: a new connection brings the last second again.
    if (id in topic.seen) return this
    val offer = offered(topic, text.trim().substringAfterLast(' '))
    val next = topic.heard(id, time).let { if (offer == null) it else it.copy(invite = topicId(offer.first, offer.second)) }
    return copy(topics = topics.map { if (it.id == topicId) next else it })
}

/** Uses [name] on [server] for acknowledgements from [now], in seconds. */
fun Topic.joined(server: String, name: String, now: Long) =
    copy(ackTopic = name, ackServer = if (server == this.server) "" else server, ackSince = now, ackLast = "", ackSeen = "", invite = "")

private val messageId = Regex("[A-Za-z0-9_-]{1,64}")

/**
 * The back channel gave a message with [id] sent at [time], in seconds. Null if it was read before:
 * the server resumes after the second of the last id, so what came in that second returns.
 */
fun Topic.read(id: String, time: Long): Topic? {
    // The id goes into an address: only what the server makes ids of.
    if (!messageId.matches(id)) return copy(ackSince = time)
    val seen = ackSeen.split(",").filter { it.isNotEmpty() }
    if (time == ackSince && id in seen) return null
    return copy(ackSince = time, ackLast = id, ackSeen = (if (time == ackSince) seen + id else listOf(id)).joinToString(","))
}

private val topicName = Regex("[-_A-Za-z0-9]{1,64}")

fun isTopicName(name: String) = topicName.matches(name)

fun topicId(server: String, name: String) = "$server/$name"

/** A server or topic URL without its scheme, for display. */
fun hostOf(url: String) = url.substringAfter("://")

/** The server wants a login, or a better one. */
fun needsLogin(status: Int?) = status == 401 || status == 403

/** Host or IPv6 address, port and path. Nothing that could make a URL mean another server. */
private val serverAddress = Regex(
    """([\p{L}\p{N}_-]+(?:\.[\p{L}\p{N}_-]+)*|\[[0-9A-Fa-f:.]+\])\.?(?::(\d{1,5}))?((?:/[A-Za-z0-9._~-]+)*)""",
)

/**
 * "server" or "https://server" -> the server's URL in one spelling, or null if it is none.
 * Empty means ntfy.sh. One spelling matters: whether a server is public is decided by it.
 */
fun serverUrl(input: String): String? {
    val text = input.trim().replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "").removeSuffix("/")
    if (text.isEmpty()) return PUBLIC_SERVER
    val (host, port, path) = serverAddress.matchEntire(text)?.destructured ?: return null
    val number = port.toIntOrNull()
    if (number != null && number !in 1..65535) return null
    val suffix = if (number == null || number == 443) "" else ":$number"
    return "https://${host.lowercase()}$suffix$path"
}

/** Also true for a spelling of it that was stored before there was only one. */
fun isPublic(server: String) = serverUrl(server) == PUBLIC_SERVER

/**
 * "name", "server/name" or "https://server/name" -> server and topic name. A name on its own
 * is looked for on [defaultServer]; if that is no server, there is no telling where to go.
 */
fun parseTopic(input: String, defaultServer: String): Pair<String, String>? {
    val text = input.trim().removeSuffix("/")
    val name = text.substringAfterLast('/')
    if (!isTopicName(name)) return null
    val server = serverUrl(if ('/' in text) text.substringBeforeLast('/') else defaultServer)
    return server?.let { it to name }
}

/** ntfy's own rule for user names, and no leading "-" that would pass for an option. */
private val userName = Regex("[_.+@A-Za-z0-9][-_.+@A-Za-z0-9]*")

/**
 * The command that grants write access, to be run on the server. [account] may come from the
 * server itself, so anything a shell could read as more than a name is left out.
 */
fun accessCommand(account: String?, topic: String) =
    "ntfy access ${account?.takeIf(userName::matches) ?: "USER"} $topic rw"

data class TestMessage(val title: String, val priority: Int, val text: String)

/**
 * Quiet, normal and urgent. Never priority 5: a button must not set off sirens on other phones.
 * Public topics are readable by anyone, so every message says where it comes from.
 */
val testMessages = listOf(
    TestMessage("Ntfyre test: quiet", 2, "Sent from Ntfyre. Priority 2, nothing to hear."),
    TestMessage("Ntfyre test: normal", 3, "Sent from Ntfyre. Priority 3, a notification."),
    TestMessage("Ntfyre test: urgent", 4, "Sent from Ntfyre. Priority 4, a notification with sound."),
)

/** A sign of life sent at [time]. One that is not newer than the last changes nothing. */
fun Topic.beaten(time: Long): Topic =
    if (time <= lastBeat) this
    else copy(lastBeat = time, prevBeat = lastBeat, beats = beats + 1, firstBeat = if (firstBeat == 0L) time else firstBeat)

/** Any message proves that the sender of [topicId] is there, see [beaten]. */
fun State.alive(topicId: String, time: Long) =
    copy(topics = topics.map { if (it.id == topicId) it.beaten(time) else it })

/** Runs [block]; an exception is reported to [onError] and does not get further, so that one bad message is skipped. */
inline fun skipping(onError: (Exception) -> Unit, block: () -> Unit) {
    try { block() } catch (e: Exception) { onError(e) }
}

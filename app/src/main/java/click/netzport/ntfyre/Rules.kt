package click.netzport.ntfyre

import java.security.MessageDigest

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

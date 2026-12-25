package click.netzport.ntfyre

import java.net.URL
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** A topic name nobody guesses: on a public server, knowing it is all it takes to read and write. */
fun suggestedTopicName(random: Random = SecureRandom().asKotlinRandom()): String =
    "alerts-" + String(CharArray(10) { "abcdefghijkmnpqrstuvwxyz23456789".random(random) })

/** Whether a topic can not be added, as it is there already or is a response channel. */
fun State.isTaken(server: String, name: String) = topics.any { it.id == topicId(server, name) } || isBackChannel(server, name)

/** Server and name of a topic that is typed but not added yet; the [suggestion] the field came with is nobody's wish. */
fun State.unsubscribed(input: String, suggestion: String): Pair<String, String>? =
    if (input == suggestion) null else parseTopic(input, defaultServer)?.takeUnless { (server, name) -> isTaken(server, name) }

/** What the assistant sends to try a topic; the [nonce] tells it apart from earlier tries. */
fun setupTestText(nonce: String) = "It works. Sent by the Ntfyre setup, $nonce."

/** Whether the test with [nonce] has arrived on this phone. */
fun State.testArrived(topicId: String, nonce: String) = alerts.any { it.topicId == topicId && nonce in it.message }

/**
 * Whether a ping that started at [since] or later (both on the clock of [Ping.startedAt]) has come back.
 * The round trip of an earlier one says nothing about the channel now.
 */
fun Ping.answeredSince(since: Long) = !waiting && !lost && roundTrip != null && (startedAt ?: Long.MIN_VALUE) >= since

/** The command that sends an alert from a shell. With a login the sender has to fill in theirs. */
fun alertCommand(server: String, name: String, login: Boolean) =
    "curl ${if (login) "-u USER:PASSWORD " else ""}-H \"Title: Test for Ntfyre\" -H \"Priority: 3\" -d \"It works\" $server/$name"

/** HTTP status of reading from [url], or null if the server cannot be reached. Nothing is published. */
fun statusOf(url: String, login: String?): Int? = runCatching {
    val connection = Http.open(URL(url), login, setup = {
        it.connectTimeout = 10_000
        it.readTimeout = 10_000
    })
    connection.responseCode.also { connection.disconnect() }
}.getOrNull()

/** Whether the server answers at all; ntfy says so under this address. */
fun serverStatus(server: String, login: String?) = statusOf("$server/v1/health", login)

/** Whether the topic may be read with this login. */
fun topicStatus(server: String, name: String, login: String?) = statusOf("$server/$name/json?poll=1&since=1s", login)

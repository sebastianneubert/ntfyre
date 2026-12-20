package click.netzport.ntfyre

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What the connections and alarms did, to be read after a case that has no obvious reason: the
 * log of Android is gone by then. Never holds passwords, tokens or texts of messages.
 */
object History {
    private const val MAX = 500

    /** One thread, so that the entries keep their order and nobody waits for the disk. */
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(context: Context) = File(context.filesDir, "history.txt")

    fun add(context: Context, entry: String) {
        val file = file(context.applicationContext)
        val now = Clock.now()
        writer.execute {
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(Date(now))
            quietly { file.writeText(appended(read(file), "$time $entry", MAX).joinToString("\n")) }
        }
    }

    fun clear(context: Context) {
        val file = file(context.applicationContext)
        writer.execute { file.delete() }
    }

    private fun read(file: File) = if (file.exists()) file.readLines() else emptyList()

    /**
     * Hands the version of the app and everything that is kept to [use], on the main thread. Reading
     * waits its turn behind what is still to be written, so nobody waits for it on the screen.
     */
    private fun collect(context: Context, use: (List<String>) -> Unit) {
        val file = file(context.applicationContext)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        writer.execute {
            quietly {
                val lines = listOf("Ntfyre $version") + read(file)
                context.mainExecutor.execute { quietly { use(lines) } }
            }
        }
    }

    /**
     * Opens a new issue with the history in the browser. The repository is public, so servers and
     * topics get other names, and nothing is sent before the user does so there.
     */
    fun report(context: Context) = collect(context) { lines ->
        val url = issueUrl(lines.map { redacted(it, Store.state.value.topics) })
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }

    /** Opens the share sheet with everything that is kept. */
    fun share(context: Context) = collect(context) { lines ->
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
        context.startActivity(Intent.createChooser(send, null))
    }
}

/**
 * [error] without the port the phone took for this attempt, so that the same failure is written down
 * once. The port of the server stays: another one is another failure.
 */
fun failureKind(error: String) = error.replace(Regex("""(from /\S+) \(port \d+\)"""), "$1")

/**
 * What to write down about a pause between two attempts that took [actual] instead of [planned]
 * milliseconds, null if it was about as long as meant. A pause does not run on while the phone sleeps.
 */
fun latePause(planned: Long, actual: Long): String? =
    if (actual - planned < LATE_PAUSE) null else "paused ${actual / 1000} s instead of ${planned / 1000} s"

private const val LATE_PAUSE = 2 * 60_000L

/** [lines] with [line] at the end, without the oldest ones beyond [max]. An entry is one line. */
fun appended(lines: List<String>, line: String, max: Int) = (lines + line.replace('\n', ' ').take(MAX_LINE)).takeLast(max)

/** An error can bring a whole certificate with it; its start says enough. */
private const val MAX_LINE = 300

/**
 * [line] without what tells where to reach the user: a topic name on the public server is all it
 * takes to write to it.
 */
fun redacted(line: String, topics: List<Topic>): String {
    val servers = topics.flatMap { listOf(it.server, it.ackHost) }.distinct().filterNot(::isPublic)
    val names = topics.flatMap { listOf(it.name, it.ackTopic) }.filter { it.isNotEmpty() }.distinct()
    var text = line
    // The longest first: one name may be the start of another.
    servers.withIndex().sortedByDescending { it.value.length }.forEach { (i, server) ->
        text = text.replace(server, "server${i + 1}").replace(hostOf(server), "server${i + 1}")
    }
    names.withIndex().forEach { (i, name) ->
        text = text.replace(Regex("/${Regex.escape(name)}(?![-_A-Za-z0-9])"), "/topic${i + 1}")
    }
    return text
        .replace(Regex("""(?<!\w)(server\d+)/(?!topic\d)[-_A-Za-z0-9]+"""), "$1/<topic>")
        // What is left belongs to topics that have been removed since.
        .replace(Regex("""https://ntfy\.sh/(?!topic\d)[-_A-Za-z0-9]+"""), "https://ntfy.sh/<topic>")
        .replace(Regex("""https?://(?!ntfy\.sh)[^\s"]+"""), "<url>")
        .replace(Regex("""host "(?!server\d)[^"]+\""""), "host \"<host>\"")
        .replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "<address>")
        .replace(Regex("""(?<![\w:])([0-9a-fA-F]{0,4}:){3,}[0-9a-fA-F]{0,4}"""), "<address>")
        // Any other name of a host, as a certificate lists them; class names of errors stay.
        .replace(Regex("""(?<![\w.-])(?!(java|javax|android|kotlin)\.)(?!ntfy\.sh\b)(?:[\w-]+\.)+[A-Za-z]{2,}\b"""), "<host>")
}

/** A link to a new issue holding the newest of [lines] that fit: GitHub refuses longer ones. */
fun issueUrl(lines: List<String>, max: Int = 7000): String {
    fun url(kept: List<String>): String {
        val body = "What happened, and when?\n\n\n```\n" + kept.joinToString("\n") + "\n```\n"
        return "$REPOSITORY/issues/new?title=${encoded("Report from the app")}&body=${encoded(body)}"
    }
    // The first line names the version and stays.
    var from = 1
    while (from < lines.size && url(lines.take(1) + lines.drop(from)).length > max) from++
    return url(lines.take(1) + lines.drop(from))
}

private const val REPOSITORY = "https://github.com/sebastianneubert/ntfyre"

private fun encoded(text: String) = URLEncoder.encode(text, "UTF-8")

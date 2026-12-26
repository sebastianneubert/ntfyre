package click.netzport.ntfyre

import android.system.ErrnoException
import android.system.OsConstants
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * Plain HTTP with redirects done by hand, so that a login never leaves the server it belongs to.
 */
object Http {
    const val MAX_REDIRECTS = 5

    private val redirects = setOf(301, 302, 303, 307, 308)

    private fun port(url: URL) = if (url.port == -1) url.defaultPort else url.port

    /** Same scheme, host and port: the only place where a login may be sent. */
    fun sameOrigin(a: URL, b: URL) =
        a.protocol == b.protocol && a.host.equals(b.host, ignoreCase = true) && port(a) == port(b)

    /**
     * Opens [url] and reads the status line. With a [login], a redirect is followed only within
     * the same origin; the login is sent there and nowhere else. Without one, any redirect is followed.
     * A request with a [body] follows only 307 and 308, which keep method and body.
     * [onOpen] sees each connection before it waits for the response, so that it can be cancelled.
     * The caller reads and closes the returned connection.
     */
    fun open(
        url: URL,
        login: String? = null,
        body: ByteArray? = null,
        onOpen: (HttpURLConnection) -> Unit = {},
        setup: (HttpURLConnection) -> Unit = {},
    ): HttpURLConnection {
        var target = url
        repeat(MAX_REDIRECTS + 1) {
            val connection = target.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            setup(connection)
            if (login != null && sameOrigin(url, target)) connection.setRequestProperty("Authorization", login)
            onOpen(connection)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            val allowed = code in redirects && (body == null || code == 307 || code == 308)
            val next = if (allowed) connection.getHeaderField("Location")?.let { runCatching { URL(target, it) }.getOrNull() } else null
            if (next == null || (login != null && !sameOrigin(url, next))) return connection
            connection.disconnect()
            target = next
        }
        throw IOException("Too many redirects")
    }

    private const val WHY_TIMEOUT_MILLIS = 5_000

    private fun errno(error: Throwable): String? =
        generateSequence(error) { it.cause }.filterIsInstance<ErrnoException>().firstOrNull()?.let { OsConstants.errnoName(it.errno) }

    /**
     * Why the server of [url] could not be connected to, such as ECONNREFUSED (nothing listens there) or
     * ENETUNREACH (no way to it). Android's HTTP client puts an exception without the cause in place of
     * the real one, so that is asked for once more, by a plain connection over which nothing is sent.
     * Null if that connection works.
     */
    fun whyNotConnected(url: URL, error: ConnectException): String? = errno(error) ?: try {
        // The client tries all addresses and reports the last.
        val address = InetAddress.getAllByName(url.host).last()
        Socket().use { it.connect(InetSocketAddress(address, port(url)), WHY_TIMEOUT_MILLIS) }
        null
    } catch (e: IOException) {
        errno(e) ?: e.javaClass.simpleName
    }
}

/**
 * The open connection of each job, so that dropping a job can cut it off at once. Registering and
 * dropping share a lock, so a connection opened just after its job was dropped is closed at once and
 * the job told to stop, and no connection stays open until its read timeout.
 */
class Connections {
    private val open = mutableMapOf<String, HttpURLConnection>()

    /** Remembers [connection] for [job]; if the job is no longer [active], closes it and throws a cancellation. */
    fun register(job: String, connection: HttpURLConnection, active: () -> Boolean) {
        val stale = synchronized(this) {
            val stale = !active()
            if (!stale) open[job] = connection
            stale
        }
        if (stale) {
            connection.disconnect()
            throw kotlinx.coroutines.CancellationException("$job was dropped")
        }
    }

    /** Forgets the connection of [job] and returns it, to be closed by the caller. [stop] runs under the same lock. */
    fun drop(job: String, stop: () -> Unit = {}): HttpURLConnection? = synchronized(this) {
        stop()
        open.remove(job)
    }

    fun all(): List<HttpURLConnection> = synchronized(this) { open.values.toList() }
}

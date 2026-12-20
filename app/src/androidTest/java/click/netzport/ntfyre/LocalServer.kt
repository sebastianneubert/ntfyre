package click.netzport.ntfyre

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Just enough of an HTTP server on the device, standing in for ntfy. */
class LocalServer : AutoCloseable {
    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String, val at: Long)

    /** [keepOpen] leaves the answer unfinished, as ntfy does with a stream. */
    class Answer(val status: Int = 200, val body: String = "", val keepOpen: Boolean = false)

    val requests = CopyOnWriteArrayList<Request>()

    @Volatile
    var answer: (Request) -> Answer = { Answer() }

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val open = CopyOnWriteArrayList<Socket>()
    val url = "http://127.0.0.1:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                open += client
                thread(isDaemon = true) { runCatching { serve(client) } }
            }
        }
    }

    private fun InputStream.line(): String {
        val line = StringBuilder()
        while (true) {
            val next = read()
            if (next == -1 || next == '\n'.code) return line.toString().trimEnd('\r')
            line.append(next.toChar())
        }
    }

    private fun serve(client: Socket) {
        val input = client.getInputStream()
        val (method, path) = input.line().split(' ').let { it[0] to it[1] }
        val headers = generateSequence { input.line().takeIf { it.isNotEmpty() } }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
        var read = 0
        while (read < body.size) read += input.read(body, read, body.size - read).also { check(it >= 0) }
        val request = Request(method, path, headers, String(body), System.currentTimeMillis())
        requests += request
        val answer = answer(request)
        val output = client.getOutputStream()
        // Without a length, the answer ends when the connection does.
        output.write("HTTP/1.1 ${answer.status} X\r\nConnection: close\r\n\r\n${answer.body}".toByteArray())
        output.flush()
        if (!answer.keepOpen) client.close()
    }

    override fun close() {
        socket.close()
        open.forEach { runCatching { it.close() } }
    }
}

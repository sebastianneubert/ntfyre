package click.netzport.ntfyre

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

class AuditTest {
    @Test fun theEarlyCacheKeepsTheNewest() {
        val early = mutableMapOf<String, Pair<String, Long>>()
        (1..10).forEach { early["k$it"] = "m" to it.toLong() }
        early.keepNewest(3)
        assertEquals(setOf("k8", "k9", "k10"), early.keys)
        early.keepNewest(5)
        assertEquals(3, early.size)
    }

    @Test fun aBadMessageIsSkippedAndTheNextOneStillCounts() {
        val errors = mutableListOf<String>()
        val handled = mutableListOf<Int>()
        listOf(1, 2, 3).forEach { n ->
            skipping({ errors += it.message.orEmpty() }) {
                if (n == 2) error("bad $n")
                handled += n
            }
        }
        assertEquals(listOf(1, 3), handled)
        assertEquals(listOf("bad 2"), errors)
    }

    private fun serving(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { handler(it); it.close() }
            start()
        }

    @Test fun aLoginIsNotSentAlongARedirect() {
        val seen = AtomicReference<String?>(null)
        val elsewhere = serving { seen.set(it.requestHeaders.getFirst("Authorization") ?: "none"); it.sendResponseHeaders(200, -1) }
        val first = serving {
            it.responseHeaders.add("Location", "http://127.0.0.1:${elsewhere.address.port}/topic")
            it.sendResponseHeaders(307, -1)
        }
        val server = "http://127.0.0.1:${first.address.port}"
        val before = Store.state.value
        try {
            Store.state.value = before.copy(logins = mapOf(server to "Bearer secret"))
            val code = BackChannel.post(server, "topic", "hello")
            assertEquals(307, code)
            assertNull("the login must not reach the other host", seen.get())
        } finally {
            Store.state.value = before
            first.stop(0)
            elsewhere.stop(0)
        }
    }
}

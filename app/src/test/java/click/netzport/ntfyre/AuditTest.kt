package click.netzport.ntfyre

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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

    @Test fun aLoginFollowsARedirectWithinTheSameServer() {
        val seen = AtomicReference<String?>(null)
        val server = serving {
            if (it.requestURI.path == "/old") {
                it.responseHeaders.add("Location", "/topic")
                it.sendResponseHeaders(307, -1)
            } else {
                seen.set(it.requestHeaders.getFirst("Authorization") ?: "none")
                it.sendResponseHeaders(200, -1)
            }
        }
        val base = "http://127.0.0.1:${server.address.port}"
        val before = Store.state.value
        try {
            Store.state.value = before.copy(logins = mapOf(base to "Bearer secret"))
            assertEquals(200, BackChannel.post(base, "old", "hello"))
            assertEquals("Bearer secret", seen.get())
        } finally {
            Store.state.value = before
            server.stop(0)
        }
    }

    @Test fun withoutALoginARedirectToAnotherHostIsFollowed() {
        val elsewhere = serving { it.sendResponseHeaders(200, -1) }
        val first = serving {
            it.responseHeaders.add("Location", "http://127.0.0.1:${elsewhere.address.port}/topic")
            it.sendResponseHeaders(307, -1)
        }
        try {
            assertEquals(200, BackChannel.post("http://127.0.0.1:${first.address.port}", "topic", "hello"))
        } finally {
            first.stop(0)
            elsewhere.stop(0)
        }
    }

    @Test fun aRedirectLoopEndsWithoutAnAnswer() {
        val server = serving {
            it.responseHeaders.add("Location", "/again")
            it.sendResponseHeaders(307, -1)
        }
        try {
            assertNull(BackChannel.post("http://127.0.0.1:${server.address.port}", "topic", "hello"))
        } finally {
            server.stop(0)
        }
    }

    @Test fun onlyTheSameSchemeHostAndPortCountAsTheSameOrigin() {
        fun same(a: String, b: String) = Http.sameOrigin(java.net.URL(a), java.net.URL(b))
        assertTrue(same("https://ntfy.sh/a", "https://NTFY.sh:443/b"))
        assertFalse(same("https://ntfy.sh/a", "http://ntfy.sh/a"))
        assertFalse(same("https://ntfy.sh/a", "https://other.sh/a"))
        assertFalse(same("https://ntfy.sh/a", "https://ntfy.sh:8443/a"))
    }

    private class Fake : java.net.HttpURLConnection(java.net.URL("http://127.0.0.1/")) {
        var closed = false
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
    }

    @Test fun aConnectionOpenedAfterItsJobWasDroppedIsClosedAtOnce() {
        val connections = Connections()
        var active = true
        val old = Fake()
        connections.register("job", old) { active }
        // The job is dropped between two redirects: its connection is forgotten and the job cancelled.
        val dropped = connections.drop("job") { active = false }
        assertEquals(old, dropped)
        val next = Fake()
        val thrown = runCatching { connections.register("job", next) { active } }.exceptionOrNull()
        assertTrue(thrown is kotlinx.coroutines.CancellationException)
        assertTrue("the late connection must be closed", next.closed)
        assertTrue("and not remembered", connections.all().isEmpty())
    }

    @Test fun aLiveJobKeepsItsConnection() {
        val connections = Connections()
        val one = Fake()
        connections.register("job", one) { true }
        assertEquals(listOf<java.net.HttpURLConnection>(one), connections.all())
        assertEquals(one, connections.drop("job"))
        assertTrue(connections.all().isEmpty())
    }
}

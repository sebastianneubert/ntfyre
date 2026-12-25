package click.netzport.ntfyre

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.random.Random

class SetupTest {
    @Test fun aSuggestedTopicIsAValidNameNobodyGuesses() {
        val name = suggestedTopicName(Random(1))
        assertTrue(isTopicName(name))
        assertTrue(name.startsWith("alerts-") && name.length == 17)
        assertNotEquals(suggestedTopicName(), suggestedTopicName())
    }

    // Reported as #105: "Next" dropped a topic that was not added. Now it adds what is in the field.
    @Test fun whatIsInTheFieldCanBeAddedUnlessItIsThereAlready() {
        val state = State(topics = listOf(Topic("https://ntfy.sh", "disk", 0, 0, since = 0, ackTopic = "back")), defaultServer = "my.server")
        assertEquals("https://my.server" to "door", state.addable("door"))
        assertEquals("https://ntfy.sh" to "door", state.addable("https://ntfy.sh/door"))
        assertEquals(17, state.addable(suggestedTopicName())?.second?.length)
        // Not a topic, there already, a response channel.
        listOf("", "no topic", "https://ntfy.sh/disk", "https://ntfy.sh/back").forEach {
            assertEquals(null, state.addable(it))
        }
    }

    @Test fun theTestIsRecognisedByItsNonceInItsOwnTopicOnly() {
        val alert = outageAlert(null, 3, setupTestText("abc12345"), 0).copy(topicId = "t")
        val state = State(alerts = listOf(alert))
        assertTrue(state.testArrived("t", "abc12345"))
        assertEquals(false, state.testArrived("t", "other123"))
        assertEquals(false, state.testArrived("u", "abc12345"))
    }

    @Test fun theCommandNamesNtfyreAndLeavesTheLoginToTheSender() {
        val command = alertCommand("https://ntfy.sh", "abc", login = false)
        assertTrue(command.endsWith(" https://ntfy.sh/abc") && "Ntfyre" in command && "-u " !in command)
        assertTrue("-u USER:PASSWORD " in alertCommand("https://my.server", "abc", login = true))
    }

    @Test fun theChecksOnlyReadAndSayWhatTheServerSaid() {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests += "${exchange.requestMethod} ${exchange.requestURI}"
            val allowed = exchange.requestHeaders.getFirst("Authorization") == "Bearer good"
            val code = if (exchange.requestURI.path == "/v1/health" || allowed) 200 else 403
            exchange.sendResponseHeaders(code, -1)
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            assertEquals(200, serverStatus(url, null))
            assertEquals(403, topicStatus(url, "secret", null))
            assertEquals(200, topicStatus(url, "secret", "Bearer good"))
            assertEquals(listOf("GET /v1/health", "GET /secret/json?poll=1&since=1s", "GET /secret/json?poll=1&since=1s"), requests)
        } finally {
            server.stop(0)
        }
        assertEquals(null, serverStatus("http://127.0.0.1:${server.address.port}", null))
    }

    @Test fun onlyAPingSentForThisTestCountsAsAnswered() {
        val earlier = Ping().start(100, 100, "a").returned("a", 150)
        assertEquals(false, earlier.answeredSince(1_000))
        val mine = earlier.start(1_000, 1_000, "b")
        assertEquals(false, mine.answeredSince(1_000))
        assertEquals(true, mine.returned("b", 1_200).answeredSince(1_000))
        assertEquals(false, mine.copy(attempt = 0, lost = true).answeredSince(1_000))
    }
}

package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    @Test
    fun `the oldest entries go first`() {
        assertEquals(listOf("b", "c"), appended(listOf("a", "b"), "c", max = 2))
    }

    @Test
    fun `an entry stays one line`() {
        assertEquals(listOf("failed: no route"), appended(emptyList(), "failed: no\nroute", max = 2))
    }

    private val topics = listOf(
        Topic("https://ntfy.example.org", "alerts", 0, 0, since = 0, ackTopic = "alerts-ack"),
        Topic("https://ntfy.sh", "secret-x7k2", 0, 0, since = 0),
    )

    @Test
    fun `servers and topics get other names`() {
        assertEquals(
            "failed: server1/topic1 (response channel), server1/topic2: Unable to resolve host \"server1\"",
            redacted("failed: https://ntfy.example.org/alerts (response channel), https://ntfy.example.org/alerts-ack: Unable to resolve host \"ntfy.example.org\"", topics)
        )
        assertEquals("connected: https://ntfy.sh/topic3", redacted("connected: https://ntfy.sh/secret-x7k2", topics))
    }

    @Test
    fun `what belongs to a removed topic goes too, and so do addresses`() {
        assertEquals("connected: https://ntfy.sh/<topic>", redacted("connected: https://ntfy.sh/old-one", topics))
        assertEquals("connected: <url>", redacted("connected: https://other.example.com/x", topics))
        assertEquals(
            "12-19 17:24:06 failed to connect to /<address> from /<address>",
            redacted("12-19 17:24:06 failed to connect to /192.168.1.32 from /fe80::1c2a:3bff:fe4d:5e6f", topics),
        )
    }

    @Test
    fun `names that only an error message knows go as well`() {
        assertEquals("closed: server1/<topic>", redacted("closed: https://ntfy.example.org/gone", topics))
        assertEquals(
            "javax.net.ssl.SSLPeerUnverifiedException: Hostname <host> not verified: [<host>]",
            redacted("javax.net.ssl.SSLPeerUnverifiedException: Hostname old.example.com not verified: [nas.home.lan]", topics),
        )
        assertEquals("Ntfyre 0.7.0 on ntfy.sh", redacted("Ntfyre 0.7.0 on ntfy.sh", topics))
    }

    @Test
    fun `a very long entry is cut`() {
        assertEquals(300, appended(emptyList(), "x".repeat(1000), max = 2).single().length)
    }

    @Test
    fun `a long history loses its oldest entries in the link`() {
        val url = issueUrl(listOf("Ntfyre 1.0") + List(500) { "entry-$it" }, max = 2000)
        assertTrue(url.length <= 2000)
        assertTrue("Ntfyre+1.0" in url && "entry-499" in url)
        assertFalse("entry-0%0A" in url)
    }
}

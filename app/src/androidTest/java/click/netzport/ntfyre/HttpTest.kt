package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.ConnectException
import java.net.URL

/** What Android says about a connection that does not come about. */
class HttpTest {
    private fun closedServer() = URL(LocalServer().also { it.close() }.url)

    @Test fun aRefusedConnectionIsCalledSo() {
        val url = closedServer()

        val error = assertThrows(ConnectException::class.java) { Http.open(url) }

        assertEquals("ECONNREFUSED", Http.whyNotConnected(url, error))
    }

    @Test fun aServerThatIsBackHasNoReason() {
        LocalServer().use { assertNull(Http.whyNotConnected(URL(it.url), ConnectException("Failed to connect"))) }
    }
}

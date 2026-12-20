package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FailureKindTest {
    private fun timeout(port: Int, serverPort: Int = 443) =
        "java.net.SocketTimeoutException: failed to connect to ntfy.example/192.168.1.2 (port $serverPort) " +
            "from /192.0.0.4 (port $port) after 15000ms"

    @Test fun thePortOfAnAttemptDoesNotMakeItAnotherFailure() {
        assertEquals(failureKind(timeout(38132)), failureKind(timeout(37908)))
    }

    @Test fun anotherPortOfTheServerIsAnotherFailure() {
        assertNotEquals(failureKind(timeout(38132)), failureKind(timeout(38132, serverPort = 8443)))
    }

    @Test fun anotherErrorStaysOne() {
        assertNotEquals(failureKind(timeout(38132)), failureKind("java.net.UnknownHostException: ntfy.example"))
    }
}

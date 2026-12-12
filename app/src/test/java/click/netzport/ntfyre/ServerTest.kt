package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerTest {
    @Test fun aNameAloneGoesToTheDefaultServer() {
        assertEquals("https://ntfy.sh" to "disk", parseTopic("disk", ""))
        assertEquals("https://ntfy.example.org" to "disk", parseTopic("disk", "ntfy.example.org"))
        assertEquals("https://ntfy.example.org:8443" to "disk", parseTopic("disk", "https://ntfy.example.org:8443/"))
    }

    @Test fun aServerInTheInputWins() {
        assertEquals("https://other.org" to "disk", parseTopic("https://other.org/disk", "ntfy.example.org"))
        assertEquals("https://other.org" to "disk", parseTopic("other.org/disk", "not a server"))
    }

    /** Falling back to the public server would put a private topic where anybody can read it. */
    @Test fun aBrokenDefaultServerDoesNotFallBackToThePublicOne() {
        assertNull(parseTopic("disk", "http://ntfy.example.org"))
        assertNull(parseTopic("disk", "my server"))
        assertNull(parseTopic("disk", "ntfy.example.org:"))
    }

    @Test fun aPublicBackChannelNameIsShortRandomAndAValidTopic() {
        val name = publicBackChannel("x".repeat(64))
        assertTrue(name, name.matches(Regex("ack-x{23}-[a-z2-9]{12}")))
        assertNotEquals(publicBackChannel("disk"), publicBackChannel("disk"))
    }
}

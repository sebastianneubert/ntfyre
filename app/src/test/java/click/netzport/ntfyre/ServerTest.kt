package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun everySpellingOfThePublicServerIsRecognised() {
        for (input in listOf("Ntfy.sh", "NTFY.SH", "ntfy.sh:443", "ntfy.sh.", "HTTPS://ntfy.sh/", "")) {
            assertEquals(input, PUBLIC_SERVER, serverUrl(input))
        }
        assertTrue(isPublic("https://Ntfy.sh"))
        assertFalse(homeWifiPossible("https://ntfy.sh:443"))
    }

    @Test fun nothingThatPointsElsewhereIsAServer() {
        for (input in listOf("ntfy.sh@evil.example", "user:pw@host", "host?x=", "host#f", "host:abc", "host:70000", "a b", "host/..;x", "ho$(id)st")) {
            assertNull(input, serverUrl(input))
        }
        for (input in listOf("192.168.1.5:8080", "[fd00::1]:8080", "my_nas.local", "example.org/ntfy")) {
            assertEquals("https://$input", serverUrl(input))
        }
    }

    @Test fun theCommandToCopyNeverCarriesShellCode() {
        assertEquals("ntfy access anna.b+x@y disk-ack rw", accessCommand("anna.b+x@y", "disk-ack"))
        for (account in listOf(null, "a; rm -rf /", "$(id)", "a b", "-h", "a\nb")) {
            assertEquals("ntfy access USER disk-ack rw", accessCommand(account, "disk-ack"))
        }
    }

    @Test fun testMessagesSaySheComeFromNtfyre() {
        // They go to topics that anybody may read.
        assertTrue(testMessages.all { "Ntfyre" in it.title && "Ntfyre" in it.text })
    }

    @Test fun testMessagesRaiseNoSiren() {
        assertEquals(listOf(2, 3, 4), testMessages.map { it.priority })
    }
}

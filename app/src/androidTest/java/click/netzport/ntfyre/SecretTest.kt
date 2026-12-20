package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Logins and the key in the Android Keystore. */
class SecretTest {
    private val login = "Basic " + UUID.randomUUID()

    @Test fun whatIsEncryptedComesBack() {
        val stored = Secret.encrypt(login)

        assertTrue(Secret.isEncrypted(stored))
        assertTrue(login !in stored)
        assertEquals(login, Secret.decrypt(stored))
    }

    @Test fun theSameTextIsStoredTheSameWay() {
        assertEquals(Secret.encrypt(login), Secret.encrypt(login))
    }

    @Test fun whatCannotBeReadGivesNothing() {
        assertNull(Secret.decrypt("enc:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
    }

    @Test fun aLoginFromBeforeEncryptionPasses() {
        assertEquals(login, Secret.decrypt(login))
    }
}

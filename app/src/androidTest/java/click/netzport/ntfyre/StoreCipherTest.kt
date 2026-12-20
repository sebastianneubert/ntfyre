package click.netzport.ntfyre

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/** The store writes logins through its [LoginCipher], never as they are. */
class StoreCipherTest : DeviceTest() {
    private val written = mutableListOf<Op>()

    private val marking = object : LoginCipher {
        override fun encrypt(plain: String) = "marked:${plain.reversed()}"
        override fun decrypt(value: String) = value.removePrefix("marked:").reversed()
    }

    @After fun realCipher() {
        Store.cipher = Secret
    }

    @Test fun aLoginIsStoredAsTheCipherWritesIt() {
        use(topic())
        Store.cipher = marking
        Store.storage = object : StateStorage {
            override fun read(): StoredRows? = null
            override fun apply(ops: List<Op>) {
                written += ops
            }
        }

        Store.update(context) { it.copy(logins = mapOf(server to "Basic c2VjcmV0")) }

        val values = written.filterIsInstance<Op.Setting>().joinToString { it.value }
        assertTrue(values, "marked:0VmcjV2c cisaB" in values)
        assertTrue(values, "Basic c2VjcmV0" !in values)
    }
}

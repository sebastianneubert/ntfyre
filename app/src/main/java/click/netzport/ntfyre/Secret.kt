package click.netzport.ntfyre

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** How logins are written to storage and read back. */
interface LoginCipher {
    fun encrypt(plain: String): String

    /** Null if the value cannot be read any more, e.g. after the key was lost. Unencrypted values pass. */
    fun decrypt(value: String): String?
}

/** Encrypts logins with a key that never leaves the Android Keystore. */
object Secret : LoginCipher {
    private const val PREFIX = "enc:"
    private const val ALIAS = "ntfyre-login"
    private const val IV_BYTES = 12
    private val cache = HashMap<String, String>()

    fun isEncrypted(value: String) = value.startsWith(PREFIX)

    @Synchronized
    override fun encrypt(plain: String): String = cache.getOrPut(plain) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        PREFIX + Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    @Synchronized
    override fun decrypt(value: String): String? {
        if (!isEncrypted(value)) return value
        return runCatching {
            val data = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_BYTES))
            String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)).also { cache[it] = value }
        }.getOrNull()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }
}

package app.tapagent.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API anahtarı gibi sırları Android Keystore'daki AES-GCM anahtarıyla şifreleyip saklar. */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("tapagent_secrets", Context.MODE_PRIVATE)

    fun put(name: String, plain: String?) {
        if (plain.isNullOrEmpty()) {
            prefs.edit().remove(name).apply()
            return
        }
        val encrypted = encrypt(plain)
        if (encrypted == null) prefs.edit().remove(name).apply()
        else prefs.edit().putString(name, encrypted).apply()
    }

    fun get(name: String): String {
        val stored = prefs.getString(name, null) ?: return ""
        return decrypt(stored).orEmpty()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    } catch (t: Throwable) {
        null
    }

    private fun decrypt(stored: String): String? = try {
        val parts = stored.split(":")
        if (parts.size != 2) null
        else {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }
    } catch (t: Throwable) {
        null
    }

    companion object {
        private const val ALIAS = "tapagent.api_key.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

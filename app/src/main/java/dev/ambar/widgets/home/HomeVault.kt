package dev.ambar.widgets.home

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Separate keys keep a logout from erasing the user's connection settings. */
internal object HomeVault : EncryptedStore("ambar_home_vault", "dev.ambar.widgets.home.v1")
internal object WeatherVault : EncryptedStore("ambar_local_weather", "dev.ambar.widgets.weather.v1")
internal object ConnectionVault : EncryptedStore("ambar_connections", "dev.ambar.widgets.connections.v1")

internal open class EncryptedStore(private val preferencesName: String, private val keyAlias: String) {
    private companion object {
        const val PAYLOAD = "encrypted_payload"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }

    private val lock = Any()

    /** Returns an empty object when no state has been stored, and null on a decryption failure. */
    fun load(context: Context): JSONObject? = synchronized(lock) {
        val encoded = preferences(context).getString(PAYLOAD, null) ?: return JSONObject()
        try {
            val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
            if (encrypted.size <= IV_BYTES) return null
            val iv = encrypted.copyOfRange(0, IV_BYTES)
            val ciphertext = encrypted.copyOfRange(IV_BYTES, encrypted.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    fun save(context: Context, payload: JSONObject): Boolean = synchronized(lock) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val iv = cipher.iv ?: return false
            val ciphertext = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
            val encrypted = iv + ciphertext
            preferences(context).edit()
                .putString(PAYLOAD, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .commit()
        } catch (_: Exception) {
            false
        }
    }

    fun clear(context: Context, removeKey: Boolean = false) = synchronized(lock) {
        preferences(context).edit().clear().commit()
        if (removeKey) {
            try {
                val store = KeyStore.getInstance("AndroidKeyStore")
                store.load(null)
                if (store.containsAlias(keyAlias)) store.deleteEntry(keyAlias)
            } catch (_: Exception) {
                // The encrypted payload is already gone. A later login can recreate the key.
            }
        }
    }

    private fun preferences(context: Context) = context.applicationContext
        .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}

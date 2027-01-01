package com.example.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val PREFS_NAME = "clippulse_secure_keys"
private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEY_ALIAS = "clippulse_gemini_api_key_v1"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_IV_LENGTH = 12
private const val GCM_TAG_BITS = 128

/**
 * Encrypts and stores each signed-in user's personal Gemini API key strictly on-device
 * using Android Keystore AES-256-GCM. Keys are never written to Firestore or logged.
 */
class GeminiKeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun keyPrefName(userId: String): String = "gemini_key_enc_$userId"
    private fun modelPrefName(userId: String): String = "gemini_model_$userId"

    fun hasKey(userId: String): Boolean = !getKey(userId).isNullOrBlank()

    fun saveKey(userId: String, rawApiKey: String, preferredModel: String? = null) {
        val cleaned = rawApiKey.trim()
        require(cleaned.isNotBlank()) { "API key cannot be empty." }
        val encrypted = encrypt(cleaned)
        prefs.edit().apply {
            putString(keyPrefName(userId), encrypted)
            if (!preferredModel.isNullOrBlank()) {
                putString(modelPrefName(userId), preferredModel.trim())
            }
            apply()
        }
    }

    fun getKey(userId: String): String? {
        val stored = prefs.getString(keyPrefName(userId), null) ?: return null
        return decrypt(stored)?.takeIf { it.isNotBlank() }
    }

    fun getPreferredModel(userId: String): String? =
        prefs.getString(modelPrefName(userId), null)?.takeIf { it.isNotBlank() }

    fun savePreferredModel(userId: String, modelName: String) {
        prefs.edit().putString(modelPrefName(userId), modelName.trim()).apply()
    }

    fun clearKey(userId: String) {
        prefs.edit()
            .remove(keyPrefName(userId))
            .remove(modelPrefName(userId))
            .apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String? = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= GCM_IV_LENGTH) return null
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        fun maskKey(rawKey: String?): String {
            val cleaned = rawKey?.trim().orEmpty()
            if (cleaned.length < 10) return "••••••••"
            return "${cleaned.take(4)}••••••••${cleaned.takeLast(4)}"
        }
    }
}

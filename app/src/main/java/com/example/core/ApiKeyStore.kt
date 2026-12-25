package com.example.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "ApiKeyStore"
private const val PREFS_NAME = "nova_secure_keys"
private const val PREF_GEMINI_API_KEY = "gemini_api_key_enc"
private const val PREF_OPENAI_API_KEY = "openai_api_key_enc"
private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEY_ALIAS = "nova_gemini_api_key_v1"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_LENGTH_BITS = 128

private val VALID_KEY_PATTERN = Regex("^[A-Za-z0-9._\\-]{20,256}$")

/**
 * Pure formatting and validation helpers for user-supplied API keys (Gemini / OpenAI).
 */
object ApiKeyFormatter {
    fun normalize(raw: String): String = raw.trim().replace(Regex("\\s+"), "")

    fun looksValidFormat(raw: String): Boolean {
        val cleaned = normalize(raw)
        return VALID_KEY_PATTERN.matches(cleaned)
    }

    fun looksValidOpenAiFormat(raw: String): Boolean {
        val cleaned = normalize(raw)
        return cleaned.startsWith("sk-") && VALID_KEY_PATTERN.matches(cleaned)
    }

    fun mask(raw: String?): String {
        val cleaned = raw?.let(::normalize).orEmpty()
        if (cleaned.isEmpty()) return ""
        if (cleaned.length <= 8) return "••••••••"
        return "${cleaned.take(4)}••••••${cleaned.takeLast(4)}"
    }
}

/**
 * Stores optional user-supplied Gemini and OpenAI API keys encrypted at rest using
 * Android Keystore (AES/GCM/NoPadding). Never stores plaintext keys and never logs key material.
 */
class ApiKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cachedGeminiKey: String? = null

    @Volatile
    private var geminiCacheLoaded: Boolean = false

    @Volatile
    private var cachedOpenAiKey: String? = null

    @Volatile
    private var openAiCacheLoaded: Boolean = false

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun readEncrypted(prefKey: String): String? {
        val encoded = prefs.getString(prefKey, null) ?: return null
        return try {
            val parts = encoded.split(":", limit = 2)
            if (parts.size != 2) {
                prefs.edit().remove(prefKey).apply()
                return null
            }
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to decrypt stored API key (${e.javaClass.simpleName})")
            null
        }
    }

    private fun writeEncrypted(prefKey: String, cleanedKey: String): Result<String> {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val ivBase64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val cipherBase64 = Base64.encodeToString(
                cipher.doFinal(cleanedKey.toByteArray(StandardCharsets.UTF_8)),
                Base64.NO_WRAP
            )
            val ok = prefs.edit().putString(prefKey, "$ivBase64:$cipherBase64").commit()
            if (!ok) {
                return Result.failure(IllegalStateException("Could not save encrypted API key on device."))
            }
            Result.success(ApiKeyFormatter.mask(cleanedKey))
        } catch (e: Exception) {
            Log.w(TAG, "Unable to encrypt API key (${e.javaClass.simpleName})")
            Result.failure(IllegalStateException("Device secure storage failed to encrypt the key."))
        }
    }

    @Synchronized
    fun getGeminiApiKey(): String? {
        if (geminiCacheLoaded) return cachedGeminiKey
        geminiCacheLoaded = true
        cachedGeminiKey = readEncrypted(PREF_GEMINI_API_KEY)
        return cachedGeminiKey
    }

    @Synchronized
    fun saveGeminiApiKey(rawKey: String): Result<String> {
        val cleaned = ApiKeyFormatter.normalize(rawKey)
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please enter a Gemini API key."))
        }
        if (!ApiKeyFormatter.looksValidFormat(cleaned)) {
            return Result.failure(IllegalArgumentException("That doesn't look like a valid API key format."))
        }
        return writeEncrypted(PREF_GEMINI_API_KEY, cleaned).also { res ->
            if (res.isSuccess) {
                cachedGeminiKey = cleaned
                geminiCacheLoaded = true
            }
        }
    }

    @Synchronized
    fun clearGeminiApiKey() {
        prefs.edit().remove(PREF_GEMINI_API_KEY).apply()
        cachedGeminiKey = null
        geminiCacheLoaded = true
    }

    fun hasCustomApiKey(): Boolean = !getGeminiApiKey().isNullOrBlank()

    fun maskedPreview(): String = ApiKeyFormatter.mask(getGeminiApiKey())

    @Synchronized
    fun getOpenAiApiKey(): String? {
        if (openAiCacheLoaded) return cachedOpenAiKey
        openAiCacheLoaded = true
        cachedOpenAiKey = readEncrypted(PREF_OPENAI_API_KEY)
        return cachedOpenAiKey
    }

    @Synchronized
    fun saveOpenAiApiKey(rawKey: String): Result<String> {
        val cleaned = ApiKeyFormatter.normalize(rawKey)
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please enter an OpenAI API key."))
        }
        if (!ApiKeyFormatter.looksValidOpenAiFormat(cleaned)) {
            return Result.failure(IllegalArgumentException("OpenAI API keys should start with \"sk-\" and have no spaces."))
        }
        return writeEncrypted(PREF_OPENAI_API_KEY, cleaned).also { res ->
            if (res.isSuccess) {
                cachedOpenAiKey = cleaned
                openAiCacheLoaded = true
            }
        }
    }

    @Synchronized
    fun clearOpenAiApiKey() {
        prefs.edit().remove(PREF_OPENAI_API_KEY).apply()
        cachedOpenAiKey = null
        openAiCacheLoaded = true
    }

    fun hasOpenAiApiKey(): Boolean = !getOpenAiApiKey().isNullOrBlank()

    fun openAiMaskedPreview(): String = ApiKeyFormatter.mask(getOpenAiApiKey())
}

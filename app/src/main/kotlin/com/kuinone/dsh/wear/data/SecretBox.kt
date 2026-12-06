package com.kuinone.dsh.wear.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps the persisted secrets (X25519 identity, session tokens) with an AES-GCM key that never
 * leaves the Android keystore.
 *
 * The watch stores a long-lived device identity: anyone who can read the raw preference file could
 * impersonate this watch, so plain text on disk is not good enough. `EncryptedSharedPreferences`
 * would drag in another dependency, so the keystore key is created directly.
 *
 * Everything is best effort: on devices where the keystore is unavailable the value stays readable
 * and is prefixed with [RAW_PREFIX], so the app keeps working instead of losing the pairing.
 */
object SecretBox {

    private const val TAG = "SecretBox"
    private const val KEY_ALIAS = "dsh_wear_secret"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    /** Marker for values that are stored in the clear (keystore unusable). */
    const val RAW_PREFIX = "raw:v1:"

    /** Marker for encrypted values: `enc:v1:` + base64(iv || ciphertext || tag). */
    const val ENC_PREFIX = "enc:v1:"

    private val keyStore: KeyStore? by lazy {
        runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        }.onFailure { Log.w(TAG, "keystore unavailable: ${it.message}") }.getOrNull()
    }

    private fun secretKey(): SecretKey? {
        val store = keyStore ?: return null
        runCatching { store.getKey(KEY_ALIAS, null) as? SecretKey }.getOrNull()?.let { return it }
        return runCatching {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generator.generateKey()
        }.onFailure { Log.w(TAG, "cannot create key: ${it.message}") }.getOrNull()
    }

    /** Encrypts [plain]. Already-wrapped values are returned unchanged. */
    fun seal(plain: String): String {
        if (plain.startsWith(ENC_PREFIX) || plain.startsWith(RAW_PREFIX)) return plain
        val key = secretKey() ?: return RAW_PREFIX + plain
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val body = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            ENC_PREFIX + Base64.encodeToString(body, Base64.NO_WRAP)
        }.getOrElse {
            Log.w(TAG, "seal failed: ${it.message}")
            RAW_PREFIX + plain
        }
    }

    /**
     * Decrypts a value produced by [seal]. Values written by older builds (no prefix) are returned
     * as-is so the pairing survives an upgrade; callers re-seal on the next write.
     */
    fun open(stored: String): String? {
        return when {
            stored.startsWith(RAW_PREFIX) -> stored.removePrefix(RAW_PREFIX)
            stored.startsWith(ENC_PREFIX) -> {
                val key = secretKey() ?: return null
                runCatching {
                    val body = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
                    require(body.size > IV_BYTES)
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        key,
                        GCMParameterSpec(TAG_BITS, body, 0, IV_BYTES),
                    )
                    String(cipher.doFinal(body, IV_BYTES, body.size - IV_BYTES), Charsets.UTF_8)
                }.getOrElse {
                    Log.w(TAG, "open failed: ${it.message}")
                    null
                }
            }
            else -> stored
        }
    }
}

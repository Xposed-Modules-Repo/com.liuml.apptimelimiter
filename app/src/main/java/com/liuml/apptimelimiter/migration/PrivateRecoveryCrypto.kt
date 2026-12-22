package com.liuml.apptimelimiter.migration

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object PrivateRecoveryCrypto {
    internal fun encryptRecovery(plaintext: ByteArray, purpose: String): ByteArray = recoveryCipher(
        Cipher.ENCRYPT_MODE, purpose, null,
    ).let { cipher -> cipher.iv + cipher.doFinal(plaintext) }

    internal fun decryptRecovery(envelope: ByteArray, purpose: String): ByteArray {
        require(envelope.size in 28..PrivateRecoveryJournal.MAX_ENVELOPE_BYTES) { "invalid_recovery_envelope" }
        return recoveryCipher(Cipher.DECRYPT_MODE, purpose, envelope.copyOf(12))
            .doFinal(envelope.copyOfRange(12, envelope.size))
    }

    private fun recoveryCipher(mode: Int, purpose: String, iv: ByteArray?): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply {
            if (iv == null) init(mode, key()) else init(mode, key(), GCMParameterSpec(128, iv))
            updateAAD("com.liuml.apptimelimiter:recovery:$purpose".toByteArray(Charsets.UTF_8))
        }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            generateKey()
        }
    }

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEYSTORE = "AndroidKeyStore"
    // Keep the existing alias for pending Modern portable-import journals.
    private const val KEY_ALIAS = "time_stop_legacy_modern_migration_v1"
}

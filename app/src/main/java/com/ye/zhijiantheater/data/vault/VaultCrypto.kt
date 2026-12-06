package com.ye.zhijiantheater.data.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class VaultCryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

interface VaultSecretKeyProvider {
    fun getOrCreateAesKey(): SecretKey
    fun deleteKey()
}

class AndroidKeyStoreSecretKeyProvider(private val alias: String = DEFAULT_ALIAS) : VaultSecretKeyProvider {
    override fun getOrCreateAesKey(): SecretKey = synchronized(keyLock) {
        val store = openKeyStore()
        val existing = store.getKey(alias, null)
        if (existing != null) {
            return@synchronized existing as? SecretKey ?: throw VaultCryptoException("Unexpected key type")
        }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    override fun deleteKey() = synchronized(keyLock) { openKeyStore().deleteEntry(alias) }

    private fun openKeyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    companion object {
        const val DEFAULT_ALIAS = "zhijian.vault.relay.v1"
        private val keyLock = Any()
    }
}

class VaultAesGcmCodec(private val keyProvider: VaultSecretKeyProvider) {
    fun encrypt(plaintext: String, associatedData: ByteArray = ByteArray(0)): String = cryptoOperation {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreateAesKey())
        val iv = cipher.iv
        if (iv == null || iv.size != IV_BYTES) throw VaultCryptoException("Unexpected GCM IV length")
        if (associatedData.isNotEmpty()) cipher.updateAAD(associatedData)
        val sealed = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        Base64.getEncoder().encodeToString(byteArrayOf(VERSION) + iv + sealed)
    }

    fun decrypt(encodedEnvelope: String, associatedData: ByteArray = ByteArray(0)): String = cryptoOperation {
        val envelope = try {
            Base64.getDecoder().decode(encodedEnvelope)
        } catch (e: IllegalArgumentException) {
            throw VaultCryptoException("Invalid envelope encoding", e)
        }
        if (envelope.size < 1 + IV_BYTES + TAG_BITS / 8 || envelope[0] != VERSION) {
            throw VaultCryptoException("Invalid envelope header")
        }
        val spec = GCMParameterSpec(TAG_BITS, envelope, 1, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider.getOrCreateAesKey(), spec)
        if (associatedData.isNotEmpty()) cipher.updateAAD(associatedData)
        val offset = 1 + IV_BYTES
        cipher.doFinal(envelope, offset, envelope.size - offset).toString(Charsets.UTF_8)
    }

    private inline fun <T> cryptoOperation(block: () -> T): T = try {
        block()
    } catch (e: GeneralSecurityException) {
        throw VaultCryptoException("Vault cryptographic operation failed", e)
    } catch (e: IOException) {
        throw VaultCryptoException("Vault key store unavailable", e)
    } catch (e: ProviderException) {
        throw VaultCryptoException("Vault cryptographic provider failed", e)
    }

    private companion object {
        const val VERSION: Byte = 0x01
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

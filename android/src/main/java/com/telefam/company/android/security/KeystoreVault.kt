package com.telefam.company.android.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.telefam.company.android.core.NativeCoreBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class CachedUserProfile(
    val id: String,
    val handle: String,
    val displayName: String,
    val bio: String = "",
    val dateOfBirth: String? = null,
    val gender: String = "PREFER_NOT_TO_SAY",
    val countryIso: String = "KE",
    val authProvider: String = "PHONE",
    val phoneVerified: Boolean = false,
    val requiresPhoneVerification: Boolean = false,
    val phoneMasked: String? = null,
    val avatarUrl: String? = null,
    val backgroundUrls: List<String> = emptyList(),
    val verified: Boolean = false
)

@Serializable
data class VaultSessionRecord(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSeconds: Long,
    val deviceHmacKeyHex: String,
    val user: CachedUserProfile,
    val needsServerSync: Boolean = false,
    val lastSyncedEpochMillis: Long = 0L
)

class KeystoreVault(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val vaultFile = File(context.noBackupFilesDir, "telefam_session_vault.enc")

    private val aesAlias = "telefam_vault_aes256_gcm"
    private val deviceKeyAlias = "telefam_device_ecdsa_p256"

    fun getOrCreateHardwareDeviceId(): String {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(deviceKeyAlias)) {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            val builder = KeyGenParameterSpec.Builder(
                deviceKeyAlias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
            ) {
                runCatching { builder.setIsStrongBoxBacked(true) }
            }
            runCatching {
                kpg.initialize(builder.build())
                kpg.generateKeyPair()
            }.recoverCatching {
                val fallback = KeyGenParameterSpec.Builder(
                    deviceKeyAlias,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
                )
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
                kpg.initialize(fallback)
                kpg.generateKeyPair()
            }
        }
        val cert = runCatching { keyStore.getCertificate(deviceKeyAlias) }.getOrNull()
        if (cert != null) {
            return "and_${NativeCoreBridge.sha256Hex(cert.publicKey.encoded).take(32)}"
        }
        // Fallback deterministic install key persisted inside encrypted vault dir
        val idFile = File(context.noBackupFilesDir, "telefam_dev_id.dat")
        if (idFile.exists()) {
            return idFile.readText(Charsets.UTF_8).trim()
        }
        val generated = "and_${java.util.UUID.randomUUID().toString().replace("-", "")}"
        idFile.writeText(generated, Charsets.UTF_8)
        return generated
    }

    @Synchronized
    fun saveSession(record: VaultSessionRecord) {
        val secretKey = getOrCreateAesKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val plaintext = json.encodeToString(record).toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)

        val packet = ByteBuffer.allocate(4 + iv.size + ciphertext.size)
            .putInt(iv.size)
            .put(iv)
            .put(ciphertext)
            .array()

        val temp = File(context.noBackupFilesDir, "telefam_session_vault.tmp")
        temp.writeBytes(packet)
        if (!temp.renameTo(vaultFile)) {
            vaultFile.writeBytes(packet)
            temp.delete()
        }
    }

    @Synchronized
    fun loadSession(): VaultSessionRecord? {
        if (!vaultFile.exists()) return null
        return runCatching {
            val packet = vaultFile.readBytes()
            val buf = ByteBuffer.wrap(packet)
            val ivLen = buf.int
            if (ivLen !in 12..16) return@runCatching null
            val iv = ByteArray(ivLen)
            buf.get(iv)
            val ciphertext = ByteArray(buf.remaining())
            buf.get(ciphertext)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
            val plaintext = cipher.doFinal(ciphertext)
            json.decodeFromString<VaultSessionRecord>(plaintext.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    @Synchronized
    fun clearSession() {
        vaultFile.delete()
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(aesAlias, null) as? SecretKey)?.let { return it }

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val builder = KeyGenParameterSpec.Builder(
            aesAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        ) {
            runCatching { builder.setIsStrongBoxBacked(true) }
        }

        return runCatching {
            kg.init(builder.build())
            kg.generateKey()
        }.getOrElse {
            val fallback = KeyGenParameterSpec.Builder(
                aesAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            kg.init(fallback)
            kg.generateKey()
        }
    }
}

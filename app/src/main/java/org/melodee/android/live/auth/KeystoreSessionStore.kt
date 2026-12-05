package org.melodee.android.live.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import org.melodee.android.live.api.MelodeeJson
import org.melodee.core.auth.AccountScope
import org.melodee.core.auth.Credential
import org.melodee.core.auth.CredentialKind
import org.melodee.core.auth.PersistedCredentialState
import org.melodee.core.auth.SessionStore
import org.melodee.core.auth.StoredCredential

/**
 * Whole-record encrypted credential storage.
 *
 * The AES-256-GCM key lives in the Android Keystore; only ciphertext is written
 * to app-private, no-backup storage. The full record is replaced with an fsync +
 * atomic rename, so a process death cannot expose a half-written credential pair
 * or a rotated credential without its rotation deadline.
 */
class KeystoreSessionStore(
    context: Context,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val fileName: String = "session.bin",
) : SessionStore {
    private val directory = context.noBackupFilesDir
    private val file = File(directory, fileName)

    override suspend fun read(): StoredCredential? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        try {
            val bytes = file.readBytes()
            val decoded = decode(bytes)
            val dto = MelodeeJson.decodeFromString(StoredCredentialDto.serializer(), decoded.decodeToString())
            dto.toDomain()
        } catch (error: Exception) {
            // A deleted/invalidated Keystore key or corrupt record must fail closed.
            when (error) {
                is GeneralSecurityException, is SerializationException, is IllegalArgumentException,
                is java.io.IOException -> {
                    Log.w(TAG, "Stored credential could not be read; clearing it (${error.javaClass.simpleName})")
                    file.delete()
                    null
                }
                else -> throw error
            }
        }
    }

    override suspend fun write(session: StoredCredential?) = withContext(Dispatchers.IO) {
        if (session == null) {
            file.delete()
            File(directory, "$fileName.tmp").delete()
            return@withContext
        }
        val plaintext = MelodeeJson.encodeToString(StoredCredentialDto.fromDomain(session)).toByteArray()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
        require(iv.size in 1..255) { "Unexpected GCM IV length" }
        val output = ByteArray(MAGIC.size + 1 + 1 + iv.size + ciphertext.size)
        var offset = 0
        MAGIC.copyInto(output, offset); offset += MAGIC.size
        output[offset++] = FORMAT_VERSION
        output[offset++] = iv.size.toByte()
        iv.copyInto(output, offset); offset += iv.size
        ciphertext.copyInto(output, offset)

        directory.mkdirs()
        val temporary = File(directory, "$fileName.tmp")
        FileOutputStream(temporary).use { stream ->
            stream.write(output)
            stream.flush()
            stream.fd.sync()
        }
        try {
            Files.move(
                temporary.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun decode(bytes: ByteArray): ByteArray {
        if (bytes.size < MAGIC.size + 2 || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw IllegalArgumentException("Unknown session file format")
        }
        var offset = MAGIC.size
        if (bytes[offset++] != FORMAT_VERSION) throw IllegalArgumentException("Unsupported session version")
        val ivLength = bytes[offset++].toInt() and 0xff
        if (ivLength == 0 || offset + ivLength >= bytes.size) throw IllegalArgumentException("Invalid session IV")
        val iv = bytes.copyOfRange(offset, offset + ivLength)
        offset += ivLength
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(bytes.copyOfRange(offset, bytes.size))
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    internal fun deleteForTest() {
        file.delete()
        File(directory, "$fileName.tmp").delete()
    }

    private companion object {
        const val TAG = "MelodeeSession"
        const val DEFAULT_KEY_ALIAS = "melodee.session.v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 2
        val MAGIC = byteArrayOf(0x4d, 0x4c, 0x44, 0x53) // MLDS
    }
}

@Serializable
internal data class StoredCredentialDto(
    val credential: CredentialDto,
    val rotationState: String,
) {
    fun toDomain(): StoredCredential = StoredCredential(
        credential = credential.toDomain(),
        rotationState = runCatching { PersistedCredentialState.valueOf(rotationState) }
            .getOrDefault(PersistedCredentialState.OUTCOME_UNKNOWN),
    )

    companion object {
        fun fromDomain(session: StoredCredential) = StoredCredentialDto(
            credential = CredentialDto.fromDomain(session.credential),
            rotationState = session.rotationState.name,
        )
    }
}

@Serializable
internal data class CredentialDto(
    val serverId: String,
    val accountId: String,
    val kind: String,
    val accessToken: String,
    val expiresAtMillis: Long,
    val rotateAtMillis: Long? = null,
    val sessionExpiresAtMillis: Long? = null,
    val scopes: List<String> = emptyList(),
    val generation: Long,
) {
    fun toDomain() = Credential(
        account = AccountScope(serverId, accountId),
        kind = CredentialKind.valueOf(kind),
        accessToken = accessToken,
        expiresAtMillis = expiresAtMillis,
        rotateAtMillis = rotateAtMillis,
        sessionExpiresAtMillis = sessionExpiresAtMillis,
        scopes = scopes,
        generation = generation,
    )

    companion object {
        fun fromDomain(credential: Credential) = CredentialDto(
            serverId = credential.account.serverId,
            accountId = credential.account.accountId,
            kind = credential.kind.name,
            accessToken = credential.accessToken,
            expiresAtMillis = credential.expiresAtMillis,
            rotateAtMillis = credential.rotateAtMillis,
            sessionExpiresAtMillis = credential.sessionExpiresAtMillis,
            scopes = credential.scopes,
            generation = credential.generation,
        )
    }
}

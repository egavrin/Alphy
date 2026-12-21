package com.alpha.assistant.memory

import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keep only the row identity and revision visible to SQLite. Never replace a missing decryption key. */
internal class MemoryCipher(private val database: String, private val alias: String = "alpha.memory.v1") {
    private var cached: SecretKey? = null

    private fun key(create: Boolean): SecretKey = cached ?: synchronized(MemoryCipher::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        check(existing != null || create) { "Memory key is unavailable." }
        existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }.also { cached = it }

    private fun aad(id: String, source: MemorySource, revision: Long) =
        "memory:3\u0000$database\u0000$id\u0000${source.name}\u0000$revision".toByteArray()

    fun seal(fact: MemoryFact, create: Boolean = false): ByteArray = protectedOperation {
        val payload = JSONObject().put("text", fact.text).put("savedAt", fact.savedAt).put("kind", fact.kind.name)
        fact.attachment?.let {
            payload.put("file", JSONObject().put("uri", it.uri).put("name", it.name)
                .put("mime", it.mime).put("text", it.text).put("retained", it.retainedAccess))
        }
        encrypt(payload.toString(), aad(fact.id, fact.source, fact.revision), create)
    }

    private fun encrypt(text: String, associated: ByteArray, create: Boolean): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create))
        cipher.updateAAD(associated)
        check(cipher.iv.size == IV_SIZE)
        return cipher.iv + cipher.doFinal(text.toByteArray())
    }

    private fun decrypt(bytes: ByteArray, associated: ByteArray): String {
        check(bytes.size >= IV_SIZE + 16)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        cipher.updateAAD(associated)
        return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }

    fun sealOutput(id: String, text: String): String = protectedOperation {
        Base64.encodeToString(encrypt(text, "derived:$database:$id".toByteArray(), true), Base64.NO_WRAP)
    }

    fun openOutput(id: String, sealed: String): String = protectedOperation {
        decrypt(Base64.decode(sealed, Base64.NO_WRAP), "derived:$database:$id".toByteArray())
    }

    fun open(id: String, bytes: ByteArray, source: MemorySource, revision: Long): MemoryFact = protectedOperation {
        val data = JSONObject(decrypt(bytes, aad(id, source, revision)))
        val file = data.optJSONObject("file")?.let {
            MemoryAttachment(it.getString("uri"), it.getString("name"), it.getString("mime"),
                it.getString("text"), it.getBoolean("retained"))
        }
        MemoryFact(id, data.getString("text"), source, revision, data.getLong("savedAt"),
            MemoryKind.valueOf(data.getString("kind")), file)
    }

    private inline fun <T> protectedOperation(action: () -> T): T = try {
        action()
    } catch (failure: Exception) {
        throw IllegalStateException("Cannot protect or verify this memory record.", failure)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}

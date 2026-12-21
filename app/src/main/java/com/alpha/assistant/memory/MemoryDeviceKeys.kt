package com.alpha.assistant.memory

import com.google.crypto.tink.Aead
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.PublicKeySign
import com.google.crypto.tink.PublicKeyVerify
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HybridConfig2026
import com.google.crypto.tink.signature.PredefinedSignatureParameters
import com.google.crypto.tink.signature.SignatureConfig2026
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest

internal const val MAX_CARD_BYTES = 4096
internal const val MAX_EXCHANGE_BYTES = 16 * 1024 * 1024
internal fun ByteArray.digest() = MessageDigest.getInstance("SHA-256").digest(this)

/** Public cards contain two one-link public keys. Private keysets stay encrypted inside the local vault. */
internal object MemoryDeviceKeys {
    private val hybrid = HybridConfig2026.get()
    private val signatures = SignatureConfig2026.get()
    private val hpke = HpkeParameters.builder()
        .setVariant(HpkeParameters.Variant.TINK)
        .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
        .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
        .setAeadId(HpkeParameters.AeadId.AES_256_GCM).build()
    private val ed = PredefinedSignatureParameters.ED25519

    private class Wrapping(private val keys: VaultKeys) : Aead {
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray?): ByteArray =
            keys.seal("peer-key:" + requireNotNull(associatedData).base64(), plaintext)
        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray?): ByteArray =
            keys.open("peer-key:" + requireNotNull(associatedData).base64(), ciphertext)
    }

    private fun publicCard(encryption: KeysetHandle, signing: KeysetHandle) =
        JSONObject().put("v", 1)
            .put("hpke", TinkProtoKeysetFormat.serializeKeysetWithoutSecret(encryption, hybrid).base64())
            .put("ed25519", TinkProtoKeysetFormat.serializeKeysetWithoutSecret(signing, signatures).base64())
            .toString().toByteArray()

    fun create(keys: VaultKeys, id: String): JSONObject {
        val encryption = KeysetHandle.generateNew(hpke, hybrid)
        val signing = KeysetHandle.generateNew(ed, signatures)
        val wrap = Wrapping(keys)
        return JSONObject().put("card", publicCard(encryption.publicKeysetHandle, signing.publicKeysetHandle).base64())
            .put("decrypt", TinkProtoKeysetFormat.serializeEncryptedKeyset(
                encryption, wrap, "$id:decrypt".toByteArray(), hybrid).base64())
            .put("sign", TinkProtoKeysetFormat.serializeEncryptedKeyset(
                signing, wrap, "$id:sign".toByteArray(), signatures).base64())
    }

    private class PublicKeys(card: ByteArray) {
        private val data = JSONObject(card.decodeToString())
        val encryption = TinkProtoKeysetFormat.parseKeysetWithoutSecret(data.getString("hpke").unbase64(), hybrid)
        val verify = TinkProtoKeysetFormat.parseKeysetWithoutSecret(data.getString("ed25519").unbase64(), signatures)
        init {
            require(encryption.size() == 1 && verify.size() == 1)
            require(encryption.primary.key.parameters == hpke && verify.primary.key.parameters == ed)
            require(publicCard(encryption, verify).contentEquals(card))
        }
    }

    fun checkCard(bytes: ByteArray) {
        require(bytes.size in 1..MAX_CARD_BYTES)
        PublicKeys(bytes)
    }

    /** Read this value directly on the other device. Neither a contact name nor a file name establishes trust. */
    fun code(scope: String, card: ByteArray): String {
        val digest = ("Alphy device v1/$scope/".toByteArray() + card).digest()
        return digest.take(10).joinToString("") { "%02X".format(it.toInt() and 255) }.chunked(4).joinToString(" ")
    }

    fun seal(keys: VaultKeys, id: String, local: JSONObject, peer: ByteArray, context: ByteArray, data: ByteArray): ByteArray {
        require(data.size <= MAX_EXCHANGE_BYTES - 1024)
        val encryptor = PublicKeys(peer).encryption.getPrimitive(hybrid, HybridEncrypt::class.java)
        val signer = TinkProtoKeysetFormat.parseEncryptedKeyset(local.getString("sign").unbase64(), Wrapping(keys),
            "$id:sign".toByteArray(), signatures).getPrimitive(signatures, PublicKeySign::class.java)
        val ciphertext = encryptor.encrypt(data, context)
        val signature = signer.sign(ciphertext)
        return ByteBuffer.allocate(4 + signature.size + ciphertext.size)
            .putInt(signature.size).put(signature).put(ciphertext).array()
    }

    fun open(keys: VaultKeys, id: String, local: JSONObject, peer: ByteArray, context: ByteArray, packet: ByteArray): ByteArray {
        require(packet.size in 128..MAX_EXCHANGE_BYTES)
        val input = ByteBuffer.wrap(packet)
        val length = input.int
        require(length in 1..128 && length < input.remaining())
        val signature = ByteArray(length).also { input.get(it) }
        val ciphertext = ByteArray(input.remaining()).also { input.get(it) }
        val verifier = PublicKeys(peer).verify.getPrimitive(signatures, PublicKeyVerify::class.java)
        verifier.verify(signature, ciphertext)
        val decryptor = TinkProtoKeysetFormat.parseEncryptedKeyset(local.getString("decrypt").unbase64(), Wrapping(keys),
            "$id:decrypt".toByteArray(), hybrid).getPrimitive(hybrid, HybridDecrypt::class.java)
        return decryptor.decrypt(ciphertext, context)
    }
}

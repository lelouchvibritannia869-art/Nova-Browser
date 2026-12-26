package com.nova.browser.engine

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

internal data class GuestTorRsaChallenge(
    val challengeId: String,
    val nonce: ByteArray,
    val expiresAtMillis: Long,
    val clientKeyFingerprint: ByteArray,
    val relayPublicKeyEncoded: ByteArray,
    val relaySignature: ByteArray,
)

internal data class GuestTorRsaClientProof(val signature: ByteArray, val authenticatedData: ByteArray)

internal data class GuestTorRsaEncryptedCredentials(
    val wrappedSessionKey: ByteArray,
    val nonce: ByteArray,
    val ciphertext: ByteArray,
)

/**
 * In-process RSA challenge authority for the Guest loopback proxy.
 * GeckoView keeps its supported Basic proxy prompt; RSA protects the credential bootstrap.
 */
internal class GuestTorRsaRelayAuthenticator(
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val random: SecureRandom = SecureRandom(),
) : Closeable {
    private data class Pending(
        val fingerprint: ByteArray,
        val transcript: ByteArray,
        val relaySignature: ByteArray,
        val expiresAt: Long,
    )

    private val pending = LinkedHashMap<String, Pending>()
    private var keyPair: KeyPair? = GuestTorRsaCrypto.generateKeyPair(random)
    private var closed = false

    @Synchronized
    fun publicKeyEncoded(): ByteArray {
        check(!closed) { "RSA relay identity is closed." }
        return requireNotNull(keyPair).public.encoded.copyOf()
    }

    @Synchronized
    fun begin(clientPublicKeyEncoded: ByteArray): GuestTorRsaChallenge? {
        if (closed) return null
        runCatching { GuestTorRsaCrypto.decodePublicKey(clientPublicKeyEncoded) }.getOrNull() ?: return null
        purgeExpiredChallenges(nowMillis())
        if (pending.size >= MAX_PENDING) return null
        val relayPair = keyPair ?: return null
        val id = GuestTorRsaCrypto.randomHex(CHALLENGE_ID_BYTES, random)
        val nonce = GuestTorRsaCrypto.randomBytes(CHALLENGE_NONCE_BYTES, random)
        val expiry = nowMillis() + CHALLENGE_TTL_MS
        val fingerprint = GuestTorRsaCrypto.sha256(clientPublicKeyEncoded)
        val transcript = GuestTorRsaCrypto.transcript(id, nonce, expiry, fingerprint)
        val signature = GuestTorRsaCrypto.sign(relayPair.private, transcript, random)
        pending[id] = Pending(fingerprint, transcript, signature, expiry)
        return GuestTorRsaChallenge(id, nonce, expiry, fingerprint.copyOf(), relayPair.public.encoded.copyOf(), signature.copyOf())
    }

    @Synchronized
    fun complete(clientPublicKeyEncoded: ByteArray, challengeId: String, clientSignature: ByteArray): GuestTorRsaEncryptedCredentials? {
        if (closed) return null
        // Consume before checking the proof so a failed attempt cannot replay the challenge.
        val issued = pending.remove(challengeId) ?: return null
        try {
            if (issued.expiresAt <= nowMillis()) return null
            val clientKey = runCatching { GuestTorRsaCrypto.decodePublicKey(clientPublicKeyEncoded) }.getOrNull() ?: return null
            val fingerprint = GuestTorRsaCrypto.sha256(clientPublicKeyEncoded)
            try {
                if (!MessageDigest.isEqual(issued.fingerprint, fingerprint)) return null
                val aad = GuestTorRsaCrypto.proofPayload(issued.transcript, issued.relaySignature)
                try {
                    if (!GuestTorRsaCrypto.verify(clientKey, aad, clientSignature)) return null

                    val username = GuestTorRsaCrypto.randomHex(CREDENTIAL_BYTES, random)
                    val password = GuestTorRsaCrypto.randomHex(CREDENTIAL_BYTES, random)
                    val plaintext = (username + "\n" + password).toByteArray(StandardCharsets.US_ASCII)
                    val aesKey = GuestTorRsaCrypto.randomBytes(AES_KEY_BYTES, random)
                    val nonce = GuestTorRsaCrypto.randomBytes(GCM_NONCE_BYTES, random)
                    return try {
                        val wrapped = GuestTorRsaCrypto.wrapAesKey(clientKey, aesKey, random)
                        val ciphertext = GuestTorRsaCrypto.encryptAesGcm(aesKey, nonce, plaintext, aad)
                        GuestTorRsaEncryptedCredentials(wrapped, nonce, ciphertext)
                    } catch (_: Exception) {
                        null
                    } finally {
                        plaintext.fill(0)
                        aesKey.fill(0)
                    }
                } finally {
                    aad.fill(0)
                }
            } finally {
                fingerprint.fill(0)
            }
        } finally {
            wipe(issued)
        }
    }
    @Synchronized
    internal fun pendingChallengeBuffersForTests(challengeId: String): List<ByteArray> =
        pending[challengeId]?.let { listOf(it.fingerprint, it.transcript, it.relaySignature) }.orEmpty()

    private fun purgeExpiredChallenges(now: Long) {
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val challenge = iterator.next().value
            if (challenge.expiresAt <= now) {
                wipe(challenge)
                iterator.remove()
            }
        }
    }

    private fun wipe(challenge: Pending) {
        challenge.fingerprint.fill(0)
        challenge.transcript.fill(0)
        challenge.relaySignature.fill(0)
    }

    @Synchronized
    fun rotateRelayIdentity(): Boolean {
        if (closed) return false
        val replacement = runCatching { GuestTorRsaCrypto.generateKeyPair(random) }.getOrNull() ?: return false
        keyPair = replacement
        clearPending()
        return true
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        clearPending()
        keyPair = null
    }

    private fun clearPending() {
        pending.values.forEach(::wipe)
        pending.clear()
    }

    private companion object {
        const val MAX_PENDING = 8
        const val CHALLENGE_ID_BYTES = 16
        const val CHALLENGE_NONCE_BYTES = 32
        const val CHALLENGE_TTL_MS = 15_000L
        const val CREDENTIAL_BYTES = 32
        const val AES_KEY_BYTES = 32
        const val GCM_NONCE_BYTES = 12
    }
}

/** One-use RSA client key pair. Private-key references are dropped by close(). */
internal class GuestTorRsaClientSession(
    random: SecureRandom = SecureRandom(),
) : Closeable {
    private var keyPair: KeyPair? = GuestTorRsaCrypto.generateKeyPair(random)

    fun publicKeyEncoded(): ByteArray =
        requireNotNull(keyPair) { "RSA client session is closed." }.public.encoded.copyOf()

    fun createProof(challenge: GuestTorRsaChallenge, expectedRelayPublicKeyEncoded: ByteArray): GuestTorRsaClientProof {
        val pair = requireNotNull(keyPair) { "RSA client session is closed." }
        val fingerprint = GuestTorRsaCrypto.sha256(pair.public.encoded)
        require(MessageDigest.isEqual(fingerprint, challenge.clientKeyFingerprint)) {
            "RSA challenge belongs to a different client key."
        }
        require(
            MessageDigest.isEqual(
                GuestTorRsaCrypto.sha256(expectedRelayPublicKeyEncoded),
                GuestTorRsaCrypto.sha256(challenge.relayPublicKeyEncoded),
            ),
        ) { "RSA relay identity changed during authentication." }
        val transcript = GuestTorRsaCrypto.transcript(
            challenge.challengeId, challenge.nonce, challenge.expiresAtMillis, challenge.clientKeyFingerprint,
        )
        val relayKey = GuestTorRsaCrypto.decodePublicKey(challenge.relayPublicKeyEncoded)
        require(GuestTorRsaCrypto.verify(relayKey, transcript, challenge.relaySignature)) {
            "RSA relay challenge signature is invalid."
        }
        val aad = GuestTorRsaCrypto.proofPayload(transcript, challenge.relaySignature)
        val signature = GuestTorRsaCrypto.sign(pair.private, aad, SecureRandom())
        fingerprint.fill(0)
        return GuestTorRsaClientProof(signature, aad)
    }

    fun decryptCredentials(payload: GuestTorRsaEncryptedCredentials, proof: GuestTorRsaClientProof): GuestTorProxyCredentials {
        val privateKey = requireNotNull(keyPair) { "RSA client session is closed." }.private
        val aesKey = GuestTorRsaCrypto.unwrapAesKey(privateKey, payload.wrappedSessionKey)
        val plaintext = try {
            GuestTorRsaCrypto.decryptAesGcm(aesKey, payload.nonce, payload.ciphertext, proof.authenticatedData)
        } finally {
            aesKey.fill(0)
        }
        return try {
            val value = String(plaintext, StandardCharsets.US_ASCII)
            val split = value.indexOf('\n')
            require(split > 0 && split == value.lastIndexOf('\n')) { "Encrypted proxy credentials are malformed." }
            val username = value.substring(0, split)
            val password = value.substring(split + 1)
            require(GuestTorRsaCrypto.isCredentialToken(username) && GuestTorRsaCrypto.isCredentialToken(password)) {
                "Encrypted proxy credentials are invalid."
            }
            GuestTorProxyCredentials(username, password)
        } finally {
            plaintext.fill(0)
        }
    }

    fun authenticate(relay: GuestTorRsaRelayAuthenticator): GuestTorProxyCredentials {
        val publicKey = publicKeyEncoded()
        val relayPublicKey = relay.publicKeyEncoded()
        val challenge = relay.begin(publicKey) ?: throw SecurityException("RSA challenge could not be issued.")
        val proof = createProof(challenge, relayPublicKey)
        val encrypted = relay.complete(publicKey, challenge.challengeId, proof.signature)
            ?: throw SecurityException("RSA challenge was rejected.")
        return decryptCredentials(encrypted, proof)
    }

    override fun close() {
        keyPair = null
    }
}

private object GuestTorRsaCrypto {
    private const val RSA_BITS = 3072
    private const val GCM_TAG_BITS = 128
    private const val AES_KEY_BYTES = 32
    private val PSS = PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1)
    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
    private val TOKEN = Regex("[0-9a-f]{64}")
    private val PSS_SIGNATURE_ALGORITHMS = listOf("SHA256withRSA/PSS", "RSASSA-PSS")

    fun generateKeyPair(random: SecureRandom): KeyPair = KeyPairGenerator.getInstance("RSA").run {
        initialize(RSA_BITS, random)
        generateKeyPair()
    }

    fun decodePublicKey(encoded: ByteArray): RSAPublicKey {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded)) as? RSAPublicKey
            ?: throw IllegalArgumentException("Public key is not RSA.")
        require(key.modulus.bitLength() == RSA_BITS)
        require(key.publicExponent >= BigInteger.valueOf(65_537L))
        return key
    }

    /**
     * Android 10's Conscrypt exposes the SHA-256 PSS implementation under
     * SHA256withRSA/PSS; the generic RSASSA-PSS name is not consistently
     * registered by API 29 providers. Keep the generic name as a JVM/provider
     * fallback, while always applying the explicit SHA-256/MGF1 parameters.
     */
    private fun pssSignature(): Signature {
        var lastFailure: Exception? = null
        for (algorithm in PSS_SIGNATURE_ALGORITHMS) {
            try {
                return Signature.getInstance(algorithm).apply { setParameter(PSS) }
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        throw java.security.GeneralSecurityException(
            "No SHA-256 RSA-PSS signature provider is available.",
            lastFailure,
        )
    }

    fun sign(privateKey: PrivateKey, data: ByteArray, random: SecureRandom): ByteArray {
        val signer = pssSignature()
        signer.initSign(privateKey, random)
        signer.update(data)
        return signer.sign()
    }

    fun verify(publicKey: PublicKey, data: ByteArray, signature: ByteArray): Boolean = runCatching {
        val verifier = pssSignature()
        verifier.initVerify(publicKey)
        verifier.update(data)
        verifier.verify(signature)
    }.getOrDefault(false)

    fun wrapAesKey(publicKey: PublicKey, key: ByteArray, random: SecureRandom): ByteArray {
        require(key.size == AES_KEY_BYTES)
        return Cipher.getInstance("RSA/ECB/OAEPPadding").run {
            init(Cipher.ENCRYPT_MODE, publicKey, OAEP, random)
            doFinal(key)
        }
    }

    fun unwrapAesKey(privateKey: PrivateKey, wrapped: ByteArray): ByteArray =
        Cipher.getInstance("RSA/ECB/OAEPPadding").run {
            init(Cipher.DECRYPT_MODE, privateKey, OAEP)
            doFinal(wrapped)
        }

    fun encryptAesGcm(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            updateAAD(aad)
            doFinal(plaintext)
        }

    fun decryptAesGcm(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            updateAAD(aad)
            doFinal(ciphertext)
        }

    fun transcript(id: String, nonce: ByteArray, expiry: Long, fingerprint: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeUTF("Nova Guest Tor RSA authentication v1")
            out.writeUTF(id)
            out.writeInt(nonce.size)
            out.write(nonce)
            out.writeLong(expiry)
            out.writeInt(fingerprint.size)
            out.write(fingerprint)
        }
        return bytes.toByteArray()
    }

    fun proofPayload(transcript: ByteArray, relaySignature: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(transcript.size)
            out.write(transcript)
            out.writeInt(relaySignature.size)
            out.write(relaySignature)
        }
        return bytes.toByteArray()
    }

    fun sha256(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)
    fun randomBytes(size: Int, random: SecureRandom): ByteArray = ByteArray(size).also(random::nextBytes)
    fun randomHex(size: Int, random: SecureRandom): String {
        val bytes = randomBytes(size, random)
        return try {
            bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } finally {
            bytes.fill(0)
        }
    }
    fun isCredentialToken(value: String): Boolean = TOKEN.matches(value)
}

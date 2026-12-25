package com.nova.browser.engine

import java.security.GeneralSecurityException
import java.security.MessageDigest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorRsaAuthenticationTest {
    @Test
    fun validPrivateKeyProofUnlocksEncryptedProxyCredentials() {
        val relay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            val proof = client.createProof(challenge, relay.publicKeyEncoded())
            val encrypted = requireNotNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
            val credentials = client.decryptCredentials(encrypted, proof)
            assertTrue(credentials.username.matches(Regex("[0-9a-f]{64}")))
            assertTrue(credentials.password.matches(Regex("[0-9a-f]{64}")))
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun publicKeyAloneCannotCompleteChallenge() {
        val relay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            assertNull(relay.complete(publicKey, challenge.challengeId, ByteArray(384)))
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun expiredChallengeIsRejected() {
        var now = 1_000L
        val relay = GuestTorRsaRelayAuthenticator(nowMillis = { now })
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            val proof = client.createProof(challenge, relay.publicKeyEncoded())
            now = challenge.expiresAtMillis + 1
            assertNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun consumedChallengeBuffersAreZeroedAfterSuccessfulAuthentication() {
        val relay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            val buffers = relay.pendingChallengeBuffersForTests(challenge.challengeId)
            assertTrue(buffers.isNotEmpty())
            val proof = client.createProof(challenge, relay.publicKeyEncoded())
            assertNotNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
            assertTrue(buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun expiredChallengeBuffersAreZeroedWhenPurged() {
        var now = 1_000L
        val relay = GuestTorRsaRelayAuthenticator(nowMillis = { now })
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val expired = requireNotNull(relay.begin(publicKey))
            val buffers = relay.pendingChallengeBuffersForTests(expired.challengeId)
            now = expired.expiresAtMillis + 1
            assertNotNull(relay.begin(publicKey))
            assertTrue(buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun challengeIsSingleUse() {
        val relay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            val proof = client.createProof(challenge, relay.publicKeyEncoded())
            assertNotNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
            assertNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun anotherPrivateKeyCannotDecryptCredentialPayload() {
        val relay = GuestTorRsaRelayAuthenticator()
        val owner = GuestTorRsaClientSession()
        val other = GuestTorRsaClientSession()
        try {
            val publicKey = owner.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            val proof = owner.createProof(challenge, relay.publicKeyEncoded())
            val encrypted = requireNotNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
            assertThrows(GeneralSecurityException::class.java) { other.decryptCredentials(encrypted, proof) }
        } finally {
            owner.close()
            other.close()
            relay.close()
        }
    }

    @Test
    fun tamperedEncryptedCredentialPayloadFailsAuthentication() {
        val relay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()
            val challenge = requireNotNull(relay.begin(publicKey))
            val proof = client.createProof(challenge, relay.publicKeyEncoded())
            val encrypted = requireNotNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
            val tampered = encrypted.copy(ciphertext = encrypted.ciphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
            assertThrows(GeneralSecurityException::class.java) { client.decryptCredentials(tampered, proof) }
        } finally {
            client.close()
            relay.close()
        }
    }

    @Test
    fun relayKeyRotationInvalidatesAValidPendingChallenge() {
        val relay = GuestTorRsaRelayAuthenticator()
        val controlRelay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val publicKey = client.publicKeyEncoded()

            // Control: the exact proof shape used below is accepted before rotation.
            val controlChallenge = requireNotNull(controlRelay.begin(publicKey))
            val controlProof = client.createProof(controlChallenge, controlRelay.publicKeyEncoded())
            assertNotNull(controlRelay.complete(publicKey, controlChallenge.challengeId, controlProof.signature))

            // Generate a cryptographically valid proof, then rotate before submitting it.
            val challenge = requireNotNull(relay.begin(publicKey))
            val proof = client.createProof(challenge, relay.publicKeyEncoded())
            val oldFingerprint = MessageDigest.getInstance("SHA-256").digest(relay.publicKeyEncoded())
            assertTrue(relay.rotateRelayIdentity())
            val newFingerprint = MessageDigest.getInstance("SHA-256").digest(relay.publicKeyEncoded())
            assertFalse(MessageDigest.isEqual(oldFingerprint, newFingerprint))
            assertNull(relay.complete(publicKey, challenge.challengeId, proof.signature))
        } finally {
            client.close()
            controlRelay.close()
            relay.close()
        }
    }
}

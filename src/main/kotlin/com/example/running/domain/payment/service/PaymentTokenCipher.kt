package com.example.running.domain.payment.service

import com.example.running.domain.payment.config.PaymentProperties
import com.example.running.domain.payment.enums.StorePlatformCode
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.springframework.stereotype.Component

private const val KEY_BYTES = 32
private const val NONCE_BYTES = 12
private const val TAG_BITS = 128
private const val FORMAT_PREFIX = "v1."

internal fun purchaseKeyContext(hash: String) = "purchase:$hash"

internal fun webhookContext(platform: StorePlatformCode, scope: String, eventId: String) =
    "event:$platform:$scope:$eventId"

@Component
class PaymentTokenCipher(properties: PaymentProperties) {
    private val random = SecureRandom()
    private val key = if (properties.encryptionKey.isNotBlank()) {
        val bytes = Base64.getDecoder().decode(properties.encryptionKey)
        require(bytes.size == KEY_BYTES) { "Billing requires a dedicated $KEY_BYTES-byte key" }
        SecretKeySpec(bytes, "AES")
    } else null

    fun hash(value: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    fun encrypt(value: String, context: String): String {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, context).doFinal(value.toByteArray())
        return FORMAT_PREFIX + Base64.getEncoder().encodeToString(nonce + encrypted)
    }

    fun decrypt(value: String, context: String): String {
        require(value.startsWith(FORMAT_PREFIX))
        val bytes = Base64.getDecoder().decode(value.substring(FORMAT_PREFIX.length))
        return cipher(Cipher.DECRYPT_MODE, bytes.copyOf(NONCE_BYTES), context)
            .doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES).toString(Charsets.UTF_8)
    }

    private fun cipher(mode: Int, nonce: ByteArray, context: String) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, checkNotNull(key), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD("BILLING:$context".toByteArray())
        }
}

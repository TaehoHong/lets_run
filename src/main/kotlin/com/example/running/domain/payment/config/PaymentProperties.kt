package com.example.running.domain.payment.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "billing")
class PaymentProperties(
    val appId: String = "",
    val encryptionKey: String = "",
    val apple: Apple = Apple(),
    val google: Google = Google(),
) {
    class Apple(
        val issuerId: String = "",
        val keyId: String = "",
        val signingKeyPath: String = "",
        val rootCertificatePaths: List<String> = emptyList(),
        val appAppleId: Long? = null,
    )

    class Google(
        val credentialsPath: String = "",
        val audience: String = "",
        val serviceAccountEmail: String = "",
        val topic: String = "",
        val subscription: String = "",
    )
}

package com.example.running.config.properties

import com.example.running.utils.readResourceAsString
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

@Profile("production", "develop")
@Component
class CredentialProperties(
    private val objectMapper: ObjectMapper,
    @Value("\${credentials.file-path.google}") private val googleFilePath: String,
) {
    companion object {
        lateinit var googleCredential: Credential
            private set
    }

    @PostConstruct
    fun init() {
        val credential = objectMapper.readValue(readResourceAsString(googleFilePath), Credential::class.java)
        if (googleFilePath.startsWith("file:")) {
            require(credential.clientId == "322350985432-b80625n5j0jkpnb6r9ftb9rcbgmvdg2h.apps.googleusercontent.com") {
                "Unexpected development Google OAuth client"
            }
            require(credential.clientSecret.isNotBlank()) { "Missing development Google OAuth secret" }
        }
        googleCredential = credential
    }
}

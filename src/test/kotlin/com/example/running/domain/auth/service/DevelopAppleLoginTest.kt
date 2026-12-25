package com.example.running.domain.auth.service

import com.example.running.config.properties.OAuthProperties
import com.example.running.config.properties.OAuthUrl
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sun.net.httpserver.HttpServer
import io.jsonwebtoken.Jwts
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.test.util.ReflectionTestUtils
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.CompletableFuture
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DevelopAppleLoginTest {
    private val mapper = jacksonObjectMapper()
    private val client = "com.runtaeho.runtaeho.dev"

    private fun load(dir: Path, id: String, key: Path = dir.resolve("AppleOAuthPrivateKey.p8")): AppleClientSecretService {
        val file = dir.resolve("AppleCredential.json")
        mapper.writeValue(file.toFile(), AppleCredential("test-key", "test-team", id, key.toUri().toString()))
        return AppleClientSecretService(mapper).apply {
            ReflectionTestUtils.setField(this, "appleFilePath", file.toUri().toString())
            init()
        }
    }

    @Test
    fun rejectsWrongAppOrKeyBeforeServing(@TempDir dir: Path) {
        assertFailsWith<IllegalArgumentException> { load(dir, "com.runtaeho.runtaeho") }
        assertFailsWith<IllegalArgumentException> { load(dir, client, dir.resolve("other.p8")) }
        Files.writeString(dir.resolve("AppleOAuthPrivateKey.p8"), "invalid-key")
        assertFailsWith<IllegalArgumentException> { load(dir, client) }
    }

    @Test
    fun exchangesCodeWithDevelopmentSignature(@TempDir dir: Path) {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val encoded = Base64.getEncoder().encodeToString(pair.private.encoded)
        Files.writeString(dir.resolve("AppleOAuthPrivateKey.p8"), "-----BEGIN PRIVATE KEY-----\n$encoded\n-----END PRIVATE KEY-----")
        val apple = load(dir, client)
        val form = CompletableFuture<String>()
        val provider = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        provider.createContext("/token") { exchange ->
            form.complete(exchange.requestBody.bufferedReader().use { it.readText() })
            val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"email":"dev@example.test","nickname":"sample"}""".toByteArray())
            val body = """{"id_token":"header.$payload.signature","access_token":"test"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        provider.start()
        try {
            val url = OAuthUrl("http://127.0.0.1:${provider.address.port}/token")
            val service = OAuthService(OAuthProperties(url, url), apple, TokenService("test"), mapper)
            assertEquals("dev@example.test", service.getOAuthLoginResult(AccountTypeName.APPLE, "test-code").accountInfo.email)
            val fields = form.get().split("&").associate {
                it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), Charsets.UTF_8)
            }
            assertEquals(client, fields["client_id"])
            assertEquals("test-code", fields["code"])
            val jwt = Jwts.parser().verifyWith(pair.public).build().parseSignedClaims(fields.getValue("client_secret"))
            assertEquals("test-key", jwt.header.keyId)
            assertEquals("test-team", jwt.payload.issuer)
            assertEquals(client, jwt.payload.subject)
            assertEquals(setOf("https://appleid.apple.com"), jwt.payload.audience)
        } finally {
            provider.stop(0)
        }
    }
}

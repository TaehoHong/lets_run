package com.example.running.domain.auth.service

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.running.config.properties.Credential
import com.example.running.config.properties.CredentialProperties
import com.example.running.config.properties.OAuthProperties
import com.example.running.config.properties.OAuthUrl
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.test.context.support.TestPropertySourceUtils
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class OAuthLoggingTest {
    @Test
    fun `provider exchange keeps credentials out of URLs logs and errors`(@TempDir dir: Path) {
        val googleId = "322350985432-b80625n5j0jkpnb6r9ftb9rcbgmvdg2h.apps.googleusercontent.com"
        val file = dir.resolve("GoogleCredential.json")
        val mapper = jacksonObjectMapper()
        mapper.writeValue(file.toFile(), Credential(googleId, "private-google-secret"))
        AnnotationConfigApplicationContext().use { context ->
            context.environment.setActiveProfiles("develop")
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context, "credentials.file-path.google=${file.toUri()}")
            context.beanFactory.registerSingleton("mapper", mapper)
            context.register(CredentialProperties::class.java)
            context.refresh()
            context.getBean(CredentialProperties::class.java)
        }
        val apple = Mockito.mock(AppleClientSecretService::class.java)
        Mockito.`when`(apple.getCredential()).thenReturn(Credential("client", "private-secret"))
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"email":"private@example.test","nickname":"sample"}""".toByteArray())
        val provider = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = LinkedBlockingQueue<Pair<String?, String>>()
        val tokens = """{"id_token":"header.$payload.signature","access_token":"private-access"}"""
        provider.createContext("/token") { exchange ->
            val form = exchange.requestBody.bufferedReader().use { it.readText() }
            requests.add(exchange.requestURI.rawQuery to form)
            val body = if (requests.size <= 2) tokens else "private-malformed-response"
            exchange.sendResponseHeaders(200, body.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        val logger = LoggerFactory.getLogger("com.example.running") as Logger
        val events = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(events)
        provider.start()
        try {
            val url = OAuthUrl("http://127.0.0.1:${provider.address.port}/token")
            val service = OAuthService(OAuthProperties(url, url), apple, TokenService("test-only"), jacksonObjectMapper())
            val result = service.getOAuthLoginResult(AccountTypeName.APPLE, "private-code+1")
            assertEquals("private@example.test", result.accountInfo.email)
            val google = service.getOAuthLoginResult(AccountTypeName.GOOGLE, "private-code+2")
            assertEquals("private@example.test", google.accountInfo.email)
            val failure = assertFailsWith<Exception> {
                service.getOAuthLoginResult(AccountTypeName.APPLE, "private-code+3")
            }
            val logs = events.list.joinToString { it.formattedMessage }
            assertFalse(logs.contains("private-") || logs.contains(payload))
            assertFalse(failure.stackTraceToString().contains("private-"))
            assertEquals(3, requests.size)
            requests.forEachIndexed { index, (query, body) ->
                assertNull(query)
                val form = body.split("&").associate {
                    it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), Charsets.UTF_8)
                }
                assertEquals("private-code+${index + 1}", form["code"])
                assertEquals(if (index == 1) googleId else "client", form["client_id"])
                assertEquals(if (index == 1) "private-google-secret" else "private-secret", form["client_secret"])
            }
        } finally {
            provider.stop(0)
            logger.detachAppender(events)
            events.stop()
        }
    }
}

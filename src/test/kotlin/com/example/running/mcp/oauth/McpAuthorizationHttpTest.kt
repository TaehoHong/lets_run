package com.example.running.mcp.oauth

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.running.service.RunningAnalysisService
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.domain.user.service.dto.UserDto
import com.example.running.mcp.LIST_TOOLS
import com.example.running.mcp.mcpClient
import com.example.running.mcp.mcpRequest
import com.example.running.mcp.postMcp
import com.example.running.mcp.startMcpHttpServer
import com.example.running.mcp.tools.RunningTools
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.security.core.token.Sha512DigestUtils
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpAuthorizationHttpTest {
    @Test
    fun `metadata remains closed outside the explicit local profile`() {
        startOAuthServer(localProfile = false).use { server ->
            assertEquals(404, get(server, "/.well-known/oauth-authorization-server").statusCode())
            assertEquals(401, useMcp(server, appToken(server, MEMBER_A)).statusCode())
        }
        startOAuthServer(oauthEnabled = false).use { server ->
            assertEquals(404, get(server, "/.well-known/oauth-authorization-server").statusCode())
        }
    }

    @Test
    fun `a member can grant and revoke a connection through the public OAuth flow`() {
        startOAuthServer().use { server ->
            val metadata = json.readTree(get(server, "/.well-known/oauth-authorization-server").body())
            assertEquals(ISSUER, metadata["issuer"].asText())
            assertEquals(listOf("S256"), metadata["code_challenge_methods_supported"].map { it.asText() })

            val appToken = appToken(server, MEMBER_A)
            val authorization = authorize(server, "alpha")
            val preview = get(server, consentPath(authorization), appToken = appToken)
            assertEquals(200, preview.statusCode(), preview.body())
            assertEquals("Synthetic Alpha", json.readTree(preview.body())["clientName"].asText())

            val complete = approve(server, authorization, appToken, preview = false)
            val callback = get(server, complete, cookie = authorization.cookie)
            assertEquals(302, callback.statusCode(), callback.body())
            val location = callback.location()
            assertEquals("https://alpha.example.test/callback", location.toString().substringBefore("?"))
            val result = query(location)
            assertEquals("client-state", result["state"])
            assertEquals(ISSUER, result["iss"])
            val granted = exchange(server, "alpha", result.getValue("code"))
            assertEquals(200, granted.statusCode(), granted.body())
            val tokens = json.readTree(granted.body())
            assertEquals("runs:read", tokens["scope"].asText())
            val access = tokens["access_token"].asText()
            assertEquals(4, json.readTree(useMcp(server, access).body())["result"]["tools"].size())
            val attemptedSearch = postMcp(
                server, """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"search_runs","arguments":{}}}""",
                "Bearer $access", protocolVersion = "2025-11-25",
            )
            val toolError = json.readTree(attemptedSearch.body()).at("/result/content/0/text").asText()
            assertEquals("INSUFFICIENT_SOURCE_SCOPE", json.readTree(toolError)["code"].asText())
            Mockito.verifyNoInteractions(server.getBean(RunningAnalysisService::class.java))
            assertEquals(401, get(server, CONNECTIONS, appToken = access).statusCode())

            val beta = connect(server, "beta", appToken)
            val otherMember = appToken(server, MEMBER_B)
            val otherAlpha = connect(server, "alpha", otherMember)

            val listed = json.readTree(get(server, CONNECTIONS, appToken = appToken).body())
            assertEquals(listOf("alpha", "beta"), listed.map { it["clientId"].asText() })
            assertEquals("alpha", json.readTree(get(server, CONNECTIONS, appToken = otherMember).body()).single()
                ["clientId"].asText())
            val revoke = send(mcpRequest(server, "$CONNECTIONS/alpha").bearer(appToken).DELETE())
            assertEquals(204, revoke.statusCode())
            assertEquals(401, useMcp(server, access).statusCode())
            val refreshed = refresh(server, "alpha", tokens["refresh_token"].asText())
            assertEquals("invalid_grant", json.readTree(refreshed.body())["error"].asText())
            assertEquals(200, useMcp(server, beta["access_token"].asText()).statusCode())
            assertEquals(200, useMcp(server, otherAlpha["access_token"].asText()).statusCode())
            assertEquals(200, refresh(server, "beta", beta["refresh_token"].asText()).statusCode())
            assertEquals(200, refresh(server, "alpha", otherAlpha["refresh_token"].asText()).statusCode())
        }
    }

    @Test
    fun `authorization enforces registered redirects S256 resource browser and member binding`() {
        startOAuthServer().use { server ->
            val wrongRedirect = requestAuthorization(server, "alpha", "https://alpha.example.test/callback/other")
            assertEquals(400, wrongRedirect.statusCode())
            assertFalse(wrongRedirect.headers().firstValue("Location").isPresent)
            val wrongResource = requestAuthorization(server, "alpha", resource = "$ISSUER/other")
            assertEquals("invalid_target", query(wrongResource.location())["error"])
            val weakPkce = requestAuthorization(server, "alpha", method = "plain")
            assertEquals("invalid_request", query(weakPkce.location())["error"])

            val request = authorize(server, "alpha")
            val a = appToken(server, MEMBER_A)
            val b = appToken(server, MEMBER_B)
            assertEquals(401, get(server, consentPath(request)).statusCode())
            assertEquals(404, decide(server, request, a, "approve").statusCode())
            assertEquals(200, get(server, consentPath(request), appToken = a).statusCode())
            assertEquals(404, get(server, consentPath(request), appToken = b).statusCode())
            assertEquals(404, decide(server, request, b, "approve").statusCode())
            val continuation = approve(server, request, a, preview = false)
            assertEquals(404, get(server, continuation).statusCode())
            assertEquals(404, get(server, continuation.substringBefore("&proof="), cookie = request.cookie).statusCode())
            val otherBrowser = authorize(server, "alpha")
            assertEquals(404, get(server, continuation, cookie = otherBrowser.cookie).statusCode())
            val callback = get(server, continuation, cookie = request.cookie)
            val code = query(callback.location()).getValue("code")
            assertEquals(404, get(server, continuation, cookie = request.cookie).statusCode())
            assertError("invalid_grant", exchange(server, "beta", code))
            assertError("invalid_grant", exchange(server, "alpha", code, verifier = "x".repeat(43)))
            assertError("invalid_target", exchange(server, "alpha", code, resource = "$ISSUER/other"))
            assertEquals(400, exchange(server, "alpha", code, path = "/mcp/oauth/token?code=synthetic-marker").statusCode())
            val granted = exchange(server, "alpha", code)
            assertEquals(200, granted.statusCode(), granted.body())
            assertError("invalid_grant", exchange(server, "alpha", code))
            assertEquals(401, useMcp(server, json.readTree(granted.body())["access_token"].asText()).statusCode())
        }
    }

    @Test
    fun `consent refuses refresh and missing claims and preserves denial with no grant`() {
        startOAuthServer().use { server ->
            val tokens = server.getBean(TokenService::class.java)
                .generateTokens(MEMBER_A, "Synthetic A", true, AuthorityType.USER)
            val request = authorize(server, "alpha")
            assertEquals(401, get(server, consentPath(request), appToken = tokens.refreshToken).statusCode())
            assertEquals(401, get(server, consentPath(request), appToken = tokenWithMissingAgreementClaim()).statusCode())

            val terms = server.getBean(UserAgreementService::class.java)
            assertEquals(200, get(server, consentPath(request), appToken = tokens.accessToken).statusCode())
            Mockito.`when`(terms.isAllTermsAgreed(MEMBER_A)).thenReturn(false)
            assertEquals(403, get(server, consentPath(request), appToken = tokens.accessToken).statusCode())
            assertEquals(403, decide(server, request, tokens.accessToken, "approve").statusCode())
            Mockito.`when`(terms.isAllTermsAgreed(MEMBER_A)).thenReturn(true)
            val denial = approve(server, request, tokens.accessToken, decision = "deny")
            val location = get(server, denial, cookie = request.cookie).location()
            assertEquals("access_denied", query(location)["error"])
            assertEquals("client-state", query(location)["state"])
            assertFalse("code" in query(location))
            assertTrue(json.readTree(get(server, CONNECTIONS, appToken = tokens.accessToken).body()).isEmpty)
        }
    }

    @Test
    fun `access expiry rotation replay withdrawal and OAuth revocation are enforced`() {
        startOAuthServer().use { server ->
            val a = appToken(server, MEMBER_A)
            val clock = server.getBean(OAuthTestClock::class.java)
            val expiringRequest = authorize(server, "alpha")
            clock.advance(301)
            assertEquals(404, get(server, consentPath(expiringRequest), appToken = a).statusCode())
            val expiringCode = authorize(server, "alpha")
            val complete = approve(server, expiringCode, a)
            val code = query(get(server, complete, cookie = expiringCode.cookie).location()).getValue("code")
            clock.advance(61)
            assertError("invalid_grant", exchange(server, "alpha", code))

            val tokens = connect(server, "alpha", a)
            val refresh = tokens["refresh_token"].asText()
            clock.advance(301)
            assertEquals(401, useMcp(server, tokens["access_token"].asText()).statusCode())
            val rotated = json.readTree(refresh(server, "alpha", refresh).body())
            assertEquals(200, useMcp(server, rotated["access_token"].asText()).statusCode())
            assertError("invalid_grant", refresh(server, "alpha", refresh))
            assertEquals(401, useMcp(server, rotated["access_token"].asText()).statusCode())
            assertError("invalid_grant", refresh(server, "alpha", rotated["refresh_token"].asText()))

            val beta = connect(server, "beta", a)
            val b = appToken(server, MEMBER_B)
            val other = connect(server, "beta", b)
            assertEquals(200, postForm(server, "/mcp/oauth/revoke", "client_id" to "alpha", "token" to beta["refresh_token"].asText()).statusCode())
            assertEquals(200, useMcp(server, beta["access_token"].asText()).statusCode())
            assertEquals(200, postForm(server, "/mcp/oauth/revoke", "client_id" to "beta", "token" to beta["refresh_token"].asText()).statusCode())
            assertEquals(401, useMcp(server, beta["access_token"].asText()).statusCode())
            assertEquals(200, useMcp(server, other["access_token"].asText()).statusCode())
            val lostTerms = connect(server, "alpha", a)
            val terms = server.getBean(UserAgreementService::class.java)
            Mockito.`when`(terms.isAllTermsAgreed(MEMBER_A)).thenReturn(false)
            assertEquals(401, useMcp(server, lostTerms["access_token"].asText()).statusCode())
            assertError("invalid_grant", refresh(server, "alpha", lostTerms["refresh_token"].asText()))
            val users = server.getBean(UserRepository::class.java)
            Mockito.`when`(users.findUserDto(MEMBER_B)).thenReturn(null)
            assertEquals(401, useMcp(server, other["access_token"].asText()).statusCode())
            assertError("invalid_grant", refresh(server, "beta", other["refresh_token"].asText()))
            assertEquals(403, get(server, CONNECTIONS, appToken = b).statusCode())
        }
    }

    private fun startOAuthServer(localProfile: Boolean = true, oauthEnabled: Boolean = true): ServletWebServerApplicationContext =
        startMcpHttpServer(
            "spring.profiles.active=${if (localProfile) "mcp-local" else "synthetic"}",
            "runtaeho.mcp.enabled=true",
            "runtaeho.mcp.resource=$RESOURCE",
            "runtaeho.mcp.authorization-server=$ISSUER",
            "runtaeho.mcp.oauth.enabled=$oauthEnabled",
            "runtaeho.mcp.oauth.clients[alpha].name=Synthetic Alpha",
            "runtaeho.mcp.oauth.clients[alpha].redirect-uri=https://alpha.example.test/callback",
            "runtaeho.mcp.oauth.clients[beta].name=Synthetic Beta",
            "runtaeho.mcp.oauth.clients[beta].redirect-uri=https://beta.example.test/callback",
            sources = arrayOf(OAuthTestBeans::class.java),
        )

    private fun authorize(server: ServletWebServerApplicationContext, client: String): BrowserAuthorization {
        val response = requestAuthorization(server, client)
        assertEquals(302, response.statusCode(), response.body())
        val cookie = response.headers().firstValue("Set-Cookie").orElseThrow()
        assertTrue(cookie.startsWith("__Host-runtaeho-mcp="))
        assertTrue("Secure" in cookie && "HttpOnly" in cookie && "SameSite=Lax" in cookie)
        return BrowserAuthorization(query(response.location()).getValue("request"), cookie.substringBefore(";"))
    }

    private fun requestAuthorization(
        server: ServletWebServerApplicationContext,
        client: String,
        redirect: String = "https://$client.example.test/callback",
        resource: String = RESOURCE,
        method: String = "S256",
    ) = get(server, "/mcp/oauth/authorize?" + encode(
            "response_type" to "code",
            "client_id" to client,
            "redirect_uri" to redirect,
            "code_challenge_method" to method,
            "code_challenge" to CHALLENGE,
            "scope" to "runs:read",
            "state" to "client-state",
            "resource" to resource,
        ))

    private fun approve(
        server: ServletWebServerApplicationContext,
        authorization: BrowserAuthorization,
        token: String,
        preview: Boolean = true,
        decision: String = "approve",
    ): String {
        if (preview) assertEquals(200, get(server, consentPath(authorization), appToken = token).statusCode())
        val approval = decide(server, authorization, token, decision)
        assertEquals(200, approval.statusCode(), approval.body())
        val complete = URI(json.readTree(approval.body())["continueUrl"].asText())
        assertEquals(ISSUER, "${complete.scheme}://${complete.authority}")
        return complete.rawPath + "?" + complete.rawQuery
    }

    private fun connect(server: ServletWebServerApplicationContext, client: String, appToken: String): JsonNode {
        val request = authorize(server, client)
        val continuation = approve(server, request, appToken)
        val code = query(get(server, continuation, cookie = request.cookie).location()).getValue("code")
        val response = exchange(server, client, code)
        assertEquals(200, response.statusCode(), response.body())
        return json.readTree(response.body())
    }

    private fun assertError(error: String, response: HttpResponse<String>) {
        assertEquals(400, response.statusCode(), response.body())
        assertEquals(error, json.readTree(response.body())["error"].asText())
    }

    private fun tokenWithMissingAgreementClaim(): String {
        val key = Keys.hmacShaKeyFor(Base64.getEncoder().encode(Sha512DigestUtils.sha(APP_SECRET)))
        return Jwts.builder().id(MEMBER_A.toString()).subject("Synthetic A")
            .claim("role", AuthorityType.USER.role).expiration(Date.from(Instant.now().plusSeconds(300)))
            .signWith(key).compact()
    }

    private fun appToken(server: ServletWebServerApplicationContext, member: Long): String =
        server.getBean(TokenService::class.java)
            .generateTokens(member, "Synthetic", true, AuthorityType.USER).accessToken

    private fun consentPath(authorization: BrowserAuthorization) = "$CONSENT?request=${authorization.request}"

    private fun decide(
        server: ServletWebServerApplicationContext,
        authorization: BrowserAuthorization,
        appToken: String,
        decision: String,
    ) = send(mcpRequest(server, CONSENT).bearer(appToken)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("""{"request":"${authorization.request}","decision":"$decision"}""")))

    private fun exchange(
        server: ServletWebServerApplicationContext,
        client: String,
        code: String,
        resource: String = RESOURCE,
        verifier: String = VERIFIER,
        path: String = "/mcp/oauth/token",
    ) = postForm(server, path,
            "grant_type" to "authorization_code",
            "resource" to resource,
            "client_id" to client,
            "code" to code,
            "redirect_uri" to "https://$client.example.test/callback",
            "code_verifier" to verifier,
        )

    private fun refresh(server: ServletWebServerApplicationContext, client: String, token: String) =
        postForm(server, "/mcp/oauth/token",
            "grant_type" to "refresh_token", "resource" to RESOURCE, "client_id" to client, "refresh_token" to token,
        )

    private fun postForm(server: ServletWebServerApplicationContext, path: String, vararg values: Pair<String, String>) =
        send(mcpRequest(server, path)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(encode(*values))))

    private fun useMcp(server: ServletWebServerApplicationContext, token: String) =
        postMcp(server, LIST_TOOLS, "Bearer $token", protocolVersion = "2025-11-25")

    private fun get(server: ServletWebServerApplicationContext, path: String, appToken: String? = null, cookie: String? = null) =
        send(mcpRequest(server, path).apply {
            if (appToken != null) bearer(appToken)
            if (cookie != null) header("Cookie", cookie)
        }.GET())

    private fun HttpRequest.Builder.bearer(token: String) = header("Authorization", "Bearer $token")

    private fun send(request: HttpRequest.Builder) = mcpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())

    private fun HttpResponse<String>.location(): URI = URI(headers().firstValue("Location").orElseThrow())

    private fun query(uri: URI): Map<String, String> = uri.rawQuery.split('&')
        .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), UTF_8) }

    private fun encode(vararg values: Pair<String, String>) =
        values.joinToString("&") { (key, value) -> "${URLEncoder.encode(key, UTF_8)}=${URLEncoder.encode(value, UTF_8)}" }

    private data class BrowserAuthorization(val request: String, val cookie: String)

    @Configuration(proxyBeanMethods = false)
    @Import(McpOAuthConfig::class, LocalMcpOAuthConfig::class, McpOAuthController::class, McpConsentController::class, RunningTools::class)
    class OAuthTestBeans {
        @Bean
        @Primary
        fun signedAppTokens() = TokenService(APP_SECRET)

        @Bean
        fun oauthClock() = OAuthTestClock()

        @Bean
        fun analysis(): RunningAnalysisService = Mockito.mock(RunningAnalysisService::class.java)

        @Bean
        fun users(): UserRepository = Mockito.mock(UserRepository::class.java).also {
            Mockito.`when`(it.findUserDto(MEMBER_A)).thenReturn(UserDto(MEMBER_A, "Synthetic A", AuthorityType.USER))
            Mockito.`when`(it.findUserDto(MEMBER_B)).thenReturn(UserDto(MEMBER_B, "Synthetic B", AuthorityType.USER))
        }

        @Bean
        fun terms(): UserAgreementService = Mockito.mock(UserAgreementService::class.java).also {
            Mockito.`when`(it.isAllTermsAgreed(MEMBER_A)).thenReturn(true)
            Mockito.`when`(it.isAllTermsAgreed(MEMBER_B)).thenReturn(true)
        }
    }

    class OAuthTestClock : Clock() {
        @Volatile
        private var current = Instant.parse("2026-01-01T00:00:00Z")

        fun advance(seconds: Long) {
            current = current.plusSeconds(seconds)
        }

        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(current, zone)
        override fun instant(): Instant = current
    }

    private companion object {
        val json = jacksonObjectMapper()
        const val CONSENT = "/api/v1/mcp/authorization-requests"
        const val CONNECTIONS = "/api/v1/mcp/connections"
        const val ISSUER = "https://mcp.example.test"
        const val RESOURCE = "$ISSUER/mcp"
        const val APP_SECRET = "synthetic-mcp-test-signing-key"
        const val MEMBER_A = 71L
        const val MEMBER_B = 72L
        // RFC 7636, Appendix B.
        const val VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    }
}

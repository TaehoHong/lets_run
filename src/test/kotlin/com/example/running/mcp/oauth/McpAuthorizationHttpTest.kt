package com.example.running.mcp.oauth

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordingMethod
import com.example.running.domain.running.service.RunningAnalysisService
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunSearchResult
import com.example.running.domain.running.service.dto.RunSummary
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
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.security.core.token.Sha512DigestUtils
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpAuthorizationHttpTest {
    @Test
    fun `metadata remains closed outside the production profile`() {
        startOAuthServer(productionProfile = false).use { server ->
            assertEquals(404, get(server, "/.well-known/oauth-authorization-server").statusCode())
            assertEquals(401, useMcp(server, appToken(server, MEMBER_A)).statusCode())
        }
        startOAuthServer(oauthEnabled = false).use { server ->
            assertEquals(404, get(server, "/.well-known/oauth-authorization-server").statusCode())
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `a member can grant and revoke a connection through the public OAuth flow`(output: CapturedOutput) {
        assertEquals(HttpClient.Redirect.NEVER, mcpClient.followRedirects())
        startOAuthServer(debugMvc = true).use { server ->
            val metadata = json.readTree(get(server, "/.well-known/oauth-authorization-server").body())
            assertEquals(ISSUER, metadata["issuer"].asText())
            assertEquals(listOf("S256"), metadata["code_challenge_methods_supported"].map { it.asText() })

            val appToken = appToken(server, MEMBER_A)
            val authorization = authorize(server, "alpha")
            val waiting = poll(server, authorization)
            assertEquals(204, waiting.statusCode(), waiting.body())
            assertTrue(waiting.body().isEmpty())

            val preview = previewCode(server, authorization.userCode, appToken)
            assertEquals(200, preview.statusCode(), preview.body())
            val consent = json.readTree(preview.body())
            assertEquals("Synthetic Alpha", consent["clientName"].asText())
            assertEquals(authorization.request, consent["request"].asText())
            assertEquals(authorization.userCode, consent["userCode"].asText())
            assertInstant(consent, "expiresAt", "2026-01-01T00:05:00Z")
            assertApprovedSources(consent)

            val complete = approve(server, authorization, appToken, preview = false)
            assertEquals(404, previewCode(server, authorization.userCode, appToken).statusCode())
            val location = readyRedirect(poll(server, authorization))
            assertEquals(CALLBACKS.getValue("alpha"), location.toString().substringBefore("?"))
            assertEquals(404, poll(server, authorization).statusCode())
            assertEquals(404, get(server, complete, cookie = authorization.cookie).statusCode())
            val result = query(location)
            assertEquals("client-state", result["state"])
            assertEquals(ISSUER, result["iss"])
            val granted = exchange(server, "alpha", result.getValue("code"))
            assertEquals(200, granted.statusCode(), granted.body())
            val tokens = json.readTree(granted.body())
            assertEquals("runs:read", tokens["scope"].asText())
            val access = tokens["access_token"].asText()
            assertEquals(4, json.readTree(useMcp(server, access).body())["result"]["tools"].size())
            val analysis = server.getBean(RunningAnalysisService::class.java)
            val filter = RunAnalysisFilter(LocalDate.parse("2026-02-01"), LocalDate.parse("2026-03-01"), ZoneId.of("Asia/Seoul"))
            val syntheticRun = RunSummary(
                40L, OffsetDateTime.parse("2026-02-14T08:00:00+09:00"), 10_000, 3_000, 300.0, null, null,
                RunningRecordSource.GARMIN, RunningRecordingMethod.RECORDED, null,
            )
            Mockito.`when`(analysis.searchRuns(MEMBER_A, APPROVED_SOURCES, filter, 10, null))
                .thenReturn(RunSearchResult(listOf(syntheticRun), null))
            val search = postMcp(
                server, """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"search_runs","arguments":{
                    "from":"2026-02-01","toExclusive":"2026-03-01","timeZone":"Asia/Seoul","limit":10
                }}}""",
                "Bearer $access", protocolVersion = "2025-11-25",
            )
            assertEquals(200, search.statusCode(), search.body())
            val searchResult = json.readTree(search.body()).path("result")
            assertFalse(searchResult.path("isError").asBoolean(), search.body())
            val returnedRun = searchResult.at("/structuredContent/runs").single()
            assertEquals(40L, returnedRun["runId"].asLong())
            assertEquals("GARMIN", returnedRun["source"].asText())
            Mockito.verify(analysis).searchRuns(MEMBER_A, APPROVED_SOURCES, filter, 10, null)
            assertEquals(401, get(server, CONNECTIONS, appToken = access).statusCode())

            val betaAuthorization = authorize(server, "beta")
            assertEquals(204, poll(server, betaAuthorization).statusCode())
            assertEquals(200, previewCode(server, betaAuthorization.userCode, appToken).statusCode())
            approve(server, betaAuthorization, appToken, preview = false)
            val betaLocation = readyRedirect(poll(server, betaAuthorization))
            assertEquals(CALLBACKS.getValue("beta"), betaLocation.toString().substringBefore("?"))
            val betaExchange = exchange(server, "beta", query(betaLocation).getValue("code"))
            assertEquals(200, betaExchange.statusCode(), betaExchange.body())
            val beta = json.readTree(betaExchange.body())
            val otherMember = appToken(server, MEMBER_B)
            val otherAlpha = connect(server, "alpha", otherMember)

            val listed = json.readTree(get(server, CONNECTIONS, appToken = appToken).body())
            assertEquals(listOf("alpha", "beta"), listed.map { it["clientId"].asText() })
            listed.forEach { connection ->
                assertApprovedSources(connection)
                assertInstant(connection, "connectedAt", "2026-01-01T00:00:00Z")
                assertInstant(connection, "expiresAt", "2026-01-15T00:00:00Z")
            }
            val otherConnection = json.readTree(get(server, CONNECTIONS, appToken = otherMember).body()).single()
            assertEquals("alpha", otherConnection["clientId"].asText())
            assertApprovedSources(otherConnection)
            val revoke = send(mcpRequest(server, "$CONNECTIONS/alpha").bearer(appToken).DELETE())
            assertEquals(204, revoke.statusCode())
            assertEquals(401, useMcp(server, access).statusCode())
            val refreshed = refresh(server, "alpha", tokens["refresh_token"].asText())
            assertEquals("invalid_grant", json.readTree(refreshed.body())["error"].asText())
            assertEquals(200, useMcp(server, beta["access_token"].asText()).statusCode())
            assertEquals(200, useMcp(server, otherAlpha["access_token"].asText()).statusCode())
            assertEquals(200, refresh(server, "beta", beta["refresh_token"].asText()).statusCode())
            assertEquals(200, refresh(server, "alpha", otherAlpha["refresh_token"].asText()).statusCode())

            val converterLog = output.all.lineSequence().filter { "Writing [" in it || "Read [" in it }.joinToString("\n")
            assertTrue("Synthetic Alpha" in converterLog, "Expected MVC converter debug output for the connection list")
            assertFalse(authorization.userCode in converterLog, "MVC converter logged the phone code")
            assertFalse(authorization.request in converterLog, "MVC converter logged the browser request")
            assertFalse(result.getValue("code") in converterLog, "MVC converter logged the OAuth authorization code")
            assertFalse(access in converterLog, "MVC converter logged the access token")
            assertFalse(tokens["refresh_token"].asText() in converterLog, "MVC converter logged the refresh token")
        }
    }

    @Test
    fun `authorization enforces registered redirects S256 resource browser and member binding`() {
        startOAuthServer().use { server ->
            val wrongRedirect = requestAuthorization(server, "alpha", "${CALLBACKS.getValue("alpha")}/other")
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
            assertEquals(404, previewCode(server, request.userCode, b).statusCode())
            assertEquals(404, decide(server, request, b, "approve").statusCode())
            val continuation = approve(server, request, a, preview = false)
            assertEquals(404, get(server, continuation).statusCode())
            assertEquals(404, get(server, continuation.substringBefore("&proof="), cookie = request.cookie).statusCode())
            val otherBrowser = authorize(server, "alpha")
            assertEquals(404, get(server, continuation, cookie = otherBrowser.cookie).statusCode())
            assertEquals(404, poll(server, request, cookie = null).statusCode())
            assertEquals(404, poll(server, request, cookie = otherBrowser.cookie).statusCode())
            assertEquals(403, poll(server, request, origin = null).statusCode())
            assertEquals(403, poll(server, request, origin = "https://other.example.test").statusCode())
            val callback = get(server, continuation, cookie = request.cookie)
            val code = query(callback.location()).getValue("code")
            assertEquals(404, get(server, continuation, cookie = request.cookie).statusCode())
            assertEquals(404, poll(server, request).statusCode())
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
            assertEquals(401, previewCode(server, request.userCode, tokens.refreshToken).statusCode())
            assertEquals(401, previewCode(server, request.userCode, tokenWithMissingAgreementClaim()).statusCode())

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
    fun `browser polling completes a denial once without issuing a code`() {
        startOAuthServer().use { server ->
            val token = appToken(server, MEMBER_A)
            val request = authorize(server, "beta")
            assertEquals(200, previewCode(server, request.userCode, token).statusCode())
            val complete = approve(server, request, token, preview = false, decision = "deny")

            val redirect = readyRedirect(poll(server, request))
            assertEquals(CALLBACKS.getValue("beta"), redirect.toString().substringBefore("?"))
            assertEquals(mapOf("state" to "client-state", "iss" to ISSUER, "error" to "access_denied"), query(redirect))
            assertEquals(404, poll(server, request).statusCode())
            assertEquals(404, get(server, complete, cookie = request.cookie).statusCode())
            assertTrue(json.readTree(get(server, CONNECTIONS, appToken = token).body()).isEmpty)
        }
    }

    private fun qrUrl(response: HttpResponse<String>): String {
        val encoded = assertNotNull(Regex("src=\"data:image/png;base64,([A-Za-z0-9+/=]+)\"")
            .find(response.body())).groupValues[1]
        val image = Base64.getDecoder().decode(encoded).inputStream().use { assertNotNull(ImageIO.read(it)) }
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val luminance = RGBLuminanceSource(image.width, image.height, pixels)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(luminance)), mapOf(DecodeHintType.PURE_BARCODE to true)).text
    }

    @Test
    fun `QR keeps handoff fields in the fragment and offers both stores`() {
        startOAuthServer().use { server ->
            val response = requestAuthorization(server, "alpha")
            val authorization = browserAuthorization(response)
            val content = qrUrl(response)
            assertEquals("$ISSUER/mcp/oauth/open", content.substringBefore('#'))
            val parts = URI(content).fragment.split('.')
            assertEquals(3, parts.size)
            assertEquals(authorization.userCode, parts[0])
            assertTrue(parts[1].matches(Regex("[A-Za-z0-9_-]{43}")))
            assertEquals(server.getBean(OAuthTestClock::class.java).instant().plusSeconds(300).toEpochMilli(), parts[2].toLong())
            assertFalse(authorization.request in content)
            assertTrue(">${authorization.userCode}<" in response.body())
            assertFalse("숫자 코드 입력" in response.body())
            assertFalse("설정 &gt; AI 서비스 연결" in response.body())
            assertFalse("개발용 연결" in response.body())

            val open = get(server, URI(content).rawPath)
            assertEquals(200, open.statusCode(), open.body())
            assertTrue(open.headers().firstValue("Content-Type").orElse("").startsWith("text/html"))
            assertTrue(open.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            assertTrue("window.location.hash.slice(1)" in open.body())
            assertTrue("app://user/mcp-connection?code=" in open.body())
            assertTrue("https://play.google.com/store/apps/details?id=com.runtaeho.runtaeho" in open.body())
            assertTrue("https://apps.apple.com/app/runtaeho/id6755414468" in open.body())
            assertFalse(parts[1] in open.body())
            assertTrue("QR 코드를 다시 스캔하세요." in open.body())
            assertFalse("runtaeho-dev://" in open.body())
            assertFalse("설정 &gt; AI 서비스 연결" in open.body())
            assertFalse(authorization.request in open.body())
        }
    }

    @Test
    fun `a Play install can resume once with an eligible app session but still needs approval`() {
        startOAuthServer().use { server ->
            val a = appToken(server, MEMBER_A)
            val b = appToken(server, MEMBER_B)
            val page = requestAuthorization(server, "alpha")
            val auth = browserAuthorization(page)
            val id = URI(qrUrl(page)).fragment.split('.')[1]
            fun resume(value: String, token: String? = a) =
                postJson(server, "$CONSENT/preview", mapOf("installId" to value), appToken = token)

            assertEquals(401, resume(id, null).statusCode())
            assertEquals(401, resume(id, tokenWithMissingAgreementClaim()).statusCode())
            assertEquals(400, resume(auth.userCode).statusCode())
            assertEquals(400, postJson(server, "$CONSENT/preview", mapOf("code" to auth.userCode, "installId" to id), a).statusCode())
            assertEquals(404, resume(auth.request).statusCode())
            val resumed = resume(id)
            assertEquals(200, resumed.statusCode())
            assertTrue(resumed.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            assertEquals(json.valueToTree<JsonNode>(mapOf("userCode" to auth.userCode)), json.readTree(resumed.body()))
            assertEquals(404, resume(id).statusCode())
            assertEquals(404, previewCode(server, auth.userCode, b).statusCode())
            assertEquals(200, previewCode(server, auth.userCode, a).statusCode())
            assertEquals(204, poll(server, auth).statusCode())
            approve(server, auth, a, preview = false)
            assertEquals(200, poll(server, auth).statusCode())

            val opened = requestAuthorization(server, "beta")
            val scanned = browserAuthorization(opened)
            assertEquals(200, previewCode(server, scanned.userCode, a).statusCode())
            assertEquals(404, resume(URI(qrUrl(opened)).fragment.split('.')[1]).statusCode())

            val later = requestAuthorization(server, "beta")
            val stale = URI(qrUrl(later)).fragment.split('.')[1]
            server.getBean(OAuthTestClock::class.java).advance(300)
            assertEquals(404, resume(stale).statusCode())
        }
    }

    @Test
    fun `approval codes require an app token and an eight digit JSON string`() {
        startOAuthServer().use { server ->
            val request = authorize(server, "alpha")
            val token = appToken(server, MEMBER_A)
            assertEquals(401, previewCode(server, request.userCode).statusCode())
            assertEquals(400, previewCode(server, 12345678, token).statusCode())
            assertEquals(400, previewCode(server, "1234x678", token).statusCode())
            assertEquals(400, previewCode(server, "1234567", token).statusCode())

            val response = previewCode(server, request.userCode, token)
            assertEquals(200, response.statusCode(), response.body())
            val consent = json.readTree(response.body())
            assertEquals(request.userCode, consent["userCode"].asText())
            assertEquals(request.request, consent["request"].asText())
        }
    }

    @Test
    fun `five unrecognized approval codes limit only that app member until the window expires`() {
        startOAuthServer().use { server ->
            val a = appToken(server, MEMBER_A)
            val b = appToken(server, MEMBER_B)
            val request = authorize(server, "alpha")
            val wrongCode = request.userCode.dropLast(1) + if (request.userCode.last() == '0') '1' else '0'
            val rejected = List(5) { previewCode(server, wrongCode, a).statusCode() }
            assertEquals(listOf(404, 404, 404, 404, 404), rejected)
            assertEquals(429, previewCode(server, request.userCode, a).statusCode())
            assertEquals(200, previewCode(server, request.userCode, b).statusCode())

            server.getBean(OAuthTestClock::class.java).advance(301)
            val freshRequest = authorize(server, "alpha")
            assertEquals(200, previewCode(server, freshRequest.userCode, a).statusCode())
        }
    }

    @Test
    fun `failed exchange of an older code cannot revoke another connection`() {
        startOAuthServer().use { server ->
            val app = appToken(server, MEMBER_A)
            val older = authorize(server, "alpha")
            val continuation = approve(server, older, app)
            val code = query(get(server, continuation, cookie = older.cookie).location()).getValue("code")
            val replacement = connect(server, "alpha", app)
            val terms = server.getBean(UserAgreementService::class.java)
            Mockito.`when`(terms.isAllTermsAgreed(MEMBER_A)).thenReturn(false)
            assertError("invalid_grant", exchange(server, "alpha", code))
            Mockito.`when`(terms.isAllTermsAgreed(MEMBER_A)).thenReturn(true)
            assertEquals(200, useMcp(server, replacement["access_token"].asText()).statusCode())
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
            assertEquals(404, previewCode(server, expiringRequest.userCode, a).statusCode())
            assertEquals(404, poll(server, expiringRequest).statusCode())
            val expiringCode = authorize(server, "alpha")
            val complete = approve(server, expiringCode, a)
            val code = query(get(server, complete, cookie = expiringCode.cookie).location()).getValue("code")
            clock.advance(61)
            assertError("invalid_grant", exchange(server, "alpha", code))

            val tokens = connect(server, "alpha", a)
            val refresh = tokens["refresh_token"].asText()
            clock.advance(3601)
            assertEquals(401, useMcp(server, tokens["access_token"].asText()).statusCode())
            val rotated = json.readTree(refresh(server, "alpha", refresh).body())
            assertEquals(200, useMcp(server, rotated["access_token"].asText()).statusCode())
            clock.advance(61)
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

    @Test
    fun `use keeps a connection alive beyond two weeks and two idle weeks end it`() {
        startOAuthServer().use { server ->
            val clock = server.getBean(OAuthTestClock::class.java)
            var tokens = connect(server, "alpha", appToken(server, MEMBER_A))
            repeat(3) {
                clock.advance(13 * DAY)
                tokens = refreshed(server, "alpha", tokens)
                assertEquals(200, useMcp(server, tokens["access_token"].asText()).statusCode())
            }
            val listed = json.readTree(get(server, CONNECTIONS, appToken = appToken(server, MEMBER_A)).body()).single()
            assertInstant(listed, "connectedAt", "2026-01-01T00:00:00Z")
            assertInstant(listed, "expiresAt", "2026-02-23T00:00:00Z")

            clock.advance(14 * DAY)
            assertEquals(401, useMcp(server, tokens["access_token"].asText()).statusCode())
            assertError("invalid_grant", refresh(server, "alpha", tokens["refresh_token"].asText()))
            assertTrue(json.readTree(get(server, CONNECTIONS, appToken = appToken(server, MEMBER_A)).body()).isEmpty)
        }
    }

    @Test
    fun `refreshing without calling MCP does not count as use`() {
        startOAuthServer().use { server ->
            val clock = server.getBean(OAuthTestClock::class.java)
            var tokens = connect(server, "alpha", appToken(server, MEMBER_A))
            clock.advance(14 * DAY - 60)
            tokens = refreshed(server, "alpha", tokens)
            assertEquals(60, tokens["expires_in"].asLong())
            clock.advance(60)
            assertEquals(401, useMcp(server, tokens["access_token"].asText()).statusCode())
            assertError("invalid_grant", refresh(server, "alpha", tokens["refresh_token"].asText()))
        }
    }

    @Test
    fun `concurrent and retried refreshes return the same tokens without ending the connection`() {
        startOAuthServer().use { server ->
            val clock = server.getBean(OAuthTestClock::class.java)
            val token = connect(server, "alpha", appToken(server, MEMBER_A))["refresh_token"].asText()
            val bodies = (1..4).map { CompletableFuture.supplyAsync { refresh(server, "alpha", token) } }
                .map { it.join() }.onEach { assertEquals(200, it.statusCode(), it.body()) }.map { it.body() }
            clock.advance(59)
            val retried = refresh(server, "alpha", token)
            assertEquals(200, retried.statusCode(), retried.body())
            assertEquals(1, (bodies + retried.body()).toSet().size)
            assertEquals(200, useMcp(server, json.readTree(retried.body())["access_token"].asText()).statusCode())
        }
    }

    @Test
    fun `connections survive a server restart`() {
        val connections = InMemoryMcpConnections()
        val tokens = startOAuthServer(connections = connections).use { connect(it, "alpha", appToken(it, MEMBER_A)) }
        startOAuthServer(connections = connections).use { server ->
            assertEquals(200, useMcp(server, tokens["access_token"].asText()).statusCode())
            val rotated = refreshed(server, "alpha", tokens)
            assertEquals(200, useMcp(server, rotated["access_token"].asText()).statusCode())
        }
    }

    @Test
    fun `a connection has no refresh count limit`() {
        startOAuthServer().use { server ->
            var tokens = connect(server, "alpha", appToken(server, MEMBER_A))
            repeat(130) { tokens = refreshed(server, "alpha", tokens) }
            assertEquals(200, useMcp(server, tokens["access_token"].asText()).statusCode())
        }
    }

    private fun refreshed(server: ServletWebServerApplicationContext, client: String, tokens: JsonNode): JsonNode {
        val response = refresh(server, client, tokens["refresh_token"].asText())
        assertEquals(200, response.statusCode(), response.body())
        return json.readTree(response.body())
    }

    private fun startOAuthServer(
        productionProfile: Boolean = true,
        oauthEnabled: Boolean = true,
        debugMvc: Boolean = false,
        connections: McpConnectionRepository = InMemoryMcpConnections(),
    ): ServletWebServerApplicationContext =
        startMcpHttpServer(
            "spring.profiles.active=${if (productionProfile) "production" else "develop"}",
            "runtaeho.mcp.enabled=true",
            "runtaeho.mcp.resource=$RESOURCE",
            "runtaeho.mcp.authorization-server=$ISSUER",
            "runtaeho.mcp.oauth.enabled=$oauthEnabled",
            "runtaeho.mcp.oauth.clients[alpha].name=Synthetic Alpha",
            "runtaeho.mcp.oauth.clients[alpha].redirect-uri=${CALLBACKS.getValue("alpha")}",
            "runtaeho.mcp.oauth.clients[beta].name=Synthetic Beta",
            "runtaeho.mcp.oauth.clients[beta].redirect-uri=${CALLBACKS.getValue("beta")}",
            "logging.level.org.springframework.web.servlet.mvc.method.annotation=${if (debugMvc) "DEBUG" else "INFO"}",
            sources = arrayOf(OAuthTestBeans::class.java),
            beans = mapOf("mcpConnections" to connections),
        )

    private fun authorize(server: ServletWebServerApplicationContext, client: String) =
        browserAuthorization(requestAuthorization(server, client))

    private fun browserAuthorization(response: HttpResponse<String>): BrowserAuthorization {
        assertEquals(200, response.statusCode(), response.body())
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("text/html"))
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
        assertFalse(response.headers().firstValue("Location").isPresent)
        val request = assertNotNull(Regex("data-request=\"([A-Za-z0-9_-]{43})\"").find(response.body())).groupValues[1]
        val code = assertNotNull(Regex("data-code=\"([0-9]{8})\"").find(response.body())).groupValues[1]
        val cookie = response.headers().firstValue("Set-Cookie").orElseThrow()
        assertTrue(cookie.startsWith("__Host-runtaeho-mcp="))
        assertTrue("Secure" in cookie && "HttpOnly" in cookie && "SameSite=Lax" in cookie && "Path=/" in cookie)
        return BrowserAuthorization(request, code, cookie.substringBefore(";"))
    }

    private fun requestAuthorization(
        server: ServletWebServerApplicationContext,
        client: String,
        redirect: String = CALLBACKS.getValue(client),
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

    private fun assertApprovedSources(view: JsonNode) {
        val sources = view.path("sources")
        assertTrue(sources.isArray, view.toString())
        assertEquals(APPROVED_SOURCES.map { it.name }.sorted(), sources.map { it.asText() }.sorted())
    }

    private fun assertInstant(view: JsonNode, field: String, expected: String) {
        val value = assertNotNull(view.path(field).textValue(), "$field must be an ISO instant string")
        assertEquals(Instant.parse(expected), Instant.parse(value), field)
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

    private fun previewCode(server: ServletWebServerApplicationContext, code: Any, appToken: String? = null) =
        postJson(server, "$CONSENT/preview", mapOf("code" to code), appToken = appToken)

    private fun poll(
        server: ServletWebServerApplicationContext,
        authorization: BrowserAuthorization,
        cookie: String? = authorization.cookie,
        origin: String? = ISSUER,
    ) = postJson(server, "/mcp/oauth/poll", mapOf("request" to authorization.request), cookie = cookie, origin = origin)

    private fun readyRedirect(response: HttpResponse<String>): URI {
        assertEquals(200, response.statusCode(), response.body())
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
        assertFalse(response.headers().firstValue("Location").isPresent)
        return URI(json.readTree(response.body())["redirectUrl"].asText())
    }

    private fun postJson(
        server: ServletWebServerApplicationContext,
        path: String,
        body: Map<String, Any>,
        appToken: String? = null,
        cookie: String? = null,
        origin: String? = null,
    ) = send(mcpRequest(server, path).apply {
        if (appToken != null) bearer(appToken)
        if (cookie != null) header("Cookie", cookie)
        if (origin != null) header("Origin", origin)
    }.header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))))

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
            "redirect_uri" to CALLBACKS.getValue(client),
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

    private data class BrowserAuthorization(val request: String, val userCode: String, val cookie: String)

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

    /** Mirrors the SQL contract checked by McpConnectionDatabaseTest. */
    private class InMemoryMcpConnections : McpConnectionRepository(Mockito.mock(NamedParameterJdbcTemplate::class.java)) {
        private val rows = ConcurrentHashMap<McpConnectionKey, McpConnection>()

        override fun findByAccessToken(hash: String) = rows.values.singleOrNull { it.accessTokenHash == hash }
        override fun findByRefreshToken(aiService: String, hash: String) = rows.values.singleOrNull {
            it.key.aiService == aiService && (it.refreshTokenHash == hash || it.previousRefreshTokenHash == hash)
        }
        override fun findByUser(userId: Long) = rows.values.filter { it.key.userId == userId }.sortedBy { it.key.aiService }
        override fun save(connection: McpConnection) {
            rows[connection.key] = connection
        }
        override fun rotate(
            key: McpConnectionKey, refreshHash: String, newAccessHash: String, accessExpiresAt: Instant,
            newRefreshHash: String, issuedAt: Instant,
        ): Boolean {
            val row = rows[key]?.takeIf { it.refreshTokenHash == refreshHash } ?: return false
            return rows.replace(key, row, row.copy(
                accessTokenHash = newAccessHash, accessTokenExpiresAt = accessExpiresAt, refreshTokenHash = newRefreshHash,
                previousRefreshTokenHash = refreshHash, tokenIssuedAt = issuedAt,
            ))
        }
        override fun recordUse(connection: McpConnection, usedAt: Instant) {
            rows.computeIfPresent(connection.key) { _, row ->
                if (row.authorizationCodeHash == connection.authorizationCodeHash) {
                    row.copy(lastUsedAt = maxOf(row.lastUsedAt, usedAt))
                } else row
            }
        }
        override fun delete(key: McpConnectionKey, authorizationCodeHash: String?): Boolean {
            val row = rows[key] ?: return false
            if (authorizationCodeHash != null && authorizationCodeHash != row.authorizationCodeHash) return false
            return rows.remove(key, row)
        }
        override fun deleteUnusedSince(cutoff: Instant) {
            rows.values.removeIf { it.lastUsedAt <= cutoff }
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
        const val DAY = 86_400L
        val CALLBACKS = mapOf(
            "alpha" to "https://chatgpt.com/connector_platform_oauth_redirect",
            "beta" to "https://claude.ai/api/mcp/auth_callback",
        )
        val APPROVED_SOURCES = setOf(
            RunningRecordSource.LIVE, RunningRecordSource.HEALTH, RunningRecordSource.GARMIN,
            RunningRecordSource.APPLE_WATCH, RunningRecordSource.WEAR_OS,
        )
        // RFC 7636, Appendix B.
        const val VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    }
}

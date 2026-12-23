package com.example.running.mcp.oauth

import com.example.running.config.properties.JwtProperties
import com.example.running.helper.authenticateWithUser
import com.example.running.mcp.config.McpEndpoints
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpInputMessage
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.FormHttpMessageConverter
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Collections

@RestController
@Profile("production")
@ConditionalOnProperty(name = ["runtaeho.mcp.enabled", "runtaeho.mcp.oauth.enabled"], havingValue = "true")
internal class McpOAuthController(private val oauth: McpOAuthService, private val mapper: ObjectMapper) {
    private val browserOrigin = URI.create(oauth.issuer).let { issuer ->
        val port = if (issuer.port == 443) -1 else issuer.port
        URI(issuer.scheme, null, issuer.host.lowercase(), port, null, null, null).toASCIIString()
    }

    @GetMapping(McpEndpoints.OAUTH_METADATA)
    fun metadata(): ResponseEntity<Any> = noStore().body(mapOf(
        "issuer" to oauth.issuer,
        "authorization_endpoint" to "${oauth.issuer}${McpEndpoints.OAUTH_AUTHORIZE}",
        "token_endpoint" to "${oauth.issuer}${McpEndpoints.OAUTH_TOKEN}",
        "revocation_endpoint" to "${oauth.issuer}${McpEndpoints.OAUTH_REVOKE}",
        "response_types_supported" to listOf("code"),
        "grant_types_supported" to listOf("authorization_code", "refresh_token"),
        "scopes_supported" to listOf(RUNS_READ),
        "token_endpoint_auth_methods_supported" to listOf("none"),
        "revocation_endpoint_auth_methods_supported" to listOf("none"),
        "code_challenge_methods_supported" to listOf("S256"),
        "authorization_response_iss_parameter_supported" to true,
    ))

    @GetMapping(McpEndpoints.OAUTH_AUTHORIZE)
    fun authorize(request: HttpServletRequest, response: HttpServletResponse) {
        val clientId = request.single("client_id") ?: throw McpOAuthFailure("invalid_request")
        val client = oauth.client(clientId)
        val registeredUri = client.redirectUri.toASCIIString()
        if (request.single("redirect_uri") != registeredUri) throw McpOAuthFailure("invalid_request")
        val state = request.single("state")?.takeIf { it.length <= 512 }
        try {
            if (request.single("response_type") != "code") throw McpOAuthFailure("unsupported_response_type")
            oauth.requireResource(request.single("resource"))
            oauth.requireScope(request.single("scope"))
            val handoff = oauth.begin(
                clientId, request.single("code_challenge"), request.single("code_challenge_method"), state, request.browserCookie(),
            )
            val cookie = ResponseCookie.from(BROWSER_COOKIE, handoff.browser)
                .httpOnly(true).secure(true).sameSite("Lax").path("/").maxAge(REQUEST_SECONDS).build()
            val nonce = McpOAuthPages.nonce()
            val page = McpOAuthPages.authorize(oauth.issuer, client.name, handoff, nonce)
            response.setHeader(HttpHeaders.SET_COOKIE, cookie.toString())
            response.writeOAuthPage(nonce, page)
        } catch (failure: McpOAuthFailure) {
            response.noStoreHeaders()
            response.status = HttpStatus.FOUND.value()
            response.setHeader(HttpHeaders.LOCATION, oauthRedirectUri(registeredUri, state, "error" to failure.error).toASCIIString())
        }
    }

    @GetMapping(McpEndpoints.OAUTH_OPEN)
    fun open(response: HttpServletResponse) {
        val nonce = McpOAuthPages.nonce()
        response.writeOAuthPage(nonce, McpOAuthPages.open(nonce))
    }

    @PostMapping(McpEndpoints.OAUTH_POLL, consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun poll(request: HttpServletRequest, response: HttpServletResponse) {
        if (Collections.list(request.getHeaders(HttpHeaders.ORIGIN)).singleOrNull() != browserOrigin) {
            throw McpOAuthFailure("invalid_request", HttpStatus.FORBIDDEN)
        }
        val id = request.singleJsonField(mapper).get("request")?.textValue() ?: throw McpOAuthFailure("invalid_request")
        val callback = oauth.completeIfReady(id, request.browserCookie())
        if (callback == null) {
            response.noStoreHeaders()
            response.status = HttpStatus.NO_CONTENT.value()
            return
        }
        response.writeOAuthJson(mapper, mapOf("redirectUrl" to callbackUri(callback).toASCIIString()))
    }

    @GetMapping(McpEndpoints.OAUTH_COMPLETE)
    fun complete(request: HttpServletRequest): ResponseEntity<Any> {
        val id = request.single("request") ?: throw McpOAuthFailure("invalid_request")
        val callback = oauth.complete(id, request.browserCookie(), request.single("proof"))
        return redirect(callbackUri(callback)).build()
    }

    private fun callbackUri(callback: Callback): URI {
        val redirect = oauth.client(callback.clientId).redirectUri.toASCIIString()
        val code = callback.code
        return oauthRedirectUri(redirect, callback.state, if (code == null) "error" to "access_denied" else "code" to code)
    }

    @PostMapping(McpEndpoints.OAUTH_TOKEN)
    fun token(request: HttpServletRequest, response: HttpServletResponse) {
        val form = request.form()
        val clientId = form.required("client_id")
        oauth.client(clientId)
        oauth.requireResource(form["resource"])
        oauth.requireScope(form["scope"])
        val tokens = when (form["grant_type"]) {
            "authorization_code" -> oauth.exchange(clientId, form["code"], form["redirect_uri"], form["code_verifier"])
            "refresh_token" -> oauth.refresh(clientId, form["refresh_token"])
            null -> throw McpOAuthFailure("invalid_request")
            else -> throw McpOAuthFailure("unsupported_grant_type")
        }
        response.writeOAuthJson(mapper, tokens)
    }

    @PostMapping(McpEndpoints.OAUTH_REVOKE)
    fun revoke(request: HttpServletRequest): ResponseEntity<Any> {
        val form = request.form()
        val clientId = form.required("client_id")
        oauth.client(clientId)
        oauth.revokeToken(clientId, form["token"])
        return noStore().build()
    }

    @ExceptionHandler(McpOAuthFailure::class)
    fun failure(error: McpOAuthFailure): ResponseEntity<Any> = oauthError(error)

    private fun oauthRedirectUri(registeredUri: String, state: String?, result: Pair<String, String>): URI {
        val query = listOfNotNull(result, state?.let { "state" to it }, "iss" to oauth.issuer)
        return withQuery(registeredUri, *query.toTypedArray())
    }

    private companion object {
        const val BROWSER_COOKIE = "__Host-runtaeho-mcp"

        val formConverter = FormHttpMessageConverter()

        fun HttpServletRequest.browserCookie(): String? =
            cookies?.filter { it.name == BROWSER_COOKIE }?.singleOrNull()?.value

        fun HttpServletRequest.form(): Map<String, String> {
            val charset = runCatching { contentType?.let(MediaType::parseMediaType) }.getOrNull()
            if (charset?.type != "application" || charset.subtype != "x-www-form-urlencoded" ||
                (charset.charset != null && charset.charset != UTF_8)
            ) throw McpOAuthFailure("invalid_request")
            val parsed: MultiValueMap<String, String> = try {
                val bytes = readOAuthBody()
                formConverter.read(null, object : HttpInputMessage {
                    override fun getHeaders(): HttpHeaders = HttpHeaders().apply { contentType = charset }
                    override fun getBody() = bytes.inputStream()
                })
            } catch (_: IllegalArgumentException) {
                throw McpOAuthFailure("invalid_request")
            } catch (_: HttpMessageNotReadableException) {
                throw McpOAuthFailure("invalid_request")
            } catch (_: IOException) {
                throw McpOAuthFailure("invalid_request")
            }
            return parsed.mapValues { (_, values) -> values.singleOrNull() ?: throw McpOAuthFailure("invalid_request") }
        }

        fun Map<String, String>.required(name: String): String =
            get(name)?.takeIf(String::isNotBlank) ?: throw McpOAuthFailure("invalid_request")
    }
}

@RestController
@Profile("production")
@ConditionalOnProperty(name = ["runtaeho.mcp.enabled", "runtaeho.mcp.oauth.enabled"], havingValue = "true")
internal class McpConsentController(
    private val oauth: McpOAuthService,
    private val appTokens: TokenService,
    private val mapper: ObjectMapper,
) {
    @GetMapping(McpEndpoints.APP_AUTHORIZATION_REQUESTS)
    fun preview(request: HttpServletRequest, response: HttpServletResponse) = withAppMember(request) { member ->
        val id = request.single("request") ?: throw McpOAuthFailure("invalid_request")
        response.writeOAuthJson(mapper, oauth.preview(id, member))
    }

    @PostMapping(McpEndpoints.APP_PREVIEW_CODE, consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun previewCode(request: HttpServletRequest, response: HttpServletResponse) = withAppMember(request) { member ->
        val body = request.singleJsonField(mapper)
        val result = when {
            body.has("code") -> oauth.previewCode(body.get("code").textValue(), member)
            body.has("installId") -> mapOf("userCode" to oauth.resumeInstall(body.get("installId").textValue(), member))
            else -> throw McpOAuthFailure("invalid_request")
        }
        response.writeOAuthJson(mapper, result)
    }

    @PostMapping(McpEndpoints.APP_AUTHORIZATION_REQUESTS, consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun decide(request: HttpServletRequest, response: HttpServletResponse, @RequestBody decision: ConsentDecision) = withAppMember(request) { member ->
        val id = decision.request ?: throw McpOAuthFailure("invalid_request")
        val proof = oauth.decide(id, member, decision.decision ?: throw McpOAuthFailure("invalid_request"))
        val url = withQuery("${oauth.issuer}${McpEndpoints.OAUTH_COMPLETE}", "request" to id, "proof" to proof)
        response.writeOAuthJson(mapper, mapOf("continueUrl" to url.toASCIIString()))
    }

    @GetMapping(CONNECTIONS)
    fun list(request: HttpServletRequest): ResponseEntity<Any> = withAppMember(request) { member ->
        noStore().body(oauth.list(member))
    }

    @DeleteMapping("$CONNECTIONS/{clientId}")
    fun revoke(request: HttpServletRequest, @PathVariable clientId: String): ResponseEntity<Any> = withAppMember(request) { member ->
        oauth.revoke(member, clientId)
        noStore(HttpStatus.NO_CONTENT).build()
    }

    @ExceptionHandler(McpOAuthFailure::class)
    fun failure(error: McpOAuthFailure): ResponseEntity<Any> = oauthError(error)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<Any> = oauthError(McpOAuthFailure("invalid_request"))

    private fun <T> withAppMember(request: HttpServletRequest, use: (Long) -> T): T {
        val header = Collections.list(request.getHeaders(JwtProperties.ACCESS_TOKEN_HEADER)).singleOrNull()
        if (header == null || !appTokens.hasAgreedAccessClaims(header)) {
            throw McpOAuthFailure("invalid_token", HttpStatus.UNAUTHORIZED)
        }
        return authenticateWithUser(use)
    }

    data class ConsentDecision(val request: String? = null, val decision: String? = null) {
        override fun toString() = "ConsentDecision"
    }

    private companion object {
        const val CONNECTIONS = "/api/v1/mcp/connections"
    }
}

private fun HttpServletRequest.single(name: String): String? = getParameterValues(name)?.let {
    it.singleOrNull() ?: throw McpOAuthFailure("invalid_request")
}

private const val MAX_OAUTH_BODY_BYTES = 4096

private fun HttpServletRequest.readOAuthBody(): ByteArray = try {
    if (contentLengthLong > MAX_OAUTH_BODY_BYTES) throw McpOAuthFailure("invalid_request")
    inputStream.readNBytes(MAX_OAUTH_BODY_BYTES + 1).also {
        if (it.size > MAX_OAUTH_BODY_BYTES) throw McpOAuthFailure("invalid_request")
    }
} catch (_: IOException) {
    throw McpOAuthFailure("invalid_request")
}

private fun HttpServletRequest.singleJsonField(mapper: ObjectMapper): JsonNode {
    val body = try {
        mapper.factory.createParser(readOAuthBody()).use { parser ->
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree<JsonNode>(parser)
        }
    } catch (_: IOException) {
        throw McpOAuthFailure("invalid_request")
    }
    return body?.takeIf { it.isObject && it.size() == 1 && it.elements().next().isTextual }
        ?: throw McpOAuthFailure("invalid_request")
}

private fun HttpServletResponse.noStoreHeaders() {
    setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
    setHeader(HttpHeaders.PRAGMA, "no-cache")
}

private fun HttpServletResponse.writeOAuthPage(nonce: String, page: String) {
    noStoreHeaders()
    setHeader("Content-Security-Policy", McpOAuthPages.contentSecurityPolicy(nonce))
    contentType = MediaType.TEXT_HTML_VALUE
    characterEncoding = UTF_8.name()
    writer.write(page)
}

// Write sensitive bodies directly so Spring MVC's debug converter logs cannot include their values.
private fun HttpServletResponse.writeOAuthJson(mapper: ObjectMapper, value: Any) {
    noStoreHeaders()
    contentType = MediaType.APPLICATION_JSON_VALUE
    characterEncoding = UTF_8.name()
    writer.write(mapper.writeValueAsString(value))
}

private fun withQuery(base: String, vararg values: Pair<String, String>): URI = URI.create(
    "$base?" + values.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, UTF_8)}" },
)

private fun redirect(to: URI): ResponseEntity.BodyBuilder = noStore(HttpStatus.FOUND).location(to)

private fun noStore(status: HttpStatus = HttpStatus.OK): ResponseEntity.BodyBuilder = ResponseEntity.status(status)
    .header(HttpHeaders.CACHE_CONTROL, "no-store")
    .header(HttpHeaders.PRAGMA, "no-cache")

private fun oauthError(failure: McpOAuthFailure): ResponseEntity<Any> =
    noStore(failure.status).body(mapOf("error" to failure.error))

package com.example.running.mcp.oauth

import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.mcp.config.McpSettings
import com.example.running.mcp.security.McpAccess
import com.example.running.mcp.security.McpAuthorization
import com.example.running.mcp.security.McpTokenVerifier
import org.springframework.http.HttpStatus
import java.nio.charset.StandardCharsets.US_ASCII
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64

internal const val RUNS_READ = "runs:read"
internal const val REQUEST_SECONDS = 300L

internal class McpOAuthFailure(val error: String, val status: HttpStatus = HttpStatus.BAD_REQUEST) : RuntimeException(error)

internal class McpOAuthService(
    mcp: McpSettings,
    private val settings: McpOAuthSettings,
    private val users: UserRepository,
    private val terms: UserAgreementService,
    private val clock: Clock,
) : McpTokenVerifier {
    val issuer = requireNotNull(mcp.authorizationServer).toASCIIString()
    val resource = requireNotNull(mcp.resource).toASCIIString()

    init {
        val resourceUri = requireNotNull(mcp.resource)
        require(issuer == "${resourceUri.scheme}://${resourceUri.rawAuthority}") {
            "The local MCP issuer must be the HTTPS origin of the MCP resource"
        }
        require(settings.clients.isNotEmpty()) { "At least one preregistered MCP client is required" }
    }

    private val lock = Any()
    private val requests = mutableMapOf<String, PendingRequest>()
    private val codes = mutableMapOf<String, Code>()
    private val connections = mutableMapOf<ConnectionKey, Connection>()

    fun client(clientId: String?): RegisteredMcpClient =
        settings.clients[clientId] ?: throw McpOAuthFailure("invalid_client")

    fun requireResource(value: String?) {
        if (value != resource) throw McpOAuthFailure("invalid_target")
    }

    fun requireScope(value: String?) {
        if (value != null && value != RUNS_READ) throw McpOAuthFailure("invalid_scope")
    }

    fun begin(clientId: String, challenge: String?, method: String?, state: String?, browserCookie: String?): BrowserRequest {
        if (method != "S256" || challenge == null || !opaque.matches(challenge) ||
            state.isNullOrEmpty() || state.length > 512
        ) throw McpOAuthFailure("invalid_request")
        val browser = browserCookie?.takeIf(opaque::matches) ?: randomValue()
        val request = randomValue()
        synchronized(lock) {
            purgeExpired()
            requireCapacity(requests.size)
            requests[digest(request)] = PendingRequest(clientId, challenge, state, digest(browser), now().plusSeconds(REQUEST_SECONDS))
        }
        return BrowserRequest(request, browser)
    }

    fun preview(request: String, memberId: Long): ConsentPreview {
        requireEligible(memberId)
        return synchronized(lock) {
            val pending = pending(request)
            if (pending.decision != null || (pending.memberId != null && pending.memberId != memberId)) {
                throw unknownRequest()
            }
            pending.memberId = memberId
            ConsentPreview(pending.clientId, client(pending.clientId).name, resource, RUNS_READ, pending.expiresAt)
        }
    }

    fun decide(request: String, memberId: Long, decision: String): String {
        if (decision != "approve" && decision != "deny") throw McpOAuthFailure("invalid_request")
        if (decision == "approve") requireEligible(memberId) else requireActive(memberId)
        return synchronized(lock) {
            val pending = pending(request)
            if (pending.memberId != memberId || pending.decision != null) throw unknownRequest()
            val proof = randomValue()
            pending.decision = Decision(decision == "approve", digest(proof))
            proof
        }
    }

    fun complete(request: String, browser: String?, proof: String?): Callback = synchronized(lock) {
        val pending = pending(request)
        if (browser == null || !opaque.matches(browser) || digest(browser) != pending.browserDigest) throw unknownRequest()
        val decision = pending.decision ?: throw unknownRequest()
        if (proof == null || !opaque.matches(proof) || digest(proof) != decision.proofDigest) throw unknownRequest()
        val key = ConnectionKey(requireNotNull(pending.memberId), pending.clientId)
        if (!decision.approved) {
            requests.remove(digest(request))
            return@synchronized Callback(pending.clientId, pending.state, null)
        }
        purgeExpired()
        requireCapacity(codes.size)
        val value = randomValue()
        codes[digest(value)] = Code(key, pending.challenge, now().plusSeconds(CODE_SECONDS))
        requests.remove(digest(request))
        Callback(pending.clientId, pending.state, value)
    }

    fun exchange(clientId: String, code: String?, redirect: String?, verifier: String?): Map<String, Any> {
        if (redirect != client(clientId).redirectUri.toASCIIString() || verifier == null || !verifierPattern.matches(verifier)) {
            throw invalidGrant()
        }
        val hash = code?.takeIf(opaque::matches)?.let(::digest) ?: throw invalidGrant()
        val challenge = digest(verifier)
        val authorization = synchronized(lock) { codeFor(hash, clientId, challenge) }
        val eligible = eligible(authorization.key.memberId)
        return synchronized(lock) {
            if (codeFor(hash, clientId, challenge) !== authorization) throw invalidGrant()
            if (!eligible) {
                disconnect(authorization.key)
                throw invalidGrant()
            }
            if (authorization.used) {
                if (connections[authorization.key]?.codeDigest == hash) disconnect(authorization.key)
                throw invalidGrant()
            }
            if (authorization.key !in connections) requireCapacity(connections.size)
            authorization.used = true
            val now = now()
            val connection = Connection(hash, now, now.plusSeconds(CONNECTION_SECONDS))
            val values = mint(connection)
            connections[authorization.key] = connection
            values
        }
    }

    fun refresh(clientId: String, refresh: String?): Map<String, Any> {
        val hash = refresh?.takeIf(opaque::matches)?.let(::digest) ?: throw invalidGrant()
        val key = synchronized(lock) {
            purgeExpired()
            connections.entries.firstOrNull { (key, connection) ->
                key.clientId == clientId && connection.ownsRefresh(hash)
            }?.key ?: throw invalidGrant()
        }
        val eligible = eligible(key.memberId)
        return synchronized(lock) {
            purgeExpired()
            val connection = connections[key]?.takeIf { it.ownsRefresh(hash) } ?: throw invalidGrant()
            if (!eligible || hash in connection.usedRefreshDigests || connection.usedRefreshDigests.size >= MAX_ROTATIONS) {
                disconnect(key)
                throw invalidGrant()
            }
            connection.usedRefreshDigests += hash
            mint(connection)
        }
    }

    fun list(memberId: Long): List<ConnectionView> {
        requireActive(memberId)
        return synchronized(lock) {
            purgeExpired()
            connections.entries.filter { it.key.memberId == memberId }
                .sortedBy { it.key.clientId }
                .map { (key, connection) ->
                    ConnectionView(key.clientId, client(key.clientId).name, RUNS_READ, connection.connectedAt, connection.expiresAt)
                }
        }
    }

    fun revoke(memberId: Long, clientId: String) {
        requireActive(memberId)
        synchronized(lock) {
            disconnect(ConnectionKey(memberId, clientId))
        }
    }

    fun revokeToken(clientId: String, token: String?) {
        if (token.isNullOrBlank()) throw McpOAuthFailure("invalid_request")
        if (!opaque.matches(token)) return
        val hash = digest(token)
        synchronized(lock) {
            purgeExpired()
            val key = connections.entries.firstOrNull { (key, connection) ->
                key.clientId == clientId && (connection.accessDigest == hash || connection.ownsRefresh(hash))
            }?.key
            if (key != null) disconnect(key)
        }
    }

    override fun verify(token: String): McpAuthorization {
        if (!opaque.matches(token)) return McpAuthorization.InvalidToken
        val hash = digest(token)
        val key = synchronized(lock) {
            connections.entries.firstOrNull { (_, connection) -> connection.acceptsAccess(hash, now()) }?.key
        } ?: return McpAuthorization.InvalidToken
        val eligible = eligible(key.memberId)
        return synchronized(lock) {
            if (connections[key]?.acceptsAccess(hash, now()) != true) return@synchronized McpAuthorization.InvalidToken
            if (!eligible) {
                disconnect(key)
                return@synchronized McpAuthorization.InvalidToken
            }
            // The local authorization flow is verifiable without enabling external provision of exercise records.
            McpAuthorization.Granted(McpAccess(key.memberId, emptySet()))
        }
    }

    private fun now(): Instant = clock.instant()

    private fun pending(request: String): PendingRequest {
        if (!opaque.matches(request)) throw unknownRequest()
        purgeExpired()
        return requests[digest(request)] ?: throw unknownRequest()
    }

    private fun codeFor(hash: String, clientId: String, challenge: String): Code {
        purgeExpired()
        return codes[hash]?.takeIf { code ->
            code.key.clientId == clientId && MessageDigest.isEqual(
                code.challenge.toByteArray(US_ASCII), challenge.toByteArray(US_ASCII),
            )
        } ?: throw invalidGrant()
    }

    private fun mint(connection: Connection): Map<String, Any> {
        val access = randomValue()
        val refresh = randomValue()
        val now = now()
        connection.accessDigest = digest(access)
        connection.refreshDigest = digest(refresh)
        connection.accessExpiresAt = minOf(now.plusSeconds(ACCESS_SECONDS), connection.expiresAt)
        return mapOf(
            "access_token" to access,
            "token_type" to "Bearer",
            "expires_in" to (connection.accessExpiresAt.epochSecond - now.epochSecond),
            "refresh_token" to refresh,
            "scope" to RUNS_READ,
        )
    }

    private fun disconnect(key: ConnectionKey) {
        connections.remove(key)
        codes.values.removeIf { it.key == key }
        requests.values.removeIf { it.memberId == key.memberId && it.clientId == key.clientId }
    }

    private fun purgeExpired() {
        val now = now()
        requests.values.removeIf { !now.isBefore(it.expiresAt) }
        codes.values.removeIf { !now.isBefore(it.expiresAt) }
        connections.values.removeIf { !now.isBefore(it.expiresAt) }
    }

    private fun eligible(memberId: Long): Boolean =
        users.findUserDto(memberId) != null && terms.isAllTermsAgreed(memberId)

    private fun requireEligible(memberId: Long) {
        if (!eligible(memberId)) throw McpOAuthFailure("access_denied", HttpStatus.FORBIDDEN)
    }

    private fun requireActive(memberId: Long) {
        if (users.findUserDto(memberId) == null) throw McpOAuthFailure("access_denied", HttpStatus.FORBIDDEN)
    }

    private fun requireCapacity(size: Int) {
        if (size >= MAX_ENTRIES) throw McpOAuthFailure("temporarily_unavailable", HttpStatus.SERVICE_UNAVAILABLE)
    }

    private class PendingRequest(
        val clientId: String,
        val challenge: String,
        val state: String,
        val browserDigest: String,
        val expiresAt: Instant,
        var memberId: Long? = null,
        var decision: Decision? = null,
    )

    private class Decision(val approved: Boolean, val proofDigest: String)

    private class Code(val key: ConnectionKey, val challenge: String, val expiresAt: Instant, var used: Boolean = false)

    private data class ConnectionKey(val memberId: Long, val clientId: String)

    private class Connection(val codeDigest: String, val connectedAt: Instant, val expiresAt: Instant) {
        lateinit var accessDigest: String
        lateinit var refreshDigest: String
        lateinit var accessExpiresAt: Instant
        val usedRefreshDigests = mutableSetOf<String>()

        fun acceptsAccess(digest: String, now: Instant): Boolean = accessDigest == digest && now.isBefore(accessExpiresAt)

        fun ownsRefresh(digest: String): Boolean = refreshDigest == digest || digest in usedRefreshDigests
    }

    private companion object {
        const val CODE_SECONDS = 60L
        const val ACCESS_SECONDS = 300L
        const val CONNECTION_SECONDS = 8 * 3600L
        const val MAX_ENTRIES = 256
        const val MAX_ROTATIONS = 128

        val opaque = Regex("[A-Za-z0-9_-]{43}")
        val verifierPattern = Regex("[A-Za-z0-9_.~-]{43,128}")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val random = SecureRandom()

        fun unknownRequest() = McpOAuthFailure("invalid_request", HttpStatus.NOT_FOUND)
        fun invalidGrant() = McpOAuthFailure("invalid_grant")

        fun randomValue(): String = encoder.encodeToString(ByteArray(32).also(random::nextBytes))

        fun digest(value: String): String =
            encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(US_ASCII)))
    }
}

internal class BrowserRequest(val request: String, val browser: String)
internal class Callback(val clientId: String, val state: String, val code: String?)

internal data class ConsentPreview(
    val clientId: String,
    val clientName: String,
    val resource: String,
    val scope: String,
    val expiresAt: Instant,
)

internal data class ConnectionView(
    val clientId: String,
    val clientName: String,
    val scope: String,
    val connectedAt: Instant,
    val expiresAt: Instant,
)

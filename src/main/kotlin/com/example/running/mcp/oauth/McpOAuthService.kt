package com.example.running.mcp.oauth

import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.service.RunningAnalysisService.Companion.supportedSources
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
    private val connections: McpConnectionRepository,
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
    private val codeAttempts = mutableMapOf<Long, CodeAttempts>()
    private val codes = mutableMapOf<String, Code>()

    // Serializes changes to stored connections. Always taken before [lock], which never spans a database call.
    private val connectionLock = Any()
    private val refreshReplays = mutableMapOf<String, RefreshReplay>()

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
        val installId = randomValue()
        return synchronized(lock) {
            purgeExpired()
            requireCapacity(requests.size)
            var candidate: String
            do {
                candidate = random.nextInt(100_000_000).toString().padStart(8, '0')
            } while (requests.values.any { it.userCode == candidate })
            val expiresAt = now().plusSeconds(REQUEST_SECONDS)
            requests[digest(request)] = PendingRequest(
                request, candidate, clientId, challenge, state, digest(browser), expiresAt, digest(installId),
            )
            BrowserRequest(request, browser, candidate, installId, expiresAt)
        }
    }

    fun preview(request: String, memberId: Long): ConsentPreview {
        requireEligible(memberId)
        return synchronized(lock) {
            preview(pending(request), memberId)
        }
    }

    fun previewCode(code: String, memberId: Long): ConsentPreview {
        recordCodeAttempt(memberId)
        if (!userCodePattern.matches(code)) throw McpOAuthFailure("invalid_request")
        requireEligible(memberId)
        return synchronized(lock) {
            purgeExpired()
            val pending = requests.values.firstOrNull { it.userCode == code } ?: throw unknownRequest()
            preview(pending, memberId)
        }
    }

    fun resumeInstall(installId: String, memberId: Long): String {
        if (!opaque.matches(installId)) throw McpOAuthFailure("invalid_request")
        requireEligible(memberId)
        val hash = digest(installId)
        return synchronized(lock) {
            purgeExpired()
            val pending = requests.values.firstOrNull { it.installDigest == hash } ?: throw unknownRequest()
            // Claim the request for this member. The normal QR screen still previews and asks for consent.
            preview(pending, memberId).userCode
        }
    }

    private fun preview(pending: PendingRequest, memberId: Long): ConsentPreview {
        if (pending.decision != null || (pending.memberId != null && pending.memberId != memberId)) {
            throw unknownRequest()
        }
        pending.memberId = memberId
        pending.installDigest = null
        return ConsentPreview(
            pending.request, pending.userCode, pending.clientId, client(pending.clientId).name,
            resource, RUNS_READ, supportedSources, pending.expiresAt,
        )
    }

    private fun recordCodeAttempt(memberId: Long) {
        synchronized(lock) {
            val now = now()
            codeAttempts.values.removeIf { !now.isBefore(it.expiresAt) }
            val attempts = codeAttempts[memberId] ?: run {
                if (codeAttempts.size >= MAX_ENTRIES) throw tooManyCodeAttempts()
                CodeAttempts(now.plusSeconds(REQUEST_SECONDS)).also { codeAttempts[memberId] = it }
            }
            if (attempts.count >= MAX_CODE_ATTEMPTS) throw tooManyCodeAttempts()
            attempts.count++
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
        val pending = browserPending(request, browser)
        val decision = pending.decision ?: throw unknownRequest()
        if (proof == null || !opaque.matches(proof) || digest(proof) != decision.proofDigest) throw unknownRequest()
        consumeDecision(pending, decision)
    }

    fun completeIfReady(request: String, browser: String?): Callback? = synchronized(lock) {
        val pending = browserPending(request, browser)
        val decision = pending.decision ?: return@synchronized null
        consumeDecision(pending, decision)
    }

    private fun browserPending(request: String, browser: String?): PendingRequest {
        val pending = pending(request)
        if (browser == null || !opaque.matches(browser) || digest(browser) != pending.browserDigest) throw unknownRequest()
        return pending
    }

    private fun consumeDecision(pending: PendingRequest, decision: Decision): Callback {
        val requestDigest = digest(pending.request)
        val key = McpConnectionKey(requireNotNull(pending.memberId), pending.clientId)
        if (!decision.approved) {
            requests.remove(requestDigest)
            return Callback(pending.clientId, pending.state, null)
        }
        requireCapacity(codes.size)
        val value = randomValue()
        codes[digest(value)] = Code(key, pending.challenge, now().plusSeconds(CODE_SECONDS))
        requests.remove(requestDigest)
        return Callback(pending.clientId, pending.state, value)
    }

    fun exchange(clientId: String, code: String?, redirect: String?, verifier: String?): Map<String, Any> {
        if (redirect != client(clientId).redirectUri.toASCIIString() || verifier == null || !verifierPattern.matches(verifier)) {
            throw invalidGrant()
        }
        val hash = code?.takeIf(opaque::matches)?.let(::digest) ?: throw invalidGrant()
        val challenge = digest(verifier)
        val authorization = synchronized(lock) { codeFor(hash, clientId, challenge) }
        val eligible = eligible(authorization.key.userId)
        return synchronized(connectionLock) {
            val reused = synchronized(lock) {
                if (codeFor(hash, clientId, challenge) !== authorization) throw invalidGrant()
                authorization.used.also { authorization.used = true }
            }
            if (!eligible || reused) {
                disconnect(authorization.key, hash)
                throw invalidGrant()
            }
            val now = now()
            connections.deleteUnusedSince(now.minusSeconds(IDLE_SECONDS))
            val tokens = mint(now, now.plusSeconds(IDLE_SECONDS))
            connections.save(McpConnection(
                authorization.key, hash, digest(tokens.access), tokens.accessExpiresAt,
                digest(tokens.refresh), null, now, now, now,
            ))
            tokens.response
        }
    }

    fun refresh(clientId: String, refresh: String?): Map<String, Any> {
        val hash = refresh?.takeIf(opaque::matches)?.let(::digest) ?: throw invalidGrant()
        return synchronized(connectionLock) {
            val now = now()
            refreshReplays.values.removeIf { !now.isBefore(it.expiresAt) }
            val connection = connections.findByRefreshToken(clientId, hash)?.takeIf { now.isBefore(it.expiresAt()) }
                ?: throw invalidGrant()
            if (!eligible(connection.key.userId)) {
                disconnect(connection.key, connection.authorizationCodeHash)
                throw invalidGrant()
            }
            if (connection.refreshTokenHash != hash) {
                // Clients may refresh concurrently or retry after losing a response. Later reuse means the token leaked.
                refreshReplays[hash]?.let { return@synchronized it.response }
                if (!now.isBefore(connection.tokenIssuedAt.plusSeconds(REPLAY_SECONDS))) {
                    disconnect(connection.key, connection.authorizationCodeHash)
                }
                throw invalidGrant()
            }
            val tokens = mint(now, connection.expiresAt())
            val rotated = connections.rotate(
                connection.key, hash, digest(tokens.access), tokens.accessExpiresAt, digest(tokens.refresh), now,
            )
            if (!rotated) throw invalidGrant()
            refreshReplays[hash] = RefreshReplay(tokens.response, now.plusSeconds(REPLAY_SECONDS))
            tokens.response
        }
    }

    fun list(memberId: Long): List<ConnectionView> {
        requireActive(memberId)
        val now = now()
        return connections.findByUser(memberId)
            .filter { now.isBefore(it.expiresAt()) }
            .mapNotNull { connection ->
                val client = settings.clients[connection.key.aiService] ?: return@mapNotNull null
                ConnectionView(
                    connection.key.aiService, client.name, RUNS_READ,
                    supportedSources, connection.connectedAt, connection.expiresAt(),
                )
            }
    }

    fun revoke(memberId: Long, clientId: String) {
        requireActive(memberId)
        synchronized(connectionLock) { disconnect(McpConnectionKey(memberId, clientId)) }
    }

    fun revokeToken(clientId: String, token: String?) {
        if (token.isNullOrBlank()) throw McpOAuthFailure("invalid_request")
        if (!opaque.matches(token)) return
        val hash = digest(token)
        synchronized(connectionLock) {
            val connection = connections.findByAccessToken(hash)?.takeIf { it.key.aiService == clientId }
                ?: connections.findByRefreshToken(clientId, hash)
            if (connection != null) disconnect(connection.key, connection.authorizationCodeHash)
        }
    }

    override fun verify(token: String): McpAuthorization {
        if (!opaque.matches(token)) return McpAuthorization.InvalidToken
        val now = now()
        val connection = connections.findByAccessToken(digest(token))?.takeIf {
            it.key.aiService in settings.clients && now.isBefore(it.accessTokenExpiresAt) && now.isBefore(it.expiresAt())
        } ?: return McpAuthorization.InvalidToken
        if (!eligible(connection.key.userId)) {
            synchronized(connectionLock) { disconnect(connection.key, connection.authorizationCodeHash) }
            return McpAuthorization.InvalidToken
        }
        if (!now.isBefore(connection.lastUsedAt.plusSeconds(USE_RECORD_SECONDS))) connections.recordUse(connection, now)
        return McpAuthorization.Granted(McpAccess(connection.key.userId, supportedSources))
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
            code.key.aiService == clientId && MessageDigest.isEqual(
                code.challenge.toByteArray(US_ASCII), challenge.toByteArray(US_ASCII),
            )
        } ?: throw invalidGrant()
    }

    private fun McpConnection.expiresAt(): Instant = lastUsedAt.plusSeconds(IDLE_SECONDS)

    private fun mint(now: Instant, connectionExpiresAt: Instant): IssuedTokens =
        IssuedTokens(randomValue(), randomValue(), now, minOf(now.plusSeconds(ACCESS_SECONDS), connectionExpiresAt))

    /** Callers hold [connectionLock]. */
    private fun disconnect(key: McpConnectionKey, authorizationCodeHash: String? = null) {
        val deleted = connections.delete(key, authorizationCodeHash)
        if (!deleted && authorizationCodeHash != null) return
        synchronized(lock) {
            codes.values.removeIf { it.key == key }
            requests.values.removeIf { it.memberId == key.userId && it.clientId == key.aiService }
        }
    }

    private fun purgeExpired() {
        val now = now()
        requests.values.removeIf { !now.isBefore(it.expiresAt) }
        codes.values.removeIf { !now.isBefore(it.expiresAt) }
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
        val request: String,
        val userCode: String,
        val clientId: String,
        val challenge: String,
        val state: String,
        val browserDigest: String,
        val expiresAt: Instant,
        var installDigest: String?,
        var memberId: Long? = null,
        var decision: Decision? = null,
    )

    private class CodeAttempts(val expiresAt: Instant, var count: Int = 0)

    private class Decision(val approved: Boolean, val proofDigest: String)

    private class Code(val key: McpConnectionKey, val challenge: String, val expiresAt: Instant, var used: Boolean = false)

    private class IssuedTokens(val access: String, val refresh: String, now: Instant, val accessExpiresAt: Instant) {
        val response: Map<String, Any> = mapOf(
            "access_token" to access,
            "token_type" to "Bearer",
            "expires_in" to (accessExpiresAt.epochSecond - now.epochSecond),
            "refresh_token" to refresh,
            "scope" to RUNS_READ,
        )
    }

    private class RefreshReplay(val response: Map<String, Any>, val expiresAt: Instant)

    private companion object {
        const val CODE_SECONDS = 60L
        const val ACCESS_SECONDS = 3600L
        const val IDLE_SECONDS = 14 * 86_400L
        const val USE_RECORD_SECONDS = 3600L
        const val REPLAY_SECONDS = 60L
        const val MAX_ENTRIES = 256
        const val MAX_CODE_ATTEMPTS = 5

        val opaque = Regex("[A-Za-z0-9_-]{43}")
        val userCodePattern = Regex("[0-9]{8}")
        val verifierPattern = Regex("[A-Za-z0-9_.~-]{43,128}")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val random = SecureRandom()

        fun unknownRequest() = McpOAuthFailure("invalid_request", HttpStatus.NOT_FOUND)
        fun invalidGrant() = McpOAuthFailure("invalid_grant")
        fun tooManyCodeAttempts() = McpOAuthFailure("slow_down", HttpStatus.TOO_MANY_REQUESTS)

        fun randomValue(): String = encoder.encodeToString(ByteArray(32).also(random::nextBytes))

        fun digest(value: String): String =
            encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(US_ASCII)))
    }
}

internal class BrowserRequest(
    val request: String,
    val browser: String,
    val userCode: String,
    val installId: String,
    val expiresAt: Instant,
)
internal class Callback(val clientId: String, val state: String, val code: String?)

internal class ConsentPreview(
    val request: String,
    val userCode: String,
    val clientId: String,
    val clientName: String,
    val resource: String,
    val scope: String,
    val sources: Set<RunningRecordSource>,
    val expiresAt: Instant,
)

internal data class ConnectionView(
    val clientId: String,
    val clientName: String,
    val scope: String,
    val sources: Set<RunningRecordSource>,
    val connectedAt: Instant,
    val expiresAt: Instant,
)

package com.example.running.mcp.oauth

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset.UTC

data class McpConnectionKey(val userId: Long, val aiService: String)

data class McpConnection(
    val key: McpConnectionKey,
    val authorizationCodeHash: String,
    val accessTokenHash: String,
    val accessTokenExpiresAt: Instant,
    val refreshTokenHash: String,
    val previousRefreshTokenHash: String?,
    val tokenIssuedAt: Instant,
    val connectedAt: Instant,
    val lastUsedAt: Instant,
)

@Repository
class McpConnectionRepository(private val jdbc: NamedParameterJdbcTemplate) {

    fun findByAccessToken(hash: String): McpConnection? = jdbc.query(
        "SELECT * FROM mcp_connection WHERE access_token_hash = :hash", mapOf("hash" to hash), ::connection,
    ).singleOrNull()

    /** Matches the current refresh token and the one it replaced. */
    fun findByRefreshToken(aiService: String, hash: String): McpConnection? = jdbc.query(
        """
        SELECT * FROM mcp_connection
        WHERE ai_service = :aiService AND (refresh_token_hash = :hash OR previous_refresh_token_hash = :hash)
        """.trimIndent(), mapOf("aiService" to aiService, "hash" to hash), ::connection,
    ).singleOrNull()

    fun findByUser(userId: Long): List<McpConnection> = jdbc.query(
        "SELECT * FROM mcp_connection WHERE user_id = :userId ORDER BY ai_service", mapOf("userId" to userId), ::connection,
    )

    /** Reconnecting the same service replaces its previous connection. */
    fun save(connection: McpConnection) {
        jdbc.update(
            """
            REPLACE INTO mcp_connection (
                user_id, ai_service, authorization_code_hash, access_token_hash, access_token_expire_datetime,
                refresh_token_hash, previous_refresh_token_hash, token_issued_datetime, connected_datetime, last_used_datetime
            ) VALUES (
                :userId, :aiService, :codeHash, :accessHash, :accessExpiresAt,
                :refreshHash, :previousRefreshHash, :issuedAt, :connectedAt, :lastUsedAt
            )
            """.trimIndent(),
            mapOf(
                "userId" to connection.key.userId,
                "aiService" to connection.key.aiService,
                "codeHash" to connection.authorizationCodeHash,
                "accessHash" to connection.accessTokenHash,
                "accessExpiresAt" to utc(connection.accessTokenExpiresAt),
                "refreshHash" to connection.refreshTokenHash,
                "previousRefreshHash" to connection.previousRefreshTokenHash,
                "issuedAt" to utc(connection.tokenIssuedAt),
                "connectedAt" to utc(connection.connectedAt),
                "lastUsedAt" to utc(connection.lastUsedAt),
            ),
        )
    }

    /** Returns false when another request already replaced [refreshHash] or removed the connection. */
    fun rotate(
        key: McpConnectionKey, refreshHash: String, newAccessHash: String, accessExpiresAt: Instant,
        newRefreshHash: String, issuedAt: Instant,
    ): Boolean = jdbc.update(
        """
        UPDATE mcp_connection
        SET access_token_hash = :accessHash, access_token_expire_datetime = :accessExpiresAt,
            previous_refresh_token_hash = :refreshHash, refresh_token_hash = :newRefreshHash,
            token_issued_datetime = :issuedAt
        WHERE user_id = :userId AND ai_service = :aiService AND refresh_token_hash = :refreshHash
        """.trimIndent(),
        mapOf(
            "userId" to key.userId, "aiService" to key.aiService, "refreshHash" to refreshHash,
            "accessHash" to newAccessHash, "accessExpiresAt" to utc(accessExpiresAt),
            "newRefreshHash" to newRefreshHash, "issuedAt" to utc(issuedAt),
        ),
    ) == 1

    fun recordUse(connection: McpConnection, usedAt: Instant) {
        jdbc.update(
            """
            UPDATE mcp_connection SET last_used_datetime = :usedAt
            WHERE user_id = :userId AND ai_service = :aiService
                AND authorization_code_hash = :codeHash AND last_used_datetime < :usedAt
            """.trimIndent(),
            mapOf("userId" to connection.key.userId, "aiService" to connection.key.aiService,
                "codeHash" to connection.authorizationCodeHash, "usedAt" to utc(usedAt)),
        )
    }

    fun delete(key: McpConnectionKey, authorizationCodeHash: String? = null): Boolean = jdbc.update(
        """
        DELETE FROM mcp_connection WHERE user_id = :userId AND ai_service = :aiService
            AND (:codeHash IS NULL OR authorization_code_hash = :codeHash)
        """.trimIndent(),
        mapOf("userId" to key.userId, "aiService" to key.aiService, "codeHash" to authorizationCodeHash),
    ) == 1

    fun deleteUnusedSince(cutoff: Instant) {
        jdbc.update("DELETE FROM mcp_connection WHERE last_used_datetime <= :cutoff", mapOf("cutoff" to utc(cutoff)))
    }

    private fun connection(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = McpConnection(
        McpConnectionKey(rs.getLong("user_id"), rs.getString("ai_service")),
        rs.getString("authorization_code_hash"),
        rs.getString("access_token_hash"),
        rs.instant("access_token_expire_datetime"),
        rs.getString("refresh_token_hash"),
        rs.getString("previous_refresh_token_hash"),
        rs.instant("token_issued_datetime"),
        rs.instant("connected_datetime"),
        rs.instant("last_used_datetime"),
    )

    private fun utc(value: Instant): LocalDateTime = LocalDateTime.ofInstant(value, UTC)

    private fun ResultSet.instant(column: String): Instant = getObject(column, LocalDateTime::class.java).toInstant(UTC)
}

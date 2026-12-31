package com.example.running.mcp.oauth

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.core.io.ClassPathResource
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import java.time.Instant
import java.util.concurrent.CompletableFuture
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Recreates its tables in a disposable schema named test_mcp and applies the real migration. */
@EnabledIfEnvironmentVariable(named = "MCP_CONNECTION_TEST_DB_URL", matches = ".+")
class McpConnectionDatabaseTest {
    private lateinit var connections: McpConnectionRepository

    @BeforeEach
    fun setup() {
        val url = System.getenv("MCP_CONNECTION_TEST_DB_URL")
        require(url.matches(Regex("jdbc:mariadb://127[.]0[.]0[.]1:(?!3306/|3395/)[0-9]+/test_mcp"))) {
            "Use a disposable test_mcp schema on an isolated localhost port"
        }
        val source = DriverManagerDataSource(url, "root", System.getenv("MCP_CONNECTION_TEST_DB_PASSWORD") ?: "")
        val jdbc = JdbcTemplate(source)
        jdbc.execute("DROP TABLE IF EXISTS mcp_connection")
        jdbc.execute("DROP TABLE IF EXISTS user")
        jdbc.execute("CREATE TABLE user (id BIGINT UNSIGNED PRIMARY KEY) ENGINE=InnoDB")
        jdbc.execute("INSERT INTO user VALUES (71), (72)")
        ResourceDatabasePopulator(ClassPathResource("db/migration/V1.17.0__create_mcp_connection.sql")).execute(source)
        connections = McpConnectionRepository(NamedParameterJdbcTemplate(source))
    }

    @Test
    fun `stores every field and isolates members and services`() {
        val chatgpt = connection(71, "chatgpt", "a").copy(previousRefreshTokenHash = hash("a-previous"))
        val claude = connection(71, "claude", "b")
        val other = connection(72, "claude", "c")
        listOf(claude, chatgpt, other).forEach(connections::save)

        assertEquals(listOf(chatgpt, claude), connections.findByUser(71))
        assertEquals(other, connections.findByAccessToken(other.accessTokenHash))
        assertEquals(chatgpt, connections.findByRefreshToken("chatgpt", chatgpt.refreshTokenHash))
        assertEquals(chatgpt, connections.findByRefreshToken("chatgpt", hash("a-previous")))
        assertNull(connections.findByRefreshToken("claude", chatgpt.refreshTokenHash))

        connections.delete(claude.key)
        assertEquals(listOf(chatgpt), connections.findByUser(71))
        assertEquals(listOf(other), connections.findByUser(72))
        assertFailsWith<DataIntegrityViolationException> { connections.save(connection(99, "claude", "d")) }
    }

    @Test
    fun `reconnecting replaces the tokens of the same service`() {
        val old = connection(71, "claude", "old").copy(previousRefreshTokenHash = hash("older"))
        val new = connection(71, "claude", "new")
        connections.save(old)
        connections.save(new)
        connections.recordUse(old, NOW.plusSeconds(60))
        assertEquals(false, connections.delete(old.key, old.authorizationCodeHash))
        assertEquals(listOf(new), connections.findByUser(71))
        assertNull(connections.findByAccessToken(old.accessTokenHash))
        assertNull(connections.findByRefreshToken("claude", hash("older")))
    }

    @Test
    fun `only one concurrent rotation of a refresh token succeeds`() {
        val row = connection(71, "claude", "a")
        connections.save(row)
        val issued = NOW.plusSeconds(10)
        val winners = (1..8).map { n ->
            CompletableFuture.supplyAsync {
                n to connections.rotate(row.key, row.refreshTokenHash, hash("access$n"), issued.plusSeconds(3600), hash("refresh$n"), issued)
            }
        }.map { it.join() }.filter { it.second }
        val n = winners.single().first
        assertEquals(
            row.copy(
                accessTokenHash = hash("access$n"), accessTokenExpiresAt = issued.plusSeconds(3600),
                refreshTokenHash = hash("refresh$n"), previousRefreshTokenHash = row.refreshTokenHash, tokenIssuedAt = issued,
            ),
            connections.findByUser(71).single(),
        )
    }

    @Test
    fun `use only moves forward and unused connections are removed at the cutoff`() {
        val used = connection(71, "claude", "a")
        val unused = connection(72, "claude", "b")
        connections.save(used)
        connections.save(unused)
        connections.recordUse(used, NOW.plusSeconds(100))
        connections.recordUse(used, NOW.plusSeconds(50))
        assertEquals(NOW.plusSeconds(100), connections.findByUser(71).single().lastUsedAt)

        connections.deleteUnusedSince(NOW)
        assertTrue(connections.findByUser(72).isEmpty())
        assertEquals(1, connections.findByUser(71).size)
    }

    private fun connection(user: Long, service: String, seed: String) = McpConnection(
        McpConnectionKey(user, service), hash("$seed-code"), hash("$seed-access"), NOW.plusSeconds(3600),
        hash("$seed-refresh"), null, NOW, NOW.minusSeconds(5), NOW,
    )

    private fun hash(value: String) = value.padEnd(43, '_')

    private companion object {
        val NOW: Instant = Instant.parse("2026-01-01T00:00:00.123456Z")
    }
}

package com.example.running.common

import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import javax.sql.DataSource

@RestController
@DependsOnDatabaseInitialization
class HealthyCheckController(
    @Value("\${server.name}")
    private val serverName: String,
    @Value("\${server.type}")
    private val activeType: String,
    private val dataSource: DataSource,
    @Value("\${spring.datasource.username}")
    private val databaseUser: String,
) {

    private val requiredVersions = PathMatchingResourcePatternResolver()
        .getResources("classpath*:db/migration/V*.sql")
        .map { requireNotNull(it.filename).removePrefix("V").substringBefore("__") }
        .toSet()

    @PostConstruct
    fun requireReadyDatabase() {
        check(isDatabaseHealthy()) { "Database is not ready for this backend version" }
    }

    @GetMapping("/healthy-check")
    fun healthyCheck(): ResponseEntity<String> {
        return if (isDatabaseHealthy()) {
            ResponseEntity.ok(serverName)
        } else {
            ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("unavailable")
        }
    }

    @GetMapping("/active-type")
    fun activeType(): String {
        return activeType
    }

    private fun isDatabaseHealthy(): Boolean {
        return try {
            val connection = dataSource.connection
            try {
                if (!connection.isValid(2)) return false
                val schema = if (serverName == "running-backend-develop") "running_dev" else "running"
                if (connection.catalog != schema || requiredVersions.isEmpty()) return false
                connection.createStatement().use { statement ->
                    statement.queryTimeout = 2
                    statement.executeQuery("""
                        SELECT version, success, SUBSTRING_INDEX(CURRENT_USER(), '@', 1) AS db_user
                        FROM flyway_schema_history
                    """.trimIndent()).use { rows ->
                        // A later compatible migration must not make the active color unavailable.
                        val missing = requiredVersions.toMutableSet()
                        while (rows.next()) {
                            if (!rows.getBoolean("success") || rows.getString("db_user") != databaseUser) return false
                            missing.remove(rows.getString("version"))
                        }
                        missing.isEmpty()
                    }
                }
            } finally {
                connection.close()
            }
        } catch (e: Exception) {
            false
        }
    }
}

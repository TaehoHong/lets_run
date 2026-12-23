package com.example.running.common

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import javax.sql.DataSource

@RestController
class HealthyCheckController(
    @Value("\${server.name}")
    private val serverName: String,
    @Value("\${server.type}")
    private val activeType: String,
    private val dataSource: DataSource,
) {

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
                if (serverName != "running-backend-develop") return true
                if (connection.catalog != "running_dev") return false
                connection.createStatement().use { statement ->
                    statement.queryTimeout = 2
                    statement.executeQuery("""
                        SELECT version, success, SUBSTRING_INDEX(CURRENT_USER(), '@', 1) AS db_user
                        FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1
                    """.trimIndent()).use { rows ->
                        rows.next() && rows.getBoolean("success") && rows.getString("version") == "1.17.0" &&
                            rows.getString("db_user") == "running_develop"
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

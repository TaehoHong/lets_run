package com.example.running.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import java.io.File
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus
import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource

class HealthyCheckControllerTest {

    private val versions = File("src/main/resources/db/migration").listFiles()!!
        .filter { it.name.startsWith("V") && it.extension == "sql" }
        .map { it.name.drop(1).substringBefore("__") }

    private fun database(
        schema: String = "running_dev",
        user: String = "running_develop",
        history: List<String> = versions,
        failed: String? = null,
    ): DataSource {
        val source = mock(DataSource::class.java)
        val connection = mock(Connection::class.java)
        val statement = mock(java.sql.Statement::class.java)
        val rows = mock(java.sql.ResultSet::class.java)
        `when`(source.connection).thenReturn(connection)
        `when`(connection.isValid(2)).thenReturn(true)
        `when`(connection.catalog).thenReturn(schema)
        `when`(connection.createStatement()).thenReturn(statement)
        var index = -1
        `when`(statement.executeQuery(org.mockito.ArgumentMatchers.contains("flyway_schema_history"))).thenAnswer {
            index = -1
            rows
        }
        `when`(rows.next()).thenAnswer { ++index < history.size }
        `when`(rows.getBoolean("success")).thenAnswer { history[index] != failed }
        `when`(rows.getString("version")).thenAnswer { history[index] }
        `when`(rows.getString("db_user")).thenReturn(user)
        return source
    }

    @Test
    fun `production requires its own schema and all migrations before startup`() {
        fun production(source: DataSource) = HealthyCheckController("running-backend", "blue", source, "app")
        val controller = production(database("running", "app"))
        controller.requireReadyDatabase()
        assertEquals("running-backend", controller.healthyCheck().body)
        assertThrows(IllegalStateException::class.java) {
            production(database("running", "app", versions - "1.19.0")).requireReadyDatabase()
        }
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, production(database(user = "app")).healthyCheck().statusCode)
    }

    @Test
    fun `healthyCheck returns service unavailable without leaking database error`() {
        val dataSource = mock(DataSource::class.java)
        `when`(dataSource.connection).thenThrow(SQLException("jdbc:mariadb://secret-host/running"))
        val controller = HealthyCheckController(
            serverName = "running-backend",
            activeType = "blue",
            dataSource = dataSource,
            databaseUser = "app",
        )

        val response = controller.healthyCheck()

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode)
        assertEquals("unavailable", response.body)
    }

    @Test
    fun `develop cannot become ready on a valid production connection`() {
        val dataSource = mock(DataSource::class.java)
        val connection = mock(Connection::class.java)
        `when`(dataSource.connection).thenReturn(connection)
        `when`(connection.isValid(2)).thenReturn(true)
        `when`(connection.catalog).thenReturn("running")
        val controller = HealthyCheckController("running-backend-develop", "blue", dataSource, "running_develop")
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, controller.healthyCheck().statusCode)
        verify(connection).close()
    }

    @Test
    fun `develop requires its account and all bundled migrations but tolerates later successful versions`() {
        fun status(source: DataSource) =
            HealthyCheckController("running-backend-develop", "blue", source, "running_develop").healthyCheck().statusCode
        assertEquals(HttpStatus.OK, status(database()))
        assertEquals(HttpStatus.OK, status(database(history = versions + "2.0.0")))
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, status(database(history = versions - "1.18.0" - "1.19.0")))
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, status(database(history = versions - "1.18.0")))
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, status(database(failed = "1.18.0")))
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, status(database(user = "other")))
    }

    @Test
    fun `activeType returns configured server type`() {
        val controller = HealthyCheckController(
            serverName = "running-backend",
            activeType = "green",
            dataSource = mock(DataSource::class.java),
            databaseUser = "app",
        )

        assertEquals("green", controller.activeType())
    }
}

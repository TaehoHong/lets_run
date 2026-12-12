package com.example.running.domain.avatar.service

import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

/** Only a dedicated empty test schema may be initialized with the project's existing migrations. */
internal object IsolatedCatalogDatabase {
    val source: DriverManagerDataSource by lazy {
        val url = checkNotNull(System.getenv("AVATAR_EQUIPMENT_TEST_DB_URL"))
        val address = Regex("jdbc:mariadb://127[.]0[.]0[.]1:([0-9]+)/test_avatar").matchEntire(url)
        val port = requireNotNull(address).groupValues[1].toInt()
        require(port in 1..65535 && port != 3306 && port != 3395)
        val source = DriverManagerDataSource(url, System.getenv("AVATAR_EQUIPMENT_TEST_DB_USERNAME"),
            System.getenv("AVATAR_EQUIPMENT_TEST_DB_PASSWORD"))
        val tables = JdbcTemplate(source).queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()", Int::class.java)
        if (tables == 0) {
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate()
        }
        source
    }
}

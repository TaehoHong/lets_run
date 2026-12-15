package com.example.running.domain.running.service

import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.entity.RunningRecordItem
import com.example.running.domain.running.enums.RunningRecordSource.APPLE_WATCH
import com.example.running.domain.running.enums.RunningRecordSource.GARMIN
import com.example.running.domain.running.enums.RunningRecordSource.HEALTH
import com.example.running.domain.running.enums.RunningRecordSource.LIVE
import com.example.running.domain.running.enums.RunningRecordSource.WEAR_OS
import com.example.running.domain.running.repository.QRunningRecordRepositoryImpl
import com.example.running.domain.running.repository.RunAnalysisPosition
import com.example.running.domain.running.repository.RunningRecordItemQueryRepository
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.user.entity.User
import com.querydsl.jpa.impl.JPAQueryFactory
import org.hibernate.boot.MetadataSources
import org.hibernate.boot.registry.StandardServiceRegistryBuilder
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy
import org.hibernate.dialect.MariaDBDialect
import org.hibernate.resource.jdbc.spi.StatementInspector
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class RunAnalysisQueryPlanTest {
    @Test
    fun `Hibernate compiles bounded search and route-free item projections for MariaDB`() {
        val registry = StandardServiceRegistryBuilder()
            .applySetting("hibernate.boot.allow_jdbc_metadata_access", false)
            .applySetting("hibernate.hbm2ddl.auto", "none")
            .applySetting("hibernate.dialect", MariaDBDialect::class.java.name)
            .applySetting("hibernate.physical_naming_strategy", CamelCaseToUnderscoresNamingStrategy::class.java.name)
            .build()
        try {
            MetadataSources(registry).addAnnotatedClasses(
                RunningRecord::class.java, RunningRecordItem::class.java, Shoe::class.java, User::class.java,
            ).buildMetadata().buildSessionFactory().use { factory ->
                val inspector = StatementInspector { sql -> throw ObservedSql(sql.lowercase()) }
                factory.withOptions().statementInspector(inspector).openSession().use { session ->
                    val queries = JPAQueryFactory(session)
                    val search = QRunningRecordRepositoryImpl(queries)
                    val filter = RunAnalysisFilter(LocalDate.parse("2024-03-10"), LocalDate.parse("2024-03-11"),
                        ZoneId.of("America/New_York"))
                    val selection = assertFailsWith<ObservedSql> {
                        search.findAnalysisRows(7, setOf(LIVE), 3, filter,
                            RunAnalysisPosition(OffsetDateTime.parse("2024-03-10T07:00:00Z"), 2))
                    }.sql
                    assertContains(selection, "left join shoe")
                    assertContains(selection, "is_end")
                    assertContains(selection, "is_statistic_included")
                    assertFalse("acceptance_status" in selection)
                    assertFalse("source_app_id" in selection)
                    assertFalse("imported_datetime" in selection)
                    assertContains(selection, "is_enabled")
                    assertContains(selection, "is_deleted")
                    assertContains(selection, "order by")
                    assertContains(selection, "limit")

                    val items = assertFailsWith<ObservedSql> {
                        RunningRecordItemQueryRepository(queries).findAnalysisItems(7, setOf(LIVE), 1, 3)
                    }.sql
                    assertContains(items, "from running_record_item")
                    assertContains(items, "is_statistic_included")
                    assertFalse("acceptance_status" in items)
                    assertFalse("source_app_id" in items)
                    assertContains(items, "limit")
                    assertFalse("gps_points_json" in items)

                    val externalGrants = setOf(HEALTH, GARMIN, APPLE_WATCH, WEAR_OS)
                    val externalSearch = assertFailsWith<ObservedSql> {
                        search.findAnalysisRows(7, externalGrants, 3, filter)
                    }.sql
                    assertContains(externalSearch, "source in")
                    assertContains(externalSearch, "user_id")
                    assertFalse("external_id" in externalSearch.substringBefore(" from "))

                    val externalItems = assertFailsWith<ObservedSql> {
                        RunningRecordItemQueryRepository(queries).findAnalysisItems(7, externalGrants, 1, 3)
                    }.sql
                    assertContains(externalItems, "source in")
                    assertContains(externalItems, "user_id")
                    assertFalse("gps_points_json" in externalItems)
                }
            }
        } finally {
            StandardServiceRegistryBuilder.destroy(registry)
        }
    }

    private class ObservedSql(val sql: String) : RuntimeException()
}

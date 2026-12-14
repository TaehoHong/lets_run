package com.example.running.domain.running.service

import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.entity.RunningRecordItem
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.enums.RunningAcceptanceStatus.ACCEPTED
import com.example.running.domain.running.enums.RunningAcceptanceStatus.PENDING
import com.example.running.domain.running.enums.RunningAcceptanceStatus.PERSONAL_ONLY
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordSource.APPLE_WATCH
import com.example.running.domain.running.enums.RunningRecordSource.GARMIN
import com.example.running.domain.running.enums.RunningRecordSource.HEALTH
import com.example.running.domain.running.enums.RunningRecordSource.LIVE
import com.example.running.domain.running.enums.RunningRecordSource.WEAR_OS
import com.example.running.domain.running.enums.RunningRecordingMethod.MANUAL
import com.example.running.domain.running.service.dto.RunAnalysisError.INVALID_ARGUMENT
import com.example.running.domain.running.service.dto.RunAnalysisError.RUN_NOT_FOUND
import com.example.running.domain.running.service.dto.RunAnalysisException
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunComparisonGroup
import com.example.running.domain.running.service.dto.RunTrendInterval.DAY
import com.example.running.domain.running.repository.QRunningRecordRepositoryImpl
import com.example.running.domain.running.repository.RunningRecordItemQueryRepository
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.user.entity.User
import com.querydsl.jpa.impl.JPAQueryFactory
import org.hibernate.SessionFactory
import org.hibernate.resource.jdbc.spi.StatementInspector
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.SharedEntityManagerCreator
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uses an existing isolated localhost test schema. Synthetic DML is rolled back and schema management is disabled. */
@EnabledIfEnvironmentVariable(named = "RUN_ANALYSIS_TEST_DB_URL", matches = ".+")
class RunSearchDatabaseTest {
    @Test
    fun `database scopes row and item queries before pagination and honors DST boundaries`() {
        val url = checkNotNull(System.getenv("RUN_ANALYSIS_TEST_DB_URL"))
        require(url.matches(Regex("jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/(?:test_[a-z0-9_]+|[a-z0-9_]+_test)")))
        val port = url.substringBeforeLast('/').substringAfterLast(':').toInt()
        require(port !in setOf(3306, 3395)) { "Use an isolated test server port and an existing test schema" }

        val statements = mutableListOf<String>()
        val connection = DriverManagerDataSource(url, System.getenv("RUN_ANALYSIS_TEST_DB_USERNAME") ?: "root",
            System.getenv("RUN_ANALYSIS_TEST_DB_PASSWORD") ?: "")
        val factory = LocalContainerEntityManagerFactoryBean().apply {
            dataSource = connection
            setPackagesToScan("com.example.running.domain")
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(mapOf(
                "hibernate.hbm2ddl.auto" to "none",
                "hibernate.jdbc.time_zone" to "UTC",
                "hibernate.generate_statistics" to true,
                "hibernate.physical_naming_strategy" to "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy",
                "hibernate.session_factory.statement_inspector" to StatementInspector { sql -> sql.also(statements::add) },
            ))
        }
        factory.afterPropertiesSet()
        try {
            val emf = checkNotNull(factory.`object`)
            val em = SharedEntityManagerCreator.createSharedEntityManager(emf)
            val queryFactory = JPAQueryFactory(em)
            val records = JpaRepositoryFactory(em).getRepository(RunningRecordRepository::class.java,
                RepositoryFragments.just(QRunningRecordRepositoryImpl(queryFactory)))
            val service = RunningAnalysisService(records, RunningRecordItemQueryRepository(queryFactory))
            TransactionTemplate(JpaTransactionManager(emf)).executeWithoutResult { tx ->
                tx.setRollbackOnly()
                val firstInstant = OffsetDateTime.parse("2024-03-10T05:00:00Z")
                val endInstant = OffsetDateTime.parse("2024-03-11T04:00:00Z")
                val laterInstant = firstInstant.plusDays(8)
                val owner = User(0).also(em::persist)
                val other = User(0).also(em::persist)
                val disabled = User(0).apply { isEnabled = false }.also(em::persist)
                val deleted = User(0).apply { isDeleted = true }.also(em::persist)
                val ownShoe = Shoe(user = owner, brand = "Synthetic", model = "Own", targetDistance = null).also(em::persist)
                val otherShoe = Shoe(user = other, brand = "Synthetic", model = "Other", targetDistance = null).also(em::persist)

                fun persist(
                    user: User = owner,
                    at: OffsetDateTime = firstInstant,
                    source: RunningRecordSource = LIVE,
                    externalId: String? = null,
                    appId: String? = null,
                    ended: Boolean = true,
                    included: Boolean = true,
                    acceptance: RunningAcceptanceStatus = ACCEPTED,
                    shoe: Shoe? = null,
                    distance: Int = 1000,
                    heartRate: Short = 150,
                    manual: Boolean = false,
                    appName: String? = null,
                    importedAt: OffsetDateTime? = null,
                ) = RunningRecord(user = user, shoe = shoe, distance = distance, durationSec = 300,
                    source = source, sourceAppId = appId, externalId = externalId, heartRate = heartRate,
                    sourceAppName = appName, importedDatetime = importedAt,
                    isEnd = ended, isStatisticIncluded = included, startDatetime = at, isUserInput = manual,
                    endDatetime = at.plusSeconds(300), acceptanceStatus = acceptance).also(em::persist)

                val latest = persist(at = endInstant.minusSeconds(1), shoe = ownShoe)
                val earlier = persist(shoe = otherShoe)
                val tie = persist(acceptance = PERSONAL_ONLY, manual = true, shoe = ownShoe)
                val garmin = persist(source = GARMIN, externalId = "synthetic-garmin", importedAt = endInstant)
                val health = persist(source = HEALTH, externalId = "synthetic-health", appId = "com.garmin.connect.mobile",
                    appName = "Garmin Connect", importedAt = endInstant)
                val appleWatch = persist(source = APPLE_WATCH, externalId = "1f6a220d-f670-4cb0-9e04-5db737baa9c4")
                val wearOs = persist(source = WEAR_OS, externalId = "c003dec7-1bef-4d8b-8d0b-1a818582c764")
                val liveWithImportMarkers = persist(at = laterInstant, externalId = "synthetic-live-import",
                    appId = "com.synthetic.recording", appName = "Synthetic source", importedAt = laterInstant.plusSeconds(300),
                    distance = 999, heartRate = 0)
                val blocked = listOf(
                    persist(user = other), persist(user = other, source = HEALTH, externalId = "foreign-health", importedAt = endInstant),
                    persist(ended = false), persist(included = false), persist(acceptance = PENDING, included = false),
                )
                persist(user = disabled)
                persist(user = deleted)
                persist(at = firstInstant.minusSeconds(1))
                persist(at = endInstant)
                listOf(latest, garmin, blocked.first()).forEach { record ->
                    em.persist(RunningRecordItem(runningRecord = record, orderIndex = 0, distance = 1000, durationSec = 300,
                        startDatetime = record.startDatetime, endDatetime = checkNotNull(record.endDatetime), gpsPointsJson = "[]"))
                }
                em.flush()
                em.clear()

                val filter = RunAnalysisFilter(LocalDate.parse("2024-03-10"), LocalDate.parse("2024-03-11"),
                    ZoneId.of("America/New_York"))
                val grants = setOf(LIVE)
                val stats = emf.unwrap(SessionFactory::class.java).statistics
                stats.clear()
                val page1 = service.searchRuns(owner.id, grants, filter, limit = 2)
                val page2 = service.searchRuns(owner.id, grants, filter, limit = 2, cursor = assertNotNull(page1.nextCursor))
                assertEquals(listOf(latest.id, tie.id), page1.runs.map { it.runId })
                assertEquals(listOf(earlier.id), page2.runs.map { it.runId })
                assertNull(page2.nextCursor)
                assertEquals(2L, stats.queryExecutionCount)
                assertEquals(listOf(ownShoe.id, ownShoe.id), page1.runs.map { it.shoeId })
                assertNull(page2.runs.single().shoeId)
                assertEquals(MANUAL, page1.runs.last().recordingMethod)
                val later = filter.copy(from = filter.from.plusDays(8), toExclusive = filter.toExclusive.plusDays(8))
                val laterRun = service.searchRuns(owner.id, grants, later).runs.single()
                assertEquals(liveWithImportMarkers.id, laterRun.runId)
                assertEquals(999, laterRun.distanceMeters)
                assertNull(laterRun.heartRateBpm)
                assertTrue(service.searchRuns(owner.id, setOf(GARMIN), later).runs.isEmpty())
                assertTrue(service.searchRuns(disabled.id, grants, filter).runs.isEmpty())
                assertTrue(service.searchRuns(deleted.id, grants, filter).runs.isEmpty())

                val a = RunComparisonGroup.Filter(filter)
                val b = RunComparisonGroup.Ids(listOf(latest.id))
                assertEquals(3000L, service.compareRuns(owner.id, grants, a, b).groupA.distanceMeters)
                assertEquals(3000L, service.getRunningTrends(owner.id, grants, filter, DAY).buckets.single().distanceMeters)
                statements.clear()
                assertEquals(1000, service.getRunDetails(owner.id, grants, latest.id).splits.single().distanceMeters)
                val itemRead = statements.single { "from running_record_item " in it.lowercase() }
                assertFalse("gps_points_json" in itemRead.lowercase())

                val allGrants = RunningRecordSource.entries.toSet()
                val fullSearch = service.searchRuns(owner.id, allGrants, filter)
                assertEquals(listOf(latest.id, wearOs.id, appleWatch.id, health.id, garmin.id, tie.id, earlier.id),
                    fullSearch.runs.map { it.runId })
                assertEquals(allGrants, fullSearch.runs.map { it.source }.toSet())
                assertEquals(HEALTH, service.getRunDetails(owner.id, allGrants, health.id).run.source)
                assertEquals(1000, service.getRunDetails(owner.id, allGrants, garmin.id).splits.single().distanceMeters)
                blocked.forEach { record ->
                    assertEquals(RUN_NOT_FOUND, assertFailsWith<RunAnalysisException> {
                        service.getRunDetails(owner.id, allGrants, record.id)
                    }.code)
                }
                assertEquals(7000L, service.compareRuns(owner.id, allGrants, a, b).groupA.distanceMeters)
                assertEquals(7000L, service.getRunningTrends(owner.id, allGrants, filter, DAY).buckets.single().distanceMeters)

                val partialGrants = setOf(LIVE, GARMIN)
                assertEquals(listOf(latest.id, garmin.id, tie.id, earlier.id),
                    service.searchRuns(owner.id, partialGrants, filter).runs.map { it.runId })
                assertEquals(4000L, service.compareRuns(owner.id, partialGrants, a, b).groupA.distanceMeters)
                assertEquals(4000L, service.getRunningTrends(owner.id, partialGrants, filter, DAY).buckets.single().distanceMeters)
                assertEquals(RUN_NOT_FOUND, assertFailsWith<RunAnalysisException> {
                    service.getRunDetails(owner.id, partialGrants, health.id)
                }.code)
                assertEquals(RUN_NOT_FOUND, assertFailsWith<RunAnalysisException> {
                    service.compareRuns(owner.id, partialGrants, a, RunComparisonGroup.Ids(listOf(garmin.id, health.id)))
                }.code)
                val fullCursor = assertNotNull(service.searchRuns(owner.id, allGrants, filter, limit = 2).nextCursor)
                assertEquals(INVALID_ARGUMENT, assertFailsWith<RunAnalysisException> {
                    service.searchRuns(owner.id, partialGrants, filter, limit = 2, cursor = fullCursor)
                }.code)
            }
        } finally {
            factory.destroy()
        }
    }
}

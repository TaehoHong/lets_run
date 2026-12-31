package com.example.running.domain.running.controller

import com.example.running.domain.league.service.BotAvatarService
import com.example.running.domain.league.repository.LeagueRankEntry
import com.example.running.domain.league.service.LeagueRankChangeService
import com.example.running.domain.league.service.LeagueRankSnapshot

import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.entity.LeagueTier
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.service.LeagueParticipantService
import com.example.running.domain.notification.service.NotificationService
import com.example.running.domain.league.service.LeagueService
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.league.service.UserLeagueInfoService
import com.example.running.domain.point.entity.UserPoint
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.running.controller.dto.RunningRecordItemResponseDto
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.service.RunningEndService
import com.example.running.domain.running.service.RunningRecordService
import com.example.running.domain.running.service.RunningStartService
import com.example.running.domain.running.service.RunningValidationService
import com.example.running.domain.running.service.RunningAcceptanceService
import com.example.running.domain.running.service.dto.RunningRecordItemDto
import com.example.running.domain.running.service.dto.RunningRecordItemGpsPointDto
import com.example.running.domain.running.repository.RunningRecordItemRepository
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.shoe.service.ShoeService
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.repository.UserRepository
import com.example.running.security.vo.AuthenticationVo
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.http.MediaType
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.DayOfWeek
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Optional

class RunningRecordControllerEndTimestampTest {
    private val repository = mock(RunningRecordRepository::class.java)
    private val pointService = mock(UserPointService::class.java)
    private val record = RunningRecord(
        id = 77, user = User(id = 7), startDatetime = OffsetDateTime.parse("2025-01-05T14:30:00Z")
    )
    private val configurations = mock(UserConfigurationService::class.java)
    private val validation = RunningValidationService()
    private val shoes = mock(ShoeService::class.java)
    private val recordService = RunningRecordService(repository, shoes, configurations, validation)
    private val participantRepository = mock(LeagueParticipantRepository::class.java)
    private val sessionService = mock(LeagueSessionService::class.java)
    private val userLeagueInfoService = mock(UserLeagueInfoService::class.java)
    private val userRepository = mock(UserRepository::class.java)
    private val session = LeagueSession(
        id = 1, tier = LeagueTier(LeagueTierType.BRONZE),
        startDatetime = OffsetDateTime.parse("2025-01-05T15:00:00Z"),
        endDatetime = OffsetDateTime.parse("2025-01-12T14:59:59Z")
    )
    private val participant = LeagueParticipant(id = 11, leagueSession = session, user = record.user)
    private val rankChanges = mock(LeagueRankChangeService::class.java)
    private val leagueService = LeagueService(
        sessionService, LeagueParticipantService(participantRepository, rankChanges,
            mock(BotAvatarService::class.java)), userLeagueInfoService,
        participantRepository, userRepository, repository
    )
    private val controller = RunningRecordController(
        mock(RunningStartService::class.java),
        RunningEndService(recordService, pointService, repository, configurations,
            RunningAcceptanceService(repository, mock(RunningRecordItemRepository::class.java),
                pointService, leagueService, mock(NotificationService::class.java), recordService, validation)),
        recordService, validation
    )
    private val mapper = jacksonObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)

    @Test
    fun `item response keeps the GPS list and its six wire fields`() {
        val start = OffsetDateTime.parse("2026-01-01T00:00:00Z")
        val points = listOf(RunningRecordItemGpsPointDto(37.0, 127.0, 123, 2.5, 9.0, null))
        val response = RunningRecordItemResponseDto(RunningRecordItemDto(
            100, 30, 160, 120, 90, 140, 1, start, start.plusSeconds(30), points
        ))
        assertSame(points, response.gpsPoints)
        val json = mapper.readTree(mapper.writeValueAsString(response))
        val expected = """[{"latitude":37.0,"longitude":127.0,"timestampMs":123,"speed":2.5,"altitude":9.0,"accuracy":null}]"""
        assertEquals(mapper.readTree(expected), json["gpsPoints"])
    }
    private val mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(com.example.running.exception.ControllerAdvice())
        .setMessageConverters(MappingJackson2HttpMessageConverter(mapper))
        .build()
    private val request: Map<String, Number> = mapOf(
        "distance" to 5000, "durationSec" to 1800, "cadence" to 170, "heartRate" to 150, "calorie" to 100
    )

    @BeforeEach
    fun setUp() {
        `when`(repository.findOwnedForUpdate(77, 7)).thenReturn(record)
        `when`(repository.findByIdAndUserId(77, 7)).thenReturn(record)
        `when`(pointService.getOrCreateByUserId(7)).thenReturn(UserPoint(userId = 7, point = 50))
        `when`(userRepository.findById(7)).thenReturn(Optional.of(record.user))
        `when`(sessionService.getOrCreateActiveSeasonByTier(LeagueTierType.BRONZE)).thenReturn(session)
        `when`(participantRepository.findById(11)).thenReturn(Optional.of(participant))
        `when`(rankChanges.capture(1)).thenAnswer {
            LeagueRankSnapshot(1, LeagueTierType.BRONZE, listOf(LeagueRankEntry(11, 7, participant.totalDistance, false)))
        }
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("test-runner", null).apply { details = AuthenticationVo(7) }
    }

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `a delayed initial patch cannot overwrite a detail edit and end retries keep the edit`() {
        fun save(body: String, expected: Int) {
            mvc.perform(patch("/api/v1/running/77/shoe").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk).andExpect(jsonPath("$.shoeId").value(expected))
        }
        `when`(shoes.getActiveShoe(7, 1)).thenReturn(Shoe(1))
        `when`(shoes.getActiveShoe(7, 2)).thenReturn(Shoe(2))
        endRecord(request)
        save("""{"shoeId":1,"onlyIfUnlinked":true}""", 1)
        save("""{"shoeId":2}""", 2)
        save("""{"shoeId":1,"onlyIfUnlinked":true}""", 2)
        endRecord(request)
        assertEquals(2L, record.shoe?.id)
    }

    @Test
    fun `out of range end timestamp is a safe client error before any record write`() {
        mvc.perform(post("/api/v1/running/77/end").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(request + ("endTimestamp" to Long.MAX_VALUE))))
            .andExpect(status().isBadRequest)
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.extra.code").value("RUNNING_INVALID_METRICS"))
        org.mockito.Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun `ingress time bounds completion and a retry cannot top up accepted distance`() {
        org.mockito.Mockito.`when`(repository.markPointAwardedIfEligible(7, 77)).thenReturn(true)
        endRecord(request + ("endTimestamp" to 1736091000L))
        endRecord(request + ("distance" to 6000) + ("endTimestamp" to 1736091000L))
        assertEquals(6000, record.distance)
        assertEquals(5000, record.leagueDistanceOverride)
        assertEquals(1, org.mockito.Mockito.mockingDetails(pointService).invocations.count { it.method.name == "updatePoint" })
    }

    @Test
    fun `explicit ingress time rejects future completion before metrics mutate`() {
        mvc.perform(post("/api/v1/running/77/end").contentType(MediaType.APPLICATION_JSON)
            .requestAttr("running.receivedAt", java.time.Instant.ofEpochSecond(1736090999L))
            .content(mapper.writeValueAsString(request + ("endTimestamp" to 1736091000L))))
            .andExpect(status().isBadRequest)
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.extra.code").value("RUNNING_FUTURE_END_TIME"))
        assertFalse(record.isEnd)
        assertEquals(0, record.distance)
    }

    @Test
    fun `the end request preserves Monday completion time for a run started on Sunday`() {
        endRecord(request + ("endTimestamp" to 1736091000L))

        assertEquals(OffsetDateTime.parse("2025-01-05T15:30:00Z"), record.endDatetime)
        assertEquals(OffsetDateTime.parse("2025-01-05T14:30:00Z"), record.startDatetime)
        assertEquals(DayOfWeek.MONDAY, record.endDatetime?.atZoneSameInstant(ZoneId.of("Asia/Seoul"))?.dayOfWeek)
    }

    @Test
    fun `retrying the end request preserves the original completion time`() {
        `when`(repository.sumIncludedDistanceByUserIdAndEndDatetimeBetween(7, session.startDatetime, session.endDatetime))
            .thenReturn(7000L)
        val payload = request + ("endTimestamp" to 1736091000L)
        endRecord(payload)
        endRecord(payload)

        assertEquals(OffsetDateTime.parse("2025-01-05T15:30:00Z"), record.endDatetime)
        assertEquals(7000L, participant.totalDistance)
        org.mockito.Mockito.verify(configurations, org.mockito.Mockito.times(2)).getOrCreateForUpdate(7)
    }

    @Test
    fun `legacy retry without timestamp does not move the reminder anchor`() {
        endRecord(request + ("endTimestamp" to 1736091000L))
        endRecord(request)
        assertEquals(OffsetDateTime.parse("2025-01-05T15:30:00Z"), record.endDatetime)
    }

    @Test
    fun `completing a synced record updates league distance without the confirmation screen`() {
        `when`(repository.sumIncludedDistanceByUserIdAndEndDatetimeBetween(7, session.startDatetime, session.endDatetime))
            .thenReturn(7000L)

        endRecord(request + ("endTimestamp" to 1736091000L))

        assertEquals(7000L, participant.totalDistance)
        assertEquals(5000, record.distance)
    }

    @Test
    fun `a legacy request without an end timestamp still uses server time`() {
        val before = OffsetDateTime.now(ZoneOffset.UTC)
        endRecord(request)
        val after = OffsetDateTime.now(ZoneOffset.UTC)

        val endedAt = requireNotNull(record.endDatetime)
        assertFalse(endedAt.isBefore(before))
        assertFalse(endedAt.isAfter(after))
    }

    private fun endRecord(payload: Map<String, Number>) {
        mvc.perform(post("/api/v1/running/77/end")
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(payload)))
            .andExpect(status().isOk)
    }
}

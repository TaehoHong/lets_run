package com.example.running.domain.running.service

import com.example.running.domain.running.controller.dto.RunningRecordSearchRequest
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.service.dto.RunningRecordDto
import com.example.running.domain.running.service.dto.RunningRecordUpdateDto
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.shoe.repository.ShoeRepository
import com.example.running.domain.shoe.service.ShoeService
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.service.UserConfigurationService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class RunningRecordServiceShoeDistanceTest {

    private val runningRecordRepository = mock(RunningRecordRepository::class.java)
    private val shoeRepository = mock(ShoeRepository::class.java)
    private val configurations = mock(UserConfigurationService::class.java)
    private val service = RunningRecordService(runningRecordRepository, ShoeService(shoeRepository, configurations),
        configurations, RunningValidationService())
    private val record = RunningRecord(id = 101, user = User(id = 7), shoe = Shoe(id = 11))
    private val persistedDistances = mutableMapOf(11L to 2000, 12L to 1000)

    @BeforeEach
    fun setUp() {
        `when`(runningRecordRepository.findOwnedForUpdate(101, 7)).thenReturn(record)
        // Repository boundaries are replaced; both service implementations run for real.
        doAnswer { invocation ->
            persistedDistances[invocation.getArgument<Long>(0)] = invocation.getArgument<Int>(1)
            1L
        }.`when`(shoeRepository).updateTotalDistanceById(anyLong(), anyInt())
    }

    @Test
    fun `an empty page after the last record cannot point back to the first page`() {
        val request = RunningRecordSearchRequest(cursor = 5)
        `when`(runningRecordRepository.findAllByCursor(7, request)).thenReturn(emptyList())
        val page = service.getDtoCursorPage(7, request)
        assertNull(page.cursor)
        assertFalse(page.hasNext)
    }

    @Test
    fun `cursor points to the last visible run and leaves the extra row for the next page`() {
        val request = RunningRecordSearchRequest(size = 1)
        val older = RunningRecord(id = 100, user = User(id = 7))
        `when`(runningRecordRepository.findAllByCursor(7, request)).thenReturn(listOf(RunningRecordDto(record), RunningRecordDto(older)))
        val page = service.getDtoCursorPage(7, request)
        assertEquals(101L, page.content.single().id)
        assertEquals(101L, page.cursor)
        assertTrue(page.hasNext)
    }

    @Test
    fun `a full update validates the shoe owner and refreshes both totals`() {
        val shoe = Shoe(12L, User(7), "brand", "model", null)
        `when`(shoeRepository.findById(12)).thenReturn(java.util.Optional.of(shoe))
        `when`(runningRecordRepository.sumDistanceByShoeId(11)).thenReturn(1200L)
        `when`(runningRecordRepository.sumDistanceByShoeId(12)).thenReturn(1800L)
        service.updateRecord(RunningRecordUpdateDto(7, 101, shoeId = 12))
        assertEquals(mapOf(11L to 1200, 12L to 1800), persistedDistances)
        assertEquals(7L, record.shoe?.user?.id)
    }

    @Test
    fun `a full update leaves the previous shoe untouched on a foreign or disabled selection`() {
        for (shoe in listOf(Shoe(12L, User(8), "brand", "model", null),
            Shoe(12L, User(7), "brand", "model", null, isEnabled = false))) {
            `when`(shoeRepository.findById(12)).thenReturn(java.util.Optional.of(shoe))
            kotlin.test.assertFailsWith<com.example.running.exception.ApiException> {
                service.updateRecord(RunningRecordUpdateDto(7, 101, shoeId = 12))
            }
            assertEquals(11L, record.shoe?.id)
            assertEquals(mapOf(11L to 2000, 12L to 1000), persistedDistances)
        }
    }

    @Test
    fun `local Garmin edits retain awarded points and freeze the original league contribution`() {
        record.source = com.example.running.domain.running.enums.RunningRecordSource.GARMIN
        record.distance = 1500
        record.endDatetime = java.time.OffsetDateTime.parse("2026-10-01T12:00:00Z")
        record.durationSec = 1800
        record.startDatetime = record.endDatetime!!.minusMinutes(30)
        record.finishAcceptance(com.example.running.domain.running.enums.RunningAcceptanceStatus.ACCEPTED, true)
        record.pointAwarded = true
        record.shoe = null
        service.updateRecord(RunningRecordUpdateDto(userId = 7, runningRecordId = 101, distance = 9000,
            endDatetime = java.time.OffsetDateTime.parse("2026-10-02T12:00:00Z")))
        assertEquals(9000, record.distance)
        assertEquals(1500, record.leagueDistanceOverride)
        assertEquals(java.time.OffsetDateTime.parse("2026-10-01T12:00:00Z"), record.leagueEndDatetimeOverride)
        assertTrue(record.pointAwarded)
        org.junit.jupiter.api.Assertions.assertTrue(record.pointEligible)
    }

    @Test
    fun `saving a draft refreshes its linked shoe distance without completing it`() {
        `when`(runningRecordRepository.sumDistanceByShoeId(11)).thenReturn(7000L)

        val updated = service.updateRecord(
            RunningRecordUpdateDto(userId = 7, runningRecordId = 101, distance = 5000)
        )

        org.junit.jupiter.api.Assertions.assertFalse(updated.isEnd)
        assertEquals(5000, updated.distance)
        assertEquals(11L, updated.shoe?.id)
        assertEquals(7000, persistedDistances[11L])
        assertEquals(1000, persistedDistances[12L])
    }

    @Test
    fun `retrying the same end request does not add the distance twice`() {
        `when`(runningRecordRepository.sumDistanceByShoeId(11)).thenReturn(7000L)
        val request = RunningRecordUpdateDto(userId = 7, runningRecordId = 101, distance = 5000)

        service.updateRecord(request)
        assertEquals(7000, persistedDistances[11L])
        service.updateRecord(request)

        assertEquals(7000, persistedDistances[11L])
        assertEquals(5000, record.distance)
    }

    @Test
    fun `saving a draft without a linked shoe leaves shoe distances unchanged`() {
        record.shoe = null

        val updated = service.updateRecord(
            RunningRecordUpdateDto(userId = 7, runningRecordId = 101, distance = 5000)
        )

        org.junit.jupiter.api.Assertions.assertFalse(updated.isEnd)
        assertEquals(5000, updated.distance)
        assertNull(updated.shoe)
        assertEquals(mapOf(11L to 2000, 12L to 1000), persistedDistances)
    }

    @Test
    fun `an explicitly supplied shoe id still refreshes the selected shoe distance`() {
        `when`(shoeRepository.findById(12)).thenReturn(java.util.Optional.of(Shoe(12L, User(7), "brand", "model", null)))
        `when`(runningRecordRepository.sumDistanceByShoeId(11)).thenReturn(2000L)
        `when`(runningRecordRepository.sumDistanceByShoeId(12)).thenReturn(6000L)

        val updated = service.updateRecord(
            RunningRecordUpdateDto(userId = 7, runningRecordId = 101, shoeId = 12, distance = 5000)
        )

        assertEquals(12L, updated.shoe?.id)
        assertEquals(6000, persistedDistances[12L])
        assertEquals(2000, persistedDistances[11L])
    }
}

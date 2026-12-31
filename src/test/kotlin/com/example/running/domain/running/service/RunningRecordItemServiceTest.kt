package com.example.running.domain.running.service

import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.entity.RunningRecordItem
import com.example.running.domain.running.repository.RunningRecordItemRepository
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.service.dto.RunningRecordItemDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.*
import com.example.running.exception.ApiException
import java.time.OffsetDateTime

class RunningRecordItemServiceTest {
    private val records = mock(RunningRecordRepository::class.java)
    private val items = mock(RunningRecordItemRepository::class.java)
    private val service = RunningRecordItemService(items, records, mock(com.example.running.domain.user.service.UserConfigurationService::class.java), RunningValidationService())
    private val stored = mutableListOf<RunningRecordItem>()
    private val timestamp = OffsetDateTime.parse("2026-10-01T00:00:00Z")

    private fun item(distance: Int = 10) = RunningRecordItemDto(
        distance, 5, 170, 0, 0, 0, 0, timestamp, timestamp.plusSeconds(5)
    )

    private fun allowOwner() {
        `when`(records.findOwnedForUpdate(10, 1)).thenReturn(RunningRecord(id = 10, user = com.example.running.domain.user.entity.User(1), startDatetime = timestamp))
        `when`(items.findAllByRunningRecord_IdAndOrderIndexIn(10, listOf(0.toShort()))).thenAnswer { stored.toList() }
        doAnswer { call -> stored.addAll(call.getArgument<List<RunningRecordItem>>(0)); null }
            .`when`(items).saveInBatch(anyList())
    }

    @Test
    fun `identical items in one batch are stored once without collapsing different values at the same index`() {
        allowOwner()
        service.save(1, 10, listOf(item(), item(), item(11), item(11)))
        verify(items).findAllByRunningRecord_IdAndOrderIndexIn(10, listOf(0.toShort()))
        assertEquals(listOf(10, 11), stored.map { it.distance })
    }

    @Test
    fun `replaying an acknowledged or response-lost batch preserves one stored segment`() {
        allowOwner()
        service.save(1, 10, listOf(item()))
        service.save(1, 10, listOf(item()))
        assertEquals(1, stored.size)
        assertEquals(10, stored.single().distance)
    }

    @Test
    fun `same order with changed payload keeps existing append semantics`() {
        allowOwner()
        service.save(1, 10, listOf(item()))
        service.save(1, 10, listOf(item(11)))
        assertEquals(listOf(10, 11), stored.map { it.distance })
    }

    @Test
    fun `retry compares stored second precision and instant across offsets`() {
        allowOwner()
        stored.add(RunningRecordItem(
            runningRecord = RunningRecord(id = 10), distance = 10, durationSec = 5,
            cadence = 170, orderIndex = 0, startDatetime = timestamp,
            endDatetime = timestamp.plusSeconds(5),
        ))
        service.save(1, 10, listOf(RunningRecordItemDto(
            10, 5, 170, 0, 0, 0, 0,
            timestamp.withOffsetSameInstant(java.time.ZoneOffset.ofHours(9)).plusNanos(123000000),
            timestamp.plusSeconds(5).withOffsetSameInstant(java.time.ZoneOffset.ofHours(9)).plusNanos(123000000),
        )))
        assertEquals(1, stored.size)
    }

    @Test
    fun `later item upload cannot change accepted summary or frozen reward values`() {
        val accepted = RunningRecord(id = 10, user = com.example.running.domain.user.entity.User(1),
            distance = 1500, durationSec = 600, startDatetime = timestamp, endDatetime = timestamp.plusSeconds(600))
        accepted.finishAcceptance(com.example.running.domain.running.enums.RunningAcceptanceStatus.ACCEPTED, true)
        accepted.pointAwarded = true
        `when`(records.findOwnedForUpdate(10, 1)).thenReturn(accepted)
        service.save(1, 10, listOf(item()))
        assertEquals(1500, accepted.distance)
        assertEquals(1500, accepted.leagueDistanceOverride)
        assertEquals(timestamp.plusSeconds(600), accepted.originalEndDatetime)
        assertEquals(true, accepted.pointAwarded)
    }

    @Test
    fun `foreign record cannot insert segments`() {
        assertThrows(ApiException::class.java) { service.save(2, 10, listOf(item())) }
        verifyNoInteractions(items)
    }
}

package com.example.running.domain.point.service

import com.example.running.domain.point.entity.PointType
import com.example.running.domain.point.entity.UserPointHistory
import com.example.running.domain.point.repository.UserPointHistoryRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import java.time.OffsetDateTime

class UserPointHistoryServicePaginationTest {
    private val repository = mock(UserPointHistoryRepository::class.java)
    private val service = UserPointHistoryService(repository)

    @Test
    fun `hasNext uses the last returned id with the same filter and time boundary`() {
        val start = OffsetDateTime.parse("2026-01-01T00:00:00Z")
        val last = UserPointHistory(id = 90, userId = 7, pointType = PointType(1), point = 10)
        `when`(repository.findAll(7, 100, true, start, 30)).thenReturn(listOf(last))
        val result = service.search(7, true, 100, 30, start)
        assertEquals(90L, result.cursor)
        assertFalse(result.hasNext)
    }

    @Test
    fun `extra history row stays outside the page and does not advance the cursor`() {
        val rows = listOf(90L, 80L).map { UserPointHistory(id = it, userId = 7, pointType = PointType(1), point = 10) }
        `when`(repository.findAll(7, 100, true, null, 1)).thenReturn(rows)
        val page = service.search(7, true, 100, 1, null)
        assertEquals(90L, page.content.single().id)
        assertEquals(90L, page.cursor)
        assertTrue(page.hasNext)
    }

    @Test
    fun `empty page has no next page`() {
        `when`(repository.findAll(7, null, null, null, 30)).thenReturn(emptyList())
        val result = service.search(7, null, null, 30, null)
        assertNull(result.cursor)
        assertFalse(result.hasNext)
    }
}

package com.example.running.domain.inquiry.service

import com.example.running.domain.inquiry.controller.dto.InquiryRequest
import com.example.running.domain.inquiry.entity.Inquiry
import com.example.running.domain.inquiry.repository.InquiryRepository
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import kotlin.test.assertEquals

class InquiryServiceTest {
    private val repository = mock(InquiryRepository::class.java)
    private val service = InquiryService(repository)
    private val request = InquiryRequest("GENERAL", "Question", "Details", "runner@example.test")
    private val endOfDay = Instant.parse("2026-12-12T23:59:59Z")

    @Test
    fun `tracking numbers expand past four digits and restart at UTC midnight`() {
        `when`(repository.maxSequence("RT-20261212-")).thenReturn(9998, 9999, 10000)

        assertEquals("RT-20261212-9999", service.create(7, request, endOfDay).trackingNo)
        assertEquals("RT-20261212-10000", service.create(7, request, endOfDay).trackingNo)
        assertEquals("RT-20261212-10001", service.create(8, request, endOfDay).trackingNo)
        assertEquals("RT-20261213-0001", service.create(8, request, endOfDay.plusSeconds(1)).trackingNo)
    }

    @Test
    fun `a concurrent claim of 10000 retries from the latest daily maximum`() {
        `when`(repository.maxSequence("RT-20261212-")).thenReturn(9999, 10000)
        doThrow(DataIntegrityViolationException("duplicate tracking number"))
            .doAnswer { it.arguments[0] }.`when`(repository).saveAndFlush(any(Inquiry::class.java))

        assertEquals("RT-20261212-10001", service.create(7, request, endOfDay).trackingNo)
    }
}

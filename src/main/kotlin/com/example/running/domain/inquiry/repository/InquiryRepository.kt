package com.example.running.domain.inquiry.repository

import com.example.running.domain.inquiry.entity.Inquiry
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface InquiryRepository : JpaRepository<Inquiry, Long> {
    @Query(value = """
        SELECT COALESCE(MAX(CAST(SUBSTRING_INDEX(tracking_no, '-', -1) AS UNSIGNED)), 0)
        FROM inquiry WHERE tracking_no LIKE CONCAT(:prefix, '%')
    """, nativeQuery = true)
    fun maxSequence(prefix: String): Long
}

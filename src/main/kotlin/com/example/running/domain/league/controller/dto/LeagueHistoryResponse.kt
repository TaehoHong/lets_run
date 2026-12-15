package com.example.running.domain.league.controller.dto

import com.example.running.domain.common.dto.CursorResult
import com.example.running.domain.league.service.dto.LeagueHistoryDto

/**
 * 리그 히스토리 목록 응답 DTO
 */
data class LeagueHistoryResponse(
    val histories: List<LeagueHistoryItemResponse>,
    val nextCursor: Long?,
    val hasMore: Boolean
) {
    companion object {
        fun from(page: CursorResult<LeagueHistoryDto>) = LeagueHistoryResponse(
            histories = page.content.map(LeagueHistoryItemResponse::from),
            nextCursor = if (page.hasNext) page.cursor else null,
            hasMore = page.hasNext
        )
    }
}

/**
 * 리그 히스토리 항목 응답 DTO
 */
data class LeagueHistoryItemResponse(
    val id: Long?,
    val tier: String,
    val rank: Int?,
    val totalParticipants: Int,
    val totalDistance: Long,
    val promotionStatus: String?
) {
    companion object {
        fun from(dto: LeagueHistoryDto): LeagueHistoryItemResponse {
            return LeagueHistoryItemResponse(
                id = dto.id,
                tier = dto.tier,
                rank = dto.rank,
                totalParticipants = dto.totalParticipants,
                totalDistance = dto.totalDistance,
                promotionStatus = dto.promotionStatus
            )
        }
    }
}

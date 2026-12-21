package com.example.running.domain.league.service

import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.domain.league.controller.dto.CurrentLeagueResponse
import com.example.running.domain.league.controller.dto.LeagueResultResponse
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.enums.PromotionStatus
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.repository.LeagueRankingRow
import com.example.running.domain.league.service.dto.CurrentLeagueDto
import com.example.running.domain.league.service.dto.LeagueResultDto
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.time.OffsetDateTime
import kotlin.test.assertEquals

class LeagueParticipantAvatarTest {
    @Test
    fun `legacy rankings omit only the unsupported layer`() {
        val repository = mock(LeagueParticipantRepository::class.java)
        val service = LeagueParticipantService(repository, mock(LeagueRankChangeService::class.java),
            BotAvatarService(mock(ItemRepository::class.java)))
        val runner = LeagueRankingRow(11, 7, "runner", null, 800, false, 9, "#123456",
            20, "Normal_Hair9", 1, "Hair/")
        `when`(repository.findRankingRows(42)).thenReturn(listOf(
            runner, runner.copy(itemId = 62, itemName = "solar-top", itemTypeId = 2, unityFilePath = "Cloth/")
        ))
        val request = MockHttpServletRequest()
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
        try {
            fun keys() = service.getRankedParticipants(42, 7).single().avatar!!.equippedItems.map { it.name }
            assertEquals(listOf("Normal_Hair9"), keys())
            request.addHeader("X-Avatar-Assets", "sprout-11")
            assertEquals(listOf("Normal_Hair9", "solar-top"), keys())
        } finally {
            RequestContextHolder.resetRequestAttributes()
        }
    }

    @Test
    fun `current and result rankings keep one rank per participant and expose only equipped appearance`() {
        val repository = mock(LeagueParticipantRepository::class.java)
        val service = LeagueParticipantService(repository, mock(LeagueRankChangeService::class.java),
            BotAvatarService(mock(ItemRepository::class.java)))
        val runner = LeagueRankingRow(11, 7, "runner", null, 800, false, 9, "#123456",
            20, "Hair", 1, "Hair/")
        val missing = LeagueRankingRow(13, 8, "guest", null, 500, false, null, null,
            null, null, null, null)
        `when`(repository.findRankingRows(42)).thenReturn(listOf(
            runner, runner.copy(itemId = 21, itemName = "Shirt", itemTypeId = 2, unityFilePath = "Cloth/"),
            missing.copy(id = 12, userId = null, nickname = "bot", isBot = true),
            missing,
            missing.copy(id = 14, userId = 10, avatarId = 10, hairColor = "#000000")
        ))

        val ranks = service.getRankedParticipants(42, 7)
        verify(repository).findRankingRows(42)
        val current = CurrentLeagueResponse.from(CurrentLeagueDto(
            "BRONZE", 42, 1, 4, 800, 1, 5, 2, OffsetDateTime.now(), ranks
        ))
        val result = LeagueResultResponse.from(LeagueResultDto(
            LeagueTierType.BRONZE, LeagueTierType.SILVER, PromotionStatus.PROMOTED, 1, 4, 800, 100, ranks
        ))
        val mapper = jacksonObjectMapper()
        val expected = mapper.readTree("""
            [
              {"id":11,"rank":1,"nickname":"runner","profileImageUrl":null,"distance":800,"isMe":true,"isBot":false,
               "avatar":{"hairColor":"#123456","equippedItems":[
                 {"id":20,"name":"Hair","itemTypeId":1,"unityFilePath":"Hair/"},
                 {"id":21,"name":"Shirt","itemTypeId":2,"unityFilePath":"Cloth/"}
               ]}},
              {"id":12,"rank":2,"nickname":"bot","profileImageUrl":null,"distance":500,"isMe":false,"isBot":true,"avatar":null},
              {"id":13,"rank":3,"nickname":"guest","profileImageUrl":null,"distance":500,"isMe":false,"isBot":false,"avatar":null},
              {"id":14,"rank":4,"nickname":"guest","profileImageUrl":null,"distance":500,"isMe":false,"isBot":false,
               "avatar":{"hairColor":"#000000","equippedItems":[]}}
            ]
        """)
        for (participants in listOf(current.participants, result.participants)) {
            assertEquals(expected, mapper.readTree(mapper.writeValueAsBytes(participants)))
        }
    }
}

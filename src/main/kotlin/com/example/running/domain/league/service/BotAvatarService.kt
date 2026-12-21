package com.example.running.domain.league.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.domain.league.entity.BotAvatar
import com.example.running.domain.league.service.dto.LeagueAvatarDto
import com.example.running.domain.league.service.dto.LeagueEquippedItemDto
import org.springframework.stereotype.Service

@Service
class BotAvatarService(private val itemRepository: ItemRepository) {
    private val hairColors = listOf("#000000", "#8B4513", "#FFD700", "#DC143C", "#4169E1", "#9370DB", "#FFFFFF")

    fun candidatesByType(): Map<Short, List<Long>> =
        itemRepository.findActiveEquipment().groupBy({ it.itemType.id }, { it.id })

    fun choose(candidates: Map<Short, List<Long>>): BotAvatar? {
        return BotAvatar(
            hairItemId = candidates[1]?.randomOrNull() ?: return null,
            topItemId = candidates[2]?.randomOrNull() ?: return null,
            bottomItemId = candidates[3]?.randomOrNull() ?: return null,
            shoeItemId = candidates[4]?.randomOrNull(),
            hairColor = hairColors.random(),
        )
    }

    fun resolve(avatars: Set<BotAvatar>): Map<BotAvatar, LeagueAvatarDto> {
        if (avatars.isEmpty()) return emptyMap()
        val items = itemRepository.findAllById(avatars.flatMap(BotAvatar::itemIds).toSet()).associateBy { it.id }
        return avatars.associateWith { avatar ->
            val equipped = avatar.itemIds().mapNotNull(items::get)
                .filterNot { AvatarAssets.hidden(it.name) }
                .map { LeagueEquippedItemDto(it.id, it.name, it.itemType.id, it.unityFilePath) }
            LeagueAvatarDto(avatar.hairColor, equipped)
        }
    }
}

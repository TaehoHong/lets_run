package com.example.running.domain.achievement.service

import com.example.running.domain.achievement.controller.dto.AchievementCategoryResponse
import com.example.running.domain.achievement.controller.dto.AchievementCheckResponse
import com.example.running.domain.achievement.controller.dto.AchievementStageResponse
import com.example.running.domain.achievement.controller.dto.MyAchievementsResponse
import com.example.running.domain.achievement.controller.dto.NewAchievementResponse
import com.example.running.domain.achievement.entity.Achievement
import com.example.running.domain.achievement.entity.UserAchievement
import com.example.running.domain.achievement.enums.AchievementCategoryName
import com.example.running.domain.achievement.enums.AchievementCategoryName.ACHIEVEMENT_META
import com.example.running.domain.achievement.repository.AchievementRepository
import com.example.running.domain.achievement.repository.TitleRepository
import com.example.running.domain.achievement.repository.UserAchievementRepository
import com.example.running.domain.point.enums.PointTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.point.service.dto.PointUsageDto
import com.example.running.domain.user.service.UserConfigurationService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Service
class AchievementService(
    private val achievements: AchievementRepository,
    private val userAchievements: UserAchievementRepository,
    private val titles: TitleRepository,
    private val titleService: TitleService,
    private val progress: AchievementProgressService,
    private val points: UserPointService,
    private val configurations: UserConfigurationService,
) {
    @Transactional(readOnly = true)
    fun getMine(userId: Long): MyAchievementsResponse {
        val all = achievements.findAllEnabled()
        val achieved = userAchievements.findAchievementIds(userId)
        val values = progress.values(userId) + (ACHIEVEMENT_META to metaValue(all, achieved))
        val titleByAchievement = titles.findAllEnabled().filter { it.requirements.size == 1 }
            .associate { it.requirements.single().id to it.name }
        return MyAchievementsResponse(
            achievedCount = all.count { it.id in achieved },
            totalCount = all.size,
            hasPending = all.any { it.id !in achieved && values.meets(it) },
            categories = all.groupBy { it.category.name }.map { (code, stages) ->
                AchievementCategoryResponse(code, values.of(code), stages.map {
                    AchievementStageResponse(it.goalValue, it.rewardPoint, it.id in achieved, titleByAchievement[it.id])
                })
            },
        )
    }

    /** Grants everything newly met once. The first call also settles a runner's past records. */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun check(userId: Long): AchievementCheckResponse {
        // Serialises checks with run rewards, which take this lock before the point balance.
        configurations.getOrCreateForUpdate(userId)
        val all = achievements.findAllEnabled()
        val achieved = userAchievements.findAchievementIds(userId).toMutableSet()
        val values = progress.values(userId)
        // Achievements granted first raise the count that ACHIEVEMENT_META is measured by.
        val direct = grant(userId, all, achieved, values)
        val granted = direct + grant(userId, all, achieved, mapOf(ACHIEVEMENT_META to metaValue(all, achieved)))
        val rewardPoint = granted.sumOf { it.rewardPoint }
        if (rewardPoint > 0) {
            points.updatePoint(PointUsageDto(userId = userId, point = rewardPoint,
                pointTypeId = PointTypeName.ACHIEVEMENT.id))
        }
        return AchievementCheckResponse(
            achievements = granted.map { NewAchievementResponse(it.category.name, it.displayOrder, it.goalValue) },
            titles = titleService.grant(userId, achieved),
            rewardPoint = rewardPoint,
            totalPoint = points.getOrCreateByUserId(userId).point,
        )
    }

    private fun grant(
        userId: Long,
        all: List<Achievement>,
        achieved: MutableSet<Long>,
        values: Map<AchievementCategoryName, Long>,
    ): List<Achievement> {
        val met = all.filter { it.id !in achieved && values.meets(it) }
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        userAchievements.saveAll(met.map { UserAchievement(userId, it.id, now) })
        achieved += met.map { it.id }
        return met
    }

    /** ACHIEVEMENT_META does not count itself. */
    private fun metaValue(all: List<Achievement>, achieved: Set<Long>): Long =
        all.count { it.category.name != ACHIEVEMENT_META.name && it.id in achieved }.toLong()

    private fun Map<AchievementCategoryName, Long>.of(code: String): Long =
        entries.firstOrNull { it.key.name == code }?.value ?: 0

    private fun Map<AchievementCategoryName, Long>.meets(achievement: Achievement) =
        of(achievement.category.name) >= achievement.goalValue
}

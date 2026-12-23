package com.example.running.domain.achievement.service

import com.example.running.domain.achievement.enums.AchievementCategoryName
import com.example.running.domain.achievement.enums.AchievementCategoryName.*
import com.example.running.domain.achievement.repository.AchievementCountRepository
import com.example.running.domain.goal.service.WeeklyStreakPolicy
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.running.repository.RunningRecordRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.OffsetDateTime

@Service
class AchievementProgressService(
    private val records: RunningRecordRepository,
    private val counts: AchievementCountRepository,
) {
    /**
     * Current value per category, except ACHIEVEMENT_META which depends on what is granted.
     * Only runs that can earn points count, so importing an old history does not pay out here either.
     */
    fun values(userId: Long, now: OffsetDateTime = OffsetDateTime.now()): Map<AchievementCategoryName, Long> {
        val runs = records.findAcceptedRuns(userId).filter { it.pointEligible }
        val fullRuns = runs.filter { it.distance >= MIN_COUNTED_METERS }
        val league = counts.league(userId)
        val streak = WeeklyStreakPolicy.calculate(
            runs.mapTo(mutableSetOf()) { WeeklyStreakPolicy.weekOf(it.endedAt.toSeoulDate()) },
            WeeklyStreakPolicy.weekOf(now.toSeoulDate()),
        )
        return mapOf(
            RUNNING_DISTANCE to runs.sumOf { it.distance.toLong() },
            RUNNING_COUNT to fullRuns.size.toLong(),
            RUNNING_SINGLE to (runs.maxOfOrNull { it.distance } ?: 0).toLong(),
            WEEKLY_STREAK to streak.longestWeeks.toLong(),
            SHOE to fullRuns.mapNotNullTo(mutableSetOf()) { it.shoeId }.size.toLong(),
            AVATAR_ITEM to counts.paidItems(userId).toLong(),
            LEAGUE_PROMOTION to league.promotions.toLong(),
            LEAGUE_PODIUM to league.podiums.toLong(),
            LEAGUE_CHAMPION to league.wins.toLong(),
            LEAGUE_REBIRTH to league.rebirths.toLong(),
        )
    }

    private fun OffsetDateTime.toSeoulDate(): LocalDate =
        atZoneSameInstant(LeagueSessionService.SEOUL_ZONE).toLocalDate()

    private companion object {
        /** Runs are stored from 10 m, which would make run counts trivial to farm. */
        const val MIN_COUNTED_METERS = 1000
    }
}

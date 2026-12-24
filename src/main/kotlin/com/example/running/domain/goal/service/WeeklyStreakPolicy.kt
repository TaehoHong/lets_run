package com.example.running.domain.goal.service

import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.running.repository.AcceptedRun
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.TemporalAdjusters

data class WeeklyStreak(
    val weeks: Int,
    val hasRestPass: Boolean,
    val restedLastWeek: Boolean,
    val longestWeeks: Int,
)

/**
 * One run keeps a week. Every four running weeks earn a rest pass, at most one at a time, and a week
 * without runs spends it. A rested week holds the streak without adding to it.
 */
object WeeklyStreakPolicy {
    private const val WEEKS_PER_REST_PASS = 4

    private fun weekOf(time: OffsetDateTime): LocalDate =
        time.atZoneSameInstant(LeagueSessionService.SEOUL_ZONE).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** The board and the lifetime achievement use the same weeks, including eligible runs under 1 km. */
    fun forRuns(runs: List<AcceptedRun>, asOf: OffsetDateTime): WeeklyStreak {
        val weeks = runs.mapNotNullTo(mutableSetOf()) { if (it.pointEligible) weekOf(it.endedAt) else null }
        return calculate(weeks, weekOf(asOf))
    }

    /** Weeks are identified by their Monday. The current week cannot break the streak yet. */
    fun calculate(runWeeks: Set<LocalDate>, currentWeek: LocalDate): WeeklyStreak {
        var weeks = 0
        var longestWeeks = 0
        var towardPass = 0
        var hasRestPass = false
        var restedLastWeek = false
        var week = runWeeks.minOrNull() ?: return WeeklyStreak(0, hasRestPass = false, restedLastWeek = false, longestWeeks = 0)
        while (week <= currentWeek) {
            when {
                week in runWeeks -> {
                    weeks++
                    longestWeeks = maxOf(longestWeeks, weeks)
                    if (!hasRestPass && ++towardPass == WEEKS_PER_REST_PASS) {
                        hasRestPass = true
                        towardPass = 0
                    }
                }
                week == currentWeek -> Unit
                hasRestPass -> {
                    hasRestPass = false
                    restedLastWeek = week.plusWeeks(1) == currentWeek
                }
                else -> {
                    weeks = 0
                    towardPass = 0
                }
            }
            week = week.plusWeeks(1)
        }
        return WeeklyStreak(weeks, hasRestPass, restedLastWeek, longestWeeks)
    }
}

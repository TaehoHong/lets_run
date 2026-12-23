package com.example.running.domain.goal.service

import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals

class WeeklyStreakPolicyTest {
    // The fourth week spans New Year.
    private val firstWeek = LocalDate.parse("2026-12-07")

    /** 'o' ran, '-' did not. The last character is the current week. */
    private fun streak(weeks: String): WeeklyStreak = WeeklyStreakPolicy.calculate(
        weeks.mapIndexedNotNull { index, week -> firstWeek.plusWeeks(index.toLong()).takeIf { week == 'o' } }.toSet(),
        firstWeek.plusWeeks(weeks.length - 1L),
    )

    private fun expect(weeks: Int, pass: Boolean = false, rested: Boolean = false, longest: Int = weeks) =
        WeeklyStreak(weeks, pass, rested, longest)

    @Test
    fun `runs count one week each and the current week stays open`() {
        assertEquals(expect(0), WeeklyStreakPolicy.calculate(emptySet(), firstWeek))
        assertEquals(expect(1), streak("o"))
        assertEquals(expect(3), streak("ooo"))
        assertEquals(expect(3), streak("ooo-"))
    }

    @Test
    fun `a missed week without a pass restarts the streak`() {
        assertEquals(expect(0, longest = 3), streak("ooo--"))
        assertEquals(expect(1, longest = 3), streak("ooo-o"))
    }

    @Test
    fun `four running weeks earn one pass that holds the streak for a single rest week`() {
        assertEquals(expect(4, pass = true), streak("oooo"))
        assertEquals(expect(4, rested = true), streak("oooo--"))
        assertEquals(expect(5, rested = true), streak("oooo-o"))
        assertEquals(expect(6), streak("oooo-oo"))
        assertEquals(expect(0, longest = 4), streak("oooo---"))
    }

    @Test
    fun `passes do not stack and need four more running weeks after use`() {
        assertEquals(expect(9, pass = true), streak("ooooooooo"))
        assertEquals(expect(0, longest = 9), streak("ooooooooo---"))
        assertEquals(expect(7), streak("oooo-ooo"))
        assertEquals(expect(8, pass = true), streak("oooo-oooo"))
        assertEquals(expect(1, longest = 7), streak("oooo-ooo-o"))
    }
}

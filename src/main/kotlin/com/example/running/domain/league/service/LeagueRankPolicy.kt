package com.example.running.domain.league.service

import com.example.running.domain.league.enums.LeagueTierType
import kotlin.math.ceil
import kotlin.math.floor

object LeagueRankPolicy {
    fun lastPromotionRank(count: Int): Int = ceil(count * 0.3).toInt()

    fun firstRelegationRank(count: Int, tier: LeagueTierType): Int =
        if (LeagueTierType.isLowestTier(tier)) count + 1 else count - floor(count * 0.2).toInt() + 1
}

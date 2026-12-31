package com.example.running.domain.running.service.dto

import com.example.running.domain.running.repository.RunningStatisticRow
import com.example.running.domain.running.enums.RunningStatisticType
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class RunningStatistics(
    runningRecords: List<RunningStatisticRow>, statisticType: RunningStatisticType,
    private val timeZone: ZoneId = ZoneOffset.UTC
) {
    val statisticType: RunningStatisticType
    val chartData: List<RunningChartDto>
    val totalDistance: Int
    val totalDurationSec: Long
    val averageDistance: Int
    val averagePaceSec: Double
    val runningCount: Int

    init {
        this.statisticType = statisticType
        val buckets = linkedMapOf<LocalDate, RunningChartDto>()
        var distance = 0
        var durationSec = 0L
        for (record in runningRecords) {
            distance += record.distance
            durationSec += record.durationSec
            val day = groupKeyByStatisticType(record.startDatetime)
            buckets.getOrPut(day) { RunningChartDto(day.toString()) }.addData(record.distance, record.durationSec)
        }
        totalDistance = distance
        totalDurationSec = durationSec
        runningCount = runningRecords.size
        averageDistance = if (runningCount > 0) distance / runningCount else 0
        averagePaceSec = runningPace(durationSec.toDouble(), distance.toLong()) ?: 0.0
        chartData = buckets.values.toList()
    }

    fun groupKeyByStatisticType(dateTime: OffsetDateTime): LocalDate {

        return when (this.statisticType) {
            RunningStatisticType.WEEKLY, RunningStatisticType.MONTHLY -> dateTime.atZoneSameInstant(timeZone).toLocalDate()
            RunningStatisticType.YEARLY -> dateTime.atZoneSameInstant(timeZone).toLocalDate().withDayOfMonth(1)
        }
    }
}

data class RunningChartDto(
    var datetime: String,
    var paceSec: Double = 0.0,
    var distance: Int = 0,
    var durationSec: Long = 0
) {
    fun addData(distance: Int, durationSec: Long): RunningChartDto {
        this.distance += distance
        this.durationSec += durationSec
        this.paceSec = runningPace(this.durationSec.toDouble(), this.distance.toLong()) ?: 0.0
        return this
    }
}

internal const val METERS_PER_KILOMETER = 1_000

internal fun runningPace(durationSec: Double, distanceMeters: Long, metersPerUnit: Int = 1): Double? =
    if (distanceMeters > 0) durationSec * metersPerUnit / distanceMeters else null

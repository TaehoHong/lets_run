package com.example.running.domain.running.service

import com.example.running.domain.running.repository.RunAnalysisItem
import com.example.running.domain.running.service.dto.METERS_PER_KILOMETER
import com.example.running.domain.running.service.dto.RunKilometerSplit
import com.example.running.domain.running.service.dto.runningPace

internal fun buildKilometerSplits(items: List<RunAnalysisItem>): List<RunKilometerSplit> = buildList {
    var split = SplitAccumulator()
    for (item in items) {
        if (item.distanceMeters == 0) {
            split.add(item, 0, item.durationSec.toDouble())
            continue
        }
        var remainingDistance = item.distanceMeters
        while (remainingDistance > 0) {
            val meters = minOf(remainingDistance, METERS_PER_KILOMETER - split.distanceMeters)
            val seconds = item.durationSec.toDouble() * meters / item.distanceMeters
            split.add(item, meters, seconds)
            remainingDistance -= meters
            if (split.distanceMeters == METERS_PER_KILOMETER) {
                add(split.finish(size + 1))
                split = SplitAccumulator()
            }
        }
    }
    if (split.distanceMeters > 0) add(split.finish(size + 1))
}

private class SplitAccumulator {
    var distanceMeters = 0
        private set
    private var durationSec = 0.0
    private val heartRate = SensorAverage()
    private val cadence = SensorAverage()

    fun add(item: RunAnalysisItem, meters: Int, seconds: Double) {
        distanceMeters += meters
        durationSec += seconds
        heartRate.add(item.heartRateBpm, seconds)
        cadence.add(item.cadenceSpm, seconds)
    }

    fun finish(number: Int) = RunKilometerSplit(
        number, distanceMeters, durationSec,
        checkNotNull(runningPace(durationSec, distanceMeters.toLong(), METERS_PER_KILOMETER)),
        heartRate.average(), cadence.average(), distanceMeters < METERS_PER_KILOMETER,
    )
}

private class SensorAverage {
    private var time = 0.0
    private var weightedSum = 0.0

    fun add(value: Short, seconds: Double) {
        if (value > 0) {
            time += seconds
            weightedSum += value * seconds
        }
    }

    fun average(): Double? = if (time > 0) weightedSum / time else null
}

package com.example.running.domain.running.service

import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.repository.RunAnalysisPosition
import com.example.running.domain.running.service.dto.RunAnalysisError.INVALID_ARGUMENT
import com.example.running.domain.running.service.dto.RunAnalysisException
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal class RunAnalysisCursor {
    // Cursors issued before a process restart require a fresh search.
    private val signingKey = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "HmacSHA256")
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(position: RunAnalysisPosition, scope: String): String {
        val anchor = ByteBuffer.allocate(20)
            .putLong(position.startedAt.toEpochSecond())
            .putInt(position.startedAt.nano)
            .putLong(position.runId)
            .array()
        return encoder.encodeToString(anchor + sign(anchor, scope))
    }

    fun decode(cursor: String, scope: String): RunAnalysisPosition {
        val bytes = try {
            decoder.decode(cursor)
        } catch (_: IllegalArgumentException) {
            throw RunAnalysisException(INVALID_ARGUMENT)
        }
        if (bytes.size != 52 || encoder.encodeToString(bytes) != cursor) throw RunAnalysisException(INVALID_ARGUMENT)
        val anchor = bytes.copyOfRange(0, 20)
        if (!MessageDigest.isEqual(sign(anchor, scope), bytes.copyOfRange(20, 52))) {
            throw RunAnalysisException(INVALID_ARGUMENT)
        }
        val values = ByteBuffer.wrap(anchor)
        val startedAt = Instant.ofEpochSecond(values.long, values.int.toLong()).atOffset(ZoneOffset.UTC)
        return RunAnalysisPosition(startedAt, values.long)
    }

    fun scope(memberId: Long, allowedSources: Set<RunningRecordSource>, filter: RunAnalysisFilter): String = listOf(
        memberId, allowedSources.map { it.name }.sorted(), filter.from, filter.toExclusive, filter.timeZone.id,
        filter.minDistanceMeters, filter.maxDistanceMeters, filter.minPaceSecPerKm, filter.maxPaceSecPerKm,
        filter.minHeartRateBpm, filter.maxHeartRateBpm, filter.sources?.map { it.name }?.sorted(),
        filter.recordingMethods?.map { it.name }?.sorted(), filter.shoeId,
    ).joinToString("|")

    private fun sign(anchor: ByteArray, scope: String): ByteArray = Mac.getInstance(signingKey.algorithm).run {
        init(signingKey)
        update(anchor)
        doFinal(scope.toByteArray(Charsets.UTF_8))
    }
}

package com.example.running.config

import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Aspect
@Component
@Profile("develop")
class DevelopSchedulerGate(@Value("\${server.type}") private val color: String) {
    // Mount the directory, so both containers observe the same atomic file replacement.
    @Around("@annotation(org.springframework.scheduling.annotation.Scheduled)")
    fun whenActive(job: ProceedingJoinPoint): Any? =
        if (isActive(Path.of("/run/runtaeho/active"))) job.proceed() else null

    internal fun isActive(marker: Path): Boolean =
        color in setOf("blue", "green") && runCatching { Files.readString(marker).trim() == color }.getOrDefault(false)
}

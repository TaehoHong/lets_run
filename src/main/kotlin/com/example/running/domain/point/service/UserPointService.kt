package com.example.running.domain.point.service

import com.example.running.domain.point.entity.UserPoint
import com.example.running.domain.point.repository.UserPointRepository
import com.example.running.domain.point.service.dto.PointUsageDto
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class UserPointService(
    private val userPointHistoryService: UserPointHistoryService,
    private val userPointRepository: UserPointRepository
) {

    @Transactional
    fun save(userId: Long) {
        userPointRepository.save(
            UserPoint(userId = userId)
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    internal fun lockBalanceForPurchase(userId: Long, requiredPoints: Long): UserPoint {
        val balance = balanceForUpdate(userId)
        if (balance.point < requiredPoints) {
            throw ApiException("포인트가 부족합니다.", HttpStatus.BAD_REQUEST)
        }
        return balance
    }

    @Transactional(rollbackFor = [Exception::class])
    fun updatePoint(pointUsageDto: PointUsageDto): UserPoint {
        return updateLockedBalance(balanceForUpdate(pointUsageDto.userId), pointUsageDto)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    internal fun updateLockedBalance(balance: UserPoint, usage: PointUsageDto): UserPoint {
        check(balance.userId == usage.userId)
        balance.updatePoint(usage.point)
        userPointHistoryService.save(usage)
        return balance
    }

    @Transactional
    fun getOrCreateByUserId(userId: Long): UserPoint =
        userPointRepository.findById(userId).orElseGet { balanceForUpdate(userId) }

    private fun balanceForUpdate(userId: Long): UserPoint {
        userPointRepository.findForUpdate(userId)?.let { return it }
        userPointRepository.ensureBalance(userId)
        return checkNotNull(userPointRepository.findForUpdate(userId))
    }
}

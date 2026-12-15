package com.example.running.domain.shoe.service

import com.example.running.domain.common.dto.CursorResult
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.shoe.repository.ShoeRepository
import com.example.running.domain.shoe.service.dto.ShoeCreationDto
import com.example.running.domain.shoe.service.dto.ShoeDto
import com.example.running.domain.shoe.service.dto.ShoePatchDto
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ShoeService(
    private val shoeRepository: ShoeRepository,
    private val configurations: UserConfigurationService,
) {


    @Transactional
    fun save(shoeCreationDto: ShoeCreationDto): ShoeDto {
        if (shoeCreationDto.isMain) {
            configurations.getOrCreateForUpdate(shoeCreationDto.userId)
            shoeRepository.updateIsMainByUserId(shoeCreationDto.userId, false)
        }
        return Shoe(
            user = User(shoeCreationDto.userId),
            brand = shoeCreationDto.brand,
            model = shoeCreationDto.model,
            targetDistance = shoeCreationDto.targetDistance,
            isMain = shoeCreationDto.isMain
        ).let {
            shoeRepository.save(it)
        }.let { ShoeDto(it) }
    }

    fun getShoeDtoCursor(userId: Long, isEnabled: Boolean?, cursor: Long?, size: Int?): CursorResult<ShoeDto> {
        if (size != null && size < 1) throw ApiException("Invalid page size", HttpStatus.BAD_REQUEST)
        val rows = shoeRepository.findAll(userId, isEnabled, cursor, size?.plus(1L))
        val content = if (size == null) rows else rows.take(size)
        return CursorResult(content.map(::ShoeDto), content.lastOrNull()?.id, rows.size > content.size)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun patch(userId: Long, id: Long, shoePatchDto: ShoePatchDto): ShoeDto {
        configurations.getOrCreateForUpdate(userId)
        return getById(id).also {
            if(it.user.id != userId) {
                throw ApiException(ApiError.NOT_AUTHORIZED)
            }
        }.also {
            it.update(
                brand = shoePatchDto.brand,
                model = shoePatchDto.model,
                targetDistance = shoePatchDto.targetDistance,
                isEnabled = shoePatchDto.isEnabled,
                isDeleted = shoePatchDto.isDeleted
            )
            if (!it.isEnabled || it.isDeleted) {
                it.isMain = false
            }
        }.let {
            shoeRepository.save(it)
        }.let { ShoeDto(it) }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun updateToMain(userId: Long, id: Long) {
        configurations.getOrCreateForUpdate(userId)
        getActiveShoe(userId, id)
        shoeRepository.updateIsMainByUserId(userId, false)
        shoeRepository.updateIsMainByIdAndUserId(id, userId, true)
    }

    private fun getById(id: Long): Shoe {
        return shoeRepository.findById(id)
            .orElseThrow { ApiException(ApiError.NOT_FOUND_SHOE) }
    }

    @Transactional(readOnly = true)
    fun getActiveShoe(userId: Long, id: Long): Shoe {
        return getById(id).also {
            if (it.user.id != userId || !it.isEnabled || it.isDeleted) {
                throw ApiException(ApiError.NOT_AUTHORIZED)
            }
        }
    }

    fun findMainShoe(userId: Long): ShoeDto? {
        return shoeRepository.findFirstByUserIdAndIsMainTrueAndIsEnabledTrueAndIsDeletedFalseOrderByIdDesc(userId)
            ?.let { ShoeDto(it) }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun updateTotalDistance(id: Long, distance: Int) {
        shoeRepository.updateTotalDistanceById(id, distance)
    }
}

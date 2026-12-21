package com.example.running.domain.avatar.controller


import com.example.running.domain.app.service.AppVersionService
import com.example.running.domain.avatar.controller.dto.AvatarItemRequest
import com.example.running.domain.avatar.controller.dto.AvatarResponse
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.avatar.service.AvatarUserItemService
import com.example.running.helper.authenticateWithUser
import com.example.running.utils.JwtPayloadParser
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.*

@RequestMapping("/api/v1/avatars")
@RestController
class AvatarController(
    private val avatarService: AvatarService,
    private val avatarUserItemService: AvatarUserItemService,
    private val appVersionService: AppVersionService
) {

    @ApiResponse(description = "메인 아바타 조회")
    @GetMapping("/main")
    fun getMain(): AvatarResponse {

        return AvatarResponse(
            avatarService.getMainAvatar(JwtPayloadParser.getUserId())
        )
    }

    @PostMapping("/{id}/replace-expired")
    fun replaceExpired(@PathVariable id: Long, @RequestHeader headers: HttpHeaders): AvatarResponse {
        appVersionService.requireItemVersion(headers)
        return authenticateWithUser { userId -> AvatarResponse(avatarService.replaceExpired(userId, id)) }
    }

    @ApiResponse(description = "아바타의 아이템 변경")
    @PutMapping("/{id}")
    fun put(
        @PathVariable id: Long,
        @RequestBody request: AvatarItemRequest,
        @RequestHeader headers: HttpHeaders
    ): AvatarResponse {
        appVersionService.requireItemVersion(headers)
        return authenticateWithUser { userId ->
            AvatarResponse(avatarService.put(userId, id, request.itemIds, request.hairColor))
        }
    }

    @ApiResponse(description = "아이템 구매후 바로 장착할때 사용, 헤어 색상 변경 포함")
    @PostMapping("/{id}/items")
    fun saveItem(
        @PathVariable id: Long,
        @RequestBody request: AvatarItemRequest,
        @RequestHeader headers: HttpHeaders
    ): AvatarResponse {
        appVersionService.requireItemVersion(headers)
        return authenticateWithUser { userId ->
            AvatarResponse(avatarService.addOrChangeItems(userId, id, request.itemIds, request.hairColor))
        }
    }

    @ApiResponse(description = "헤어 색상만 변경")
    @PutMapping("/{id}/hair-color")
    fun updateHairColor(
        @PathVariable id: Long,
        @RequestBody hairColor: String,
        @RequestHeader headers: HttpHeaders
    ): AvatarResponse {
        appVersionService.requireItemVersion(headers)
        return authenticateWithUser { userId ->
            AvatarResponse(avatarService.updateHairColor(userId, id, hairColor))
        }
    }

    @DeleteMapping("/{id}/items/{itemId}")
    fun deleteAvatarItem(
        @PathVariable id: Long,
        @PathVariable itemId: Long,
        @RequestHeader headers: HttpHeaders
    ) {
        appVersionService.requireItemVersion(headers)
        avatarService.verifyAvatarExists(
            userId = JwtPayloadParser.getUserId(),
            avatarId = id
        )

        avatarUserItemService.deleteByAvatarIdAndItemId(id, itemId)
    }

    @DeleteMapping("/{id}/items")
    fun deleteAllAvatarItem(
        @PathVariable id: Long,
        @RequestHeader headers: HttpHeaders
    ) {
        appVersionService.requireItemVersion(headers)
        avatarService.verifyAvatarExists(
            userId = JwtPayloadParser.getUserId(),
            avatarId = id
        )

        avatarUserItemService.deleteAllByAvatarId(id)
    }
}

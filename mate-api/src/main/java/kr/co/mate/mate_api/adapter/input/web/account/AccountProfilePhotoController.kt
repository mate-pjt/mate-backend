package kr.co.mate.mate_api.adapter.input.web.account

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.account.request.CreateAccountProfilePhotoUploadSessionRequest
import kr.co.mate.mate_api.adapter.input.web.account.request.ReplaceAccountProfilePhotoRequest
import kr.co.mate.mate_api.adapter.input.web.account.response.AccountProfilePhotoResponse
import kr.co.mate.mate_api.adapter.input.web.account.response.AccountProfilePhotoUploadSessionResponse
import kr.co.mate.mate_api.adapter.input.web.account.response.toResponse
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoUseCase
import kr.co.mate.mate_api.application.port.input.account.CreateAccountProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 회사 정보와 무관하게 로그인한 본인의 계정 사진만 바꾼다. */
@Tag(name = "내 프로필 사진")
@RestController
@RequestMapping("/api/v1/me/profile-photo", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
class AccountProfilePhotoController(
    private val photos: AccountProfilePhotoUseCase,
) {
    /**
     * @param principal 접근 인증을 마친 계정
     * @param request 선택한 사진의 형식, 바이트 수, SHA-256
     * @return 10분간 사용할 수 있는 업로드 주소와 확정 번호. 지원하지 않는 형식·크기면 거절한다.
     */
    @Operation(summary = "내 프로필 사진 업로드 주소 발급")
    @PostMapping("/upload-sessions")
    fun createAccountProfilePhotoUploadSession(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @Valid @RequestBody request: CreateAccountProfilePhotoUploadSessionRequest,
    ): ResponseEntity<CommonResponse<AccountProfilePhotoUploadSessionResponse>> {
        val command =
            CreateAccountProfilePhotoUploadSessionCommand(
                principal.accountId,
                request.contentType,
                request.sizeBytes,
                request.sha256,
            )
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(photos.createUploadSession(command).toResponse()))
    }

    /**
     * @param principal 접근 인증을 마친 계정
     * @param request 본인이 사진 파일을 전송한 업로드 번호
     * @return 확정된 사진을 보여 줄 주소. 본인의 파일을 확인하지 못하면 거절한다.
     */
    @Operation(summary = "내 프로필 사진 교체")
    @PutMapping
    fun replaceAccountProfilePhoto(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody request: ReplaceAccountProfilePhotoRequest,
    ): ResponseEntity<CommonResponse<AccountProfilePhotoResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(photos.replace(principal.accountId, request.uploadId).toResponse()))
}

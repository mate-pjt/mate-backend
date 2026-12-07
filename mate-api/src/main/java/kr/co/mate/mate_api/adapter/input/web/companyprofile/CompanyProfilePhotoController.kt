package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.CreateCompanyProfilePhotoUploadSessionRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.ReplaceCompanyProfilePhotoRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyBasicProfileResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyProfilePhotoUploadSessionResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 회사 프로필 사진의 업로드 URL 발급과 교체 확정을 제공하는 HTTP 경계다. 응답에 서명 URL이 있어 모두 no-store로 보낸다. */
@Tag(name = "회사 기본 정보 API", description = "회사의 저장된 기본 정보 조회·직접 편집과 운영 연락처 관리 API")
@RestController
@RequestMapping("/api/v1/companies/{companyId}/profile-photo")
class CompanyProfilePhotoController(
    private val createUploadSession: CreateCompanyProfilePhotoUploadSessionUseCase,
    private val replaceProfilePhoto: ReplaceCompanyProfilePhotoUseCase,
) {
    /** 고른 사진 파일의 형식·크기·SHA-256으로 10분짜리 PUT URL을 발급한다. */
    @Operation(summary = "회사 프로필 사진 업로드 URL 발급", description = "JPG·PNG, 5MB 이하 사진을 저장소에 직접 올릴 PUT URL을 발급한다.")
    @PostMapping(
        "/upload-sessions",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun createUploadSession(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @Valid @RequestBody request: CreateCompanyProfilePhotoUploadSessionRequest,
    ): ResponseEntity<CommonResponse<CompanyProfilePhotoUploadSessionResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    createUploadSession
                        .create(
                            CreateCompanyProfilePhotoUploadSessionCommand(
                                accountId = principal.accountId,
                                companyId = companyId,
                                contentType = request.contentType,
                                sizeBytes = request.sizeBytes,
                                sha256 = request.sha256,
                            ),
                        ).toResponse(),
                ),
            )

    /** 올린 사진을 확인해 회사 프로필 사진으로 바꾸고 회사 기본 정보 전체를 돌려준다. */
    @Operation(
        summary = "회사 프로필 사진 교체",
        description = "업로드 URL로 올린 사진의 형식·크기를 확인한 뒤 회사 프로필 사진으로 바꾼다. 실패하면 기존 사진을 유지한다.",
    )
    @PutMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun replace(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestBody request: ReplaceCompanyProfilePhotoRequest,
    ): ResponseEntity<CommonResponse<CompanyBasicProfileResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    replaceProfilePhoto
                        .replace(ReplaceCompanyProfilePhotoCommand(principal.accountId, companyId, request.uploadId))
                        .toResponse(),
                ),
            )
}

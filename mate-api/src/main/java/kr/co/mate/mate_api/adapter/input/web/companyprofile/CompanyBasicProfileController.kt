package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.UpdateCompanyContactInformationRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyBasicProfileResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyContactInformationResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 회사 마이페이지의 저장된 기본 정보 조회와 운영 연락처 수정을 제공하는 HTTP 경계다. */
@Tag(name = "회사 기본 정보 API", description = "회사의 저장된 기본 정보 조회와 운영 연락처 관리 API")
@RestController
@RequestMapping("/api/v1/companies/{companyId}")
class CompanyBasicProfileController(
    private val getCompanyBasicProfile: GetCompanyBasicProfileUseCase,
    private val updateCompanyContactInformation: UpdateCompanyContactInformationUseCase,
) {
    /** 외부 재수집 없이 저장된 회사 기본 정보와 현재 주 업종을 반환한다. */
    @Operation(summary = "회사 기본 정보 조회", description = "저장된 회사 기본 정보와 현재 주 업종을 반환한다.")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
    ): ResponseEntity<CommonResponse<CompanyBasicProfileResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    getCompanyBasicProfile.get(GetCompanyBasicProfileCommand(principal.accountId, companyId)).toResponse(),
                ),
            )

    /** nullable 전화번호를 회사 직접 관리 연락처로 갱신한다. */
    @Operation(summary = "회사 연락처 수정", description = "회사 운영 전화번호를 변경하거나 비운다.")
    @PatchMapping(
        "/contact-information",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun updateContactInformation(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestBody request: UpdateCompanyContactInformationRequest,
    ): ResponseEntity<CommonResponse<CompanyContactInformationResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    updateCompanyContactInformation
                        .update(
                            UpdateCompanyContactInformationCommand(
                                accountId = principal.accountId,
                                companyId = companyId,
                                rawTelephoneNumber = request.telephoneNumber,
                            ),
                        ).toResponse(),
                ),
            )
}

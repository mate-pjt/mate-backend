package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.UpdateCompanyBasicInformationRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.UpdateCompanyContactInformationRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyBasicProfileResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyContactInformationResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationUseCase
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationAddress
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 회사 마이페이지의 저장된 기본 정보 조회, 기본 정보 직접 편집과 운영 연락처 수정을 제공하는 HTTP 경계다. */
@Tag(name = "회사 기본 정보 API", description = "회사의 저장된 기본 정보 조회·직접 편집과 운영 연락처 관리 API")
@RestController
@RequestMapping("/api/v1/companies/{companyId}")
class CompanyBasicProfileController(
    private val getCompanyBasicProfile: GetCompanyBasicProfileUseCase,
    private val updateCompanyContactInformation: UpdateCompanyContactInformationUseCase,
    private val updateCompanyBasicInformation: UpdateCompanyBasicInformationUseCase,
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

    /** 주력 업종 목록·대표 업종·주소·개업일을 한 번에 교체하고 저장된 기본 정보 전체를 no-store로 반환한다. */
    @Operation(
        summary = "회사 기본 정보 직접 편집",
        description = "주력 업종 목록과 대표 업종, 주소, 개업일을 한 번에 저장한다. 실패하면 아무 값도 바뀌지 않는다.",
    )
    @PutMapping(
        "/basic-information",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun updateBasicInformation(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestBody request: UpdateCompanyBasicInformationRequest,
    ): ResponseEntity<CommonResponse<CompanyBasicProfileResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    updateCompanyBasicInformation
                        .update(
                            UpdateCompanyBasicInformationCommand(
                                accountId = principal.accountId,
                                companyId = companyId,
                                // JSON 배열의 null 원소는 빈 코드로 넘겨 입력 오류(400)로 처리되게 한다.
                                rawIndustryCodes = request.industryCodes.map { it.orEmpty() },
                                rawPrimaryIndustryCode = request.primaryIndustryCode,
                                rawAddress =
                                    request.address?.let {
                                        CompanyBasicInformationAddress(it.zipCode, it.baseAddress, it.detailAddress)
                                    },
                                openingDate = request.openingDate,
                            ),
                        ).toResponse(),
                ),
            )
}

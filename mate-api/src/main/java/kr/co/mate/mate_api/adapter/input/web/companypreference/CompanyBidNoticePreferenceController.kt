package kr.co.mate.mate_api.adapter.input.web.companypreference

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companypreference.request.UpdateCompanyBidNoticePreferenceRequest
import kr.co.mate.mate_api.adapter.input.web.companypreference.response.CompanyBidNoticePreferenceResponse
import kr.co.mate.mate_api.adapter.input.web.companypreference.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceUseCase
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceUseCase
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

/** 회사 ADMIN이 마이페이지에서 희망 입찰공고 금액대를 조회·수정하는 API다. */
@RestController
@RequestMapping("/api/v1/companies/{companyId}/bid-notice-preferences")
class CompanyBidNoticePreferenceController(
    private val getUseCase: GetCompanyBidNoticePreferenceUseCase,
    private val updateUseCase: UpdateCompanyBidNoticePreferenceUseCase,
) {
    /** 현재 회사 선호를 캐시하지 않는 CommonResponse로 반환한다. */
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
    ): ResponseEntity<CommonResponse<CompanyBidNoticePreferenceResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    getUseCase.get(GetCompanyBidNoticePreferenceCommand(principal.accountId, companyId)).toResponse(),
                ),
            )

    /** 필수 enum을 회사 선호로 저장하고 갱신된 값을 반환한다. */
    @PatchMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun update(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @Valid @RequestBody request: UpdateCompanyBidNoticePreferenceRequest,
    ): ResponseEntity<CommonResponse<CompanyBidNoticePreferenceResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    updateUseCase
                        .update(
                            UpdateCompanyBidNoticePreferenceCommand(
                                principal.accountId,
                                companyId,
                                request.preferredBidNoticeAmountRange,
                            ),
                        ).toResponse(),
                ),
            )
}

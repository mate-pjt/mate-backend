package kr.co.mate.mate_api.adapter.input.web.bid.personalfilter

import kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.request.ImportCompanyPersonalBidNoticeFilterRequest
import kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.request.PersonalBidNoticeFilterVersionRequest
import kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.request.SavePersonalBidNoticeFilterRequest
import kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.response.PersonalBidNoticeFilterResponse
import kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 로그인 사용자의 공고 필터 조회·저장·초기화·회사 정보 가져오기 API를 제공한다. */
@RestController
@RequestMapping("/api/v1/bid-notice-filters/current")
class PersonalBidNoticeFilterController(
    private val useCase: PersonalBidNoticeFilterUseCase,
) {
    /** 현재 적용할 개인 필터와 출처, 버전을 반환한다. */
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<PersonalBidNoticeFilterResponse>> = respond(useCase.get(principal.accountId))

    /** 사용자가 선택한 공고 필터를 저장한다. */
    @PutMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun save(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody request: SavePersonalBidNoticeFilterRequest,
    ): ResponseEntity<CommonResponse<PersonalBidNoticeFilterResponse>> = respond(useCase.save(request.toCommand(principal.accountId)))

    /** 모든 조건을 비운 필터를 저장한다. */
    @PostMapping("/reset", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun reset(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody request: PersonalBidNoticeFilterVersionRequest,
    ): ResponseEntity<CommonResponse<PersonalBidNoticeFilterResponse>> = respond(useCase.reset(request.toResetCommand(principal.accountId)))

    /** 현재 회사 정보로 만든 기본 조건을 개인 필터에 저장한다. 조건이 비면 기존 값을 유지하고, 확인한 회사가 다르면 409로 거절한다. */
    @PostMapping("/import-company", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun importCompany(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody request: ImportCompanyPersonalBidNoticeFilterRequest,
    ): ResponseEntity<CommonResponse<PersonalBidNoticeFilterResponse>> =
        respond(useCase.importCompany(request.toImportCommand(principal.accountId)))

    private fun respond(result: PersonalBidNoticeFilterResult): ResponseEntity<CommonResponse<PersonalBidNoticeFilterResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toResponse()))
}

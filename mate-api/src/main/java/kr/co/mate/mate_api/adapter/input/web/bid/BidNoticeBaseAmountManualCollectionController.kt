package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountManualCollectionAdminPageRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountManualCollectionCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountManualCollectionAdminDetailResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountManualCollectionAdminPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountManualCollectionCreateResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 내부 권한 운영자가 기초금액/A 일회성 수집을 요청하는 관리자 API다. */
@Tag(name = "기초금액 수동 수집 관리자 API")
@RestController
@RequestMapping("/api/v1/admin/nara/base-amount-collection-requests")
class BidNoticeBaseAmountManualCollectionController(
    private val createUseCase: BidNoticeBaseAmountManualCollectionCreateUseCase,
    private val queryUseCase: BidNoticeBaseAmountManualCollectionAdminQueryUseCase,
    private val actorResolver: AdminRequestActorResolver,
) {
    @Operation(summary = "기초금액/A 일회성 수집 요청")
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @Valid @RequestBody request: BidNoticeBaseAmountManualCollectionCreateRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountManualCollectionCreateResponse>> =
        ResponseEntity
            .status(HttpStatus.ACCEPTED)
            .body(
                CommonResponse.success(
                    createUseCase.create(request.toCommand(actorResolver.resolve(authentication))).toResponse(),
                ),
            )

    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findRequests(
        @Valid @ModelAttribute request: BidNoticeBaseAmountManualCollectionAdminPageRequest,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountManualCollectionAdminPageResponse>> =
        ResponseEntity.ok(CommonResponse.success(queryUseCase.findRequests(request.toQuery()).toResponse()))

    @GetMapping("/{requestId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findRequest(
        @PathVariable requestId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountManualCollectionAdminDetailResponse>> =
        ResponseEntity.ok(CommonResponse.success(queryUseCase.findRequest(requestId).toResponse()))
}

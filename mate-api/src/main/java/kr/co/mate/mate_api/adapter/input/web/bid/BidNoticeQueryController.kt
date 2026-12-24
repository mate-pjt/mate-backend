package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeListQueryParameterValidator
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeListRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeDetailResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeListResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 사용자 화면에서 사용하는 공고 조회 HTTP endpoint를 제공한다.
 *
 * Controller는 query parameter를 request DTO로 받고, application use case 결과를 web response DTO로 변환한다.
 */
@Tag(name = "입찰공고 조회 API", description = "사용자 화면에서 입찰공고 목록과 상세를 조회하는 API")
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeQueryController(
    private val useCase: BidNoticeQueryUseCase,
    private val queryParameterValidator: BidNoticeListQueryParameterValidator,
) {
    /** 기존 공고 단위 목록 또는 전체·곧 마감·결과 분류 행 목록을 조회한다. */
    @Operation(
        summary = "입찰공고 목록 조회",
        description =
            "view를 생략하면 기존 공고 단위 목록을 반환한다. " +
                "ALL, CLOSING_SOON 또는 RESULT를 지정하면 물품·용역의 분류를 표시 행으로 펼쳐 필터와 pagination을 적용한다. " +
                "ALL은 시작 전이거나 진행 중인 공고를 반환하고, keyword로 검색하면 아직 마감되지 않은 취소 공고도 함께 반환한다. " +
                "RESULT는 분류별 최신 재입찰 회차가 발표된 행만 실제 개찰일 내림차순으로 반환한다.",
    )
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidNotices(
        @Valid @ModelAttribute request: BidNoticeListRequest,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<BidNoticeListResponse>> {
        queryParameterValidator.validate(servletRequest.parameterMap.keys)
        val result = useCase.getBidNotices(request.toQuery())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /** 공고 공통 상세와 물품·용역의 전체 분류 목록 및 선택 분류를 함께 조회한다. */
    @Operation(
        summary = "입찰공고 상세 조회",
        description = "backend 공고 ID로 적재된 입찰공고 상세 정보를 조회한다.",
    )
    @GetMapping("/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidNotice(
        @PathVariable id: Long,
        @RequestParam(required = false) bidClsfcNo: String?,
    ): ResponseEntity<CommonResponse<BidNoticeDetailResponse>> {
        val result = useCase.getBidNotice(BidNoticeDetailQuery(id = id, bidClsfcNo = bidClsfcNo))

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

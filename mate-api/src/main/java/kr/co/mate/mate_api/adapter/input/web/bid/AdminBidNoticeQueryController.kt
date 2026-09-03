package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeListQueryParameterValidator
import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeListRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeListResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeManagementResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeDetailResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.detail.AdminBidNoticeDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQueryUseCase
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

/** 관리자 화면에서 공고 목록, 상세 본문, 관리 상태를 조회하는 요청을 받는다. */
@RestController
@RequestMapping("/api/v1/admin/bid-notices")
class AdminBidNoticeQueryController(
    private val listUseCase: AdminBidNoticeListQueryUseCase,
    private val detailUseCase: AdminBidNoticeDetailQueryUseCase,
    private val managementUseCase: AdminBidNoticeManagementQueryUseCase,
    private val queryParameterValidator: AdminBidNoticeListQueryParameterValidator,
) {
    /**
     * 요청한 검색·필터·페이지 조건으로 관리자 공고 목록과 공고별 관리 상태를 조회한다.
     *
     * @param request 관리자가 선택한 검색·필터·정렬·페이지 조건
     * @param servletRequest 허용하지 않은 검색 조건 이름이 섞였는지 확인할 원본 요청
     * @return 공개 전 공고를 포함한 현재 페이지와 전체 건수를 담은 성공 응답
     */
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidNotices(
        @Valid @ModelAttribute request: AdminBidNoticeListRequest,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AdminBidNoticeListResponse>> {
        queryParameterValidator.validate(servletRequest.parameterMap.keys)
        val result = listUseCase.getBidNotices(request.toQuery())
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /**
     * 관리자 화면에서 공개 여부와 관계없이 공고 상세 본문을 조회한다.
     *
     * @param id 조회할 내부 공고 ID
     * @param bidClsfcNo 물품·용역 공고에서 선택한 분류번호이며, 없으면 공고 전체 기준으로 조회한다
     * @return 삭제되지 않은 공고의 상세 본문을 담은 성공 응답
     */
    @GetMapping("/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidNotice(
        @PathVariable id: Long,
        @RequestParam(required = false) bidClsfcNo: String?,
    ): ResponseEntity<CommonResponse<BidNoticeDetailResponse>> {
        val result = detailUseCase.getAdminBidNotice(BidNoticeDetailQuery(id, bidClsfcNo))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /**
     * 관리자 화면에서 공고의 수집 품질, 가능한 재수집 작업, 사용자 공개 여부를 조회한다.
     *
     * @param id 관리 상태를 조회할 내부 공고 ID
     * @return 공고의 관리 상태를 담은 성공 응답
     */
    @GetMapping("/{id}/management-summary", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getManagementSummary(
        @PathVariable id: Long,
    ): ResponseEntity<CommonResponse<AdminBidNoticeManagementResponse>> {
        val result = managementUseCase.getManagementSummary(AdminBidNoticeManagementQuery(id))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

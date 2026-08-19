package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeListQueryParameterValidator
import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeListRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeListResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeManagementResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 관리자 공고 목록과 관리 요약의 HTTP 변환만 담당한다. */
@RestController
@RequestMapping("/api/v1/admin/bid-notices")
class AdminBidNoticeQueryController(
    private val listUseCase: AdminBidNoticeListQueryUseCase,
    private val managementUseCase: AdminBidNoticeManagementQueryUseCase,
    private val queryParameterValidator: AdminBidNoticeListQueryParameterValidator,
) {
    /** 공고 수 pagination을 유지하며 관리자 공고 목록과 공고 단위 기초금액 summary metadata를 조회한다. */
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidNotices(
        @Valid @ModelAttribute request: AdminBidNoticeListRequest,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AdminBidNoticeListResponse>> {
        queryParameterValidator.validate(servletRequest.parameterMap.keys)
        val result = listUseCase.getBidNotices(request.toQuery())
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    @GetMapping("/{id}/management-summary", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getManagementSummary(
        @PathVariable id: Long,
    ): ResponseEntity<CommonResponse<AdminBidNoticeManagementResponse>> {
        val result = managementUseCase.getManagementSummary(AdminBidNoticeManagementQuery(id))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

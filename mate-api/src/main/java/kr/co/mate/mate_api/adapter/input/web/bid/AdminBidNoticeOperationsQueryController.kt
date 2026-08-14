package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeAuditEventRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeSourceTraceRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeAuditEventPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeQualityResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.AdminBidNoticeSourceTracePageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 관리자 품질과 수집 trace section의 HTTP 변환만 담당한다. */
@RestController
@RequestMapping("/api/v1/admin/bid-notices/{id}")
class AdminBidNoticeOperationsQueryController(
    private val qualityUseCase: AdminBidNoticeQualityQueryUseCase,
    private val traceUseCase: AdminBidNoticeSourceTraceQueryUseCase,
    private val auditUseCase: AdminBidNoticeAuditEventQueryUseCase,
) {
    @GetMapping("/quality-issues", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getQualityIssues(
        @PathVariable id: Long,
    ): ResponseEntity<CommonResponse<AdminBidNoticeQualityResponse>> {
        val result = qualityUseCase.getQualityIssues(AdminBidNoticeQualityQuery(id))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    @GetMapping("/source-traces", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getSourceTraces(
        @PathVariable id: Long,
        @Valid @ModelAttribute request: AdminBidNoticeSourceTraceRequest,
    ): ResponseEntity<CommonResponse<AdminBidNoticeSourceTracePageResponse>> {
        val result = traceUseCase.getSourceTraces(request.toQuery(id))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    @GetMapping("/audit-events", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getAuditEvents(
        @PathVariable id: Long,
        @Valid @ModelAttribute request: AdminBidNoticeAuditEventRequest,
    ): ResponseEntity<CommonResponse<AdminBidNoticeAuditEventPageResponse>> {
        val result = auditUseCase.getAuditEvents(request.toQuery(id))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

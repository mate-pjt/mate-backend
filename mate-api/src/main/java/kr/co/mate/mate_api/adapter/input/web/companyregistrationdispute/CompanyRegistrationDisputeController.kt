package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.request.CompanyRegistrationDisputeDecisionRequest
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.request.CompanyRegistrationDisputeListRequest
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response.CompanyRegistrationDisputeDecisionResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response.CompanyRegistrationDisputeDetailResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response.CompanyRegistrationDisputeListResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response.toResponse
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDetailUseCase
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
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

/** 회사 등록 분쟁 목록의 Admin HTTP 입력과 출력 변환만 담당한다. */
@RestController
@RequestMapping("/api/v1/admin/company-registration-disputes")
class CompanyRegistrationDisputeController(
    private val listUseCase: CompanyRegistrationDisputeListUseCase,
    private val detailUseCase: CompanyRegistrationDisputeDetailUseCase,
    private val decisionUseCase: CompanyRegistrationDisputeDecisionUseCase,
    private val actorResolver: AdminRequestActorResolver,
) {
    /** 현재 처리할 사건 또는 완료된 운영 판정 사건을 page로 반환한다. */
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getDisputes(
        @Valid @ModelAttribute request: CompanyRegistrationDisputeListRequest,
    ): ResponseEntity<CommonResponse<CompanyRegistrationDisputeListResponse>> =
        ResponseEntity.ok(CommonResponse.success(listUseCase.find(request.toQuery()).toResponse()))

    /** 한 사건의 회사, 인증, 연락, 정리, 판정 상세를 정해진 개수만 반환한다. */
    @GetMapping("/{caseId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getDispute(
        @PathVariable caseId: Long,
    ): ResponseEntity<CommonResponse<CompanyRegistrationDisputeDetailResponse>> =
        ResponseEntity.ok(CommonResponse.success(detailUseCase.get(caseId).toResponse()))

    /** 현재 관리자의 운영 판정을 저장하고 변경된 사건 상태를 반환한다. */
    @PostMapping("/{caseId}/decisions", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun decide(
        @PathVariable caseId: Long,
        @Valid @RequestBody request: CompanyRegistrationDisputeDecisionRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<CompanyRegistrationDisputeDecisionResponse>> {
        val actor = actorResolver.resolve(authentication)
        return ResponseEntity.ok(CommonResponse.success(decisionUseCase.decide(request.toCommand(caseId, actor)).toResponse()))
    }
}

package kr.co.mate.mate_api.adapter.input.web.industry

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryInclusionReconciliationRequest
import kr.co.mate.mate_api.adapter.input.web.industry.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryInclusionReconciliationResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.toResponse
import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 운영자가 기존 면허제한 요구조건의 업종 포함 관계 보강을 bounded batch로 실행하는 internal 경계다. */
@RestController
@RequestMapping("/internal/v1/industry-inclusion-reconciliations")
class IndustryInclusionReconciliationController(
    private val useCase: IndustryInclusionReconciliationUseCase,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun reconcile(
        @Valid @RequestBody request: IndustryInclusionReconciliationRequest,
    ): ResponseEntity<CommonResponse<IndustryInclusionReconciliationResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.reconcile(request.toCommand()).toResponse()))
}

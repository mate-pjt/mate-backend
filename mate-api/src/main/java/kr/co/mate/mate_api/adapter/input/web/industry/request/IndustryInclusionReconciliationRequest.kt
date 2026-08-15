package kr.co.mate.mate_api.adapter.input.web.industry.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 기존 면허제한 요구조건에 업종 포함 관계를 보강할 bounded cursor 요청이다. */
data class IndustryInclusionReconciliationRequest(
    @field:Positive
    val afterRequirementId: Long? = null,
    @field:NotNull
    @field:Min(1)
    @field:Max(500)
    val limit: Int? = 200,
)

fun IndustryInclusionReconciliationRequest.toCommand(): IndustryInclusionReconciliationCommand =
    IndustryInclusionReconciliationCommand(
        afterRequirementId = afterRequirementId,
        limit = limit ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "limit은 필수입니다."),
    )

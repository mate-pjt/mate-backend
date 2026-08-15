package kr.co.mate.mate_api.application.port.input.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryInclusionReconciliationResult

/** 기존 최신 면허제한 요구조건에 현재 업종 포함 관계를 bounded batch로 다시 적용한다. */
interface IndustryInclusionReconciliationUseCase {
    fun reconcile(command: IndustryInclusionReconciliationCommand): IndustryInclusionReconciliationResult
}

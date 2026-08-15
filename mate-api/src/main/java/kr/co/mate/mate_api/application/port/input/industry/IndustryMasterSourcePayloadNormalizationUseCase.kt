package kr.co.mate.mate_api.application.port.input.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult

/**
 * 업종 원문에서 준비된 업종 마스터와 허용 관계를 원자적으로 저장하는 진입점이다.
 */
interface IndustryMasterSourcePayloadNormalizationUseCase {
    fun normalize(command: IndustryMasterSourcePayloadNormalizationCommand): IndustryMasterUpsertResult
}

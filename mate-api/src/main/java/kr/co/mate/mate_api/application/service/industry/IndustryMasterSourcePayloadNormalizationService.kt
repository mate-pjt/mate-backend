package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterSourcePayloadNormalizationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 원문 수집 시각을 기준으로 기본 마스터만 저장한다. 관계 게시와 run 잠금은 수행하지 않는다. */
@Service
class IndustryMasterSourcePayloadNormalizationService(
    private val industryMasterWriter: IndustryMasterWriter,
) : IndustryMasterSourcePayloadNormalizationUseCase {
    @Transactional
    override fun normalize(command: IndustryMasterSourcePayloadNormalizationCommand): IndustryMasterUpsertResult =
        industryMasterWriter.saveSource(command).toUpsertResult()
}

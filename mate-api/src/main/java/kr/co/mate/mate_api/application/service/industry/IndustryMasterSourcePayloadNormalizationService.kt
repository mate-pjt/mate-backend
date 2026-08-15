package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterSourcePayloadNormalizationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionRelationPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 업종 마스터 저장과 기준 업종별 허용 관계 동기화를 한 transaction으로 조립한다.
 */
@Service
class IndustryMasterSourcePayloadNormalizationService(
    private val industryMasterWriter: IndustryMasterWriter,
    private val inclusionRelationPort: IndustryInclusionRelationPort,
    private val clock: Clock,
) : IndustryMasterSourcePayloadNormalizationUseCase {
    @Transactional
    override fun normalize(command: IndustryMasterSourcePayloadNormalizationCommand): IndustryMasterUpsertResult {
        if (command.sourcePayloadId <= 0) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "업종 source payload id가 올바르지 않습니다.")
        }

        val saved = industryMasterWriter.saveAll(command.items.map { it.industry })
        val savedCodes = saved.savedIndustryCodes.toSet()
        val relationCommands =
            command.items
                .filter { it.industry.code in savedCodes }
                .map { item ->
                    IndustryInclusionRelationSyncCommand(
                        sourceIndustryCode = item.industry.code,
                        relations =
                            item.inclusionRelations.map { relation ->
                                IndustryInclusionRelationSaveCommand(
                                    sequenceNo = relation.sequenceNo,
                                    includedIndustryCode = relation.includedIndustryCode,
                                    includedIndustryName = relation.includedIndustryName,
                                )
                            },
                    )
                }

        inclusionRelationPort.synchronize(
            sourcePayloadId = command.sourcePayloadId,
            commands = relationCommands,
            synchronizedAt = OffsetDateTime.now(clock),
        )
        return saved.toUpsertResult()
    }
}

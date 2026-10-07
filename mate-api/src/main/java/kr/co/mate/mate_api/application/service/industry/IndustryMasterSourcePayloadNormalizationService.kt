package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterSourcePayloadNormalizationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionRelationUpsertCommand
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
 * 업종 마스터와 실제 제한 코드별 허용 관측 저장을 한 transaction으로 조립한다.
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

        // 같은 원문 안의 쌍별 이름 충돌을 마스터 쓰기 전에 확인한다.
        val relationsBySource = mergeObservations(command)
        val allCodes = command.items.map { it.industry.code }.toSet() + relationsBySource.keys
        // 공통 잠금과 모든 대상 업종 잠금을 먼저 얻어 서로 다른 outer의 교차 순서에도 교착을 막는다.
        inclusionRelationPort.lockForNormalization(allCodes)
        val saved = industryMasterWriter.saveAll(command.items.map { it.industry }.sortedBy { it.code })
        val sourceCodes = saved.savedIndustryCodes.toSet() + relationsBySource.keys
        val relationCommands =
            sourceCodes.sorted().map { sourceCode ->
                IndustryInclusionRelationSyncCommand(
                    sourceIndustryCode = sourceCode,
                    relations =
                        relationsBySource[sourceCode].orEmpty().map { relation ->
                            IndustryInclusionRelationSaveCommand(
                                relation.sequenceNo,
                                relation.includedIndustryCode,
                                relation.includedIndustryName,
                            )
                        },
                )
            }

        // 새로 저장한 기본 업종을 포함해 실제 제한 마스터를 검증하고 관측과 marker를 함께 확정한다.
        inclusionRelationPort.synchronize(
            sourcePayloadId = command.sourcePayloadId,
            sourceFetchedAt = command.sourceFetchedAt,
            commands = relationCommands,
            synchronizedAt = OffsetDateTime.now(clock),
        )
        return saved.toUpsertResult()
    }

    /** 양끝 소속과 관계 값을 확인한 뒤 같은 쌍의 두 이름을 대조하고 최소 순번으로 합친다. */
    private fun mergeObservations(
        command: IndustryMasterSourcePayloadNormalizationCommand,
    ): Map<String, List<IndustryInclusionRelationUpsertCommand>> {
        val observations =
            command.items.flatMap { item ->
                item.inclusionRelations.onEach { relation ->
                    if (relation.sourceIndustryCode.isBlank() ||
                        relation.sourceIndustryName.isBlank() ||
                        relation.includedIndustryCode.isBlank() ||
                        relation.includedIndustryName.isBlank() ||
                        relation.sequenceNo <= 0 ||
                        relation.sourceIndustryCode == relation.includedIndustryCode ||
                        (item.industry.code != relation.sourceIndustryCode && item.industry.code != relation.includedIndustryCode)
                    ) {
                        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "업종 관계 관측 값이 유효하지 않습니다.")
                    }
                }
            }
        return observations
            .groupBy { it.sourceIndustryCode to it.includedIndustryCode }
            .values
            .map { samePair ->
                val first = samePair.first()
                if (samePair.any {
                        it.sourceIndustryName != first.sourceIndustryName ||
                            it.includedIndustryName != first.includedIndustryName
                    }
                ) {
                    throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "같은 원문의 제한·허용 쌍 이름이 충돌합니다.")
                }
                samePair.minBy { it.sequenceNo }
            }.groupBy { it.sourceIndustryCode }
    }
}

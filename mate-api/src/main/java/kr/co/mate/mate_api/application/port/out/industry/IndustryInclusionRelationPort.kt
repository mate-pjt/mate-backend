package kr.co.mate.mate_api.application.port.out.industry

import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryInclusionRelationSyncResult
import java.time.OffsetDateTime

/**
 * 기준 업종별 허용 관계 전체 집합을 persistence 계층과 동기화하는 output port다.
 */
interface IndustryInclusionRelationPort {
    fun synchronize(
        sourcePayloadId: Long,
        commands: List<IndustryInclusionRelationSyncCommand>,
        synchronizedAt: OffsetDateTime,
    ): IndustryInclusionRelationSyncResult
}

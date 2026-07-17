package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON을 파싱·필터링·매칭한 뒤 저장 직전까지 준비한 결과다.
 */
sealed interface BidNoticeParticipationRegionSourcePayloadPreparedResult : NaraSourcePayloadJobPreparedResult {
    /** item 단위 결과와 실패를 함께 저장할 수 있는 정상 envelope 처리 결과다. */
    data class Normalize(
        val command: BidNoticeParticipationRegionNormalizeCommand,
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
    ) : BidNoticeParticipationRegionSourcePayloadPreparedResult

    /** envelope 자체가 잘못되어 item 단위 처리가 불가능한 전체 실패 결과다. */
    data class BatchFailure(
        val itemCount: Int,
        val errorMessage: String,
        val processedAt: OffsetDateTime,
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
    ) : BidNoticeParticipationRegionSourcePayloadPreparedResult
}

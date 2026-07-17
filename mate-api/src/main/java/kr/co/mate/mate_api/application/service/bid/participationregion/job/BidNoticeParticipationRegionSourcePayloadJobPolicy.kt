package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 참가가능지역 원문 JSON 처리와 복구에 사용하는 실행 정책이다.
 */
@Component
class BidNoticeParticipationRegionSourcePayloadJobPolicy(
    properties: SourcePayloadProperties,
) : NaraSourcePayloadJobPolicy {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION
    override val processingTimeout: Duration = properties.processingTimeout
    override val retryDelay: Duration = properties.retryDelay
    override val maxProcessingAttempts: Int = properties.maxProcessingAttempts
    override val recoveryBatchSize: Int = properties.recoveryBatchSize
}

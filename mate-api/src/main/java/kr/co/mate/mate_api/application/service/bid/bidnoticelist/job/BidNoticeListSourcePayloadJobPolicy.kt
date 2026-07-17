package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Component
import java.time.Duration

/** 공고 목록 원문 처리와 복구에 기존 공통 실행 설정을 적용한다. */
@Component
class BidNoticeListSourcePayloadJobPolicy(
    properties: SourcePayloadProperties,
) : NaraSourcePayloadJobPolicy {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BID_NOTICE_LIST
    override val processingTimeout: Duration = properties.processingTimeout
    override val retryDelay: Duration = properties.retryDelay
    override val maxProcessingAttempts: Int = properties.maxProcessingAttempts
    override val recoveryBatchSize: Int = properties.recoveryBatchSize
}

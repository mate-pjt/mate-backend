package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Component
import java.time.Duration

/** 면허제한 원문 처리에 공통 timeout, 재시도, 복구 설정을 적용한다. */
@Component
class BidNoticeLicenseLimitSourcePayloadJobPolicy(
    properties: SourcePayloadProperties,
) : NaraSourcePayloadJobPolicy {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.LICENSE_LIMIT
    override val processingTimeout: Duration = properties.processingTimeout
    override val retryDelay: Duration = properties.retryDelay
    override val maxProcessingAttempts: Int = properties.maxProcessingAttempts
    override val recoveryBatchSize: Int = properties.recoveryBatchSize
}

package kr.co.mate.mate_api.application.service.industry.sourcepayload.job

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Component

/** 업종도 기존 공통 timeout·retry·recovery 설정을 그대로 따른다. */
@Component
class IndustrySourcePayloadJobPolicy(
    properties: SourcePayloadProperties,
) : NaraSourcePayloadJobPolicy {
    override val payloadType = NaraSourcePayloadType.INDUSTRY_MASTER
    override val processingTimeout = properties.processingTimeout
    override val retryDelay = properties.retryDelay
    override val maxProcessingAttempts = properties.maxProcessingAttempts
    override val recoveryBatchSize = properties.recoveryBatchSize
}

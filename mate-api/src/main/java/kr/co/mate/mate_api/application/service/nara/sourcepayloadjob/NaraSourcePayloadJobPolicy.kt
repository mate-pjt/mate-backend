package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.Duration

/**
 * 원문 처리 종류마다 다르게 적용할 timeout, 재시도, 복구 조회 정책이다.
 */
interface NaraSourcePayloadJobPolicy {
    val payloadType: NaraSourcePayloadType
    val processingTimeout: Duration
    val retryDelay: Duration
    val maxProcessingAttempts: Int
    val recoveryBatchSize: Int
}

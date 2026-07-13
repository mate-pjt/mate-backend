package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/**
 * 최대 처리 횟수를 모두 사용한 복구 후보를 최종 실패로 정리할 때 사용하는 값이다.
 */
data class NaraSourcePayloadJobExhaustedFailureCommand(
    val payloadType: NaraSourcePayloadType,
    val now: OffsetDateTime,
    val staleStartedBefore: OffsetDateTime,
    val maxProcessingAttempts: Int,
    val errorMessage: String,
)

package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/**
 * 처리 신호가 유실됐거나 오래 멈춘 Job을 복구 대상으로 조회할 때 사용하는 조건이다.
 */
data class NaraSourcePayloadJobRecoveryCandidateQuery(
    val payloadType: NaraSourcePayloadType,
    val now: OffsetDateTime,
    val staleStartedBefore: OffsetDateTime,
    val maxProcessingAttempts: Int,
    val limit: Int,
)

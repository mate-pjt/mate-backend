package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType

/** 최대 처리 시도를 소진해 잠긴 Job의 최종 실패 처리 snapshot이다. */
data class NaraSourcePayloadJobExhaustedCandidateResult(
    val jobId: Long,
    val payloadType: NaraSourcePayloadType,
    val requestKey: String,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
)

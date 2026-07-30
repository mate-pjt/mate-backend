package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** 잠긴 Job을 최종 실패로 바꾸기 직전에 종류별 handler에 전달하는 값이다. */
data class NaraSourcePayloadJobTerminalFailureContext(
    val jobId: Long,
    val payloadType: NaraSourcePayloadType,
    val requestKey: String,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

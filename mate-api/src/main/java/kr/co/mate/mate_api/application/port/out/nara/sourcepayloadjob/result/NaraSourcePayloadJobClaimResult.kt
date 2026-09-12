package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime
import java.util.UUID

/**
 * worker가 DB에서 선점한 나라장터 원문 처리 Job의 작업권 snapshot이다.
 *
 * processingToken은 결과를 저장할 때 작업권이 아직 유효한지 확인하는 fencing 값이다.
 */
data class NaraSourcePayloadJobClaimResult(
    val jobId: Long,
    val payloadType: NaraSourcePayloadType,
    val requestKey: String,
    val processingToken: UUID,
    val status: NaraSourcePayloadJobStatus,
    val processingAttemptCount: Int,
    val processingStartedAt: OffsetDateTime,
    val itemCount: Int,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
    val pageNo: Int?,
    val businessType: BidType? = null,
    // 서버가 실제 bound run에서 발급한다. null 자체는 legacy 판정 근거가 아니며 저장할 때 persisted 연결과 다시 대조한다.
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

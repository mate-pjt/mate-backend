package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

/** Airflow가 나라장터 단건 호출의 최종 기술 실패를 보고할 때 사용하는 값이다. */
data class BidNoticeBaseAmountCollectionFailureReportCommand(
    val requestKey: String,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val nextCheckAt: OffsetDateTime?,
    val manualCollectionRequestId: Long?,
    val manualProcessingToken: UUID?,
    val errorCode: String,
    val errorMessage: String,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.OffsetDateTime

/** 자동 재확인 대상을 확정하고 Run snapshot을 생성한다. */
fun interface BidNoticeBaseAmountRecheckRunCreateUseCase {
    /** 대상 선택과 Run snapshot 생성을 원자적으로 수행한다. */
    fun create(command: BidNoticeBaseAmountRecheckRunCreateCommand): BidNoticeBaseAmountRecheckRunCreateResult
}

/** 자동 재확인 Run을 생성할 정규화 전 입력 조건이다. */
data class BidNoticeBaseAmountRecheckRunCreateCommand(
    val collectionRunKey: String,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    val limit: Int,
)

/** 신규·중복·대상 없음 결과와 확정 snapshot을 표현한다. */
data class BidNoticeBaseAmountRecheckRunCreateResult(
    val collectionRunId: Long?,
    val collectionRunKey: String,
    val runStatus: NaraCollectionRunStatus?,
    val operationStatus: NaraCollectionRunOperationStatus?,
    val targets: List<BidNoticeBaseAmountRecheckRunTarget>,
    val duplicate: Boolean,
)

/** 나라장터 단건 호출에 사용할 immutable Run 대상이다. */
data class BidNoticeBaseAmountRecheckRunTarget(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val nextCheckAt: OffsetDateTime,
    val requestKey: String,
)

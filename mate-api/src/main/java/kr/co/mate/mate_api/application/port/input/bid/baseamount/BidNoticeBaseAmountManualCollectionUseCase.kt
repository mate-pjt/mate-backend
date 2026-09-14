package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

/** 운영자의 기초금액/A 일회성 수집 요청을 생성하는 application 진입점이다. */
fun interface BidNoticeBaseAmountManualCollectionCreateUseCase {
    /**
     * 허용된 실행 환경에서만 수동 수집 요청을 만들거나 기존 멱등 요청을 반환한다.
     * @param command 수집 대상과 운영자·멱등 요청 식별자
     * @return 새 요청 또는 동일 요청의 기존 실행 정보
     * @throws kr.co.mate.mate_api.global.exception.MateException 비활성 환경이면 RT001로 거절하며 DB·감사·이벤트를 변경하지 않는다
     */
    fun create(command: BidNoticeBaseAmountManualCollectionCreateCommand): BidNoticeBaseAmountManualCollectionCreateResult
}

data class BidNoticeBaseAmountManualCollectionCreateCommand(
    val idempotencyKey: String,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val requestedByPrincipal: String,
    val requestedByOperatorId: Long?,
)

data class BidNoticeBaseAmountManualCollectionCreateResult(
    val requestId: Long,
    val manualExecutionId: UUID,
    val status: BidNoticeBaseAmountManualCollectionStatus,
    val collectionRunId: Long,
    val duplicate: Boolean,
)

/** 5분 안전망이 아직 처리권을 얻지 않은 수동 요청을 제한적으로 조회하는 진입점이다. */
fun interface BidNoticeBaseAmountManualCollectionPendingUseCase {
    fun findPending(query: BidNoticeBaseAmountManualCollectionPendingQuery): BidNoticeBaseAmountManualCollectionPendingResult
}

data class BidNoticeBaseAmountManualCollectionPendingQuery(
    val limit: Int,
)

data class BidNoticeBaseAmountManualCollectionPendingResult(
    val requests: List<BidNoticeBaseAmountManualCollectionPendingItem>,
)

data class BidNoticeBaseAmountManualCollectionPendingItem(
    val requestId: Long,
    val createdAt: OffsetDateTime,
)

/** Airflow가 나라장터 호출 전에 수동 요청의 단일 처리권을 획득하는 진입점이다. */
fun interface BidNoticeBaseAmountManualCollectionClaimUseCase {
    fun claim(command: BidNoticeBaseAmountManualCollectionClaimCommand): BidNoticeBaseAmountManualCollectionClaimResult
}

data class BidNoticeBaseAmountManualCollectionClaimCommand(
    val requestId: Long,
)

data class BidNoticeBaseAmountManualCollectionClaimResult(
    val requestId: Long,
    val claimed: Boolean,
    val collectionRunId: Long?,
    val bidNoticeId: Long?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val targetType: BidNoticeBaseAmountCollectionTargetType?,
    val businessType: BidType?,
    val requestKey: String?,
    val processingToken: UUID?,
)

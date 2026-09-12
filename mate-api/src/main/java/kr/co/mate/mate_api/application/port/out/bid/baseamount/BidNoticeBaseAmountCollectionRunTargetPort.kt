package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetsInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraInitialTargetSelectionOrigin
import java.time.OffsetDateTime

/** 자동 재확인 Run의 immutable 대상 snapshot 조회와 저장을 담당한다. */
interface BidNoticeBaseAmountCollectionRunTargetPort {
    /** 정규화 collectionRunKey의 기존 Run과 저장된 snapshot을 조회한다. */
    fun findRunByKey(collectionRunKey: String): BidNoticeBaseAmountCollectionRunRecord?

    /** 한 Run의 확정 대상을 교체 없이 일괄 저장한다. */
    fun insertTargets(command: BidNoticeBaseAmountCollectionRunTargetsInsertCommand)

    /** 자동 단건 결과를 연결하기 전에 canonical requestKey의 snapshot 행을 잠근다. */
    fun findTargetForUpdate(requestKey: String): BidNoticeBaseAmountCollectionRunOutcomeTargetRecord?

    /** 잠근 snapshot에 도착한 자동 원문을 단 한 번 연결한다. */
    fun linkSourcePayload(
        requestKey: String,
        sourcePayloadId: Long,
        updatedAt: OffsetDateTime,
    ): Boolean

    /** 잠근 snapshot에 나라장터 최종 호출 실패 event를 단 한 번 연결한다. */
    fun linkExternalFailureEvent(
        requestKey: String,
        externalFailureEventId: Long,
        updatedAt: OffsetDateTime,
    ): Boolean

    /** snapshot이 있는 자동 Run이면 대상 결과 도착 집계를 반환한다. */
    fun findOutcomeSummary(collectionRunId: Long): BidNoticeBaseAmountCollectionRunOutcomeSummary?

    /** 완료 처리용으로 Run의 snapshot 행을 순서대로 잠근 뒤 결과 도착 집계를 반환한다. */
    fun lockAndFindOutcomeSummary(collectionRunId: Long): BidNoticeBaseAmountCollectionRunOutcomeSummary?
}

/** 기존 자동 재확인 Run 계약과 immutable snapshot을 함께 반환하는 저장 결과다. */
data class BidNoticeBaseAmountCollectionRunRecord(
    val collectionRunId: Long,
    val collectionRunKey: String,
    val collectionMode: NaraCollectionMode,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    val runStatus: NaraCollectionRunStatus,
    val operationStatus: NaraCollectionRunOperationStatus?,
    val operationCount: Int,
    val targets: List<BidNoticeBaseAmountCollectionRunTargetRecord>,
)

/** DB에 저장된 자동 재확인 Run 대상 snapshot이다. */
data class BidNoticeBaseAmountCollectionRunTargetRecord(
    val id: Long,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val selectedNextCheckAt: OffsetDateTime,
    val requestKey: String,
)

/** 결과 연결 transaction에서 잠근 자동 재확인 snapshot 식별자와 현재 outcome이다. */
data class BidNoticeBaseAmountCollectionRunOutcomeTargetRecord(
    val id: Long,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val selectedNextCheckAt: OffsetDateTime?,
    val requestKey: String,
    val sourcePayloadId: Long?,
    val externalFailureEventId: Long?,
    val selectionOrigin: NaraInitialTargetSelectionOrigin = NaraInitialTargetSelectionOrigin.RECHECK,
)

/** 자동 재확인 Run snapshot의 상호 배타적인 결과 도착 집계다. */
data class BidNoticeBaseAmountCollectionRunOutcomeSummary(
    val selectedTargetCount: Long,
    val sourcePayloadReceivedTargetCount: Long,
    val externalCallFailedTargetCount: Long,
    /** BASE와 A 두 실제 초기 marker가 모두 정상 0건일 때만 true다. 미선택을 대체하지 않는다. */
    val initialEmptySelection: Boolean = false,
) {
    val missingTargetCount: Long
        get() = selectedTargetCount - sourcePayloadReceivedTargetCount - externalCallFailedTargetCount
}

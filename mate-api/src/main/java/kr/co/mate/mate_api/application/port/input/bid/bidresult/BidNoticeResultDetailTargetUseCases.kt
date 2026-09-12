package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultExternalFailureType
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

interface BidNoticeResultDetailTargetSnapshotUseCase {
    /**
     * 실제 SUMMARY 종료를 검산하고 DETAIL discovery를 같은 transaction에 고정한다.
     * @param collectionRunId 대상 run이다.
     * @param rangeOwnership bound는 원래 owner를 전달하며 unbound만 생략한다.
     * @return 실제 DETAIL 선택 수와 중복 여부이며 초기 0건도 marker로 구분한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 처리권·선행 결과·연결 손상은 전체 rollback한다.
     */
    fun create(
        collectionRunId: Long,
        rangeOwnership: NaraRangeWriteOwnership? = null,
    ): BidNoticeResultDetailTargetSnapshotResult
}

data class BidNoticeResultDetailTargetSnapshotResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val selectedTargetCount: Int,
    val duplicate: Boolean,
)

fun interface BidNoticeResultUnresolvedTargetQueryUseCase {
    fun find(
        collectionRunId: Long,
        afterTargetId: Long?,
        limit: Int,
    ): BidNoticeResultUnresolvedTargetsResult
}

data class BidNoticeResultUnresolvedTargetsResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val targets: List<BidNoticeResultUnresolvedTarget>,
    val nextAfterTargetId: Long?,
    val hasNext: Boolean,
)

data class BidNoticeResultUnresolvedTarget(
    val targetId: Long,
    val targetBinding: BidNoticeResultTargetBinding,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val bidResultId: Long?,
    val bidClassificationNo: String?,
    val rebidNo: String?,
    val directRequestKey: String,
)

/** 개찰·낙찰 원천의 특정 대상/페이지 최종 호출 실패를 기존 대상 장부에 기록한다. */
fun interface BidNoticeResultTargetFailureReportUseCase {
    /**
     * 현재 처리권과 고정 대상을 검산하고 실패를 해당 대상에만 반영한다.
     * @param command 선택된 대상·페이지와 안전한 실패 정보다. bound 실행은 원래 rangeOwnership가 필수다.
     * @return 같은 실패 재전달은 기존 결과와 duplicate=true를 반환한다. 정상 빈응답을 의미하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 처리권·대상·요청 내용 오류는 전체 rollback한다.
     */
    fun report(command: BidNoticeResultTargetFailureReportCommand): BidNoticeResultTargetFailureReportResult
}

data class BidNoticeResultTargetFailureReportCommand(
    val targetId: Long,
    val collectionRunId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val directRequestKey: String,
    val failedPageNo: Int,
    val errorType: BidNoticeResultExternalFailureType,
    val errorCode: String,
    val retryable: Boolean,
    val failedAt: OffsetDateTime,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

data class BidNoticeResultTargetFailureReportResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val targetId: Long,
    val outcome: String,
    val failureEventId: Long,
    val duplicate: Boolean,
)

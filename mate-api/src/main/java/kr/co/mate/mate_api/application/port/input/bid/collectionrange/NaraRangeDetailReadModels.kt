package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus

/** 실제 실행에 등록된 단계의 현재 상태이며 전체 원천 조회가 끝났다는 증명은 아니다. */
data class NaraRangeOperationState(
    val operation: NaraCollectionRunOperation,
    val status: NaraCollectionRunOperationStatus,
)

/** 이미 발급된 세 identity와 마지막 공고 ID를 사용하는 읽기 입력이다. null cursor는 첫 페이지다. */
data class NaraRangeNoticesQuery(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
    val afterBidNoticeId: Long? = null,
    val limit: Int = 1000,
)

/** 목록 실행에서 실제 저장한 공고 identity다. 상세 원천 호출에 필요한 공개 공고 키만 포함한다. */
data class NaraRangeNotice(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
)

/** 마지막 페이지는 nextAfterBidNoticeId가 null이며 빈 notices도 정상적인 완료 목록일 수 있다. */
data class NaraRangeNoticesResult(
    val runId: Long,
    val notices: List<NaraRangeNotice>,
    val nextAfterBidNoticeId: Long?,
    val hasNext: Boolean,
)

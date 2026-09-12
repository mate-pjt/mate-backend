package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesResult

/** 기존 공고 ID는 숫자로 유지하며 다음 cursor는 마지막 페이지에서 null이다. */
data class NaraRangeNoticesResponse(
    val runId: Long,
    val notices: List<NaraRangeNoticeResponse>,
    val nextAfterBidNoticeId: Long?,
    val hasNext: Boolean,
)

/** 원천의 공개 공고 식별자만 제공하며 내부 API 인증값·원문은 포함하지 않는다. */
data class NaraRangeNoticeResponse(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: String,
)

/** 실제 DB 단계 상태이며 원천 조회를 재개해도 된다는 허가가 아니다. */
data class NaraRangeOperationStateResponse(
    val operation: String,
    val status: String,
)

/**
 * 실행 membership 페이지를 HTTP 전용 모델로 변환한다.
 * @receiver 연결 검산을 마친 실제 공고 페이지다.
 * @return 마지막 cursor의 null과 실제 빈 목록을 그대로 보존한다.
 */
fun NaraRangeNoticesResult.toResponse(): NaraRangeNoticesResponse =
    NaraRangeNoticesResponse(
        runId,
        notices.map { NaraRangeNoticeResponse(it.bidNoticeId, it.bidNtceNo, it.bidNtceOrd, it.businessType.name) },
        nextAfterBidNoticeId,
        hasNext,
    )

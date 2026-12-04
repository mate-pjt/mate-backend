package kr.co.mate.mate_api.application.port.input.bid.correctionround

import kr.co.mate.mate_api.global.exception.MateException
import java.time.LocalDateTime

/** 공고 상세에서 같은 원본 공고번호로 저장된 공개 정정 차수 목록을 제공한다. */
fun interface BidNoticeCorrectionRoundQueryUseCase {
    /**
     * 기준 공고와 원본 공고번호(bidNtceNo)가 같은 차수 중 사용자에게 공개되고 삭제되지 않은 차수를 모두 반환한다.
     *
     * 기준 공고 자신도 목록에 포함하므로 차수가 하나뿐인 공고는 한 건짜리 목록을 받는다.
     * 차수는 최신 차수가 먼저 오며, 모든 차수 번호가 숫자일 때만 숫자 크기로, 아니면 문자열로 비교한다.
     * 기준 공고가 없거나 삭제·미공개면 공고 상세와 같은 공고 없음 오류로 처리해 빈 목록과 구분한다.
     *
     * @param query 사용자가 열어 본 공고의 서버 내부 ID
     * @return 최신 차수부터 정렬한 공개 차수 목록. 기준 공고가 공개 상태이면 비어 있지 않다
     * @throws MateException 공고 ID가 양수가 아니거나, 기준 공고가 없거나 삭제·미공개 상태인 경우
     */
    fun get(query: BidNoticeCorrectionRoundQuery): BidNoticeCorrectionRoundResult
}

/** 정정 차수 목록을 조회할 기준 공고 ID를 담는다. */
data class BidNoticeCorrectionRoundQuery(
    val bidNoticeId: Long,
)

/** 같은 원본 공고번호의 공개 차수를 최신 차수부터 담은 목록이다. */
data class BidNoticeCorrectionRoundResult(
    val items: List<Item>,
) {
    /**
     * 차수 하나의 상세 이동 ID와 타임라인 표시 값이다.
     *
     * 시각은 서비스 시간대 기준이며 나라장터가 값을 주지 않았으면 null이다.
     * current는 사용자가 지금 열어 본 차수인지 뜻한다.
     */
    data class Item(
        val bidNoticeId: Long,
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val noticeChangedAt: LocalDateTime?,
        val changeReason: String?,
        val noticePublishedAt: LocalDateTime?,
        val current: Boolean,
    )
}

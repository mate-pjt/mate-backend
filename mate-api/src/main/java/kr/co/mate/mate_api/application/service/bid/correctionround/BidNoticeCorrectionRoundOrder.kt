package kr.co.mate.mate_api.application.service.bid.correctionround

import kr.co.mate.mate_api.application.port.out.bid.correctionround.BidNoticeCorrectionRoundReadModel

/** 공개 차수 행을 최신 차수가 먼저 오도록 정렬한다. */
internal object BidNoticeCorrectionRoundOrder {
    /**
     * 차수 번호(bidNtceOrd)를 내림차순으로 정렬한다.
     *
     * 나라장터 차수는 "000", "001"처럼 앞자리 0을 둔 숫자 문자열이다. 목록의 모든 차수가 숫자로만 되어 있으면
     * 자릿수가 달라도 바르게 비교되도록 숫자 크기로 비교하고, 숫자가 아닌 차수가 하나라도 있으면 문자열로 비교한다.
     * 같은 순위면 내부 공고 ID가 큰 행을 먼저 두어 결과 순서가 매번 같게 한다.
     *
     * @param rounds 같은 원본 공고번호의 공개 차수 행
     * @return 최신 차수부터 정렬한 새 목록
     */
    fun newestFirst(rounds: List<BidNoticeCorrectionRoundReadModel>): List<BidNoticeCorrectionRoundReadModel> {
        val byOrd =
            if (rounds.all { it.bidNtceOrd.isAsciiDigits() }) {
                compareByDescending<BidNoticeCorrectionRoundReadModel> { it.bidNtceOrd.toBigInteger() }
            } else {
                compareByDescending { it.bidNtceOrd }
            }
        return rounds.sortedWith(byOrd.thenByDescending { it.bidNoticeId })
    }

    private fun String.isAsciiDigits(): Boolean = isNotEmpty() && all { it in '0'..'9' }
}

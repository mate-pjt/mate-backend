package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType

/** 최초 수집 키는 동일 실행·공고·phase에 고정하며 due 시각을 합성하지 않는다. */
object NaraRangeInitialRequestKey {
    /**
     * 초기 BASE/A 대상 하나와 원문 하나를 연결하는 고정 요청 키를 만든다.
     * @param runId 최초 선택이 속한 양수 실행 ID다.
     * @param noticeId 그 실행에 포함된 양수 공고 ID다.
     * @param type 기초금액 또는 A값 선택이다.
     * @return 같은 실행·공고·유형에는 항상 같은 키를 반환한다.
     * @throws IllegalArgumentException 실행 또는 공고 ID가 양수가 아니면 거절한다.
     */
    fun baseAmount(
        runId: Long,
        noticeId: Long,
        type: BidNoticeBaseAmountCollectionTargetType,
    ): String = create(runId, noticeId, type.name)

    /**
     * 최초 개찰 요약 대상의 고정 키를 만든다. 페이지별 키는 기존 개찰 수집 규칙에서 파생한다.
     * @param runId 최초 요약 선택이 속한 양수 실행 ID다.
     * @param noticeId 그 실행에 포함된 양수 공고 ID다.
     * @return 같은 실행과 공고의 요약 대상은 같은 키를 반환한다.
     * @throws IllegalArgumentException 실행 또는 공고 ID가 양수가 아니면 거절한다.
     */
    fun summary(
        runId: Long,
        noticeId: Long,
    ): String = create(runId, noticeId, "BID_RESULT_SUMMARY")

    private fun create(
        runId: Long,
        noticeId: Long,
        phase: String,
    ): String {
        require(runId > 0 && noticeId > 0)
        return "range-initial:$runId:$phase:$noticeId"
    }
}

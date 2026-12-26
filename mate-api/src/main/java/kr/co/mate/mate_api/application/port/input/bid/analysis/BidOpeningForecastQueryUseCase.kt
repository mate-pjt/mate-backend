package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 끝난 개찰에 AI 투찰가를 넣어 본 결과를 조회한다. */
fun interface BidOpeningForecastQueryUseCase {
    /**
     * @param opening 공고와 그 공고의 개찰 결과 회차
     * @return 실제 업체에 한 곳을 더 넣은 결과. 예측이 없던 공고거나, 아직 넣어 보지 않았거나, 이 공고의 회차가 아니면 null
     * @throws kr.co.mate.mate_api.global.exception.MateException ID가 양수가 아니면 입력 오류, 공개된 공고가 아니면 조회 대상 없음
     */
    fun getForecastOutcome(opening: BidOpeningQuery): BidAmountOutcomeResult?
}

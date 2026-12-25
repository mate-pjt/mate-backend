package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 끝난 개찰에 AI 투찰가를 넣어 보고 결과를 남긴다. */
fun interface BidForecastScoringUseCase {
    /**
     * 넣어 볼 차례인 개찰을 한 묶음 처리한다. 한 회차가 실패해도 나머지는 계속한다.
     *
     * @return 결과를 저장한 회차 수
     */
    fun scoreDue(): Int
}

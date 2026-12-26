package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 끝난 개찰을 조금씩 계산해 모아 둔다. */
fun interface BidOpeningAnalysisRefreshUseCase {
    /**
     * 계산할 차례인 개찰 한 묶음을 최근 개찰부터 계산해 저장한다.
     *
     * 새로 끝난 개찰과, 계산한 뒤 나라장터 자료가 바뀐 개찰이 대상이다. 값이 모자라 계산하지 못한 개찰도 그 값이 들어오면 다시
     * 고른다. 같은 개찰을 다시 계산하면 이전 결과를 덮어쓴다. 한 개찰이 실패해도 나머지는 계속하며, 실패한 개찰은 다음에 다시 고른다.
     *
     * 평소에는 방금 결과가 바뀐 개찰만 확인한다. 결과는 그대로이고 공고나 기초금액만 바뀐 개찰은 하루에 한 번 새벽에 모두 확인할 때
     * 고른다.
     *
     * @return 이번에 저장한 개찰 수. 계산할 개찰이 없으면 0이다.
     */
    fun refreshDue(): Int
}

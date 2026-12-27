package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 끝난 개찰을 오늘 모두 계산했는지 알려 준다. */
fun interface BidOpeningAnalysisProgressUseCase {
    /**
     * 지난 개찰을 배우는 일처럼 모든 개찰의 계산 결과가 있어야 하는 작업이 기다릴 때 쓴다.
     *
     * 하루는 새벽 4시에 바뀌고, 그때부터 나눠서 모두 확인할 때까지 몇 시간은 false다. 서버를 다시 켜면 확인한 곳부터 이어서 하는데,
     * 한 시간 넘게 꺼져 있었으면 그동안 바뀐 개찰을 확인할 때까지 false다. 계산에 실패해 다시 할 개찰이 500건 이상이면 false고, 그보다
     * 적으면 기다리지 않는다.
     *
     * @return 오늘 모든 개찰을 확인해 계산을 마쳤으면 true
     */
    fun isAllCheckedToday(): Boolean
}

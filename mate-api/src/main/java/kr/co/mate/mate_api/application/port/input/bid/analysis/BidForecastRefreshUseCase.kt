package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 지난 개찰을 배워 1순위 확률이 높은 사정률을 예측한다. */
fun interface BidForecastRefreshUseCase {
    /**
     * 하루가 지났으면 지난 개찰을 열린 순서대로 다시 배운다. 배우다가 예측이 없는 개찰을 만나면 그 개찰 전까지의 자료만으로 채운다.
     *
     * @return 채운 예측 수. 아직 다시 배울 때가 아니면 0이다.
     */
    fun refresh(): Int
}

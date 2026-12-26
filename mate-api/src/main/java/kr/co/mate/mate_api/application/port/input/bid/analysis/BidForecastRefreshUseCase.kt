package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 지난 개찰을 배워 공고마다 AI 투찰가를 만든다. */
fun interface BidForecastRefreshUseCase {
    /**
     * 하루에 한 번 새벽 4시가 지나 지난 개찰을 모두 계산하고 나면 다시 배우고, 투찰이 끝나지 않은 공고의 AI 투찰가를 만든다.
     *
     * 배우다가 예측 없이 지나간 개찰을 만나면 그 개찰 전까지의 자료만으로 예측을 채운다. 이미 투찰이 끝난 공고의 예측은 고치지 않는다.
     *
     * @return 만든 예측 수
     */
    fun refresh(): BidForecastRefreshResult
}

data class BidForecastRefreshResult(
    /** 끝난 개찰에 채운 예측 */
    val backtestCount: Int,
    /** 투찰이 끝나지 않은 공고에 만든 예측 */
    val forecastCount: Int,
)

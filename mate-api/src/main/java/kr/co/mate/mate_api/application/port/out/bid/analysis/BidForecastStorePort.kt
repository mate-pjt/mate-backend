package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand

/** 공고마다 만든 예측을 저장한다. */
fun interface BidForecastStorePort {
    /**
     * 예측을 저장한다. 투찰이 끝나기 전에 만든 예측은 전에 만든 것을 덮어쓰고, 끝난 뒤에 채우는 예측은 이미 있으면 그대로 둔다.
     *
     * @param commands 저장할 예측. 비어 있으면 아무것도 하지 않는다.
     */
    fun saveAll(commands: List<BidForecastSaveCommand>)
}

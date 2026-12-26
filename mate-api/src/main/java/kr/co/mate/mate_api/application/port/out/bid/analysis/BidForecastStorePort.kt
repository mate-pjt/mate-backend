package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand

/** 공고마다 만든 예측을 저장한다. */
fun interface BidForecastStorePort {
    /**
     * 예측을 저장한다. 투찰할 수 있는 공고의 예측은 전에 만든 것을 덮어쓰고, 끝난 뒤에 채우는 예측은 이미 있으면 그대로 둔다.
     *
     * @param commands 저장할 예측. 비어 있으면 아무것도 하지 않는다.
     * @return 저장한 예측 수. 저장하는 순간에 이미 투찰이 끝났거나 취소된 공고는 저장하지 않는다.
     */
    fun saveAll(commands: List<BidForecastSaveCommand>): Int
}

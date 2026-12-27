package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueForecastOutcomeReadModel
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 끝난 개찰을 차례에서 빼고 채점할 개찰을 찾는 것까지만 짧은 트랜잭션으로 묶는다. 오래 걸리는 채점 계산은 그 밖에서 한다. */
@Service
class BidForecastScoringTargetFinder(
    private val outcomes: BidForecastOutcomeStorePort,
) {
    @Transactional
    fun findDue(limit: Int): List<DueForecastOutcomeReadModel> = outcomes.findDue(limit)
}

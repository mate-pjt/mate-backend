package kr.co.mate.mate_api.domain.bidanalysis

/** 여러 번의 투찰에서 1순위가 될 만한 횟수를 참여 업체 평균과 견준 값이다. */
data class FirstPlaceExpectation(
    /** 투찰마다의 1순위 확률을 더한 값 */
    val expectedCount: Double,
    /** 참여 업체가 1순위를 똑같이 나눠 가진다고 볼 때의 값. 투찰마다 1 ÷ 업체 수를 더한다. */
    val averageCount: Double,
) {
    /** 평균의 몇 배로 유리했는지 */
    val averageMultiple: Double = expectedCount / averageCount

    /** 기대값을 셈할 투찰 하나다. */
    data class Bid(
        val outcome: BidAmountOutcome,
        /** 이 투찰을 포함해 개찰에서 가격으로 겨룬 업체 수 */
        val companyCount: Int,
    )

    companion object {
        /**
         * 투찰을 모두 더한다.
         *
         * @param bids 투찰마다의 1순위 조합 수와 그 개찰의 업체 수. 한 건 이상이어야 한다.
         */
        fun of(bids: Collection<Bid>): FirstPlaceExpectation {
            require(bids.isNotEmpty()) { "투찰이 한 건 이상 있어야 합니다." }
            return FirstPlaceExpectation(
                expectedCount =
                    bids.sumOf { (outcome) ->
                        outcome.combinationCount.toDouble() / ReservePriceDraw.COMBINATION_COUNT / outcome.sameAmountCompanyCount
                    },
                averageCount = bids.sumOf { 1.0 / it.companyCount },
            )
        }
    }
}

package kr.co.mate.mate_api.domain.bidanalysis

import kotlin.math.abs
import kotlin.math.sqrt

/** 여러 개찰의 예정가격이 추첨 확률대로 나왔는지 본 결과다. */
enum class PlannedPriceTendency {
    /** 추첨만으로도 흔히 나오는 만큼만 치우쳤다. */
    AS_EXPECTED,

    /** 추첨만으로는 백 번에 한 번 나올까 말까 할 만큼 높거나 낮은 쪽으로 치우쳤다. */
    UNUSUAL,

    /** 개찰이 적어서 판단하지 않는다. */
    TOO_FEW,

    ;

    companion object {
        private const val MINIMUM_OPENINGS = 20

        /** 표준정규분포에서 백 번에 한 번만 이보다 멀리 벗어난다. */
        private const val UNUSUAL_DISTANCE = 2.576

        /** 0부터 1까지 고르게 나오는 값의 분산은 1/12이다. */
        private const val UNIFORM_VARIANCE_DIVISOR = 12.0

        /**
         * 예정가격이 한쪽으로 치우쳤는지 본다.
         *
         * 예정가격이 분포에서 놓인 자리(0~1)는 추첨이 확률대로라면 고르게 나온다. 그래서 평균이 한가운데인 0.5에서 얼마나 벗어났는지를
         * 개찰 수에 맞춰 견준다.
         *
         * @param positions 개찰마다 [PlannedPriceDistribution.probabilityAtMost]로 구한 자리
         */
        fun of(positions: List<Double>): PlannedPriceTendency {
            if (positions.size < MINIMUM_OPENINGS) return TOO_FEW
            val distance = abs(positions.average() - 0.5) * sqrt(UNIFORM_VARIANCE_DIVISOR * positions.size)
            return if (distance > UNUSUAL_DISTANCE) UNUSUAL else AS_EXPECTED
        }
    }
}

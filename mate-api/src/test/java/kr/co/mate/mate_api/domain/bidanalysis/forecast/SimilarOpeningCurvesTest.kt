package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastSample.CASE
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import kotlin.math.ln

class SimilarOpeningCurvesTest {
    private val threeCompanies = CompanyCountPrediction(mean = ln(4.0), deviation = 0.01)

    @Test
    fun `조건을 많이 맞춘 개찰의 평균에 덜 맞춘 개찰의 평균을 조금 섞는다`() {
        val curves = SimilarOpeningCurves()
        repeat(10) { curves.add(CASE, doubleArrayOf(99.0, 99.0, 99.0)) }
        repeat(10) { curves.add(CASE.copy(lowerLimitRate = 80.495), doubleArrayOf(101.0, 101.0, 101.0)) }

        val curve = requireNotNull(curves.average(CASE, threeCompanies))

        // 예비가격 범위만 같으면 0.5, 하한율까지 같으면 (10 + 15 × 0.5) / 25 = 0.7, 결정 방법까지 같으면 (10 + 15 × 0.7) / 25다.
        assertThat(curve.companyShares[20]).isCloseTo(0.82, within(1e-9))
        assertThat(curve.companyShares[40]).isCloseTo(0.18, within(1e-9))
        assertThat(curve.averageProbability).isCloseTo(0.25, within(1e-9))
        assertThat(curve.firstPlaceChances).hasSize(120)
        assertThat(curves.similarOpeningCount(CASE)).isEqualTo(10)
        assertThat(curves.similarOpeningCount(CASE.copy(successfulBidMethod = "소액수의견적"))).isEqualTo(10)
        assertThat(curves.similarOpeningCount(CASE.copy(lowerLimitRate = 90.0))).isZero()
    }

    @Test
    fun `참여 수가 맞는 개찰이 모자라면 가장 가까운 참여 수의 평균을 쓴다`() {
        val curves = SimilarOpeningCurves()
        repeat(10) { curves.add(CASE, DoubleArray(50) { 99.0 }) }
        repeat(9) { curves.add(CASE.copy(lowerLimitRate = 80.495), doubleArrayOf(101.0, 101.0, 101.0)) }

        assertThat(requireNotNull(curves.average(CASE, threeCompanies)).companyShares[20]).isCloseTo(1.0, within(1e-9))
        assertThat(curves.average(CASE.copy(reservePriceRange = 2), threeCompanies)).isNull()
    }

    @Test
    fun `개찰이 모자라면 평균을 내지 않고 복사본은 뒤에 더한 개찰을 모른다`() {
        val curves = SimilarOpeningCurves()
        repeat(9) { curves.add(CASE, doubleArrayOf(99.0)) }
        val copy = curves.copy()
        curves.add(CASE, doubleArrayOf(99.0))

        assertThat(copy.average(CASE, threeCompanies)).isNull()
        assertThat(copy.similarOpeningCount(CASE)).isEqualTo(9)
        assertThat(curves.average(CASE, threeCompanies)).isNotNull
    }
}

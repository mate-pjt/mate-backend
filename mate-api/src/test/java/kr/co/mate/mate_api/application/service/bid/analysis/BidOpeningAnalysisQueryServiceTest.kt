package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidReservePriceResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.domain.bidanalysis.BidMinimumAmountBasis
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import java.math.BigDecimal

class BidOpeningAnalysisQueryServiceTest {
    @Test
    fun `탈락선과 1순위, 가장 유리했던 업체와 구간 분포를 함께 돌려준다`() {
        val result = service(SOURCE).getSummary(QUERY)

        assertThat(result.status).isEqualTo(BidOpeningAnalysisStatus.AVAILABLE)
        val competition = requireNotNull(result.competition)
        // 실제 예정가격은 1억 100만 원이라 1순위는 364가지 조합뿐이던 나 업체지만, 유리했던 금액은 1,001가지를 가진 가 업체다.
        assertThat(competition.minimumAmount.amount).isEqualByComparingTo("90900000")
        assertThat(competition.minimumAmount.basis).isEqualTo(BidMinimumAmountBasis.LOWER_LIMIT)
        assertThat(competition.plannedPriceRate).isEqualByComparingTo("101")
        assertThat(competition.companyCount).isEqualTo(4)
        assertThat(competition.belowMinimumCompanyCount).isEqualTo(2)
        assertThat(requireNotNull(competition.firstPlace).companyName).isEqualTo("나")
        assertThat(listOf(competition.firstPlace?.bidderId, competition.mostFavorable.bidderId)).containsExactly(11, null)
        assertThat(requireNotNull(competition.firstPlace).combinationCount).isEqualTo(364)

        val best = competition.mostFavorable
        assertThat(best.companyName).isEqualTo("가")
        assertThat(best.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(best.belowMinimumOrder).isEqualTo(1)
        assertThat(best.bidRate).isEqualByComparingTo("100")
        assertThat(best.firstPlaceProbability).isEqualByComparingTo("0.733333")
        assertThat(best.averageMultiple).isEqualByComparingTo("2.93")

        // 예정가격 후보가 있는 100.0~101.0% 구간만 나누고, 그 밖의 업체는 수만 센다.
        assertThat(competition.rateZones.map { it.fromRate }).startsWith(BigDecimal("100.0")).endsWith(BigDecimal("101.0")).hasSize(11)
        assertThat(competition.rateZones.first())
            .extracting({ it.plannedPriceCombinationCount }, { it.companyCount }, { it.firstPlaceCombinationCount })
            .containsExactly(1001, 1, 1001)
        assertThat(competition.rateZones.last())
            .extracting({ it.plannedPriceCombinationCount }, { it.companyCount }, { it.firstPlaceCombinationCount })
            .containsExactly(364, 1, 364)
        assertThat(competition.companyCountBelowZones).isEqualTo(1)
        assertThat(competition.companyCountAboveZones).isEqualTo(1)
    }

    @Test
    fun `예비가격 15개와 실제 예정가격이 놓인 자리를 함께 돌려준다`() {
        val draw = requireNotNull(service(SOURCE).getSummary(QUERY).draw)

        assertThat(draw.reservePrices.map { it.number }).isEqualTo((1..15).toList())
        assertThat(
            draw.reservePrices.last(),
        ).isEqualTo(BidReservePriceResult(15, BigDecimal("104000000"), BigDecimal("104.0000"), true, 14))
        // (1억 × 14 + 1억 400만) ÷ 15
        assertThat(draw.averageRate).isEqualByComparingTo("100.2667")
        assertThat(draw.lowerCombinationCount).isEqualTo(1001)
        assertThat(draw.sameCombinationCount).isEqualTo(364)
        assertThat(listOf(draw.lowestRate, draw.highestRate)).containsExactly(BigDecimal("100.0000"), BigDecimal("101.0000"))
    }

    @Test
    fun `기초금액이 작아도 예비가격 평균 비율이 반올림으로 어긋나지 않는다`() {
        // 합계 15,001원은 평균 1,000.0666…원이라 100.0067%다. 평균을 1,000.07원으로 먼저 반올림하면 100.0070%가 된다.
        val source =
            SOURCE.copy(
                baseAmount = BigDecimal("1000"),
                plannedPrice = BigDecimal("1000.25"),
                reservePrices = BidOpeningSample.reservePrices(List(14) { BigDecimal("1000") } + BigDecimal("1001")),
                participants = listOf(Participant(1, "나", null, BigDecimal("901"), "정상")),
            )

        val draw = requireNotNull(service(source).getSummary(QUERY).draw)

        assertThat(draw.averageRate).isEqualByComparingTo("100.0067")
    }

    @Test
    fun `가격이 아닌 이유로 빠진 업체는 경쟁자로 세지 않는다`() {
        val disqualified = Participant(null, "라", null, BigDecimal("90900000"), "적격점수미달")
        val withoutAmount = Participant(null, "마", null, null, "서류미제출")
        val source = SOURCE.copy(participants = SOURCE.participants + disqualified + withoutAmount)

        val competition = requireNotNull(service(source).getSummary(QUERY).competition)

        assertThat(competition.companyCount).isEqualTo(4)
        assertThat(requireNotNull(competition.firstPlace).sameAmountCompanyCount).isEqualTo(1)
    }

    @Test
    fun `같은 금액을 여러 업체가 내 조합을 나누면 조합이 더 적은 금액이 가장 유리할 수 있다`() {
        // 1,001가지를 세 업체가 나누면 24.4%씩이라 364가지를 혼자 가진 나 업체의 26.7%보다 낮다.
        val sameAmount = List(2) { Participant(null, "가와 같은 금액", null, BigDecimal("90000000"), "낙찰하한선 미달") }
        val source = SOURCE.copy(participants = SOURCE.participants + sameAmount)

        val competition = requireNotNull(service(source).getSummary(QUERY).competition)

        assertThat(competition.mostFavorable.companyName).isEqualTo("나")
        assertThat(competition.mostFavorable.firstPlaceProbability).isEqualByComparingTo("0.266667")
    }

    @Test
    fun `반올림하면 확률이 같아 보여도 실제 확률이 더 높은 업체를 가장 유리했던 업체로 고른다`() {
        // 예비가격이 모두 달라 가장 낮은 두 예정가격은 조합이 하나씩뿐이다. 그 한 조합을 가는 31곳이, 나는 30곳이 나눈다.
        val source =
            SOURCE.copy(
                plannedPrice = BigDecimal("101500000"),
                reservePrices = BidOpeningSample.reservePrices(List(15) { BigDecimal(100_000_000 + it * 1_000_000) }),
                participants =
                    List(31) { Participant(it + 1, "가", null, BigDecimal("91350000"), "정상") } +
                        List(30) { Participant(it + 32, "나", null, BigDecimal("91575000"), "정상") },
            )

        val competition = requireNotNull(service(source).getSummary(QUERY).competition)

        assertThat(requireNotNull(competition.firstPlace).firstPlaceProbability).isEqualByComparingTo("0.000024")
        assertThat(competition.mostFavorable.firstPlaceProbability).isEqualByComparingTo("0.000024")
        assertThat(competition.mostFavorable.companyName).isEqualTo("나")
    }

    @Test
    fun `기초금액의 순공사원가가 없으면 공개된 예정가격 순공사원가에서 원 단위 원가를 되돌려 구한다`() {
        // 원래 순공사원가는 95,000,001원이다. 1억 원이 뽑혔을 때의 98%는 93,100,001원이라 가 업체가 딱 맞게 살아남는다.
        val participants =
            listOf(
                Participant(null, "가", "대표", BigDecimal("93100001"), "순공사원가98%미만"),
                Participant(1, "나", "대표", BigDecimal("94031002"), "정상"),
            )
        val source = SOURCE.copy(plannedConstructionCost = BigDecimal("95950002"), participants = participants)

        val competition = requireNotNull(service(source).getSummary(QUERY).competition)

        assertThat(competition.minimumAmount.amount).isEqualByComparingTo("94031002")
        assertThat(competition.minimumAmount.basis).isEqualTo(BidMinimumAmountBasis.PURE_CONSTRUCTION_COST)
        assertThat(requireNotNull(competition.firstPlace).combinationCount).isEqualTo(364)
        assertThat(competition.mostFavorable.companyName).isEqualTo("가")
        assertThat(competition.mostFavorable.combinationCount).isEqualTo(1001)
        // 나 업체는 탈락선과 같은 금액을 냈다. 하한율로만 되돌리면 104.4789%가 되어 분포에서 빠진다.
        assertThat(requireNotNull(competition.firstPlace).bidRate).isEqualTo(BigDecimal("101.0000"))
        assertThat(competition.plannedPriceRate).isEqualTo(BigDecimal("101.0000"))
        assertThat(competition.rateZones.sumOf { it.companyCount }).isEqualTo(2)
        val firstPlaces = competition.rateZones.filter { it.firstPlaceCombinationCount > 0 }
        assertThat(firstPlaces.map { it.fromRate to it.firstPlaceCombinationCount })
            .containsExactly(BigDecimal("100.0") to 1001, BigDecimal("101.0") to 364)
    }

    @ParameterizedTest
    @MethodSource("unavailableSources")
    fun `빠진 값이 있으면 오류 대신 가장 앞선 이유를 알려 준다`(
        expected: BidOpeningAnalysisStatus,
        source: BidOpeningSourceReadModel,
    ) {
        val result = service(source).getSummary(QUERY)

        assertThat(result.status).isEqualTo(expected)
        assertThat(result.competition).isNull()
        assertThat(result.draw).isNull()
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "더 높은 금액이 발표된 1순위인 경우, 1, 91000000, 정상",
        "발표된 1순위가 가격 말고 다른 이유로 빠진 경우, 1, 90900000, 서류미제출",
        "발표된 1순위가 빠지고 같은 금액을 낸 업체만 남은 경우, 1, 90950000, 서류미제출",
        "발표된 1순위가 없는 경우, , 95000000, 정상",
    )
    fun `계산한 1순위가 발표된 1순위와 같다고 확인하지 못하면 숫자를 보여 주지 않는다`(
        case: String,
        rank: Int?,
        amount: BigDecimal,
        remark: String,
    ) {
        // 순위가 없는 나 업체의 90,950,000원이 탈락선 바로 위라 계산으로는 언제나 이 업체가 1순위다.
        val participants =
            listOf(
                Participant(rank, case, null, amount, remark),
                Participant(null, "나", "대표", BigDecimal("90950000"), "정상"),
            )

        val result = service(SOURCE.copy(participants = participants)).getSummary(QUERY)

        assertThat(result.status).isEqualTo(BidOpeningAnalysisStatus.RESULT_MISMATCH)
        assertThat(result.competition).isNull()
    }

    /** 뽑히지 않은 예비가격 하나만 바꾼다. 1순위는 그대로 맞아서, 막지 않으면 0이 더 붙은 금액 하나로 사정률 구간이 2천 개 넘게 생긴다. */
    @ParameterizedTest
    @CsvSource("1000000000, RESULT_MISMATCH", "200000000, RESULT_MISMATCH", "199999999.99, AVAILABLE")
    fun `예비가격이 기초금액만큼 벌어진 개찰은 원본이 잘못됐다고 보고 계산하지 않는다`(
        price: BigDecimal,
        status: BidOpeningAnalysisStatus,
    ) {
        // 기초금액과 가장 낮은 예비가격이 모두 1억 원이라, 2억 원이면 차이가 기초금액과 같다.
        val prices = listOf(price) + List(13) { BigDecimal("100000000") } + BigDecimal("104000000")

        val result = service(SOURCE.copy(reservePrices = BidOpeningSample.reservePrices(prices))).getSummary(QUERY)

        assertThat(result.status).isEqualTo(status)
        assertThat(result.competition == null).isEqualTo(status != BidOpeningAnalysisStatus.AVAILABLE)
    }

    @Test
    fun `공개되지 않은 공고와 다른 공고의 회차는 조회 대상이 없다`() {
        val unpublished = assertThrows<MateException> { service(SOURCE, isPublished = false).getSummary(QUERY) }
        val missing = assertThrows<MateException> { service(null).getSummary(QUERY) }

        assertThat(listOf(unpublished, missing).map { it.errorCode }).containsOnly(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    @ParameterizedTest
    @CsvSource("0, 1", "1, 0", "-1, 1")
    fun `양수가 아닌 ID는 조회하기 전에 거절한다`(
        bidNoticeId: Long,
        bidResultId: Long,
    ) {
        val exception = assertThrows<MateException> { service(SOURCE).getSummary(BidOpeningQuery(bidNoticeId, bidResultId)) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    private fun service(
        source: BidOpeningSourceReadModel?,
        isPublished: Boolean = true,
    ) = BidOpeningAnalysisQueryService(BidOpeningSample.reader(source, isPublished))

    companion object {
        private val QUERY = BidOpeningSample.QUERY
        private val SOURCE = BidOpeningSample.SOURCE

        @JvmStatic
        fun unavailableSources(): List<Arguments> =
            listOf(
                arguments(BidOpeningAnalysisStatus.RESERVE_PRICE_MISSING, SOURCE.copy(reservePrices = emptyList())),
                arguments(BidOpeningAnalysisStatus.RESERVE_PRICE_MISSING, SOURCE.copy(plannedPrice = null)),
                arguments(BidOpeningAnalysisStatus.PARTICIPANT_MISSING, SOURCE.copy(participants = emptyList(), lowerLimitRate = null)),
                arguments(BidOpeningAnalysisStatus.LOWER_LIMIT_MISSING, SOURCE.copy(lowerLimitRate = null)),
                arguments(BidOpeningAnalysisStatus.LOWER_LIMIT_MISSING, SOURCE.copy(lowerLimitRate = BigDecimal.ZERO)),
                arguments(BidOpeningAnalysisStatus.A_VALUE_UNKNOWN, SOURCE.copy(aValue = null)),
            )
    }
}

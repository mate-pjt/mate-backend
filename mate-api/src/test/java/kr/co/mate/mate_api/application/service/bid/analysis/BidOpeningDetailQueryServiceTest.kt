package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidDrawOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanySort
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderRowResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import java.math.BigDecimal

class BidOpeningDetailQueryServiceTest {
    @Test
    fun `업체를 개찰 순위나 1순위 확률이 높은 순서로 돌려준다`() {
        // 가는 1,001가지, 나는 364가지다. 0가지인 두 업체는 개찰 순위 순서를 지킨다.
        assertThat(companies(BidOpeningCompanySort.RANK).items.map { it.companyName }).containsExactly("나", "다", "가", "너무 낮음")
        assertThat(companies(BidOpeningCompanySort.PROBABILITY).items.map { it.companyName }).containsExactly("가", "나", "다", "너무 낮음")
    }

    @Test
    fun `업체 목록을 요청한 크기로 자르고 마지막 쪽을 넘으면 비어 있다`() {
        val first = companies(BidOpeningCompanySort.RANK, page = 0, size = 3)
        val second = companies(BidOpeningCompanySort.RANK, page = 1, size = 3)
        val beyond = companies(BidOpeningCompanySort.RANK, page = Int.MAX_VALUE, size = 100)

        assertThat(first.items).hasSize(3)
        assertThat(listOf(first.totalElements, first.totalPages)).containsExactly(4, 2)
        assertThat(first.hasNext).isTrue()
        assertThat(second.items.map { it.companyName }).containsExactly("너무 낮음")
        assertThat(second.hasNext).isFalse()
        assertThat(beyond.items).isEmpty()
        assertThat(beyond.hasNext).isFalse()
    }

    @Test
    fun `구간을 펼치면 예정가격 후보와 업체를 낮은 금액부터 섞어 돌려준다`() {
        val rows = ladder("101").items

        val plannedPrice = (rows[0] as BidOpeningLadderRowResult.PlannedPrice).plannedPrice
        assertThat(plannedPrice.price).isEqualByComparingTo("101000000")
        assertThat(plannedPrice.isActual).isTrue()
        assertThat(plannedPrice.combinationCount).isEqualTo(364)
        // 탈락선과 투찰금액이 90,900,000원으로 같다. 나 업체가 살아남으므로 예정가격 줄이 먼저다.
        assertThat(plannedPrice.minimumAmount).isEqualByComparingTo("90900000")
        assertThat(plannedPrice.firstPlaceCompanyName).isEqualTo("나")
        assertThat((rows[1] as BidOpeningLadderRowResult.Company).company.companyName).isEqualTo("나")
        assertThat(rows).hasSize(2)
        assertThat(ladder("100.5").items).isEmpty()
    }

    @Test
    fun `1순위 업체가 다음 구간에 있어도 예정가격 후보에 담아 돌려준다`() {
        // 하한율이 90%라 9,010만 원의 사정률은 100.1111%다. 1억 원이 뽑히면 1순위지만 100.0% 구간에는 없다.
        val outsideZone = Participant(null, "다음 구간", null, BigDecimal("90100000"), "낙찰하한선 미달")
        val source = SOURCE.copy(participants = SOURCE.participants.filter { it.companyName != "가" } + outsideZone)

        val plannedPrice = (ladder("100", source).items.single() as BidOpeningLadderRowResult.PlannedPrice).plannedPrice

        assertThat(plannedPrice.firstPlaceAmount).isEqualByComparingTo("90100000")
        assertThat(plannedPrice.firstPlaceCompanyName).isEqualTo("다음 구간")
    }

    @Test
    fun `참여하지 않은 업체가 금액을 넣으면 한 곳이 더 참여한 것으로 계산한다`() {
        val sameAsCompany = amountOutcome("90000000", replacedAmount = null)
        val aboveFirstPlace = amountOutcome("90900001", replacedAmount = null)

        assertThat(sameAsCompany.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        assertThat(sameAsCompany.expectedRank).isNull()
        assertThat(sameAsCompany.belowMinimumOrder).isEqualTo(1)
        assertThat(sameAsCompany.sameAmountCompanyCount).isEqualTo(2)
        assertThat(sameAsCompany.firstPlaceProbability).isEqualByComparingTo("0.366667")
        // 1001 ÷ 1365 ÷ 2곳 × 5곳
        assertThat(sameAsCompany.averageMultiple).isEqualByComparingTo("1.83")
        assertThat(aboveFirstPlace.position).isEqualTo(BidAmountPosition.ELIGIBLE)
        assertThat(aboveFirstPlace.expectedRank).isEqualTo(2)
        assertThat(aboveFirstPlace.belowMinimumOrder).isNull()
        assertThat(aboveFirstPlace.combinationCount).isZero()
        // 하한선에 못 미친 업체 가운데 9천만 원이 탈락선에 더 가깝다.
        assertThat(amountOutcome("89999999", replacedAmount = null).belowMinimumOrder).isEqualTo(2)
        val tooHigh = amountOutcome("101000001", replacedAmount = null)
        assertThat(tooHigh.position).isEqualTo(BidAmountPosition.ABOVE_PLANNED_PRICE)
        assertThat(tooHigh.expectedRank).isNull()
        assertThat(tooHigh.belowMinimumOrder).isNull()
    }

    @Test
    fun `이미 참여한 업체는 실제로 낸 금액을 빼고 계산해 자기 자신과 겨루지 않는다`() {
        val unchanged = amountOutcome("90000000", replacedAmount = "90000000")
        val raised = amountOutcome("90900001", replacedAmount = "90900000")

        assertThat(unchanged.sameAmountCompanyCount).isEqualTo(1)
        assertThat(unchanged.firstPlaceProbability).isEqualByComparingTo("0.733333")
        assertThat(unchanged.averageMultiple).isEqualByComparingTo("2.93")
        assertThat(raised.expectedRank).isEqualTo(1)
        assertThat(raised.combinationCount).isEqualTo(364)
    }

    @Test
    fun `번호 네 개가 뽑혔을 때의 예정가격과 1순위를 돌려준다`() {
        val other = drawOutcome(listOf(4, 3, 2, 1))
        val actual = drawOutcome(listOf(1, 2, 3, 15))

        assertThat(other.price).isEqualByComparingTo("100000000")
        assertThat(other.isActual).isFalse()
        assertThat(other.minimumAmount).isEqualByComparingTo("90000000")
        assertThat(other.firstPlaceCompanyCount).isEqualTo(1)
        assertThat(other.firstPlaceCompanyName).isEqualTo("가")
        assertThat(actual.isActual).isTrue()
        assertThat(actual.firstPlaceCompanyName).isEqualTo("나")
    }

    @Test
    fun `뽑힌 네 번호의 평균이 공개된 예정가격과 0_01원 달라도 1순위는 요약과 같다`() {
        // 평균은 1억 100만 원이라 탈락선이 9,090만 원이지만, 공개된 예정가격으로는 0.01원 높아 나 업체가 탈락한다.
        val source =
            SOURCE.copy(
                plannedPrice = BigDecimal("101000000.01"),
                participants =
                    listOf(
                        Participant(null, "나", null, BigDecimal("90900000"), "낙찰하한선 미달"),
                        Participant(1, "다", null, BigDecimal("95000000"), "정상"),
                    ),
            )

        val fromNumbers = service(source).getDrawOutcome(BidDrawOutcomeQuery(QUERY, listOf(12, 13, 14, 15)))
        val rows = ladder("101", source).items.filterIsInstance<BidOpeningLadderRowResult.PlannedPrice>()
        val fromLadder = rows.single { it.plannedPrice.isActual }.plannedPrice

        val summary = BidOpeningAnalysisQueryService(BidOpeningSample.reader(source)).getSummary(QUERY)
        assertThat(requireNotNull(summary.competition).firstPlace?.companyName).isEqualTo("다")
        assertThat(listOf(fromNumbers, fromLadder)).allSatisfy {
            assertThat(it.isActual).isTrue()
            assertThat(it.price).isEqualByComparingTo("101000000.01")
            assertThat(it.minimumAmount).isEqualByComparingTo("90900000.01")
            assertThat(it.firstPlaceCompanyName).isEqualTo("다")
        }
        // 평균이 같아도 실제로 뽑히지 않은 번호는 계산한 가격 그대로라 나 업체가 살아남는다.
        val sameAverage = service(source).getDrawOutcome(BidDrawOutcomeQuery(QUERY, listOf(1, 2, 3, 15)))
        assertThat(sameAverage.isActual).isFalse()
        assertThat(sameAverage.price).isEqualByComparingTo("101000000")
        assertThat(sameAverage.firstPlaceCompanyName).isEqualTo("나")
    }

    @Test
    fun `탈락선과 예정가격 사이에 업체가 없는 번호는 1순위가 비어 있다`() {
        // 1억 50만 원은 예정가격이 1억 100만 원일 때만 예정가격 이하다.
        val source = SOURCE.copy(participants = listOf(Participant(1, "나", null, BigDecimal("100500000"), "정상")))

        val outcome = service(source).getDrawOutcome(BidDrawOutcomeQuery(QUERY, listOf(1, 2, 3, 4)))

        assertThat(outcome.firstPlaceAmount).isNull()
        assertThat(outcome.firstPlaceCompanyCount).isZero()
        assertThat(outcome.firstPlaceCompanyName).isNull()
    }

    @Test
    fun `1순위 금액을 여러 업체가 냈으면 한 곳으로 정하지 않고 업체 수를 알려 준다`() {
        val sameAmount = Participant(null, "가와 같은 금액", null, BigDecimal("90000000"), "낙찰하한선 미달")
        val source = SOURCE.copy(participants = SOURCE.participants + sameAmount)

        val outcome = service(source).getDrawOutcome(BidDrawOutcomeQuery(QUERY, listOf(1, 2, 3, 4)))

        assertThat(outcome.firstPlaceAmount).isEqualByComparingTo("90000000")
        assertThat(outcome.firstPlaceCompanyCount).isEqualTo(2)
        assertThat(outcome.firstPlaceCompanyName).isNull()
    }

    @ParameterizedTest
    @MethodSource("validRequests")
    fun `계산할 수 없는 회차에는 조회 대상 없음으로 답한다`(request: (BidOpeningDetailQueryUseCase) -> Any) {
        val exception = assertThrows<MateException> { request(service(SOURCE.copy(aValue = null))) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    @ParameterizedTest
    @CsvSource("-1, 20", "0, 0", "0, 101")
    fun `범위를 벗어난 쪽은 거절한다`(
        page: Int,
        size: Int,
    ) {
        assertInvalid { companies(BidOpeningCompanySort.RANK, page, size) }
        assertInvalid { service(SOURCE).getLadder(BidOpeningLadderPageQuery(QUERY, BigDecimal("100"), page, size)) }
    }

    @Test
    fun `구간과 금액, 번호가 없거나 범위를 벗어나면 거절한다`() {
        listOf(null, "-0.1", "1000", "100.05").forEach { assertInvalid { ladder(it) } }
        listOf(null, "0", "0.001", "1000000000000000").forEach { assertInvalid { amountOutcome(it, replacedAmount = null) } }
        assertInvalid { amountOutcome("90000000", replacedAmount = "90000001") }
        listOf(null, listOf(1, 2, 3), listOf(1, 1, 2, 3), listOf(1, 2, 3, 4, 4), listOf(0, 1, 2, 3), listOf(1, 2, 3, 16))
            .forEach { assertInvalid { drawOutcome(it) } }
    }

    private fun companies(
        sort: BidOpeningCompanySort,
        page: Int = 0,
        size: Int = 20,
    ) = service(SOURCE).getCompanies(BidOpeningCompanyPageQuery(QUERY, sort, page, size))

    private fun ladder(
        fromRate: String?,
        source: BidOpeningSourceReadModel = SOURCE,
    ) = service(source).getLadder(BidOpeningLadderPageQuery(QUERY, fromRate?.let(::BigDecimal), page = 0, size = 20))

    private fun amountOutcome(
        amount: String?,
        replacedAmount: String?,
    ) = service(SOURCE).getAmountOutcome(BidAmountOutcomeQuery(QUERY, amount?.let(::BigDecimal), replacedAmount?.let(::BigDecimal)))

    private fun drawOutcome(numbers: List<Int>?) = service(SOURCE).getDrawOutcome(BidDrawOutcomeQuery(QUERY, numbers))

    private fun assertInvalid(request: () -> Any) {
        assertThat(assertThrows<MateException> { request() }.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    companion object {
        private val QUERY = BidOpeningSample.QUERY
        private val SOURCE = BidOpeningSample.SOURCE

        private fun service(source: BidOpeningSourceReadModel) = BidOpeningDetailQueryService(BidOpeningSample.reader(source))

        @JvmStatic
        fun validRequests(): List<(BidOpeningDetailQueryUseCase) -> Any> =
            listOf(
                { it.getCompanies(BidOpeningCompanyPageQuery(QUERY, BidOpeningCompanySort.RANK, page = 0, size = 20)) },
                { it.getLadder(BidOpeningLadderPageQuery(QUERY, BigDecimal("100"), page = 0, size = 20)) },
                { it.getAmountOutcome(BidAmountOutcomeQuery(QUERY, BigDecimal("90000000"), replacedAmount = null)) },
                { it.getDrawOutcome(BidDrawOutcomeQuery(QUERY, listOf(1, 2, 3, 4))) },
            )
    }
}

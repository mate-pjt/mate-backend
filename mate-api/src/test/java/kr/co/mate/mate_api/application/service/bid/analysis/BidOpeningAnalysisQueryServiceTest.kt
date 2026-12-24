package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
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
                reservePrices = List(15) { BigDecimal(100_000_000 + it * 1_000_000) },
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
    ) = BidOpeningAnalysisQueryService(
        sourcePort = BidOpeningSourcePort { _, _ -> source },
        publicationGuard = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { isPublished }),
    )

    companion object {
        private val QUERY = BidOpeningQuery(bidNoticeId = 7, bidResultId = 8)

        /** 예정가격 후보는 1억 원(1,001가지)과 1억 100만 원(364가지)이고 실제로는 뒤의 가격이 뽑혔다. */
        private val SOURCE =
            BidOpeningSourceReadModel(
                lowerLimitRate = BigDecimal("90"),
                baseAmount = BigDecimal("100000000"),
                plannedPrice = BigDecimal("101000000"),
                aValue = BigDecimal.ZERO,
                baseConstructionCost = null,
                plannedConstructionCost = null,
                reservePrices = List(14) { BigDecimal("100000000") } + BigDecimal("104000000"),
                participants =
                    listOf(
                        Participant(null, "너무 낮음", null, BigDecimal("80000000"), "낙찰하한선 미달"),
                        Participant(null, "가", null, BigDecimal("90000000"), "낙찰하한선 미달"),
                        Participant(1, "나", "대표", BigDecimal("90900000"), "정상"),
                        Participant(2, "다", "대표", BigDecimal("95000000"), "정상"),
                    ),
            )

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

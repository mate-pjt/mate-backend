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
    fun `탈락선과 1순위, 조합이 가장 많은 업체와 구간 분포를 함께 돌려준다`() {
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

        val best = competition.mostCombinations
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
    fun `기초금액의 순공사원가가 없으면 개찰 뒤 공개된 예정가격 순공사원가로 탈락선을 정한다`() {
        val participants =
            listOf(
                Participant(null, "나", "대표", BigDecimal("90900000"), "순공사원가98%미만"),
                Participant(1, "다", "대표", BigDecimal("95000000"), "정상"),
            )
        val source = SOURCE.copy(plannedConstructionCost = BigDecimal("95000000"), participants = participants)

        val minimum = requireNotNull(service(source).getSummary(QUERY).competition).minimumAmount

        assertThat(minimum.amount).isEqualByComparingTo("93100000")
        assertThat(minimum.basis).isEqualTo(BidMinimumAmountBasis.PURE_CONSTRUCTION_COST)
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

    @Test
    fun `발표된 1순위와 계산한 1순위가 다르면 숫자를 보여 주지 않는다`() {
        // 90,900,000원이 탈락선을 넘으므로 계산으로는 나 업체가 1순위인데, 나라장터는 더 높은 금액을 1순위로 발표했다.
        val participants =
            listOf(
                Participant(null, "나", "대표", BigDecimal("90900000"), "정상"),
                Participant(1, "발표된 1순위", null, BigDecimal("91000000"), "정상"),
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

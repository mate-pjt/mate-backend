package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult.FirstPlaceGap
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult.Month
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult.RateZone
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult.Regular
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult.Summary
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyBiddersReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.BIDDER_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.CLOCK
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceTendency
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

class AgencyAnalysisQueryServiceTest {
    @Test
    fun `예정가격과 참여 업체를 한 줄로 요약한다`() {
        val openings =
            listOf(
                opening("99.0000", companyCount = 10),
                opening("100.0000", companyCount = 40, reservePriceRange = 2),
                opening("100.5001", companyCount = 30),
                opening("101.0000", companyCount = 20, reservePriceRange = null),
            )

        val summary = service(openings).getAgency(AGENCY_ID, PERIOD).summary

        assertThat(summary).isEqualTo(
            Summary(
                openingCount = 4,
                medianCompanyCount = 30,
                averageRate = BigDecimal("100.1250"),
                medianRate = BigDecimal("100.5001"),
                recentAverageRate = null,
                reservePriceRange = 3,
                drawVerdict = PlannedPriceTendency.TOO_FEW,
                // 업체 30곳이 40번 투찰했다.
                newcomerShare = BigDecimal("0.750000"),
                // 업체를 아는 1순위 세 번 중 두 번을 같은 업체가 가져갔다.
                repeatedWinnerShare = BigDecimal("0.666667"),
            ),
        )
    }

    @Test
    fun `최근 평균은 마지막 20건으로 구한다`() {
        val openings = List(5) { opening("98.0000") } + List(20) { opening("100.2000") }

        assertThat(service(openings).getAgency(AGENCY_ID, PERIOD).summary?.recentAverageRate).isEqualTo(BigDecimal("100.2000"))
    }

    @Test
    fun `치우쳤는지는 업체가 스무 곳 넘게 참여한 개찰로만 본다`() {
        val crowded = List(20) { opening("101.5000", companyCount = 21) }
        val small = List(20) { opening("101.5000", companyCount = 20) }

        assertThat(verdictOf(crowded)).isEqualTo(PlannedPriceTendency.UNUSUAL)
        assertThat(verdictOf(small)).isEqualTo(PlannedPriceTendency.TOO_FEW)
        assertThat(verdictOf(List(20) { opening("99.8970", companyCount = 21) })).isEqualTo(PlannedPriceTendency.AS_EXPECTED)
    }

    @Test
    fun `같은 구간의 추첨 확률, 실제 예정가격, 업체 투찰을 나란히 놓는다`() {
        val zones = service(listOf(opening("100.0500"), opening("100.0999"), opening("100.1000"))).getAgency(AGENCY_ID, PERIOD).zones

        val zone = zones.single { it.fromRate == BigDecimal("100.0") }
        assertThat(zone.openingCount).isEqualTo(2)
        // 가짜 읽기는 구간마다 한 건, 구간 밖에 한 건씩 돌려준다.
        assertThat(zone.companyShare).isEqualTo(BigDecimal("0.016129"))
        // ±3%에서는 예정가격이 97.5625%보다 낮을 수 없다.
        assertThat(zones.first().fromRate).isEqualTo(BigDecimal("97.5"))
        assertThat(zones.sumOf { it.expectedShare }.toDouble()).isBetween(0.9999, 1.0001)
    }

    @Test
    fun `확률이 아주 낮은 구간이나 범위를 모르는 개찰에서 나온 예정가격도 분포에서 빠지지 않는다`() {
        // 두 범위를 섞으면 97.5~97.6%의 확률은 0.0000004라 소수 여섯째 자리에서는 0이다.
        val unlikely = zonesOf(opening("97.5900"), opening("100.0000", reservePriceRange = 2))
        val outside = zonesOf(opening("98.1000", reservePriceRange = null), opening("100.0000", reservePriceRange = 2))

        assertThat(unlikely.first()).isEqualTo(RateZone(BigDecimal("97.5"), 1, BigDecimal("0.000000"), BigDecimal("0.016129")))
        // ±2%에서는 98.4%부터 나올 수 있지만 실제로 나온 98.1%부터 끊기지 않고 담는다.
        assertThat(outside.map { it.fromRate }).isEqualTo((981L..1015L).map { BigDecimal.valueOf(it, 1) })
        assertThat(listOf(unlikely, outside).map { zones -> zones.sumOf { it.openingCount } }).containsOnly(2)
        assertThat(zonesOf(opening("100.0000", reservePriceRange = null))).isEmpty()
    }

    @Test
    fun `달은 한국 날짜로 나눈다`() {
        val openings =
            listOf(
                opening("99.0000", companyCount = 5, openedAt = "2026-11-30T14:59:00Z"),
                opening("100.0000", companyCount = 7, openedAt = "2026-11-30T15:00:00Z"),
                opening("101.0000", companyCount = 9, openedAt = "2026-12-01T01:00:00Z"),
            )

        val analysis = service(openings).getAgency(AGENCY_ID, PERIOD)

        assertThat(analysis.months).containsExactly(
            Month(YearMonth.of(2026, 11), 1, rate("99"), rate("99"), rate("99"), medianCompanyCount = 5),
            Month(YearMonth.of(2026, 12), 2, rate("100.5"), rate("100"), rate("101"), medianCompanyCount = 9),
        )
        assertThat(analysis.from).isEqualTo(LocalDate.parse("2026-11-30"))
        assertThat(analysis.to).isEqualTo(LocalDate.parse("2026-12-01"))
    }

    @Test
    fun `1순위가 하한선에서 떨어진 거리를 참여 업체 수로 묶는다`() {
        val openings =
            listOf(
                opening("100.0000", companyCount = 50, firstPlaceRate = "100.3000"),
                opening("100.0000", companyCount = 1, firstPlaceRate = "100.1000"),
                opening("100.0000", companyCount = 2, firstPlaceRate = "100.2000"),
                opening("100.0000", companyCount = 201, firstPlaceRate = "100.0010"),
                opening("100.0000", companyCount = 51, firstPlaceRate = null),
            )

        assertThat(service(openings).getAgency(AGENCY_ID, PERIOD).gaps).containsExactly(
            FirstPlaceGap(1, 50, openingCount = 3, medianGap = rate("0.2")),
            FirstPlaceGap(201, null, openingCount = 1, medianGap = rate("0.001")),
        )
    }

    @Test
    fun `번호마다 뽑힌 횟수와 최근 백 건, 자주 투찰한 업체를 돌려준다`() {
        val openings =
            (1..130).map { opening("100.0000", id = it.toLong(), drawnNumbers = if (it == 1) emptyList() else listOf(1, 2, 3, 15)) }

        val analysis = service(openings).getAgency(AGENCY_ID, PERIOD)

        assertThat(analysis.numbers.map { it.number }).isEqualTo((1..15).toList())
        assertThat(analysis.numbers.map { it.drawnCount }).isEqualTo(listOf(129, 129, 129) + List(11) { 0 } + 129)
        assertThat(analysis.history.map { it.bidNoticeId }).isEqualTo((31L..130L).toList())
        assertThat(analysis.regulars).containsExactly(Regular(BIDDER_ID, "합성건설", 12, 3, BigDecimal("1.50")))
    }

    @Test
    fun `기간 안에 개찰이 없으면 요약이 없고 목록이 비어 있다`() {
        val analysis = service(emptyList()).getAgency(AGENCY_ID, PERIOD)

        assertThat(analysis.agencyName).isEqualTo("합성시")
        assertThat(analysis.summary).isNull()
        assertThat(analysis.zones).isEmpty()
        assertThat(analysis.numbers).isEmpty()
        assertThat(analysis.from).isEqualTo(LocalDate.parse("2026-09-25"))
        assertThat(analysis.to).isEqualTo(LocalDate.parse("2026-12-25"))
    }

    @Test
    fun `기관 목록은 앞뒤 빈칸을 뗀 이름으로 찾고 빈 이름은 모든 기관을 뜻한다`() {
        val port = FakeAgencies(emptyList())
        val service = AgencyAnalysisQueryService(port, CLOCK)

        assertThat(service.findAgencies(PERIOD, " 합성 ").single().averageRate).isEqualTo(rate("100.1"))
        service.findAgencies(PERIOD, "  ")
        service.findAgencies(PERIOD, null)

        assertThat(port.keywords).containsExactly("합성", null, null)
        assertThat(port.limits).containsOnly(100)
    }

    @Test
    fun `정하지 않은 기간, 양수가 아닌 기관 ID, 너무 긴 검색어는 거절하고, 없는 기관은 찾을 수 없다고 알린다`() {
        val service = service(emptyList())
        val wrongPeriod = PERIOD.copy(months = 1)
        val rejected =
            listOf(
                { service.findAgencies(wrongPeriod, keyword = null) },
                { service.findAgencies(PERIOD, "가".repeat(51)) },
                { service.getAgency(UNKNOWN_AGENCY_ID, wrongPeriod) },
                { service.getAgency(agencyId = 0, PERIOD) },
                { service.getAgency(agencyId = -1, PERIOD) },
            ).map { assertThrows<MateException> { it() }.errorCode }

        assertThat(rejected).containsOnly(GlobalErrorCode.INVALID_INPUT_VALUE)
        val unknown = assertThrows<MateException> { service.getAgency(UNKNOWN_AGENCY_ID, PERIOD) }
        assertThat(unknown.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(service.findAgencies(PERIOD, "가".repeat(50))).hasSize(1)
    }

    private fun zonesOf(vararg openings: AgencyOpeningReadModel) = service(openings.toList()).getAgency(AGENCY_ID, PERIOD).zones

    private fun verdictOf(openings: List<AgencyOpeningReadModel>) = service(openings).getAgency(AGENCY_ID, PERIOD).summary?.drawVerdict

    private fun service(openings: List<AgencyOpeningReadModel>) = AgencyAnalysisQueryService(FakeAgencies(openings), CLOCK)

    private fun opening(
        plannedPriceRate: String,
        id: Long = 1,
        companyCount: Int = 30,
        firstPlaceRate: String? = "100.0100",
        reservePriceRange: Int? = 3,
        drawnNumbers: List<Int> = listOf(1, 2, 3, 4),
        openedAt: String = "2026-12-01T02:00:00Z",
    ) = AgencyOpeningReadModel(
        bidNoticeId = id,
        noticeName = "공고 $id",
        openedAt = OffsetDateTime.parse(openedAt),
        companyCount = companyCount,
        plannedPriceRate = rate(plannedPriceRate),
        reservePriceRange = reservePriceRange,
        drawnNumbers = drawnNumbers,
        firstPlaceRate = firstPlaceRate?.let(::rate),
    )

    private class FakeAgencies(
        private val openings: List<AgencyOpeningReadModel>,
    ) : AgencyOpeningReadPort {
        val keywords = mutableListOf<String?>()
        val limits = mutableListOf<Int>()

        override fun findAgencies(
            filter: BidOpeningFilter,
            keyword: String?,
            limit: Int,
        ): List<AgencyReadModel> {
            keywords += keyword
            limits += limit
            return listOf(AgencyReadModel(AGENCY_ID, "합성시", 12, 30, rate("100.1")))
        }

        override fun findAgencyName(agencyId: Int): String? = "합성시".takeIf { agencyId == AGENCY_ID }

        override fun findOpenings(
            agencyId: Int,
            filter: BidOpeningFilter,
        ): List<AgencyOpeningReadModel> = openings

        override fun countBidsByRateBand(
            agencyId: Int,
            filter: BidOpeningFilter,
            edges: List<BigDecimal>,
        ): List<Int> {
            check(openings.any { it.reservePriceRange != null }) { "분포를 만들 수 없으면 투찰을 세지 않는다." }
            return List(edges.size + 1) { 1 }
        }

        override fun findBidders(
            agencyId: Int,
            filter: BidOpeningFilter,
            limit: Int,
        ) = AgencyBiddersReadModel(
            bidderCount = 30,
            bidCount = 40,
            firstPlaceCount = 3,
            repeatedFirstPlaceCount = 2,
            regulars = listOf(AgencyBiddersReadModel.Regular(BIDDER_ID, "합성건설", 12, 3, 0.3, 0.2)),
        )
    }

    private companion object {
        const val AGENCY_ID = 3
        const val UNKNOWN_AGENCY_ID = 9
        private val PERIOD = BidAnalysisPeriodQuery(months = 3, bidType = null)

        private fun rate(value: String): BigDecimal = BigDecimal(value).setScale(4)
    }
}

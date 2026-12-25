package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.service.bid.analysis.BidForecastSample.BASE_AMOUNT
import kr.co.mate.mate_api.application.service.bid.analysis.BidForecastSample.CONDITIONS
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.ACCOUNT_ID
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bidanalysis.forecast.PersonalRateOffset
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

class BidForecastQueryServiceTest {
    @Test
    fun `가장 유리한 사정률을 이 회사의 폭만큼 옮겨 금액과 확률을 알려 준다`() {
        val detail = detailOf(service())

        val rate = BigDecimal("100.9250") + PersonalRateOffset.of("company-77", NOTICE_ID)
        assertThat(detail.recommended.rate).isEqualTo(rate).isBetween(BigDecimal("100.905"), BigDecimal("100.945"))
        // 1억 원 × 사정률 × 90%
        assertThat(detail.recommended.bidAmount).isEqualByComparingTo(rate * BigDecimal("900000"))
        assertThat(detail.recommended.firstPlaceProbability).isEqualByComparingTo("0.05")
        assertThat(detail.recommended.averageMultiple).isEqualByComparingTo("2.50")
        // 예정가격이 100.9051%를 넘을 확률이 10%다.
        assertThat(detail.recommended.belowMinimumProbability.toDouble()).isCloseTo(0.095, within(0.006))
        assertThat(detail.averageProbability).isEqualByComparingTo("0.02")
        assertThat(listOf(detail.expectedCompanyCountLow, detail.expectedCompanyCount, detail.expectedCompanyCountHigh))
            .containsExactly(20, 49, 120)
        assertThat(detail.similarOpeningCount).isEqualTo(30)
        assertThat(detail.learnedFrom).isEqualTo(LocalDate.of(2026, 10, 19))
        assertThat(detail.learnedUntil).isEqualTo(LocalDate.of(2026, 11, 1))
        val withoutCompany = detailOf(service(hasMembership = false))
        assertThat(withoutCompany.recommended.rate).isEqualTo(BigDecimal("100.9250") + PersonalRateOffset.of("account-42", NOTICE_ID))
    }

    @Test
    fun `예정가격이 나올 수 있는 구간만 낮은 사정률부터 펼친다`() {
        val detail = detailOf(service())

        assertThat(detail.zones.map { it.fromRate }).hasSize(49).isSorted
        assertThat(detail.zones.first().fromRate).isEqualByComparingTo("97.5")
        assertThat(detail.zones.last().fromRate).isEqualByComparingTo("102.3")
        val plannedPriceShares = detail.zones.map { it.plannedPriceShare.toDouble() }
        val companyShares = detail.zones.map { it.companyShare.toDouble() }
        assertThat(plannedPriceShares.sum()).isCloseTo(1.0, within(0.0001))
        assertThat(companyShares.first()).isCloseTo(6 / 1830.0, within(1e-6))
        assertThat(detail.chances).hasSize(97)
        assertThat(detail.chances.first().fromRate).isEqualByComparingTo("97.55")
        assertThat(detail.chances.last().fromRate).isEqualByComparingTo("102.35")
        assertThat(detail.chances.maxBy { it.firstPlaceProbability }.fromRate).isEqualByComparingTo("100.90")
        val narrowRange = BASE_AMOUNT.copy(reservePriceRangeBeginRate = BigDecimal("-2"), reservePriceRangeEndRate = BigDecimal("2"))
        val narrow = CONDITIONS.copy(baseAmounts = listOf(narrowRange))
        val narrowDetail = detailOf(service(narrow, BidForecastSample.stored(reservePriceRange = 2)))
        assertThat(narrowDetail.zones.map { it.fromRate }).hasSize(32)
        assertThat(narrowDetail.zones.first().fromRate).isEqualByComparingTo("98.4")
        assertThat(narrowDetail.chances).hasSize(64)
    }

    @Test
    fun `유리한 구간 열 개는 두 칸을 평균해 세우고 더 유리한 칸의 금액을 알려 준다`() {
        val topZones = detailOf(service()).topZones

        assertThat(topZones).hasSize(10)
        assertThat(topZones.take(2).map { it.zone.fromRate.toPlainString() }).containsExactly("100.90", "99.00")
        assertThat(topZones[0].bid.firstPlaceProbability).isEqualByComparingTo("0.04")
        assertThat(topZones[0].bid.averageMultiple).isEqualByComparingTo("2.00")
        assertThat(topZones[0].bid.rate).isBetween(BigDecimal("100.905"), BigDecimal("100.945"))
        assertThat(topZones[1].bid.firstPlaceProbability).isEqualByComparingTo("0.025")
        assertThat(topZones[1].bid.rate).isBetween(BigDecimal("99.005"), BigDecimal("99.045"))
        assertThat(topZones[1].bid.bidAmount).isEqualByComparingTo(topZones[1].bid.rate * BigDecimal("900000"))
    }

    @Test
    fun `보여 줄 수 없는 공고는 이유를 알려 준다`() {
        val withoutBegin = BASE_AMOUNT.copy(reservePriceRangeBeginRate = null)
        val withoutEnd = BASE_AMOUNT.copy(reservePriceRangeEndRate = null)
        val rareRange = BASE_AMOUNT.copy(reservePriceRangeEndRate = BigDecimal("2.5"))
        val notForecast = BidForecastReadModel(reservePriceRange = 3, RateForecast.none(Instant.EPOCH), generatedAt = OffsetDateTime.MIN)
        val cases =
            listOf(
                statusOf(CONDITIONS.copy(usesReservePrices = false)) to BidForecastStatus.RESERVE_PRICE_NOT_USED,
                statusOf(CONDITIONS.copy(lowerLimitRate = null)) to BidForecastStatus.LOWER_LIMIT_MISSING,
                statusOf(CONDITIONS.copy(baseAmounts = listOf(null))) to BidForecastStatus.BASE_AMOUNT_MISSING,
                statusOf(CONDITIONS.copy(aValue = null)) to BidForecastStatus.BASE_AMOUNT_MISSING,
                statusOf(CONDITIONS.copy(baseAmounts = listOf(withoutBegin))) to BidForecastStatus.BASE_AMOUNT_MISSING,
                statusOf(CONDITIONS.copy(baseAmounts = listOf(withoutEnd))) to BidForecastStatus.BASE_AMOUNT_MISSING,
                statusOf(CONDITIONS.copy(baseAmounts = listOf(rareRange))) to BidForecastStatus.NOT_ENOUGH_OPENINGS,
                statusOf(CONDITIONS.copy(lowerLimitRate = BigDecimal("95")), stored = null) to BidForecastStatus.NOT_ENOUGH_OPENINGS,
                statusOf(CONDITIONS, stored = null) to BidForecastStatus.PREPARING,
                statusOf(CONDITIONS, BidForecastSample.stored(reservePriceRange = 2)) to BidForecastStatus.PREPARING,
                statusOf(CONDITIONS, BidForecastSample.stored(similarOpeningCount = 29)) to BidForecastStatus.NOT_ENOUGH_OPENINGS,
                statusOf(CONDITIONS, notForecast) to BidForecastStatus.NOT_ENOUGH_OPENINGS,
            )

        assertThat(cases).allSatisfy { (actual, expected) -> assertThat(actual).isEqualTo(BidForecastResult(expected, detail = null)) }
    }

    @Test
    fun `투찰이 끝난 공고는 만들어 둔 예측만 보여 주고 기다리라고 하지 않는다`() {
        val closed = CONDITIONS.copy(closesAt = OffsetDateTime.parse("2026-11-02T01:00:00Z"))
        val statuses =
            listOf(
                statusOf(closed),
                statusOf(closed, stored = null),
                statusOf(closed.copy(baseAmounts = listOf(null)), stored = null),
                statusOf(closed.copy(closesAt = null), stored = null),
                statusOf(closed.copy(usesReservePrices = false), stored = null),
            ).map { it.status }

        assertThat(statuses).containsExactly(
            BidForecastStatus.AVAILABLE,
            BidForecastStatus.BID_CLOSED,
            BidForecastStatus.BID_CLOSED,
            BidForecastStatus.BID_CLOSED,
            BidForecastStatus.RESERVE_PRICE_NOT_USED,
        )
    }

    @Test
    fun `잘못된 ID는 입력 오류, 공개되지 않았거나 지워진 공고는 조회 대상 없음으로 답한다`() {
        assertThat(errorOf { service().getForecast(ACCOUNT_ID, 0) }).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(errorOf { service(isPublished = false).getForecast(ACCOUNT_ID, NOTICE_ID) })
            .isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(errorOf { service().getForecast(ACCOUNT_ID, NOTICE_ID + 1) }).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun errorOf(request: () -> Any) = assertThrows<MateException> { request() }.errorCode

    private fun detailOf(service: BidForecastQueryService): BidForecastResult.Detail {
        val result = service.getForecast(ACCOUNT_ID, NOTICE_ID)
        assertThat(result.status).isEqualTo(BidForecastStatus.AVAILABLE)
        return requireNotNull(result.detail)
    }

    private fun statusOf(
        conditions: BidPriceConditionReadModel,
        stored: BidForecastReadModel? = BidForecastSample.stored(),
    ) = service(conditions, stored).getForecast(ACCOUNT_ID, NOTICE_ID)

    private fun service(
        conditions: BidPriceConditionReadModel = CONDITIONS,
        stored: BidForecastReadModel? = BidForecastSample.stored(),
        hasMembership: Boolean = true,
        isPublished: Boolean = true,
    ): BidForecastQueryService {
        val forecasts = stored?.let { mapOf(NOTICE_ID to it) }.orEmpty()
        return BidForecastQueryService(
            reader = BidForecastSample.reader(mapOf(NOTICE_ID to conditions), forecasts, hasMembership),
            publicationGuard = BidNoticeUserPublicationGuard { isPublished },
        )
    }

    private companion object {
        const val NOTICE_ID = 7L
    }
}

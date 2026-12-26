package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListSort
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ImportCompanyPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageReadModel.Notice
import kr.co.mate.mate_api.application.service.bid.analysis.BidForecastSample.CONDITIONS
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.ACCOUNT_ID
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidForecastListQueryServiceTest {
    private val requested = mutableListOf<BidForecastNoticePageQuery>()
    private val reader =
        BidForecastSample.reader(
            conditions = mapOf(1L to CONDITIONS, 2L to CONDITIONS.copy(lowerLimitRate = null), 3L to CONDITIONS),
            stored = listOf(1L, 2L, 3L).associateWith { BidForecastSample.stored() },
        )
    private val service =
        BidForecastListQueryService(
            notices = {
                requested += it
                BidForecastNoticePageReadModel(listOf(noticeOf(3), noticeOf(2), noticeOf(1)), totalElements = 41)
            },
            reader = reader,
            filters = SavedFilters,
            clock = Clock.fixed(Instant.parse("2026-11-02T01:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `고른 순서대로 공고 하나를 볼 때와 같은 금액을 알려 준다`() {
        val page = service.getForecasts(ACCOUNT_ID, query(page = 1))

        assertThat(page.items.map { it.bidNoticeId }).containsExactly(3, 2, 1)
        assertThat(listOf(page.page, page.size, page.totalElements, page.totalPages)).containsExactly(1, 20, 41, 3)
        val item = page.items.last()
        val forecast = requireNotNull(item.forecast)
        val noticeService = BidForecastQueryService(reader, BidNoticeUserPublicationGuard { true })
        val detail = requireNotNull(noticeService.getForecast(ACCOUNT_ID, 1).detail)
        assertThat(forecast.recommended).isEqualTo(detail.recommended)
        assertThat(forecast.baseAmount).isEqualByComparingTo("100000000")
        assertThat(item.noticeName).isEqualTo("합성 공고 1")
        assertThat(item.agencyName).isEqualTo("합성시")
        assertThat(item.closesAt).isEqualTo(CLOSES_AT)
        assertThat(forecast.expectedCompanyCount).isEqualTo(49)
        assertThat(listOf(forecast.expectedCompanyCountLow, forecast.expectedCompanyCountHigh)).containsExactly(20, 120)
    }

    @Test
    fun `예측한 뒤에 조건이 바뀌어 금액을 계산할 수 없는 공고도 남겨 전체 건수와 쪽이 맞게 한다`() {
        val page = service.getForecasts(ACCOUNT_ID, query(size = 3))

        assertThat(page.items).hasSize(3)
        assertThat(page.items.filter { it.forecast == null }.map { it.noticeName }).containsExactly("합성 공고 2")
    }

    @Test
    fun `맞춤 공고를 고를 때만 계정의 조건을 읽고 검색어는 앞뒤 빈칸을 뺀다`() {
        service.getForecasts(ACCOUNT_ID, query(keyword = " 도로 ", bidType = BidType.SERVICE))
        service.getForecasts(ACCOUNT_ID, query(keyword = "  ", isMatchedOnly = true))

        val now = OffsetDateTime.parse("2026-11-02T01:00:00Z")
        val noFilter = PersonalBidNoticeFilter.empty()
        val (all, matched) = requested
        assertThat(all).isEqualTo(
            BidForecastNoticePageQuery(now, BidType.SERVICE, "도로", noFilter, BidForecastListSort.CLOSING_SOON, 0, 20),
        )
        assertThat(matched.keyword).isNull()
        assertThat(matched.filter).isEqualTo(SavedFilters.FILTER)
    }

    @Test
    fun `검색어가 너무 길거나 쪽이 범위를 벗어나면 거절한다`() {
        listOf(query(keyword = "가".repeat(101)), query(page = -1), query(size = 0), query(size = 101)).forEach {
            val exception = assertThrows<MateException> { service.getForecasts(ACCOUNT_ID, it) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(requested).isEmpty()
        service.getForecasts(ACCOUNT_ID, query(keyword = "가".repeat(100), size = 100))
        assertThat(requested).hasSize(1)
    }

    private fun query(
        bidType: BidType? = null,
        keyword: String? = null,
        isMatchedOnly: Boolean = false,
        page: Int = 0,
        size: Int = 20,
    ) = BidForecastListQuery(bidType, keyword, isMatchedOnly, BidForecastListSort.CLOSING_SOON, page, size)

    private object SavedFilters : PersonalBidNoticeFilterUseCase {
        val FILTER = PersonalBidNoticeFilter(bidTypes = setOf(BidType.CONSTRUCTION), regionCodes = setOf("30"))

        override fun get(accountId: Long): PersonalBidNoticeFilterResult {
            assertThat(accountId).isEqualTo(ACCOUNT_ID)
            return PersonalBidNoticeFilterResult(PersonalBidNoticeFilterSource.SAVED, 1, false, FILTER)
        }

        override fun save(command: SavePersonalBidNoticeFilterCommand) = error("조건을 바꾸지 않는다")

        override fun reset(command: ResetPersonalBidNoticeFilterCommand) = error("조건을 바꾸지 않는다")

        override fun importCompany(command: ImportCompanyPersonalBidNoticeFilterCommand) = error("조건을 바꾸지 않는다")
    }

    private companion object {
        private val CLOSES_AT = OffsetDateTime.parse("2026-11-03T01:00:00Z")

        private fun noticeOf(id: Long) = Notice(id, "합성 공고 $id", BidType.CONSTRUCTION, "합성시", CLOSES_AT)
    }
}

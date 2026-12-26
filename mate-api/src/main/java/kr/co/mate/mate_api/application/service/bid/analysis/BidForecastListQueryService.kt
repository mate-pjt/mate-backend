package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListItemResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticeReadPort
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 예측이 있는 공고를 한 쪽 고른 뒤, 공고 하나를 볼 때와 같은 방법으로 이 계정의 금액을 계산한다. */
@Service
class BidForecastListQueryService(
    private val notices: BidForecastNoticeReadPort,
    private val reader: BidForecastReader,
    private val filters: PersonalBidNoticeFilterUseCase,
    private val clock: Clock,
) : BidForecastListQueryUseCase {
    /** 고른 공고와 전체 건수, 금액 조건을 따로 읽는 사이에 새로 수집한 값이 섞이지 않도록 한 시점의 자료만 본다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getForecasts(
        accountId: Long,
        query: BidForecastListQuery,
    ): BidOpeningPageResult<BidForecastListItemResult> {
        requirePage(query.page, query.size)
        val keyword = query.keyword?.trim()?.takeIf { it.isNotEmpty() }
        if (keyword != null && keyword.length > MAX_KEYWORD_LENGTH) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "keyword는 ${MAX_KEYWORD_LENGTH}자 이하여야 합니다.")
        }
        val filter = if (query.isMatchedOnly) filters.get(accountId).filter else PersonalBidNoticeFilter.empty()
        val found =
            notices.findPage(
                BidForecastNoticePageQuery(OffsetDateTime.now(clock), query.bidType, keyword, filter, query.sort, query.page, query.size),
            )
        val readings = reader.findAll(accountId, found.notices.map { it.bidNoticeId })
        val items = found.notices.mapNotNull { notice -> (readings[notice.bidNoticeId] as? BidForecastReading.Available)?.toItem(notice) }
        return BidOpeningPageResult(items, query.page, query.size, found.totalElements)
    }

    private fun BidForecastReading.Available.toItem(notice: BidForecastNoticePageReadModel.Notice) =
        BidForecastListItemResult(
            bidNoticeId = notice.bidNoticeId,
            noticeName = notice.noticeName,
            bidType = notice.bidType,
            agencyName = notice.agencyName,
            closesAt = notice.closesAt,
            baseAmount = rule.baseAmount,
            recommended = recommendedBid(),
            expectedCompanyCount = stored.forecast.companyCount,
            expectedCompanyCountLow = stored.forecast.companyCountLow,
            expectedCompanyCountHigh = stored.forecast.companyCountHigh,
        )

    private companion object {
        const val MAX_KEYWORD_LENGTH = 100
    }
}

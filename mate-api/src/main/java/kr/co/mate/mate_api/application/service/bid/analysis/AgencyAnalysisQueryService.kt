package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencySummaryResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyBiddersReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.domain.bidanalysis.FirstPlaceExpectation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 계산해 둔 개찰을 발주기관별로 모아 예정가격과 참여 업체를 분석한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AgencyAnalysisQueryService(
    private val agencies: AgencyOpeningReadPort,
    private val clock: Clock,
) : AgencyAnalysisQueryUseCase {
    override fun findAgencies(
        period: BidAnalysisPeriodQuery,
        keyword: String?,
    ): List<AgencySummaryResult> {
        val name = keyword?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null && name.length > MAX_KEYWORD_LENGTH) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "keyword는 ${MAX_KEYWORD_LENGTH}자 이하여야 합니다.")
        }
        return agencies.findAgencies(period.toFilter(clock), name, MAX_AGENCY_COUNT).map {
            AgencySummaryResult(it.agencyId, it.agencyName, it.openingCount, it.medianCompanyCount, it.averageRate)
        }
    }

    override fun getAgency(
        agencyId: Int,
        period: BidAnalysisPeriodQuery,
    ): AgencyAnalysisResult {
        val filter = period.toFilter(clock)
        if (agencyId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "발주기관 ID는 양수여야 합니다.")
        val agencyName =
            agencies.findAgencyName(agencyId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "발주기관을 찾을 수 없습니다. id=$agencyId")
        val openings = agencies.findOpenings(agencyId, filter)
        val openedPeriod = openings.firstOrNull()?.let { BidOpeningPeriodReadModel(it.openedAt, openings.last().openedAt) }
        val (from, to) = openedPeriod.toDates(filter, clock)
        val empty =
            AgencyAnalysisResult(
                agencyId = agencyId,
                agencyName = agencyName,
                from = from,
                to = to,
                summary = null,
                zones = emptyList(),
                history = emptyList(),
                months = emptyList(),
                numbers = emptyList(),
                regulars = emptyList(),
                gaps = emptyList(),
            )
        if (openings.isEmpty()) return empty
        val statistics = AgencyOpeningStatistics(openings)
        val bidders = agencies.findBidders(agencyId, filter, REGULAR_COUNT)
        return empty.copy(
            summary = statistics.summary(bidders),
            zones = statistics.zones { agencies.countBidsByRateBand(agencyId, filter, AgencyOpeningStatistics.ZONE_EDGES) },
            history = statistics.history(),
            months = statistics.months(),
            numbers = statistics.numbers(),
            regulars = bidders.regulars.map { it.toResult() },
            gaps = statistics.gaps(),
        )
    }

    private fun AgencyBiddersReadModel.Regular.toResult() =
        AgencyAnalysisResult.Regular(
            bidderId = bidderId,
            companyName = companyName,
            bidCount = bidCount,
            firstPlaceCount = firstPlaceCount,
            averageMultiple =
                FirstPlaceExpectation(expectedFirstPlaceCount, averageFirstPlaceCount).averageMultiple.rounded(MULTIPLE_SCALE),
        )

    private companion object {
        const val MAX_KEYWORD_LENGTH = 50
        const val MAX_AGENCY_COUNT = 100
        const val REGULAR_COUNT = 10
        const val MULTIPLE_SCALE = 2
    }
}

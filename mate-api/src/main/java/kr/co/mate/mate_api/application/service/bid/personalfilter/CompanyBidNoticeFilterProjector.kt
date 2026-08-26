package kr.co.mate.mate_api.application.service.bid.personalfilter

import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSource
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange

/** 회사의 지역·업종·희망 금액을 공고 목록에서 사용할 개인 필터 형태로 바꾼다. */
class CompanyBidNoticeFilterProjector {
    /** 회사 정보에 없는 조건은 선택하지 않고, 있는 값만 개인 필터에 채운다. */
    fun project(source: CurrentCompanyBidNoticeFilterSource): PersonalBidNoticeFilter {
        val amount = amount(source.preferredAmountRange)
        return PersonalBidNoticeFilter(
            regionCodes = source.regionCode?.let(::setOf) ?: emptySet(),
            industryCodes = source.industryCodes,
            amountType = amount.type,
            amountMin = amount.minimum,
            amountMax = amount.maximum,
        )
    }

    /** 회사의 상한 미만 금액대를 화면 필터의 포함 상한으로 바꿔 같은 범위를 유지한다. */
    private fun amount(range: PreferredBidNoticeAmountRange?): ProjectedAmount =
        when (range) {
            null, PreferredBidNoticeAmountRange.ANY -> ProjectedAmount(null, null, null)
            else ->
                ProjectedAmount(
                    PersonalBidNoticeAmountType.ESTIMATED_PRICE,
                    range.minimumInclusive,
                    range.maximumExclusive?.minus(1L),
                )
        }

    private data class ProjectedAmount(
        val type: PersonalBidNoticeAmountType?,
        val minimum: Long?,
        val maximum: Long?,
    )
}

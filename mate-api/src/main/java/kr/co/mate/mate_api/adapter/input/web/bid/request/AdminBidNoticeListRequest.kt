package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountPresence
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDataQualityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDateType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeEligibilityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeQuickFilter
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeScheduleStatus
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.format.annotation.DateTimeFormat
import java.math.BigDecimal
import java.time.LocalDate

/** 관리자 공고 목록의 전체 운영 필터를 받는 HTTP 요청이다. */
data class AdminBidNoticeListRequest(
    @field:Size(max = 100)
    val keyword: String? = null,
    val bidType: BidType? = null,
    val status: Set<BidNoticeStatus> = emptySet(),
    val scheduleStatus: AdminBidNoticeScheduleStatus? = null,
    val dateType: AdminBidNoticeDateType = AdminBidNoticeDateType.BID_CLOSE,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val from: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val to: LocalDate? = null,
    @field:Size(max = 100)
    val industryKeyword: String? = null,
    @field:Size(max = 100)
    val participationRegionKeyword: String? = null,
    val eligibilityFlag: Set<AdminBidNoticeEligibilityFlag> = emptySet(),
    val contractMethod: Set<ContractMethod> = emptySet(),
    val amountType: AdminBidNoticeAmountType = AdminBidNoticeAmountType.BASE_PRICE,
    @field:Min(0)
    val minAmount: Long? = null,
    @field:Min(0)
    val maxAmount: Long? = null,
    val amountPresence: AdminBidNoticeAmountPresence? = null,
    @field:Min(0)
    val lowerBoundRateMin: BigDecimal? = null,
    @field:Min(0)
    val lowerBoundRateMax: BigDecimal? = null,
    val baseAmountStatus: Set<BidNoticeBaseAmountPublicationStatus> = emptySet(),
    val aValueStatus: Set<BidNoticeAValueAcquisitionStatus> = emptySet(),
    val participationRegionStatus: Set<BidNoticeEnrichmentStatus> = emptySet(),
    val regionMappingStatus: Set<BidNoticeParticipationRegionMappingStatus> = emptySet(),
    val dataQuality: Set<AdminBidNoticeDataQualityFlag> = emptySet(),
    val quickFilter: Set<AdminBidNoticeQuickFilter> = emptySet(),
    val sort: AdminBidNoticeListSort = AdminBidNoticeListSort.BID_CLOSE_ASC,
    @field:Min(0)
    val page: Int = BidNoticeListQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(BidNoticeListQuery.MAX_SIZE.toLong())
    val size: Int = BidNoticeListQuery.DEFAULT_SIZE,
)

fun AdminBidNoticeListRequest.toQuery(): AdminBidNoticeListQuery {
    validateRequest()
    return AdminBidNoticeListQuery(
        publicQuery =
            BidNoticeListQuery(
                keyword = keyword?.trim()?.takeIf(String::isNotEmpty),
                bidTypes = bidType?.let(::setOf).orEmpty(),
                statuses = status,
                contractMethods = contractMethod,
                page = page,
                size = size,
            ),
        scheduleStatus = scheduleStatus,
        dateType = dateType,
        from = from,
        to = to,
        industryKeyword = industryKeyword?.trim()?.takeIf(String::isNotEmpty),
        participationRegionKeyword = participationRegionKeyword?.trim()?.takeIf(String::isNotEmpty),
        eligibilityFlags = eligibilityFlag,
        amountType = amountType,
        amountMin = minAmount,
        amountMax = maxAmount,
        amountPresence = amountPresence,
        lowerBoundRateMin = lowerBoundRateMin,
        lowerBoundRateMax = lowerBoundRateMax,
        baseAmountStatuses = baseAmountStatus,
        aValueStatuses = aValueStatus,
        participationRegionStatuses = participationRegionStatus,
        regionMappingStatuses = regionMappingStatus,
        dataQualityFlags = dataQuality,
        quickFilters = quickFilter,
        sort = sort,
    )
}

private fun AdminBidNoticeListRequest.validateRequest() {
    if (from != null && to != null && from.isAfter(to)) invalid("from은 to보다 늦을 수 없습니다.")
    if (minAmount != null && maxAmount != null && minAmount > maxAmount) invalid("minAmount는 maxAmount보다 클 수 없습니다.")
    if (lowerBoundRateMin != null && lowerBoundRateMin > ONE_HUNDRED) invalid("lowerBoundRateMin은 100 이하여야 합니다.")
    if (lowerBoundRateMax != null && lowerBoundRateMax > ONE_HUNDRED) invalid("lowerBoundRateMax는 100 이하여야 합니다.")
    if (lowerBoundRateMin != null && lowerBoundRateMax != null && lowerBoundRateMin > lowerBoundRateMax) {
        invalid("lowerBoundRateMin은 lowerBoundRateMax보다 클 수 없습니다.")
    }
    if (page < 0 || size !in 1..BidNoticeListQuery.MAX_SIZE || page.toLong() * size > Int.MAX_VALUE) {
        invalid("page와 size가 허용 범위를 벗어났습니다.")
    }
}

private fun invalid(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

private val ONE_HUNDRED = BigDecimal("100")

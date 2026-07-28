package kr.co.mate.mate_api.application.port.input.bid.notice.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 공고 목록 조회 use case 결과다.
 *
 * Controller response mapper가 이 타입을 HTTP response DTO로 변환한다.
 */
data class BidNoticeListResult(
    val items: List<BidNoticeSummaryResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int
        get() =
            when {
                size <= 0 -> 0
                totalElements == 0L -> 0
                else -> ((totalElements + size - 1) / size).toInt()
            }

    val hasNext: Boolean
        get() = page + 1 < totalPages
}

/**
 * 목록 화면에 노출할 공고 한 건의 application 결과다.
 *
 * Persistence read model에서 변환되며, web 응답 전 단계의 도메인 친화적인 타입을 유지한다.
 */
data class BidNoticeSummaryResult(
    val id: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val bidType: BidType,
    val status: BidNoticeStatus,
    val noticeAgencyName: String?,
    val demandAgencyName: String?,
    val bidBeginAt: LocalDateTime?,
    val bidCloseAt: LocalDateTime?,
    val openAt: LocalDateTime?,
    val budgetAmount: Money?,
    val estimatedPrice: Money?,
    val basePrice: Money?,
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
    val lowerBoundRate: BigDecimal?,
    val participationRegionStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
    val participationRegionDisplayName: String? = null,
    val participationRegions: List<ParticipationRegionSummaryResult> = emptyList(),
)

/**
 * 목록 화면에서 간단히 보여줄 참가가능지역 한 건이다.
 */
data class ParticipationRegionSummaryResult(
    val name: String,
    val rawRegionName: String,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
)

package kr.co.mate.mate_api.application.port.input.bid.notice.result

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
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
    val progressState: BidNoticeProgressState = BidNoticeProgressState.CLOSED,
    val noticePublishedAt: LocalDateTime? = null,
    val bidQualificationRegistrationDeadlineAt: LocalDateTime? = null,
    val contractMethod: ContractMethod? = null,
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
    val representativeIndustry: IndustrySummaryResult? = null,
    val industryCount: Int = 0,
    val resultSummary: BidNoticeResultSummaryResult? = null,
)

/** 목록에 노출하는 최신 개찰·낙찰 결과의 최소 정보다. */
data class BidNoticeResultSummaryResult(
    val bidResultId: Long,
    val status: BidNoticeResultStatus,
    val winnerName: String?,
    val successfulBidAmount: BigDecimal?,
    val successfulBidRate: BigDecimal?,
    val participantCount: Int?,
)

/** 목록 한 행에 표시할 대표 업종이다. */
data class IndustrySummaryResult(
    val code: String?,
    val name: String,
    val mappedToMaster: Boolean,
    val referenceStatus: BidNoticeIndustryReferenceStatus =
        if (mappedToMaster) BidNoticeIndustryReferenceStatus.ACTIVE else BidNoticeIndustryReferenceStatus.UNMAPPED,
    val sources: Set<BidNoticeIndustrySource> = setOf(BidNoticeIndustrySource.NOTICE_API),
)

/**
 * 목록 화면에서 간단히 보여줄 참가가능지역 한 건이다.
 */
data class ParticipationRegionSummaryResult(
    val name: String,
    val rawRegionName: String,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
)

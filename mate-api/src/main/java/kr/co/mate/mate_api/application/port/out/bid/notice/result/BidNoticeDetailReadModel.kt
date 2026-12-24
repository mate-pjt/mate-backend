package kr.co.mate.mate_api.application.port.out.bid.notice.result

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.OffsetDateTime

/**
 * `bid_notices` 상세 row를 화면 섹션 구조로 변환하기 전 단계의 read model이다.
 *
 * Q3 상세 API에서 persistence adapter가 이 타입을 채우고, service mapper가 `BidNoticeDetailResult`로 변환한다.
 */
data class BidNoticeDetailReadModel(
    val id: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val bidType: BidType,
    val status: BidNoticeStatus,
    val noticePublishedAt: LocalDateTime? = null,
    val bidQualificationRegistrationDeadlineAt: LocalDateTime? = null,
    val noticeChangedAt: LocalDateTime?,
    val changeReason: String?,
    val bidBeginAt: LocalDateTime?,
    val bidCloseAt: LocalDateTime?,
    val openAt: LocalDateTime?,
    val noticeAgencyName: String?,
    val demandAgencyName: String?,
    val orderingRegionName: String?,
    val amountMetadata: BidNoticeAmountMetadata,
    val procedureMetadata: BidNoticeProcedureMetadata,
    val eligibilityMetadata: BidNoticeEligibilityMetadata,
    val jointSupplyMetadata: BidNoticeJointSupplyMetadata,
    /** 기초금액(원). 단가계약은 소수일 수 있어 원 단위 정수만 받는 Money 대신 BigDecimal로 둔다. */
    val basePrice: BigDecimal?,
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
    val contractMethod: ContractMethod?,
    val successfulBidMethod: String?,
    val lowerBoundRate: BigDecimal?,
    val pureConstructionCost: Money?,
    val isLocalRestricted: Boolean,
    val isIndustryRestricted: Boolean,
    val isSiteExplanationRequired: Boolean,
    val isPqRequired: Boolean,
    val isDetailedBid: Boolean,
    val bidMethod: String?,
    val noticeUrl: String?,
    val noticeAgencyOfficerName: String? = null,
    val noticeAgencyOfficerPhone: String? = null,
    val noticeAgencyOfficerEmail: String? = null,
    val demandAgencyOfficerEmail: String? = null,
    val licenseLimitStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
    val participationRegionStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
    val participationRegionDisplayName: String? = null,
    val participationRegions: List<BidNoticeParticipationRegionReadModel> = emptyList(),
    val industries: List<BidNoticeIndustryReadModel> = emptyList(),
    val noticeSourceVersionAt: OffsetDateTime? = null,
    val noticeLastFetchedAt: OffsetDateTime? = null,
    val siteExplanationAt: OffsetDateTime? = null,
    val siteExplanationSourceYn: Boolean? = null,
    val siteExplanationObserved: Boolean = false,
)

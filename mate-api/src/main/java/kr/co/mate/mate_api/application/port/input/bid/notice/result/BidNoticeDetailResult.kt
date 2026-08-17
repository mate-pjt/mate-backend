package kr.co.mate.mate_api.application.port.input.bid.notice.result

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 공고 상세 조회 use case 결과다.
 *
 * 화면 섹션 구조에 맞춰 header, amount, agencies, eligibility, schedule 등을 나누어 둔다.
 */
data class BidNoticeDetailResult(
    val id: Long,
    val sourceKey: SourceKey,
    val header: Header,
    val amount: Amount,
    val procedure: Procedure,
    val agencies: Agencies,
    val eligibility: Eligibility,
    val jointSupply: JointSupply,
    val schedule: Schedule,
    val originalNotice: OriginalNotice,
) {
    data class SourceKey(
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    data class Header(
        val noticeName: String,
        val bidType: BidType,
        val status: BidNoticeStatus,
        val noticeChangedAt: LocalDateTime?,
        val changeReason: String?,
        val noticeUrl: String?,
        val referenceNumber: String?,
    )

    data class Amount(
        val budgetAmount: Money?,
        val estimatedPrice: Money?,
        val vatAmount: Money?,
        val projectAmount: Money?,
        val projectAmountAvailability: BidNoticeValueAvailability,
        val priceDecisionMethod: String?,
        val basePrice: Money?,
        val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
        val baseAmountCollectionState: BidNoticeSectionCollectionState,
        val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
        val aValueCollectionState: BidNoticeSectionCollectionState,
        val lowerBoundRate: BigDecimal?,
        val pureConstructionCost: Money?,
        val pureConstructionCostAvailability: BidNoticeValueAvailability,
    )

    data class Procedure(
        val bidMethod: String?,
        val contractMethod: ContractMethod?,
        val successfulBidMethod: String?,
        val successfulBidMethodStandard: String?,
        val internationalBid: BooleanMetadata,
        val rebidAllowed: BooleanMetadata,
        val bidSecurityCreditorName: String?,
    )

    data class Agencies(
        val noticeAgency: NoticeAgency,
        val demandAgency: DemandAgency,
        val orderingRegionName: String?,
    )

    data class NoticeAgency(
        val name: String?,
        val officerName: String?,
        val officerPhone: String?,
        val officerEmail: String?,
    )

    data class DemandAgency(
        val name: String?,
        val officerEmail: String?,
    )

    data class Eligibility(
        val isLocalRestricted: Boolean,
        val isIndustryRestricted: Boolean,
        val isSiteExplanationRequired: Boolean,
        val isPqRequired: Boolean,
        val performanceCompetition: BooleanMetadata,
        val manufacturingRestriction: BooleanMetadata,
        val mutualMarketEntry: BooleanMetadata,
        val isDetailedBid: Boolean,
        val industries: List<Industry> = emptyList(),
        val licenseLimitStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
        val licenseLimitCollectionState: BidNoticeSectionCollectionState,
        val participationRegionStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
        val participationRegionCollectionState: BidNoticeSectionCollectionState,
        val participationRegionDisplayName: String? = null,
        val participationRegions: List<ParticipationRegion> = emptyList(),
    )

    data class JointSupply(
        val methodCode: String?,
        val methodName: String?,
        val agreementReceiptMethod: String?,
        val agreementReceiptType: BidNoticeJointSupplyAgreementReceiptType,
        val agreementDeadlineAt: LocalDateTime?,
        val agreementDeadlineAvailability: BidNoticeMetadataAvailability,
        val regionalMandatoryStatus: BidNoticeRegionalMandatoryStatus,
    )

    data class Schedule(
        val noticePublishedAt: LocalDateTime? = null,
        val bidQualificationRegistrationDeadlineAt: LocalDateTime? = null,
        val bidBeginAt: LocalDateTime?,
        val bidCloseAt: LocalDateTime?,
        val openAt: LocalDateTime?,
    )

    data class Industry(
        val code: String? = null,
        val name: String,
        val mappedToMaster: Boolean = false,
        val referenceStatus: BidNoticeIndustryReferenceStatus =
            if (mappedToMaster) BidNoticeIndustryReferenceStatus.ACTIVE else BidNoticeIndustryReferenceStatus.UNMAPPED,
        val sources: Set<BidNoticeIndustrySource> = setOf(BidNoticeIndustrySource.NOTICE_API),
    )

    data class ParticipationRegion(
        val name: String,
        val rawRegionName: String = name,
        val mappingStatus: BidNoticeParticipationRegionMappingStatus = BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT,
    )

    data class OriginalNotice(
        val available: Boolean,
        val noticeUrl: String?,
    )
}

data class BooleanMetadata(
    val value: Boolean?,
    val availability: BidNoticeMetadataAvailability,
) {
    init {
        if ((availability == BidNoticeMetadataAvailability.PROVIDED) != (value != null)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "Boolean 메타데이터 표시 상태와 값이 일치하지 않습니다.")
        }
    }
}

enum class BidNoticeMetadataAvailability {
    PROVIDED,
    NOT_PROVIDED,
    NOT_APPLICABLE,
}

enum class BidNoticeRegionalMandatoryStatus {
    APPLICABLE,
    REFER_TO_NOTICE,
    NOT_PROVIDED,
    NOT_APPLICABLE,
}

enum class BidNoticeJointSupplyAgreementReceiptType {
    ELECTRONIC,
    MANUAL,
    NOT_REQUIRED,
    REFER_TO_NOTICE,
    OTHER,
    NOT_PROVIDED,
}

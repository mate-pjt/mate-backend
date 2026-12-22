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
import java.time.OffsetDateTime
import java.util.Collections

/**
 * 공고 상세 조회 use case 결과다.
 *
 * 화면 섹션 구조에 맞춰 header, amount, agencies, eligibility, schedule 등을 나누어 둔다.
 */
data class BidNoticeDetailResult(
    val id: Long,
    val classificationContext: ClassificationContext,
    val sourceKey: SourceKey,
    val header: Header,
    val amount: Amount,
    val procedure: Procedure,
    val agencies: Agencies,
    val eligibility: Eligibility,
    val jointSupply: JointSupply,
    val schedule: Schedule,
    val originalNotice: OriginalNotice,
    val dataInfo: DataInfo = DataInfo(null, null),
) {
    /** 공고 상세가 사용하는 분류 범위와 선택값, 현재 알려진 전체 분류를 함께 전달한다. */
    class ClassificationContext(
        val scope: BidNoticeClassificationScope,
        val selectedBidClsfcNo: String?,
        classifications: List<Classification>,
    ) {
        val classifications: List<Classification> = Collections.unmodifiableList(ArrayList(classifications))
        val knownClassificationCount: Int = classifications.size

        init {
            val validNoticeScope =
                scope != BidNoticeClassificationScope.NOTICE ||
                    (selectedBidClsfcNo == null && this.classifications.isEmpty())
            val validClassificationScope =
                scope != BidNoticeClassificationScope.CLASSIFICATION ||
                    selectedBidClsfcNo == null ||
                    this.classifications.count { it.bidClsfcNo == selectedBidClsfcNo } == 1
            if (!validNoticeScope || !validClassificationScope) {
                throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "공고 상세 분류 문맥의 scope와 identity가 일치하지 않습니다.")
            }
        }
    }

    /** 물품·용역 공고의 실제 입찰분류번호 하나다. */
    data class Classification(
        val bidClsfcNo: String,
    )

    /** 공고 기본 원천의 버전 시각과 연결된 목록 원문의 최종 수집 시각이다. */
    data class DataInfo(
        val noticeSourceVersionAt: OffsetDateTime?,
        val noticeLastFetchedAt: OffsetDateTime?,
    )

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
        /** 기초금액(원). 단가계약은 소수일 수 있어 원 단위 정수만 받는 Money 대신 BigDecimal로 둔다. */
        val basePrice: BigDecimal?,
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
        val siteExplanationRequirement: BooleanMetadata = BooleanMetadata(null, BidNoticeMetadataAvailability.UNKNOWN),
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
        val siteExplanationAt: OffsetDateTime? = null,
        val siteExplanationAvailability: BidNoticeMetadataAvailability = BidNoticeMetadataAvailability.UNKNOWN,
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

/** 공고 전체 또는 입찰분류별로 상세 화면을 구성하는 application 범위다. */
enum class BidNoticeClassificationScope {
    NOTICE,
    CLASSIFICATION,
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
    UNKNOWN,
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

package kr.co.mate.mate_api.application.port.out.bid.notice.result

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
 * `bid_notices` 목록 row를 application service로 넘기기 위한 read model이다.
 *
 * jOOQ generated record 대신 이 타입을 반환해 persistence 구현 세부사항을 adapter 밖으로 숨긴다.
 */
data class BidNoticeSummaryReadModel(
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
    /** 기초금액(원). 단가계약은 소수일 수 있어 원 단위 정수만 받는 Money 대신 BigDecimal로 둔다. */
    val basePrice: BigDecimal?,
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
    val lowerBoundRate: BigDecimal?,
    val participationRegionStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
    val participationRegionPublishedStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
    val participationRegionDisplayName: String? = null,
    val participationRegions: List<BidNoticeParticipationRegionReadModel> = emptyList(),
    val licenseLimitPublishedStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
    val industries: List<BidNoticeIndustryReadModel> = emptyList(),
    val resultSummary: BidNoticeResultSummaryReadModel? = null,
)

/** 목록에서 상세 결과 API로 이동하기 전에 보여줄 최신 개찰·낙찰 결과 요약이다. */
data class BidNoticeResultSummaryReadModel(
    val bidResultId: Long,
    val rebidNo: String,
    val status: BidNoticeResultStatus,
    val plannedOpenAt: LocalDateTime?,
    val actualOpenAt: LocalDateTime?,
    val winnerName: String?,
    val successfulBidAmount: BigDecimal?,
    val successfulBidRate: BigDecimal?,
    val participantCount: Int?,
    val openingFirstPlace: BidNoticeOpeningFirstPlaceReadModel? = null,
)

/** 최신 개찰 회차의 실제 1순위 참여업체와 투찰률이다. */
data class BidNoticeOpeningFirstPlaceReadModel(
    val companyName: String?,
    val bidRate: BigDecimal?,
)

/** 면허제한 정규화 결과에서 공개 공고 화면에 표시할 업종이다. */
data class BidNoticeIndustryReadModel(
    val code: String?,
    val name: String,
    val mappedToMaster: Boolean,
    val referenceStatus: BidNoticeIndustryReferenceStatus =
        if (mappedToMaster) BidNoticeIndustryReferenceStatus.ACTIVE else BidNoticeIndustryReferenceStatus.UNMAPPED,
    val sources: Set<BidNoticeIndustrySource> = setOf(BidNoticeIndustrySource.NOTICE_API),
)

/**
 * 공고에 연결된 참가가능지역 한 건의 조회용 모델이다.
 *
 * 매칭 성공 여부와 무관하게 나라장터 원문 지역명을 보존하고, 화면 표시용 이름은 내부 지역명이 있으면 우선 사용한다.
 */
data class BidNoticeParticipationRegionReadModel(
    val name: String,
    val rawRegionName: String,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
)

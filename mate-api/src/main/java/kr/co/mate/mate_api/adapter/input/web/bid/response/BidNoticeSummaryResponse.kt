package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListRowKind
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLowerBoundRateStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * 목록 화면의 한 행 또는 카드에 필요한 공고 요약 응답이다.
 *
 * 상세 화면 전용 필드는 포함하지 않고, 현재 `bid_notices`에서 바로 보여줄 수 있는 값만 가진다.
 */
@Schema(description = "입찰공고 목록 항목")
data class BidNoticeSummaryResponse(
    @field:Schema(description = "backend 공고 ID", example = "123")
    val id: Long,
    @field:Schema(description = "나라장터 공고번호", example = "R25BK01252718")
    val bidNtceNo: String,
    @field:Schema(description = "나라장터 공고차수", example = "00")
    val bidNtceOrd: String,
    @field:Schema(description = "공고명", example = "대전보건대학교 혁신지원사업 학과 환경개선공사")
    val noticeName: String,
    @field:Schema(description = "공고 업무 구분", example = "CONSTRUCTION")
    val bidType: BidType,
    @field:Schema(description = "공고 상태", example = "NORMAL")
    val status: BidNoticeStatus,
    @field:Schema(description = "조회 시점 기준 진행 상태. 입찰 마감일이 없는 공고는 개찰일이 지나면 CLOSED입니다.", example = "OPEN")
    val progressState: BidNoticeProgressState,
    @field:Schema(description = "나라장터 공고 게시일시", example = "2026-07-01T09:00:00+09:00")
    val noticePublishedAt: OffsetDateTime?,
    @field:Schema(description = "입찰참가자격등록 마감일시", example = "2026-07-08T18:00:00+09:00")
    val bidQualificationRegistrationDeadlineAt: OffsetDateTime?,
    @field:Schema(description = "계약방법", example = "LIMITED")
    val contractMethod: ContractMethod?,
    @field:Schema(description = "공고기관명", example = "대전보건대학교")
    val noticeAgencyName: String?,
    @field:Schema(description = "수요기관명", example = "대전보건대학교")
    val demandAgencyName: String?,
    @field:Schema(description = "입찰 시작일시", example = "2026-06-25T10:00:00+09:00")
    val bidBeginAt: OffsetDateTime?,
    @field:Schema(description = "투찰 마감일시", example = "2026-07-01T10:00:00+09:00")
    val bidCloseAt: OffsetDateTime?,
    @field:Schema(description = "개찰일시", example = "2026-07-01T11:00:00+09:00")
    val openAt: OffsetDateTime?,
    @field:Schema(description = "배정예산", example = "83100000")
    val budgetAmount: Long?,
    @field:Schema(description = "추정가격", example = "80900909")
    val estimatedPrice: Long?,
    @field:Schema(description = "기초금액", example = "null")
    val basePrice: BigDecimal?,
    @field:Schema(description = "기초금액 공개 상태", example = "UNCHECKED")
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
    @field:Schema(description = "현재 기초금액 수집 진행 상태. 기존 공고 단위 목록에서는 null")
    val baseAmountCollectionState: BidNoticeSectionCollectionState? = null,
    @field:Schema(description = "A 획득 상태", example = "WAITING_BASE_AMOUNT")
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
    @field:Schema(description = "낙찰하한율", example = "87.745")
    val lowerBoundRate: BigDecimal?,
    @field:Schema(description = "나라장터 낙찰하한율 제공 상태", example = "PROVIDED")
    val lowerBoundRateStatus: BidNoticeLowerBoundRateStatus,
    @field:Schema(description = "마지막으로 정상 확인한 참가가능지역 게시 결과", example = "HAS_ROWS")
    val participationRegionStatus: BidNoticeEnrichmentStatus,
    @field:Schema(description = "마지막 정상 게시에 포함된 참가가능지역 수", example = "2")
    val participationRegionCount: Int,
    @field:Schema(description = "현재 참가가능지역 수집 진행 상태. 기존 공고 단위 목록에서는 null")
    val participationRegionCollectionState: BidNoticeSectionCollectionState?,
    @field:Schema(description = "목록 화면 표시용 참가가능지역 문구. NO_ROWS이면 지역 제한 없음으로 내려간다.", example = "대전광역시 외 1개")
    val participationRegionDisplayName: String?,
    @field:Schema(description = "목록 화면에 표시할 참가가능지역 목록")
    val participationRegions: List<ParticipationRegionSummaryResponse>,
    @field:Schema(description = "면허제한에서 선정한 목록 표시용 대표 업종")
    val representativeIndustry: IndustrySummaryResponse?,
    @field:Schema(description = "공고에 연결된 distinct 업종 수", example = "2")
    val industryCount: Int,
    @field:Schema(description = "마지막 정상 업종 게시 결과", example = "HAS_ROWS")
    val licenseLimitStatus: BidNoticeEnrichmentStatus?,
    @field:Schema(description = "현재 업종 수집 진행 상태. 기존 공고 단위 목록에서는 null")
    val licenseLimitCollectionState: BidNoticeSectionCollectionState?,
    @field:Schema(description = "최신 개찰·낙찰 결과 요약")
    val resultSummary: BidNoticeResultSummaryResponse?,
    @field:Schema(description = "분류 행 목록에서만 제공하는 현재 행 정보")
    val row: BidNoticeListRowResponse?,
)

/** 공개 목록의 한 카드가 공고 전체인지 특정 분류인지와 그 분류의 기초금액을 알려준다. */
data class BidNoticeListRowResponse(
    val kind: BidNoticeListRowKind,
    val bidClsfcNo: String?,
    val knownClassificationCount: Int,
    val baseAmount: BigDecimal?,
)

/** 결과 목록 카드에 표시할 최신 차수의 개찰·낙찰 정보다. */
data class BidNoticeResultSummaryResponse(
    val bidResultId: Long,
    val rebidNo: String,
    val status: BidNoticeResultStatus,
    val plannedOpenAt: OffsetDateTime?,
    val actualOpenAt: OffsetDateTime?,
    val winnerName: String?,
    val successfulBidAmount: BigDecimal?,
    val successfulBidRate: BigDecimal?,
    val participantCount: Int?,
    val openingFirstPlace: BidNoticeOpeningFirstPlaceResponse? = null,
)

/** 최신 개찰 회차의 실제 1순위 참여업체와 투찰률이다. */
data class BidNoticeOpeningFirstPlaceResponse(
    val companyName: String?,
    val bidRate: BigDecimal?,
)

data class IndustrySummaryResponse(
    val code: String?,
    val name: String,
    val mappedToMaster: Boolean,
    val referenceStatus: BidNoticeIndustryReferenceStatus,
    val sources: List<BidNoticeIndustrySource>,
)

/**
 * 목록 화면에 표시할 참가가능지역 한 건이다.
 */
data class ParticipationRegionSummaryResponse(
    @field:Schema(description = "화면 표시용 지역명", example = "대전광역시")
    val name: String,
    @field:Schema(description = "나라장터가 내려준 원문 지역명", example = "대전광역시")
    val rawRegionName: String,
    @field:Schema(description = "원문 지역명이 내부 지역 마스터와 매칭된 방식", example = "MATCHED_EXACT")
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
)

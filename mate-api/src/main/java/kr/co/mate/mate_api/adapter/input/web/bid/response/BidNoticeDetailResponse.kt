package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLowerBoundRateStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * 공고 상세 조회 API의 최상위 data payload다.
 *
 * 화면이 섹션 단위로 렌더링하기 쉽도록 원본키, 헤더, 금액, 기관, 참여자격, 일정, 첨부, 원문 정보를 나눠 내려준다.
 */
@Schema(description = "입찰공고 상세 조회 결과")
data class BidNoticeDetailResponse(
    @field:Schema(description = "backend 공고 ID", example = "123")
    val id: Long,
    @field:Schema(description = "나라장터 원본키")
    val sourceKey: SourceKeyResponse,
    @field:Schema(description = "상세 화면 헤더")
    val header: HeaderResponse,
    @field:Schema(description = "입찰 금액 요약")
    val amount: AmountResponse,
    @field:Schema(description = "공고/수요기관 정보")
    val agencies: AgenciesResponse,
    @field:Schema(description = "참여자격 요약")
    val eligibility: EligibilityResponse,
    @field:Schema(description = "입찰 일정")
    val schedule: ScheduleResponse,
    @field:Schema(description = "나라장터 원문 정보")
    val originalNotice: OriginalNoticeResponse,
) {
    data class SourceKeyResponse(
        @field:Schema(description = "나라장터 공고번호", example = "R25BK01252718")
        val bidNtceNo: String,
        @field:Schema(description = "나라장터 공고차수", example = "00")
        val bidNtceOrd: String,
    )

    data class HeaderResponse(
        @field:Schema(description = "공고명", example = "대전보건대학교 혁신지원사업 학과 환경개선공사")
        val noticeName: String,
        @field:Schema(description = "공고 업무 구분", example = "CONSTRUCTION")
        val bidType: BidType,
        @field:Schema(description = "공고 상태", example = "NORMAL")
        val status: BidNoticeStatus,
        @field:Schema(description = "나라장터가 제공한 공고 변경·취소 시각", example = "2026-08-11T14:30:00+09:00")
        val noticeChangedAt: OffsetDateTime?,
        @field:Schema(description = "나라장터가 제공한 공고 변경·취소 사유", example = "공동수급협정서 접수 여부 변경")
        val changeReason: String?,
        @field:Schema(description = "나라장터 공고 URL", example = "https://www.g2b.go.kr")
        val noticeUrl: String?,
    )

    data class AmountResponse(
        @field:Schema(description = "배정예산", example = "83100000")
        val budgetAmount: Long?,
        @field:Schema(description = "추정가격", example = "80900909")
        val estimatedPrice: Long?,
        @field:Schema(description = "기초금액", example = "null")
        val basePrice: Long?,
        @field:Schema(description = "기초금액 공개 상태", example = "UNCHECKED")
        val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
        @field:Schema(description = "A 획득 상태", example = "WAITING_BASE_AMOUNT")
        val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
        @field:Schema(description = "낙찰하한율", example = "87.745")
        val lowerBoundRate: BigDecimal?,
        @field:Schema(description = "나라장터 낙찰하한율 제공 상태", example = "PROVIDED")
        val lowerBoundRateStatus: BidNoticeLowerBoundRateStatus,
        @field:Schema(description = "순공사비", example = "10355375")
        val pureConstructionCost: Long?,
    )

    data class AgenciesResponse(
        @field:Schema(description = "공고기관과 해당 공고 담당자")
        val noticeAgency: NoticeAgencyResponse,
        @field:Schema(description = "수요기관과 공식 응답의 담당자 이메일")
        val demandAgency: DemandAgencyResponse,
        @field:Schema(description = "발주 지역명", example = "대전광역시")
        val orderingRegionName: String?,
    )

    data class NoticeAgencyResponse(
        @field:Schema(description = "공고기관명", example = "조달청 대전지방조달청")
        val name: String?,
        @field:Schema(description = "공고기관 담당자명", example = "홍길동")
        val officerName: String?,
        @field:Schema(description = "공고기관 담당자 전화번호", example = "042-000-0000")
        val officerPhone: String?,
        @field:Schema(description = "공고기관 담당자 이메일", example = "officer@example.go.kr")
        val officerEmail: String?,
    )

    data class DemandAgencyResponse(
        @field:Schema(description = "수요기관명", example = "한국농어촌공사 충남지역본부 서천지사")
        val name: String?,
        @field:Schema(description = "수요기관 담당자 이메일", example = "null")
        val officerEmail: String?,
    )

    data class EligibilityResponse(
        @field:Schema(description = "지역 제한 여부", example = "true")
        val isLocalRestricted: Boolean,
        @field:Schema(description = "업종 제한 여부", example = "false")
        val isIndustryRestricted: Boolean,
        @field:Schema(description = "현장설명 필요 여부", example = "false")
        val isSiteExplanationRequired: Boolean,
        @field:Schema(description = "공동수급 필수 여부", example = "false")
        val isJointVentureMandatory: Boolean,
        @field:Schema(description = "PQ 필요 여부", example = "false")
        val isPqRequired: Boolean,
        @field:Schema(description = "실적 제한 여부", example = "false")
        val isPerformanceRecordRequired: Boolean,
        @field:Schema(description = "상호시장 진출 허용 여부", example = "false")
        val isCrossMarketAllowed: Boolean,
        @field:Schema(description = "내역입찰 여부", example = "false")
        val isDetailedBid: Boolean,
        @field:Schema(description = "입찰 방식", example = "전자입찰")
        val bidMethod: String?,
        @field:Schema(description = "계약 방식", example = "LIMITED")
        val contractMethod: ContractMethod?,
        @field:Schema(description = "낙찰자 결정 방식", example = "적격심사")
        val successfulBidMethod: String?,
        @field:Schema(description = "공동수급 방식", example = "공동이행")
        val jointVentureMethod: String?,
        @field:Schema(description = "참여 가능 업종. 후속 수집 전까지 빈 배열이다.")
        val industries: List<IndustryResponse>,
        @field:Schema(description = "면허제한·업종 수집 상태", example = "HAS_ROWS")
        val licenseLimitStatus: BidNoticeEnrichmentStatus,
        @field:Schema(description = "참가가능지역 수집 상태", example = "HAS_ROWS")
        val participationRegionStatus: BidNoticeEnrichmentStatus,
        @field:Schema(description = "상세 화면 표시용 참가가능지역 문구. NO_ROWS이면 지역 제한 없음으로 내려간다.", example = "대전광역시 외 1개")
        val participationRegionDisplayName: String?,
        @field:Schema(description = "참여 가능 지역")
        val participationRegions: List<ParticipationRegionResponse>,
    )

    data class ScheduleResponse(
        @field:Schema(description = "나라장터 공고 게시일시", example = "2026-07-01T09:00:00+09:00")
        val noticePublishedAt: OffsetDateTime?,
        @field:Schema(description = "입찰참가자격등록 마감일시", example = "2026-07-08T18:00:00+09:00")
        val bidQualificationRegistrationDeadlineAt: OffsetDateTime?,
        @field:Schema(description = "입찰 시작일시", example = "2026-06-25T10:00:00+09:00")
        val bidBeginAt: OffsetDateTime?,
        @field:Schema(description = "투찰 마감일시", example = "2026-07-01T10:00:00+09:00")
        val bidCloseAt: OffsetDateTime?,
        @field:Schema(description = "개찰일시", example = "2026-07-01T11:00:00+09:00")
        val openAt: OffsetDateTime?,
    )

    data class IndustryResponse(
        @field:Schema(description = "나라장터 업종 코드", example = "0037")
        val code: String?,
        @field:Schema(description = "업종명", example = "실내건축공사업")
        val name: String,
        @field:Schema(description = "내부 업종 마스터와 매핑되었는지", example = "true")
        val mappedToMaster: Boolean,
        @field:Schema(description = "업종 마스터 참조 상태", example = "ACTIVE")
        val referenceStatus: BidNoticeIndustryReferenceStatus,
        @field:Schema(description = "최종 업종에 포함된 근거")
        val sources: List<BidNoticeIndustrySource>,
    )

    data class ParticipationRegionResponse(
        @field:Schema(description = "화면 표시용 지역명", example = "대전광역시")
        val name: String,
        @field:Schema(description = "나라장터가 내려준 원문 지역명", example = "대전광역시")
        val rawRegionName: String,
        @field:Schema(description = "원문 지역명이 내부 지역 마스터와 매칭된 방식", example = "MATCHED_EXACT")
        val mappingStatus: BidNoticeParticipationRegionMappingStatus,
    )

    data class OriginalNoticeResponse(
        @field:Schema(description = "원문 미리보기 가능 여부. 1차에서는 false다.", example = "false")
        val available: Boolean,
        @field:Schema(description = "나라장터 공고 URL", example = "https://www.g2b.go.kr")
        val noticeUrl: String?,
    )
}

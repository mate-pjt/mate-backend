package kr.co.mate.mate_api.adapter.input.web.bid.response

import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeJointSupplyAgreementReceiptType
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeMetadataAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeRegionalMandatoryStatus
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
 * 화면이 섹션 단위로 렌더링하기 쉽도록 원본키, 헤더, amount, procedure, agencies, eligibility, jointSupply, schedule, 원문 정보를 나눠 내려준다.
 */
@Schema(description = "입찰공고 상세 조회 결과")
data class BidNoticeDetailResponse(
    @field:Schema(description = "backend 공고 ID", example = "123")
    val id: Long,
    @field:Schema(description = "공고 상세의 입찰분류 범위와 현재 선택")
    val classificationContext: ClassificationContextResponse,
    @field:Schema(description = "나라장터 원본키")
    val sourceKey: SourceKeyResponse,
    @field:Schema(description = "상세 화면 헤더")
    val header: HeaderResponse,
    @field:Schema(description = "입찰 금액 요약")
    val amount: AmountResponse,
    @field:Schema(description = "입찰 절차")
    val procedure: ProcedureResponse,
    @field:Schema(description = "공고/수요기관 정보")
    val agencies: AgenciesResponse,
    @field:Schema(description = "참여자격 요약")
    val eligibility: EligibilityResponse,
    @field:Schema(description = "공동수급 정보")
    val jointSupply: JointSupplyResponse,
    @field:Schema(description = "입찰 일정")
    val schedule: ScheduleResponse,
    @field:Schema(description = "나라장터 원문 정보")
    val originalNotice: OriginalNoticeResponse,
    @field:Schema(description = "공고 기본 원천 기준·수집 시각")
    val dataInfo: DataInfoResponse,
) {
    /** 상세 화면이 공고 전체인지 분류별인지와 현재 알려진 전체 분류를 표현한다. */
    data class ClassificationContextResponse(
        val scope: BidNoticeClassificationScopeResponse,
        val selectedBidClsfcNo: String?,
        val knownClassificationCount: Int,
        val classifications: List<ClassificationResponse>,
    )

    /** HTTP 응답에 포함되는 실제 입찰분류번호 하나다. */
    data class ClassificationResponse(
        val bidClsfcNo: String,
    )

    /** 공고 기본 목록 원천의 버전과 수집 시각이다. */
    data class DataInfoResponse(
        @field:Schema(description = "공고 기본 원천 기준 시각. 변경일 우선, 없으면 등록일. 저장값 없으면 null")
        val noticeSourceVersionAt: OffsetDateTime?,
        @field:Schema(description = "연결된 기본 목록 원문의 마지막 수집 시각. 모든 보강 수집 완료 시각은 아님")
        val noticeLastFetchedAt: OffsetDateTime?,
    )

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
        @field:Schema(description = "나라장터 참조번호")
        val referenceNumber: String?,
    )

    data class AmountResponse(
        @field:Schema(description = "공사 예산금액 또는 물품·용역 배정예산금액", example = "83100000")
        val budgetAmount: Long?,
        @field:Schema(description = "추정가격", example = "80900909")
        val estimatedPrice: Long?,
        @field:Schema(description = "부가가치세")
        val vatAmount: Long?,
        @field:Schema(description = "추정가격과 부가가치세의 합")
        val projectAmount: Long?,
        val projectAmountAvailability: BidNoticeValueAvailability,
        @field:Schema(description = "예정가격 결정방법")
        val priceDecisionMethod: String?,
        @field:Schema(description = "기초금액", example = "null")
        val basePrice: BigDecimal?,
        @field:Schema(description = "기초금액 공개 상태", example = "UNCHECKED")
        val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus,
        val baseAmountCollectionState: BidNoticeSectionCollectionState,
        @field:Schema(description = "A 획득 상태", example = "WAITING_BASE_AMOUNT")
        val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus,
        val aValueCollectionState: BidNoticeSectionCollectionState,
        @field:Schema(description = "낙찰하한율", example = "87.745")
        val lowerBoundRate: BigDecimal?,
        @field:Schema(description = "나라장터 낙찰하한율 제공 상태", example = "PROVIDED")
        val lowerBoundRateStatus: BidNoticeLowerBoundRateStatus,
        @field:Schema(description = "순공사비", example = "10355375")
        val pureConstructionCost: Long?,
        val pureConstructionCostAvailability: BidNoticeValueAvailability,
    )

    data class ProcedureResponse(
        val bidMethod: String?,
        val contractMethod: ContractMethod?,
        val successfulBidMethod: String?,
        val successfulBidMethodStandard: String?,
        val internationalBid: BooleanMetadataResponse,
        val rebidAllowed: BooleanMetadataResponse,
        val bidSecurityCreditorName: String?,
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

    @Schema(requiredProperties = ["isLocalRestricted", "isIndustryRestricted"])
    data class EligibilityResponse(
        @get:JsonProperty("isLocalRestricted")
        @get:Schema(
            name = "isLocalRestricted",
            description =
                "마지막 정상 참가가능지역 수집으로 확정한 지역 제한 여부. " +
                    "정상 수집 이력이 없을 때 false는 기존 계약 유지를 위한 기본값이며 participationRegionCollectionState와 함께 해석한다.",
            example = "true",
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        val isLocalRestricted: Boolean,
        @get:JsonProperty("isIndustryRestricted")
        @get:Schema(
            name = "isIndustryRestricted",
            description =
                "마지막 정상 면허제한 수집으로 확정한 업종 제한 여부. " +
                    "정상 수집 이력이 없을 때 false는 기존 계약 유지를 위한 기본값이며 licenseLimitCollectionState와 함께 해석한다.",
            example = "false",
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        val isIndustryRestricted: Boolean,
        @get:JsonProperty("isSiteExplanationRequired")
        @get:Schema(
            name = "isSiteExplanationRequired",
            description = "원천 공고설명여부의 호환값이며 필수 참석 또는 참가자격 판정이 아님. 미확인 시 false일 수 있음",
            example = "false",
        )
        val isSiteExplanationRequired: Boolean,
        @field:Schema(
            description =
                "원천 공고설명 여부. PROVIDED는 Y=true 또는 N=false, UNKNOWN은 value=null인 미확인 상태다. " +
                    "필수 참석 또는 참가자격 판정이 아니다.",
        )
        val siteExplanationRequirement: BooleanMetadataResponse,
        @field:Schema(description = "PQ 필요 여부", example = "false")
        val isPqRequired: Boolean,
        val performanceCompetition: BooleanMetadataResponse,
        val manufacturingRestriction: BooleanMetadataResponse,
        val mutualMarketEntry: BooleanMetadataResponse,
        @field:Schema(description = "내역입찰 여부", example = "false")
        val isDetailedBid: Boolean,
        @field:Schema(description = "참여 가능 업종. 후속 수집 전까지 빈 배열이다.")
        val industries: List<IndustryResponse>,
        @field:Schema(description = "면허제한·업종 수집 상태", example = "HAS_ROWS")
        val licenseLimitStatus: BidNoticeEnrichmentStatus,
        val licenseLimitCollectionState: BidNoticeSectionCollectionState,
        @field:Schema(description = "참가가능지역 수집 상태", example = "HAS_ROWS")
        val participationRegionStatus: BidNoticeEnrichmentStatus,
        val participationRegionCollectionState: BidNoticeSectionCollectionState,
        @field:Schema(description = "상세 화면 표시용 참가가능지역 문구. NO_ROWS이면 지역 제한 없음으로 내려간다.", example = "대전광역시 외 1개")
        val participationRegionDisplayName: String?,
        @field:Schema(description = "참여 가능 지역")
        val participationRegions: List<ParticipationRegionResponse>,
    )

    data class BooleanMetadataResponse(
        val value: Boolean?,
        val availability: BidNoticeMetadataAvailability,
    )

    data class JointSupplyResponse(
        val methodCode: String?,
        val methodName: String?,
        val agreementReceiptMethod: String?,
        val agreementReceiptType: BidNoticeJointSupplyAgreementReceiptType,
        val agreementDeadlineAt: OffsetDateTime?,
        val agreementDeadlineAvailability: BidNoticeMetadataAvailability,
        val regionalMandatoryStatus: BidNoticeRegionalMandatoryStatus,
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
        @field:Schema(description = "공사·용역 원천 설명회 실시일시. null은 불필요를 뜻하지 않음")
        val siteExplanationAt: OffsetDateTime?,
        @field:Schema(
            description =
                "PROVIDED는 원천 일시 제공, NOT_PROVIDED는 공사·용역 기본 원천에 일시가 없음, " +
                    "UNKNOWN은 과거 미수집이나 물품 원천 미제공 등 미확인 상태다. " +
                    "null을 불필요 또는 일시 미정으로 추정할 수 없다.",
        )
        val siteExplanationAvailability: BidNoticeMetadataAvailability,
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

/** HTTP 상세 응답이 표현하는 공고 전체 또는 입찰분류별 범위다. */
enum class BidNoticeClassificationScopeResponse {
    NOTICE,
    CLASSIFICATION,
}

package kr.co.mate.mate_api.application.port.out.bid.notice.result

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
    val participationRegions: List<BidNoticeParticipationRegionReadModel> = emptyList(),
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

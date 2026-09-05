package kr.co.mate.mate_api.application.port.out.bid.notice.command

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.OffsetDateTime

/**
 * 정규화를 마친 현재 공고를 조건부 저장하기 위해 persistence port에 전달하는 값이다.
 *
 * `sourceVersionAt`은 저장 최신성 기준이고 `noticeChangedAt`은 사용자 표시용 변경·취소 시각이다.
 * 재공고 여부와 이전 공고번호는 이후 원문에서 빠져도 이미 확인한 이력을 지우지 않는 저장 입력이다.
 */
data class BidNoticeUpsertCommand(
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val sourceVersionAt: OffsetDateTime,
    val noticeName: String,
    val noticePublishedAt: OffsetDateTime? = null,
    val bidQualificationRegistrationDeadlineAt: OffsetDateTime? = null,
    val bidType: BidType = BidType.CONSTRUCTION,
    val status: BidNoticeStatus = BidNoticeStatus.NORMAL,
    val noticeChangedAt: OffsetDateTime? = null,
    val changeReason: String? = null,
    val isReannouncement: Boolean = false,
    val previousBidNoticeNo: String? = null,
    val bidBeginDate: LocalDateTime? = null,
    val bidEndDate: LocalDateTime? = null,
    val openDate: LocalDateTime? = null,
    val orderAgencyName: String? = null,
    val noticeAgencyOfficerName: String? = null,
    val noticeAgencyOfficerPhone: String? = null,
    val noticeAgencyOfficerEmail: String? = null,
    val demandAgencyName: String? = null,
    val demandAgencyOfficerEmail: String? = null,
    val orderingRegionId: Long? = null,
    val orderingRegionName: String? = null,
    val amountMetadata: BidNoticeAmountMetadata = BidNoticeAmountMetadata(),
    val procedureMetadata: BidNoticeProcedureMetadata = BidNoticeProcedureMetadata(),
    val eligibilityMetadata: BidNoticeEligibilityMetadata = BidNoticeEligibilityMetadata(),
    val jointSupplyMetadata: BidNoticeJointSupplyMetadata = BidNoticeJointSupplyMetadata(),
    val contractMethod: ContractMethod? = null,
    val successfulBidMethod: String? = null,
    val lowerBoundRate: BigDecimal? = null,
    val isSiteExplanationRequired: Boolean = false,
    val isPqRequired: Boolean = false,
    val isDetailedBid: Boolean = false,
    val bidMethod: String? = null,
    val noticeUrl: String? = null,
) {
    val key: BidNoticeSourceKey
        get() = BidNoticeSourceKey(bidNtceNo, bidNtceOrd)
}

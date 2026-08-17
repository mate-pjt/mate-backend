package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * 정규화 가능한 나라장터 공고 원본 item이다.
 *
 * parser가 외부 상태와 정정 정보를 검산해 도메인 값으로 준비하며, 저장 mapper는 원문 본문의 나머지 필드만 변환한다.
 */
data class NaraBidNoticeListParsedItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidType: BidType,
    val sourceVersionAt: OffsetDateTime,
    val noticeName: String,
    val noticePublishedAt: OffsetDateTime,
    val qualificationRegistrationDeadlineAt: OffsetDateTime?,
    val contractMethod: ContractMethod,
    val successfulBidMethod: String?,
    val lowerBoundRate: BigDecimal? = null,
    val amountMetadata: BidNoticeAmountMetadata = BidNoticeAmountMetadata(),
    val procedureMetadata: BidNoticeProcedureMetadata = BidNoticeProcedureMetadata(),
    val eligibilityMetadata: BidNoticeEligibilityMetadata = BidNoticeEligibilityMetadata(),
    val jointSupplyMetadata: BidNoticeJointSupplyMetadata = BidNoticeJointSupplyMetadata(),
    val status: BidNoticeStatus,
    val noticeChangedAt: OffsetDateTime?,
    val changeReason: String?,
    val sourceItemKey: String,
    val attachments: List<NaraBidNoticeListParsedAttachment> = emptyList(),
    val rawItemJson: JsonNode,
    val noticeAgencyOfficerName: String? = null,
    val noticeAgencyOfficerPhone: String? = null,
    val noticeAgencyOfficerEmail: String? = null,
    val demandAgencyOfficerEmail: String? = null,
    val noticeUrl: String? = null,
)

data class NaraBidNoticeListParsedAttachment(
    val fileOrder: Int,
    val fileName: String,
    val fileUrl: String,
)

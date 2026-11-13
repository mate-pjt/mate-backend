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
 * 필수 값과 형식을 확인해 저장 요청으로 바꿀 수 있는 나라장터 공고 한 건이다.
 *
 * parser가 외부 상태와 정정 정보를 검산해 도메인 값으로 준비하며, 저장 mapper는 원문 본문의 나머지 필드만 변환한다.
 *
 * @property isReannouncement 공식 재공고 값이 있으면 그 값을 따르고, 없으면 공고 종류로 확인한 재공고 이력
 * @property previousBidNoticeNo 원문이 명시한 이전 공고번호를 공백·길이 규칙에 맞춰 정규화한 값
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
    val isReannouncement: Boolean = false,
    val previousBidNoticeNo: String? = null,
    val sourceItemKey: String,
    val attachments: List<NaraBidNoticeListParsedAttachment> = emptyList(),
    val rawItemJson: JsonNode,
    val noticeAgencyOfficerName: String? = null,
    val noticeAgencyOfficerPhone: String? = null,
    val noticeAgencyOfficerEmail: String? = null,
    val demandAgencyOfficerEmail: String? = null,
    val noticeUrl: String? = null,
    /** 제한경쟁의 명시적 1~7등급. 등급이 없는 표기는 null이다. */
    val contractMethodGrade: Int? = null,
    /** 공백 제거 전 계약방법 원문이며 기존 생성자가 생략하면 null이다. */
    val contractMethodRaw: String? = null,
    val siteExplanationAt: OffsetDateTime? = null,
    val siteExplanationSourceYn: Boolean? = null,
    val siteExplanationObserved: Boolean = false,
)

data class NaraBidNoticeListParsedAttachment(
    val fileOrder: Int,
    val fileName: String,
    val fileUrl: String,
)

package kr.co.mate.mate_api.adapter.out.persistence.bid.mapper

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Record
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * jOOQ `bid_notices` record를 목록 조회 read model로 바꾼다.
 *
 * `BidNoticeQueryPersistenceAdapter.findPage`가 DB row를 adapter 밖으로 내보내기 직전에 사용한다.
 */
fun Record.toSummaryReadModel(zoneId: ZoneId): BidNoticeSummaryReadModel {
    val bidType = this[BID_NOTICES.BID_TYPE].toEnum<BidType>("저장된 공고 유형이 올바르지 않습니다.")
    val amountState = toAmountState(bidType)
    return BidNoticeSummaryReadModel(
        id = required(this[BID_NOTICES.ID], "저장된 공고 ID가 없습니다."),
        bidNtceNo = required(this[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다."),
        bidNtceOrd = required(this[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다."),
        noticeName = required(this[BID_NOTICES.NOTICE_NAME], "저장된 공고명이 없습니다."),
        bidType = bidType,
        status = this[BID_NOTICES.STATUS].toEnum<BidNoticeStatus>("저장된 공고 상태가 올바르지 않습니다."),
        noticePublishedAt = this[BID_NOTICES.NOTICE_PUBLISHED_AT].toApplicationLocalDateTime(zoneId),
        bidQualificationRegistrationDeadlineAt =
            this[BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT].toApplicationLocalDateTime(zoneId),
        contractMethod = this[BID_NOTICES.CONTRACT_METHOD].toNullableEnum<ContractMethod>("저장된 계약 방식이 올바르지 않습니다."),
        noticeAgencyName = this[BID_NOTICES.ORDER_AGENCY_NAME],
        demandAgencyName = this[BID_NOTICES.DEMAND_AGENCY_NAME],
        bidBeginAt = this[BID_NOTICES.BID_BEGIN_DATE].toApplicationLocalDateTime(zoneId),
        bidCloseAt = this[BID_NOTICES.BID_END_DATE].toApplicationLocalDateTime(zoneId),
        openAt = this[BID_NOTICES.OPEN_DATE].toApplicationLocalDateTime(zoneId),
        budgetAmount = this[BID_NOTICES.BUDGET_AMOUNT]?.let { Money.wons(it) },
        estimatedPrice = this[BID_NOTICES.ESTIMATED_PRICE]?.let { Money.wons(it) },
        basePrice = amountState.baseAmount?.let { Money.wons(it) },
        baseAmountPublicationStatus = amountState.publicationStatus,
        aValueAcquisitionStatus = amountState.acquisitionStatus,
        lowerBoundRate = this[BID_NOTICES.LOWER_BOUND_RATE],
    )
}

/**
 * jOOQ `bid_notices` record를 상세 조회 read model로 바꾼다.
 *
 * DB row 하나를 화면 섹션 구조로 나누기 전의 application read model로 접어 넣는다.
 */
fun Record.toDetailReadModel(zoneId: ZoneId): BidNoticeDetailReadModel {
    val bidType = this[BID_NOTICES.BID_TYPE].toEnum<BidType>("저장된 공고 유형이 올바르지 않습니다.")
    val amountState = toAmountState(bidType)
    return BidNoticeDetailReadModel(
        id = required(this[BID_NOTICES.ID], "저장된 공고 ID가 없습니다."),
        bidNtceNo = required(this[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다."),
        bidNtceOrd = required(this[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다."),
        noticeName = required(this[BID_NOTICES.NOTICE_NAME], "저장된 공고명이 없습니다."),
        bidType = bidType,
        status = this[BID_NOTICES.STATUS].toEnum<BidNoticeStatus>("저장된 공고 상태가 올바르지 않습니다."),
        noticePublishedAt = this[BID_NOTICES.NOTICE_PUBLISHED_AT].toApplicationLocalDateTime(zoneId),
        bidQualificationRegistrationDeadlineAt =
            this[BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT].toApplicationLocalDateTime(zoneId),
        noticeSourceVersionAt = this[BID_NOTICES.SOURCE_VERSION_AT],
        siteExplanationAt = this[BID_NOTICES.SITE_EXPLANATION_AT],
        siteExplanationSourceYn = this[BID_NOTICES.SITE_EXPLANATION_SOURCE_YN],
        siteExplanationObserved = this[BID_NOTICES.SITE_EXPLANATION_OBSERVED] ?: false,
        noticeChangedAt = this[BID_NOTICES.NOTICE_CHANGED_AT].toApplicationLocalDateTime(zoneId),
        changeReason = this[BID_NOTICES.CHANGE_REASON],
        bidBeginAt = this[BID_NOTICES.BID_BEGIN_DATE].toApplicationLocalDateTime(zoneId),
        bidCloseAt = this[BID_NOTICES.BID_END_DATE].toApplicationLocalDateTime(zoneId),
        openAt = this[BID_NOTICES.OPEN_DATE].toApplicationLocalDateTime(zoneId),
        noticeAgencyName = this[BID_NOTICES.ORDER_AGENCY_NAME],
        noticeAgencyOfficerName = this[BID_NOTICES.NOTICE_AGENCY_OFFICER_NAME],
        noticeAgencyOfficerPhone = this[BID_NOTICES.NOTICE_AGENCY_OFFICER_PHONE],
        noticeAgencyOfficerEmail = this[BID_NOTICES.NOTICE_AGENCY_OFFICER_EMAIL],
        demandAgencyName = this[BID_NOTICES.DEMAND_AGENCY_NAME],
        demandAgencyOfficerEmail = this[BID_NOTICES.DEMAND_AGENCY_OFFICER_EMAIL],
        orderingRegionName = this[BID_NOTICES.ORDERING_REGION_NAME],
        amountMetadata =
            BidNoticeAmountMetadata(
                budgetAmount = this[BID_NOTICES.BUDGET_AMOUNT]?.let { Money.wons(it) },
                estimatedPrice = this[BID_NOTICES.ESTIMATED_PRICE]?.let { Money.wons(it) },
                vatAmount = this[BID_NOTICES.VAT_AMOUNT]?.let { Money.wons(it) },
                priceDecisionMethodName = this[BID_NOTICES.PRICE_DECISION_METHOD_NAME],
            ),
        procedureMetadata =
            BidNoticeProcedureMetadata(
                referenceNumber = this[BID_NOTICES.REFERENCE_NUMBER],
                successfulBidMethodStandard = this[BID_NOTICES.SUCCESSFUL_BID_METHOD_STANDARD],
                internationalBid = this[BID_NOTICES.INTERNATIONAL_BID],
                rebidAllowed = this[BID_NOTICES.REBID_ALLOWED],
                bidSecurityCreditorName = this[BID_NOTICES.BID_SECURITY_CREDITOR_NAME],
            ),
        eligibilityMetadata =
            BidNoticeEligibilityMetadata(
                performanceCompetition = this[BID_NOTICES.PERFORMANCE_COMPETITION],
                manufacturingRestrictionRequired = this[BID_NOTICES.MANUFACTURING_RESTRICTION_REQUIRED],
                mutualMarketEntryAllowed = this[BID_NOTICES.MUTUAL_MARKET_ENTRY_ALLOWED],
            ),
        jointSupplyMetadata =
            BidNoticeJointSupplyMetadata(
                methodCode = this[BID_NOTICES.JOINT_SUPPLY_METHOD_CODE],
                methodName = this[BID_NOTICES.JOINT_SUPPLY_METHOD_NAME],
                agreementReceiptMethod = this[BID_NOTICES.JOINT_SUPPLY_AGREEMENT_RECEIPT_METHOD],
                agreementDeadlineAt = this[BID_NOTICES.JOINT_SUPPLY_AGREEMENT_DEADLINE_AT].toApplicationLocalDateTime(zoneId),
                regionalMandatoryRule =
                    this[BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE]
                        .toNullableEnum<RegionalMandatoryJointContractRule>("저장된 지역의무공동도급 규칙이 올바르지 않습니다."),
            ),
        basePrice = amountState.baseAmount?.let { Money.wons(it) },
        baseAmountPublicationStatus = amountState.publicationStatus,
        aValueAcquisitionStatus = amountState.acquisitionStatus,
        contractMethod = this[BID_NOTICES.CONTRACT_METHOD].toNullableEnum<ContractMethod>("저장된 계약 방식이 올바르지 않습니다."),
        successfulBidMethod = this[BID_NOTICES.SUCCESSFUL_BID_METHOD],
        lowerBoundRate = this[BID_NOTICES.LOWER_BOUND_RATE],
        pureConstructionCost = amountState.pureConstructionCost?.let { Money.wons(it) },
        isLocalRestricted = this[BID_NOTICES.IS_LOCAL_RESTRICTED] ?: false,
        isIndustryRestricted = this[BID_NOTICES.IS_INDUSTRY_RESTRICTED] ?: false,
        isSiteExplanationRequired = this[BID_NOTICES.IS_SITE_EXPLANATION_REQUIRED] ?: false,
        isPqRequired = this[BID_NOTICES.IS_PQ_REQUIRED] ?: false,
        isDetailedBid = this[BID_NOTICES.IS_DETAILED_BID] ?: false,
        bidMethod = this[BID_NOTICES.BID_METHOD],
        noticeUrl = this[BID_NOTICES.NOTICE_URL],
    )
}

private fun Record.toAmountState(bidType: BidType): AmountState {
    val publicationStatus =
        this[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS]
            .toEnum<BidNoticeBaseAmountPublicationStatus>("공고 기초금액 공개 상태가 없거나 올바르지 않습니다.")
    val acquisitionStatus =
        this[BID_NOTICE_A_VALUES.ACQUISITION_STATUS]
            .toEnum<BidNoticeAValueAcquisitionStatus>("공고 A 획득 상태가 없거나 올바르지 않습니다.")
    val baseAmount = this[BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT]
    val sourceInputAt = this[BID_NOTICE_BASE_AMOUNTS.SOURCE_INPUT_AT]
    val lastSourcePayloadId = this[BID_NOTICE_BASE_AMOUNTS.SOURCE_PAYLOAD_ID]

    if (bidType == BidType.CONSTRUCTION) {
        when (publicationStatus) {
            BidNoticeBaseAmountPublicationStatus.PUBLISHED -> {
                required(baseAmount, "공개된 공사 NOTICE 기초금액 값이 없습니다.")
                required(sourceInputAt, "공개된 공사 NOTICE 기초금액의 입력일시가 없습니다.")
                required(lastSourcePayloadId, "공개된 공사 NOTICE 기초금액의 원문 근거가 없습니다.")
            }
            else -> if (baseAmount != null) persistenceError("미공개 공사 NOTICE 기초금액 상태에 금액이 존재합니다.")
        }
    }

    return AmountState(
        publicationStatus = publicationStatus,
        acquisitionStatus = acquisitionStatus,
        baseAmount = baseAmount.takeIf { bidType == BidType.CONSTRUCTION },
        pureConstructionCost = this[BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST].takeIf { bidType == BidType.CONSTRUCTION },
    )
}

private data class AmountState(
    val publicationStatus: BidNoticeBaseAmountPublicationStatus,
    val acquisitionStatus: BidNoticeAValueAcquisitionStatus,
    val baseAmount: Long?,
    val pureConstructionCost: Long?,
)

private fun OffsetDateTime?.toApplicationLocalDateTime(zoneId: ZoneId) = this?.atZoneSameInstant(zoneId)?.toLocalDateTime()

private inline fun <reified T : Enum<T>> String?.toEnum(message: String): T {
    val value = required(this, message)
    return try {
        enumValueOf<T>(value)
    } catch (exception: IllegalArgumentException) {
        persistenceError(message)
    }
}

private inline fun <reified T : Enum<T>> String?.toNullableEnum(message: String): T? =
    this?.let { value ->
        try {
            enumValueOf<T>(value)
        } catch (exception: IllegalArgumentException) {
            persistenceError(message)
        }
    }

private fun <T : Any> required(
    value: T?,
    message: String,
): T = value ?: persistenceError(message)

private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

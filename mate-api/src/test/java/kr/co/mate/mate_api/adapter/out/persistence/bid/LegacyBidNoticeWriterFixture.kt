package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Query
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import java.time.Clock
import java.time.LocalDateTime
import java.time.OffsetDateTime

/**
 * 실제 old f3e8f8d55a4827230269d5a0e5f6da195deebd2d의 INSERT/UPDATE/마감 CASE를 그대로 옮긴 fixture.
 * 원본: adapter/out/persistence/bid/BidNoticePersistenceAdapter.kt
 * 원본 전체 파일 SHA256: 9fcca0d108f7df20cf9794c263ff0a9e871c30bbd9f0999e0e08fa53b1153c18
 * 아래 SQL builder 본문은 해당 commit과 공백 이외에 동일하다. 새 상세 컬럼을 쓰지 않는다.
 */
internal class LegacyBidNoticeWriterFixture(
    private val dsl: DSLContext,
    private val clock: Clock,
) {
    fun insert(command: BidNoticeUpsertCommand): Int = command.toInsertQuery(OffsetDateTime.now(clock)).execute()

    fun update(command: BidNoticeUpsertCommand): Int = command.toUpdateQuery(OffsetDateTime.now(clock), OffsetDateTime.now(clock)).execute()

    private fun activeCondition() = BID_NOTICES.DELETED_AT.isNull

    private fun LocalDateTime?.toApplicationOffsetDateTime(): OffsetDateTime? = this?.atZone(clock.zone)?.toOffsetDateTime()

    private fun BidNoticeUpsertCommand.toInsertQuery(savedAt: OffsetDateTime): Query =
        dsl
            .insertInto(BID_NOTICES)
            .set(BID_NOTICES.BID_NTCE_NO, bidNtceNo)
            .set(BID_NOTICES.BID_NTCE_ORD, bidNtceOrd)
            .set(BID_NOTICES.SOURCE_VERSION_AT, sourceVersionAt)
            .set(BID_NOTICES.NOTICE_NAME, noticeName)
            .set(BID_NOTICES.NOTICE_PUBLISHED_AT, noticePublishedAt)
            .set(BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT, bidQualificationRegistrationDeadlineAt)
            .set(BID_NOTICES.BID_TYPE, bidType.name)
            .set(BID_NOTICES.STATUS, status.name)
            .set(BID_NOTICES.NOTICE_CHANGED_AT, noticeChangedAt)
            .set(BID_NOTICES.CHANGE_REASON, changeReason)
            .set(BID_NOTICES.IS_REANNOUNCEMENT, isReannouncement)
            .set(BID_NOTICES.PREVIOUS_BID_NOTICE_NO, previousBidNoticeNo)
            .set(BID_NOTICES.BID_BEGIN_DATE, bidBeginDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.BID_END_DATE, bidEndDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.OPEN_DATE, openDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.ORDER_AGENCY_NAME, orderAgencyName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_NAME, noticeAgencyOfficerName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_PHONE, noticeAgencyOfficerPhone)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_EMAIL, noticeAgencyOfficerEmail)
            .set(BID_NOTICES.DEMAND_AGENCY_NAME, demandAgencyName)
            .set(BID_NOTICES.DEMAND_AGENCY_OFFICER_EMAIL, demandAgencyOfficerEmail)
            .set(BID_NOTICES.ORDERING_REGION_ID, orderingRegionId)
            .set(BID_NOTICES.ORDERING_REGION_NAME, orderingRegionName)
            .set(BID_NOTICES.BUDGET_AMOUNT, amountMetadata.budgetAmount?.longValue())
            .set(BID_NOTICES.ESTIMATED_PRICE, amountMetadata.estimatedPrice?.longValue())
            .set(BID_NOTICES.VAT_AMOUNT, amountMetadata.vatAmount?.longValue())
            .set(BID_NOTICES.PRICE_DECISION_METHOD_NAME, amountMetadata.priceDecisionMethodName)
            .set(BID_NOTICES.REFERENCE_NUMBER, procedureMetadata.referenceNumber)
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD_STANDARD, procedureMetadata.successfulBidMethodStandard)
            .set(BID_NOTICES.INTERNATIONAL_BID, procedureMetadata.internationalBid)
            .set(BID_NOTICES.REBID_ALLOWED, procedureMetadata.rebidAllowed)
            .set(BID_NOTICES.BID_SECURITY_CREDITOR_NAME, procedureMetadata.bidSecurityCreditorName)
            .set(BID_NOTICES.CONTRACT_METHOD, contractMethod?.name)
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD, successfulBidMethod)
            .set(BID_NOTICES.LOWER_BOUND_RATE, lowerBoundRate)
            .set(BID_NOTICES.IS_SITE_EXPLANATION_REQUIRED, isSiteExplanationRequired)
            .set(BID_NOTICES.IS_PQ_REQUIRED, isPqRequired)
            .set(BID_NOTICES.PERFORMANCE_COMPETITION, eligibilityMetadata.performanceCompetition)
            .set(BID_NOTICES.MANUFACTURING_RESTRICTION_REQUIRED, eligibilityMetadata.manufacturingRestrictionRequired)
            .set(BID_NOTICES.MUTUAL_MARKET_ENTRY_ALLOWED, eligibilityMetadata.mutualMarketEntryAllowed)
            .set(BID_NOTICES.IS_DETAILED_BID, isDetailedBid)
            .set(BID_NOTICES.BID_METHOD, bidMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_CODE, jointSupplyMetadata.methodCode)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_NAME, jointSupplyMetadata.methodName)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_RECEIPT_METHOD, jointSupplyMetadata.agreementReceiptMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_DEADLINE_AT, jointSupplyMetadata.agreementDeadlineAt.toApplicationOffsetDateTime())
            .set(BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE, jointSupplyMetadata.regionalMandatoryRule?.name)
            .set(BID_NOTICES.NOTICE_URL, noticeUrl)
            .set(BID_NOTICES.CREATED_AT, savedAt)
            .set(BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM, if (bidEndDate == null) null else savedAt)
            .set(BID_NOTICES.UPDATED_AT, savedAt)
            .onConflict(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .doNothing()

    /**
     * 잠근 기존 이력과 합친 공고 값에 원문 버전 WHERE와 마감 기준 CASE를 적용한 UPDATE를 만든다.
     * savedAt은 충돌 행 잠금 전에 Clock에서 읽어 수정 시각에 쓰는 값이고, deadlineChangedAt은 잠금 후 별도로 읽은 시각이다.
     * 마감 기준 CASE는 SET 절의 나열 순서와 무관하게 변경 전 행 값을 읽는다.
     */
    private fun BidNoticeUpsertCommand.toUpdateQuery(
        savedAt: OffsetDateTime,
        deadlineChangedAt: OffsetDateTime,
    ): Query =
        dsl
            .update(BID_NOTICES)
            .set(BID_NOTICES.SOURCE_VERSION_AT, sourceVersionAt)
            .set(BID_NOTICES.NOTICE_NAME, noticeName)
            .set(BID_NOTICES.NOTICE_PUBLISHED_AT, noticePublishedAt)
            .set(BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT, bidQualificationRegistrationDeadlineAt)
            .set(BID_NOTICES.BID_TYPE, bidType.name)
            .set(BID_NOTICES.STATUS, status.name)
            .set(BID_NOTICES.NOTICE_CHANGED_AT, noticeChangedAt)
            .set(BID_NOTICES.CHANGE_REASON, changeReason)
            .set(BID_NOTICES.IS_REANNOUNCEMENT, isReannouncement)
            .set(BID_NOTICES.PREVIOUS_BID_NOTICE_NO, previousBidNoticeNo)
            .set(BID_NOTICES.BID_BEGIN_DATE, bidBeginDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.BID_END_DATE, bidEndDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.OPEN_DATE, openDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.ORDER_AGENCY_NAME, orderAgencyName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_NAME, noticeAgencyOfficerName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_PHONE, noticeAgencyOfficerPhone)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_EMAIL, noticeAgencyOfficerEmail)
            .set(BID_NOTICES.DEMAND_AGENCY_NAME, demandAgencyName)
            .set(BID_NOTICES.DEMAND_AGENCY_OFFICER_EMAIL, demandAgencyOfficerEmail)
            .set(BID_NOTICES.ORDERING_REGION_ID, orderingRegionId)
            .set(BID_NOTICES.ORDERING_REGION_NAME, orderingRegionName)
            .set(BID_NOTICES.BUDGET_AMOUNT, amountMetadata.budgetAmount?.longValue())
            .set(BID_NOTICES.ESTIMATED_PRICE, amountMetadata.estimatedPrice?.longValue())
            .set(BID_NOTICES.VAT_AMOUNT, amountMetadata.vatAmount?.longValue())
            .set(BID_NOTICES.PRICE_DECISION_METHOD_NAME, amountMetadata.priceDecisionMethodName)
            .set(BID_NOTICES.REFERENCE_NUMBER, procedureMetadata.referenceNumber)
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD_STANDARD, procedureMetadata.successfulBidMethodStandard)
            .set(BID_NOTICES.INTERNATIONAL_BID, procedureMetadata.internationalBid)
            .set(BID_NOTICES.REBID_ALLOWED, procedureMetadata.rebidAllowed)
            .set(BID_NOTICES.BID_SECURITY_CREDITOR_NAME, procedureMetadata.bidSecurityCreditorName)
            .set(BID_NOTICES.CONTRACT_METHOD, contractMethod?.name)
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD, successfulBidMethod)
            .set(BID_NOTICES.LOWER_BOUND_RATE, lowerBoundRate)
            .set(BID_NOTICES.IS_SITE_EXPLANATION_REQUIRED, isSiteExplanationRequired)
            .set(BID_NOTICES.IS_PQ_REQUIRED, isPqRequired)
            .set(BID_NOTICES.PERFORMANCE_COMPETITION, eligibilityMetadata.performanceCompetition)
            .set(BID_NOTICES.MANUFACTURING_RESTRICTION_REQUIRED, eligibilityMetadata.manufacturingRestrictionRequired)
            .set(BID_NOTICES.MUTUAL_MARKET_ENTRY_ALLOWED, eligibilityMetadata.mutualMarketEntryAllowed)
            .set(BID_NOTICES.IS_DETAILED_BID, isDetailedBid)
            .set(BID_NOTICES.BID_METHOD, bidMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_CODE, jointSupplyMetadata.methodCode)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_NAME, jointSupplyMetadata.methodName)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_RECEIPT_METHOD, jointSupplyMetadata.agreementReceiptMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_DEADLINE_AT, jointSupplyMetadata.agreementDeadlineAt.toApplicationOffsetDateTime())
            .set(BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE, jointSupplyMetadata.regionalMandatoryRule?.name)
            .set(BID_NOTICES.NOTICE_URL, noticeUrl)
            .set(BID_NOTICES.UPDATED_AT, savedAt)
            .set(BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM, deadlineReminderEligibilityField(deadlineChangedAt))
            .where(BID_NOTICES.BID_NTCE_NO.eq(bidNtceNo))
            .and(BID_NOTICES.BID_NTCE_ORD.eq(bidNtceOrd))
            .and(activeCondition())
            .and(BID_NOTICES.BID_TYPE.eq(bidType.name))
            .and(
                BID_NOTICES.SOURCE_VERSION_AT
                    .isNull
                    .or(BID_NOTICES.SOURCE_VERSION_AT.lt(sourceVersionAt)),
            )

    /**
     * IS DISTINCT FROM으로 null까지 구별하고 입력을 timestamp(6)으로 맞춰 DB에 저장되는 정밀도에서 비교한다.
     * CASE는 변경 전 행의 마감과 기준을 읽으며, 새 기준 값에는 행 잠금 후 읽은 deadlineChangedAt을 바인딩한다.
     * 기준 부재를 SQL NULL로 표현해야 하므로 반환 Field와 바인딩 값은 nullable이다.
     */
    private fun BidNoticeUpsertCommand.deadlineReminderEligibilityField(deadlineChangedAt: OffsetDateTime): Field<OffsetDateTime?> {
        val incomingDeadline =
            DSL
                .`val`(bidEndDate.toApplicationOffsetDateTime(), BID_NOTICES.BID_END_DATE.dataType)
                .cast(SQLDataType.TIMESTAMPWITHTIMEZONE(6))
        val changedAtOrNull = if (bidEndDate == null) null else deadlineChangedAt
        val changedBasis = DSL.`val`(changedAtOrNull, BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM.dataType)
        return DSL
            .`when`(BID_NOTICES.BID_END_DATE.isDistinctFrom(incomingDeadline), changedBasis)
            .otherwise(BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM)
    }

    companion object {
        // 원본 SET 컬럼의 합집합. 상세 컬럼이 새로 섞이지 않았는지 독립 review에서 대조한다.
        val SET_COLUMNS =
            setOf(
                "BID_NTCE_NO",
                "BID_NTCE_ORD",
                "SOURCE_VERSION_AT",
                "NOTICE_NAME",
                "NOTICE_PUBLISHED_AT",
                "BID_QUALIFICATION_REGISTRATION_DEADLINE_AT",
                "BID_TYPE",
                "STATUS",
                "NOTICE_CHANGED_AT",
                "CHANGE_REASON",
                "IS_REANNOUNCEMENT",
                "PREVIOUS_BID_NOTICE_NO",
                "BID_BEGIN_DATE",
                "BID_END_DATE",
                "OPEN_DATE",
                "ORDER_AGENCY_NAME",
                "NOTICE_AGENCY_OFFICER_NAME",
                "NOTICE_AGENCY_OFFICER_PHONE",
                "NOTICE_AGENCY_OFFICER_EMAIL",
                "DEMAND_AGENCY_NAME",
                "DEMAND_AGENCY_OFFICER_EMAIL",
                "ORDERING_REGION_ID",
                "ORDERING_REGION_NAME",
                "BUDGET_AMOUNT",
                "ESTIMATED_PRICE",
                "VAT_AMOUNT",
                "PRICE_DECISION_METHOD_NAME",
                "REFERENCE_NUMBER",
                "SUCCESSFUL_BID_METHOD_STANDARD",
                "INTERNATIONAL_BID",
                "REBID_ALLOWED",
                "BID_SECURITY_CREDITOR_NAME",
                "CONTRACT_METHOD",
                "SUCCESSFUL_BID_METHOD",
                "LOWER_BOUND_RATE",
                "IS_SITE_EXPLANATION_REQUIRED",
                "IS_PQ_REQUIRED",
                "PERFORMANCE_COMPETITION",
                "MANUFACTURING_RESTRICTION_REQUIRED",
                "MUTUAL_MARKET_ENTRY_ALLOWED",
                "IS_DETAILED_BID",
                "BID_METHOD",
                "JOINT_SUPPLY_METHOD_CODE",
                "JOINT_SUPPLY_METHOD_NAME",
                "JOINT_SUPPLY_AGREEMENT_RECEIPT_METHOD",
                "JOINT_SUPPLY_AGREEMENT_DEADLINE_AT",
                "REGIONAL_MANDATORY_JOINT_CONTRACT_RULE",
                "NOTICE_URL",
                "CREATED_AT",
                "DEADLINE_REMINDER_ELIGIBLE_FROM",
                "UPDATED_AT",
            )
    }
}

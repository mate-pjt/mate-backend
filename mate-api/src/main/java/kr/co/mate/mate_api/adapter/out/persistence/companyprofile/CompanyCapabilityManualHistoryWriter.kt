package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualCurrent
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** capability 수기 변경마다 이전 열린 구간을 닫고 typed version history를 기록한다. */
@Component
class CompanyCapabilityManualHistoryWriter {
    /** 최초 stable aggregate의 ADMIN_MANUAL ADD 구간을 연다. */
    fun appendInitial(
        dsl: DSLContext,
        entryId: UUID,
        companyId: Long,
        industryId: Long,
        normalizedSubjectName: String,
        values: CompanyCapabilityManualValues,
        accountId: Long,
        now: OffsetDateTime,
    ) = insert(dsl, entryId, companyId, industryId, normalizedSubjectName, "ADD", null, values, null, 1L, accountId, now)

    /** inactive REMOVE 구간을 닫고 stable ID의 새 ADD 구간을 연다. */
    fun appendReactivation(
        dsl: DSLContext,
        current: CompanyCapabilityManualCurrent,
        companyId: Long,
        values: CompanyCapabilityManualValues,
        accountId: Long,
        version: Long,
        now: OffsetDateTime,
    ) {
        closeOpen(dsl, current.id, now)
        insert(
            dsl,
            current.id,
            companyId,
            current.displayIndustryId,
            current.normalizedSubjectName,
            "ADD",
            null,
            values,
            null,
            version,
            accountId,
            now,
        )
    }

    /** active 구간을 닫고 변경된 금액·연도와 보존된 representative의 UPDATE 구간을 연다. */
    fun appendUpdate(
        dsl: DSLContext,
        current: CompanyCapabilityManualCurrent,
        companyId: Long,
        values: CompanyCapabilityManualValues,
        accountId: Long,
        version: Long,
        now: OffsetDateTime,
    ) {
        closeOpen(dsl, current.id, now)
        insert(
            dsl,
            current.id,
            companyId,
            current.displayIndustryId,
            current.normalizedSubjectName,
            "UPDATE",
            CompanyCapabilityManualValues(current.amountKrw, current.assessmentYear),
            values,
            current.representativeLicense,
            version,
            accountId,
            now,
        )
    }

    /** active 구간을 닫고 before 값만 가진 REMOVE 구간을 연다. */
    fun appendRemove(
        dsl: DSLContext,
        current: CompanyCapabilityManualCurrent,
        companyId: Long,
        accountId: Long,
        version: Long,
        now: OffsetDateTime,
    ) {
        closeOpen(dsl, current.id, now)
        insert(
            dsl,
            current.id,
            companyId,
            current.displayIndustryId,
            current.normalizedSubjectName,
            "REMOVE",
            CompanyCapabilityManualValues(current.amountKrw, current.assessmentYear),
            null,
            current.representativeLicense,
            version,
            accountId,
            now,
        )
    }

    private fun closeOpen(
        dsl: DSLContext,
        entryId: UUID,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID.eq(entryId))
                .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (updated != 1) persistenceError()
    }

    @Suppress("LongParameterList")
    private fun insert(
        dsl: DSLContext,
        entryId: UUID,
        companyId: Long,
        industryId: Long,
        normalizedSubjectName: String,
        action: String,
        before: CompanyCapabilityManualValues?,
        after: CompanyCapabilityManualValues?,
        representativeLicense: Boolean?,
        version: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID, entryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.COMPANY_ID, companyId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.DISPLAY_INDUSTRY_ID, industryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.NORMALIZED_SOURCE_NAME, normalizedSubjectName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ACTION, action)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_AMOUNT_KRW, before?.amountKrw?.toBigIntegerExact())
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_AMOUNT_KRW, after?.amountKrw?.toBigIntegerExact())
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_REPRESENTATIVE_LICENSE, representativeLicense)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_REPRESENTATIVE_LICENSE, after?.let { representativeLicense })
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_ASSESSMENT_YEAR, before?.assessmentYear?.toShort())
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_ASSESSMENT_YEAR, after?.assessmentYear?.toShort())
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.RESULTING_VERSION, version)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALUE_SOURCE, CompanyProfileValueSource.ADMIN_MANUAL.name)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_FROM, now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CREATED_AT, now)
            .execute()
    }

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "capability 수기 history 상태가 올바르지 않습니다.")
}

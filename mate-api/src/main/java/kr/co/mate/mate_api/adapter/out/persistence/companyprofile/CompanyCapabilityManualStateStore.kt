package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualCurrent
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** capability 수기 transaction의 company·industry·stable row lock과 current row 갱신을 캡슐화한다. */
@Component
class CompanyCapabilityManualStateStore(
    private val dsl: DSLContext,
) {
    /** soft-delete되지 않은 company row를 가장 먼저 잠근다. */
    fun lockCompany(companyId: Long) {
        val found =
            dsl
                .select(COMPANIES.ID)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
        if (found == null) fail(CompanyErrorCode.COMPANY_NOT_FOUND)
    }

    /** 수기 생성 대상 current industry가 active인지 key-share lock으로 확인한다. */
    fun lockIndustry(industryId: Long) {
        val found =
            if (industryId > 0L) {
                dsl
                    .select(INDUSTRIES.ID)
                    .from(INDUSTRIES)
                    .where(INDUSTRIES.ID.eq(industryId))
                    .and(INDUSTRIES.IS_ACTIVE.isTrue)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .forKeyShare()
                    .fetchOne()
            } else {
                null
            }
        if (found == null) fail(CompanyProfileManualErrorCode.INDUSTRY_NOT_FOUND)
    }

    /** 회사·업종·정규화 표시명 identity stable row를 잠근다. */
    fun lockByIdentity(
        companyId: Long,
        industryId: Long,
        normalizedSubjectName: String,
    ): CompanyCapabilityManualCurrent? =
        dsl
            .selectFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID.eq(industryId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME.eq(normalizedSubjectName))
            .forUpdate()
            .fetchOne()
            ?.let(::toCurrent)

    /** 회사 범위의 capability stable ID를 잠근다. */
    fun lockById(
        companyId: Long,
        assessmentId: UUID,
    ): CompanyCapabilityManualCurrent? =
        dsl
            .selectFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID.eq(assessmentId))
            .forUpdate()
            .fetchOne()
            ?.let(::toCurrent)

    /** source pointer를 비우고 ADMIN_MANUAL current 상태만 material update한다. */
    @Suppress("LongParameterList")
    fun updateManualCurrent(
        current: CompanyCapabilityManualCurrent,
        values: CompanyCapabilityManualValues,
        representative: Boolean?,
        version: Long,
        accountId: Long,
        now: OffsetDateTime,
        active: Boolean,
    ) {
        val updated =
            dsl
                .update(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW, values.amountKrw.toBigIntegerExact())
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR, values.assessmentYear?.toShort())
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE, representative)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE, CompanyProfileValueSource.ADMIN_MANUAL.name)
                .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_SNAPSHOT_ID)
                .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_OBSERVATION_ID)
                .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_SNAPSHOT_DATE)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION, version)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE, active)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_AT, now)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DEACTIVATED_AT, if (active) null else now)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.UPDATED_AT, now)
                .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID.eq(current.id))
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun toCurrent(record: Record): CompanyCapabilityManualCurrent =
        CompanyCapabilityManualCurrent(
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID]),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID]),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME]),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME]),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW]).toBigDecimal(),
            record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR]?.toInt(),
            record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE],
            enumValue(required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE])),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION]),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE]),
            required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_AT]),
        )

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "capability 수기 저장 상태가 올바르지 않습니다.")

    private fun fail(errorCode: kr.co.mate.mate_api.global.exception.ErrorCode): Nothing = throw MateException(errorCode)
}

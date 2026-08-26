package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** source 회사 소유의 수동 현재값만 allowlist로 복사하고 target의 같은 자연키 값은 유지한다. */
@Component
class CompanyMergeManualSettingsTransferWriter(
    private val dsl: DSLContext,
) {
    fun transfer(
        sourceCompanyId: Long,
        targetCompanyId: Long,
        actorAccountId: Long,
        now: OffsetDateTime,
    ) {
        transferIndustries(sourceCompanyId, targetCompanyId, now)
        transferCapabilities(sourceCompanyId, targetCompanyId, actorAccountId, now)
        transferCertifications(sourceCompanyId, targetCompanyId, actorAccountId, now)
        val sourcePreference =
            dsl
                .select(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(sourceCompanyId))
                .fetchOne(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE)
        if (sourcePreference != null) {
            dsl
                .update(COMPANIES)
                .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, sourcePreference)
                .set(COMPANIES.UPDATED_AT, now)
                .where(COMPANIES.ID.eq(targetCompanyId))
                .and(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE.isNull)
                .execute()
        }
    }

    private fun transferIndustries(
        sourceCompanyId: Long,
        targetCompanyId: Long,
        now: OffsetDateTime,
    ) {
        val targetHasPrimary =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(COMPANY_INDUSTRIES)
                    .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(targetCompanyId))
                    .and(COMPANY_INDUSTRIES.IS_PRIMARY.isTrue)
                    .and(COMPANY_INDUSTRIES.DELETED_AT.isNull),
            )
        dsl
            .selectFrom(COMPANY_INDUSTRIES)
            .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_INDUSTRIES.VALUE_SOURCE.eq("USER_CONFIRMED"))
            .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
            .orderBy(COMPANY_INDUSTRIES.ID)
            .fetch()
            .forEach { source ->
                dsl
                    .insertInto(COMPANY_INDUSTRIES)
                    .set(COMPANY_INDUSTRIES.COMPANY_ID, targetCompanyId)
                    .set(COMPANY_INDUSTRIES.INDUSTRY_ID, source.industryId)
                    .set(COMPANY_INDUSTRIES.IS_PRIMARY, source.isPrimary == true && !targetHasPrimary)
                    .set(COMPANY_INDUSTRIES.VALUE_SOURCE, "USER_CONFIRMED")
                    .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, source.confirmedByAccountId)
                    .set(COMPANY_INDUSTRIES.CONFIRMED_AT, source.confirmedAt)
                    .set(COMPANY_INDUSTRIES.VERSION, 1L)
                    .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                    .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                    .onConflictDoNothing()
                    .execute()
            }
    }

    private fun transferCapabilities(
        sourceCompanyId: Long,
        targetCompanyId: Long,
        actorAccountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .selectFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE.eq("ADMIN_MANUAL"))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE.isTrue)
            .orderBy(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID)
            .fetch()
            .forEach { source ->
                dsl
                    .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID, UUID.randomUUID())
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID, targetCompanyId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID, source.displayIndustryId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME, source.normalizedSourceName)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME, source.assessmentSubjectName)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW, source.amountKrw)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR, source.assessmentYear)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE, source.representativeLicense)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE, "ADMIN_MANUAL")
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION, 1L)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE, true)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_BY_ACCOUNT_ID, actorAccountId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_AT, now)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CREATED_AT, now)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.UPDATED_AT, now)
                    .onConflictDoNothing()
                    .execute()
            }
    }

    private fun transferCertifications(
        sourceCompanyId: Long,
        targetCompanyId: Long,
        actorAccountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .selectFrom(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE.eq("ADMIN_MANUAL"))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE.isTrue)
            .orderBy(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID)
            .fetch()
            .forEach { source ->
                dsl
                    .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUES)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID, UUID.randomUUID())
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID, targetCompanyId)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE, source.certificationType)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS, source.certificationStatus)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE, "ADMIN_MANUAL")
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, 1L)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, true)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_BY_ACCOUNT_ID, actorAccountId)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT, now)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CREATED_AT, now)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, now)
                    .onConflictDoNothing()
                    .execute()
            }
    }
}

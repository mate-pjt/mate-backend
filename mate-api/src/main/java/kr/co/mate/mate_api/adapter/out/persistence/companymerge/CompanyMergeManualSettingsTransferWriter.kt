package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyCapabilityManualHistoryWriter
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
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
    private val capabilityHistory: CompanyCapabilityManualHistoryWriter,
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

    /**
     * 수기 평가액의 출처는 대표면허만 보고서에서 수락해도 유지된다.
     * 현재 버전의 이력이 외부 수락이면 면허는 미지정으로 옮기고, 이전 통합으로 이력이 없는 수기값은 그대로 옮긴다.
     * 새로 옮긴 항목에만 최초 이력을 남겨 이후 편집과 삭제가 같은 항목의 이력을 이어 가도록 한다.
     */
    private fun transferCapabilities(
        sourceCompanyId: Long,
        targetCompanyId: Long,
        actorAccountId: Long,
        now: OffsetDateTime,
    ) {
        val entry = COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
        val history = COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
        dsl
            .select(
                entry.DISPLAY_INDUSTRY_ID,
                entry.NORMALIZED_SOURCE_NAME,
                entry.ASSESSMENT_SUBJECT_NAME,
                entry.AMOUNT_KRW,
                entry.ASSESSMENT_YEAR,
                entry.REPRESENTATIVE_LICENSE,
                history.VALUE_SOURCE,
            ).from(entry)
            .leftJoin(history)
            .on(history.CAPABILITY_ENTRY_ID.eq(entry.ID))
            .and(history.RESULTING_VERSION.eq(entry.VERSION))
            .where(entry.COMPANY_ID.eq(sourceCompanyId))
            .and(entry.VALUE_SOURCE.eq("ADMIN_MANUAL"))
            .and(entry.IS_ACTIVE.isTrue)
            .orderBy(entry.ID)
            .fetch()
            .forEach { source ->
                val externalLicense = source[history.VALUE_SOURCE] == "ADMIN_ACCEPTED_EXTERNAL"
                val manualLicense = if (externalLicense) null else source[entry.REPRESENTATIVE_LICENSE]
                val entryId = UUID.randomUUID()
                val inserted =
                    dsl
                        .insertInto(entry)
                        .set(entry.ID, entryId)
                        .set(entry.COMPANY_ID, targetCompanyId)
                        .set(entry.DISPLAY_INDUSTRY_ID, source[entry.DISPLAY_INDUSTRY_ID])
                        .set(entry.NORMALIZED_SOURCE_NAME, source[entry.NORMALIZED_SOURCE_NAME])
                        .set(entry.ASSESSMENT_SUBJECT_NAME, source[entry.ASSESSMENT_SUBJECT_NAME])
                        .set(entry.AMOUNT_KRW, source[entry.AMOUNT_KRW])
                        .set(entry.ASSESSMENT_YEAR, source[entry.ASSESSMENT_YEAR])
                        .set(entry.REPRESENTATIVE_LICENSE, manualLicense)
                        .set(entry.VALUE_SOURCE, "ADMIN_MANUAL")
                        .set(entry.VERSION, 1L)
                        .set(entry.IS_ACTIVE, true)
                        .set(entry.CONFIRMED_BY_ACCOUNT_ID, actorAccountId)
                        .set(entry.CONFIRMED_AT, now)
                        .set(entry.CREATED_AT, now)
                        .set(entry.UPDATED_AT, now)
                        .onConflictDoNothing()
                        .execute()
                if (inserted == 1) {
                    capabilityHistory.appendInitial(
                        dsl,
                        entryId,
                        targetCompanyId,
                        requireNotNull(source[entry.DISPLAY_INDUSTRY_ID]),
                        requireNotNull(source[entry.NORMALIZED_SOURCE_NAME]),
                        CompanyCapabilityManualValues(
                            requireNotNull(source[entry.AMOUNT_KRW]).toBigDecimal(),
                            source[entry.ASSESSMENT_YEAR]?.toInt(),
                            manualLicense,
                        ),
                        actorAccountId,
                        now,
                    )
                }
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

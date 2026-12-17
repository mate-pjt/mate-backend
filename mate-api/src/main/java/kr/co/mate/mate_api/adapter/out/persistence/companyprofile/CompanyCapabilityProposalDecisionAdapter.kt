package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** report capability ACCEPT의 source 검증과 stable current/history/provenance write를 소유한다. */
@Repository
class CompanyCapabilityProposalDecisionAdapter(
    private val dsl: DSLContext,
    private val sourceVerifier: CompanyCapabilityProposalSourceVerifier,
    private val auditWriter: CompanyCapabilityProposalAuditWriter,
) : CompanyCapabilityProposalDecisionPort {
    override fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
    ): CompanyCapabilityProposalAcceptPreparation {
        val snapshotId = proposal.sourceSnapshotId ?: persistenceError()
        if (proposal.sourceType != G2B_REPORT) persistenceError()
        val industryId = item.displayIndustryId ?: persistenceError()
        val normalizedName = item.normalizedSourceName ?: persistenceError()
        val evidence = sourceVerifier.verify(proposal.companyId, snapshotId, item, industryId, normalizedName)
        val current = lockCurrent(proposal.companyId, industryId, normalizedName)
        if (!targetMatches(item, current)) return CompanyCapabilityProposalAcceptPreparation.TargetConflict
        val existing = current != null
        val entryId = current?.get(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID) ?: UUID.randomUUID()
        val subject =
            current?.get(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME)
                ?: evidence.displaySubcategoryName
                ?: dsl
                    .select(INDUSTRIES.NAME)
                    .from(INDUSTRIES)
                    .where(INDUSTRIES.ID.eq(industryId))
                    .fetchOne(INDUSTRIES.NAME)
                ?: persistenceError()
        return CompanyCapabilityProposalAcceptPreparation.Ready(
            action = item.action,
            companyId = proposal.companyId,
            entryId = required(entryId),
            displayIndustryId = industryId,
            normalizedSourceName = normalizedName,
            assessmentSubjectName = subject,
            beforeAmountKrw = item.beforeAmountKrw,
            afterAmountKrw = item.afterAmountKrw,
            assessmentYear = current?.get(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR)?.toInt(),
            beforeRepresentativeLicense = item.beforeRepresentativeLicense,
            afterRepresentativeLicense = item.afterRepresentativeLicense,
            resultingVersion = item.expectedTargetVersion + 1L,
            sourceSnapshotId = snapshotId,
            sourceObservationId = item.sourceCapabilityObservationId,
            sourceSnapshotDate = evidence.snapshotDate,
            existing = existing,
        )
    }

    override fun apply(
        preparation: CompanyCapabilityProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        if (preparation.existing) auditWriter.closeHistory(preparation.entryId, now)
        if (preparation.existing) updateCurrent(preparation, accountId, now) else insertCurrent(preparation, accountId, now)
        auditWriter.append(preparation, accountId, now)
    }

    private fun lockCurrent(
        companyId: Long,
        industryId: Long,
        normalizedName: String,
    ): Record? =
        dsl
            .selectFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID.eq(industryId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME.eq(normalizedName))
            .forUpdate()
            .fetchOne()

    private fun targetMatches(
        item: LockedCompanyProfileProposalItem,
        current: Record?,
    ): Boolean {
        val version = current?.get(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION) ?: 0L
        val active = current?.get(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE) == true
        if (version != item.expectedTargetVersion) return false
        return when (item.action) {
            CompanyProfileChangeAction.ADD -> !active
            CompanyProfileChangeAction.UPDATE, CompanyProfileChangeAction.REMOVE -> active
        }
    }

    private fun insertCurrent(
        value: CompanyCapabilityProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID, value.entryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID, value.companyId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID, value.displayIndustryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME, value.normalizedSourceName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME, value.assessmentSubjectName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW, required(value.afterAmountKrw).toBigIntegerExact())
            .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE, value.afterRepresentativeLicense)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_SNAPSHOT_DATE, value.sourceSnapshotDate)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE, ACCEPTED_EXTERNAL)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_OBSERVATION_ID, value.sourceObservationId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION, value.resultingVersion)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE, true)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_AT, now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CREATED_AT, now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.UPDATED_AT, now)
            .execute()
    }

    private fun updateCurrent(
        value: CompanyCapabilityProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val active = value.action != CompanyProfileChangeAction.REMOVE
        val amount = value.afterAmountKrw ?: required(value.beforeAmountKrw)
        val representative =
            if (value.action == CompanyProfileChangeAction.REMOVE) {
                value.beforeRepresentativeLicense
            } else {
                value.afterRepresentativeLicense
            }
        val entry = COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
        val update =
            dsl
                .update(entry)
                .set(entry.REPRESENTATIVE_LICENSE, representative)
                .set(entry.VERSION, value.resultingVersion)
                .set(entry.UPDATED_AT, now)
        // 보류한 평가액은 기존 출처·자료 연도·확정자를 유지한다. 면허를 수락한 계정과 원본은 이력에 따로 남긴다.
        if (!value.amountDeferred) {
            update
                .set(entry.AMOUNT_KRW, amount.toBigIntegerExact())
                .set(entry.SOURCE_SNAPSHOT_DATE, value.sourceSnapshotDate)
                .set(entry.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                .set(entry.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
                .set(entry.SOURCE_OBSERVATION_ID, value.sourceObservationId)
                .set(entry.IS_ACTIVE, active)
                .set(entry.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(entry.CONFIRMED_AT, now)
                .set(entry.DEACTIVATED_AT, if (active) null else now)
        }
        val updated = update.where(entry.ID.eq(value.entryId)).execute()
        if (updated != 1) persistenceError()
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "capability proposal source 또는 target 상태가 올바르지 않습니다.")

    private companion object {
        const val G2B_REPORT = "G2B_REPORT"
        val ACCEPTED_EXTERNAL = CompanyProfileValueSource.ADMIN_ACCEPTED_EXTERNAL.name
    }
}

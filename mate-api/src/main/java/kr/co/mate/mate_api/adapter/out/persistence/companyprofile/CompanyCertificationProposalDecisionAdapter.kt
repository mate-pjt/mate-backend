package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** report certification ACCEPT의 source 검증과 current/history/provenance write를 소유한다. */
@Repository
class CompanyCertificationProposalDecisionAdapter(
    private val dsl: DSLContext,
    private val sourceVerifier: CompanyCertificationProposalSourceVerifier,
) : CompanyCertificationProposalDecisionPort {
    override fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
    ): CompanyCertificationProposalAcceptPreparation {
        if (proposal.sourceType != G2B_REPORT) persistenceError()
        val snapshotId = proposal.sourceSnapshotId ?: persistenceError()
        val type = item.certificationType ?: persistenceError()
        val snapshotDate = sourceVerifier.verify(proposal.companyId, snapshotId, item, type)
        val current = lockCurrent(proposal.companyId, type.name)
        if (!targetMatches(item, current)) return CompanyCertificationProposalAcceptPreparation.TargetConflict
        return CompanyCertificationProposalAcceptPreparation.Ready(
            action = item.action,
            companyId = proposal.companyId,
            valueId = current?.get(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID) ?: UUID.randomUUID(),
            type = type,
            beforeStatus = item.beforeCertificationStatus,
            afterStatus = item.afterCertificationStatus,
            resultingVersion = item.expectedTargetVersion + 1L,
            sourceSnapshotId = snapshotId,
            sourceObservationId = item.sourceCertificationObservationId,
            sourceSnapshotDate = snapshotDate,
            existing = current != null,
        )
    }

    override fun apply(
        preparation: CompanyCertificationProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        if (preparation.existing) closeHistory(preparation.valueId, now)
        if (preparation.existing) updateCurrent(preparation, accountId, now) else insertCurrent(preparation, accountId, now)
        val historyId = appendHistory(preparation, accountId, now)
        preparation.sourceObservationId?.let { insertProvenance(preparation, historyId, it, now) }
    }

    private fun lockCurrent(
        companyId: Long,
        type: String,
    ): Record? =
        dsl
            .selectFrom(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(companyId))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE.eq(type))
            .forUpdate()
            .fetchOne()

    private fun targetMatches(
        item: LockedCompanyProfileProposalItem,
        current: Record?,
    ): Boolean {
        val version = current?.get(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION) ?: 0L
        val active = current?.get(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE) == true
        return version == item.expectedTargetVersion &&
            when (item.action) {
                CompanyProfileChangeAction.ADD -> !active
                CompanyProfileChangeAction.UPDATE, CompanyProfileChangeAction.REMOVE -> active
            }
    }

    private fun insertCurrent(
        value: CompanyCertificationProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID, value.valueId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID, value.companyId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE, value.type.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS, required(value.afterStatus).name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE, ACCEPTED_EXTERNAL)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_OBSERVATION_ID, value.sourceObservationId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_DATE, value.sourceSnapshotDate)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, value.resultingVersion)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, true)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_BY_ACCOUNT_ID, accountId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT, now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CREATED_AT, now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, now)
            .execute()
    }

    private fun updateCurrent(
        value: CompanyCertificationProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val active = value.action != CompanyProfileChangeAction.REMOVE
        val status = value.afterStatus ?: required(value.beforeStatus)
        val updated =
            dsl
                .update(COMPANY_PUBLIC_CERTIFICATION_VALUES)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS, status.name)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_OBSERVATION_ID, value.sourceObservationId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_DATE, value.sourceSnapshotDate)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, value.resultingVersion)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, active)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT, now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.DEACTIVATED_AT, if (active) null else now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, now)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID.eq(value.valueId))
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun closeHistory(
        valueId: UUID,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO, now)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID.eq(valueId))
                .and(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO.isNull)
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun appendHistory(
        value: CompanyCertificationProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ): Long =
        required(
            dsl
                .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID, value.valueId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.COMPANY_ID, value.companyId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_TYPE, value.type.name)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ACTION, value.action.name)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.BEFORE_STATUS, value.beforeStatus?.name)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.AFTER_STATUS, value.afterStatus?.name)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.RESULTING_VERSION, value.resultingVersion)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.SOURCE_OBSERVATION_ID, value.sourceObservationId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_FROM, now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CREATED_AT, now)
                .returningResult(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ID)
                .fetchOne(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ID),
        )

    private fun insertProvenance(
        value: CompanyCertificationProposalAcceptPreparation.Ready,
        historyId: Long,
        observationId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CERTIFICATION_VALUE_ID, value.valueId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CERTIFICATION_HISTORY_ID, historyId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.SOURCE_OBSERVATION_ID, observationId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.OBSERVED_AT, now)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CREATED_AT, now)
            .execute()
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "certification proposal source 또는 target 상태가 올바르지 않습니다.")

    private companion object {
        const val G2B_REPORT = "G2B_REPORT"
        val ACCEPTED_EXTERNAL = CompanyProfileValueSource.ADMIN_ACCEPTED_EXTERNAL.name
    }
}

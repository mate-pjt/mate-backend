package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalAcceptPreparation
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** capability proposal ACCEPT의 append-only history와 observation provenance만 기록한다. */
@Component
class CompanyCapabilityProposalAuditWriter(
    private val dsl: DSLContext,
) {
    /** 기존 open history를 decision 시각에 닫는다. */
    fun closeHistory(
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

    /**
     * 수락할 때마다 변경 이력을 남긴다. 같은 관측 근거는 최초 수락 이력에 한 번만 연결한다.
     *
     * @param value 이번에 확정한 값과 검증된 관측 근거
     * @param accountId 값을 확정한 계정
     * @param now 현재값을 갱신한 결정 시각
     */
    fun append(
        value: CompanyCapabilityProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val historyId = appendHistory(value, accountId, now)
        value.sourceObservationId?.let { insertProvenance(value, historyId, it, now) }
    }

    private fun appendHistory(
        value: CompanyCapabilityProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    ): Long =
        required(
            dsl
                .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID, value.entryId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.COMPANY_ID, value.companyId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.DISPLAY_INDUSTRY_ID, value.displayIndustryId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.NORMALIZED_SOURCE_NAME, value.normalizedSourceName)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ACTION, value.action.name)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_AMOUNT_KRW, value.beforeAmountKrw?.toBigIntegerExact())
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_AMOUNT_KRW, value.afterAmountKrw?.toBigIntegerExact())
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_REPRESENTATIVE_LICENSE, value.beforeRepresentativeLicense)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_REPRESENTATIVE_LICENSE, value.afterRepresentativeLicense)
                .set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_ASSESSMENT_YEAR,
                    if (value.action == CompanyProfileChangeAction.ADD) null else value.assessmentYear?.toShort(),
                ).set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_ASSESSMENT_YEAR,
                    if (value.action == CompanyProfileChangeAction.REMOVE) null else value.assessmentYear?.toShort(),
                ).set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.RESULTING_VERSION, value.resultingVersion)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALUE_SOURCE, ACCEPTED_EXTERNAL)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.SOURCE_OBSERVATION_ID, value.sourceObservationId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CREATED_AT, now)
                .returningResult(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ID)
                .fetchOne(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ID),
        )

    private fun insertProvenance(
        value: CompanyCapabilityProposalAcceptPreparation.Ready,
        historyId: Long,
        observationId: Long,
        now: OffsetDateTime,
    ) {
        val provenance = COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES
        val inserted =
            dsl
                .insertInto(provenance)
                .set(provenance.CAPABILITY_ENTRY_ID, value.entryId)
                .set(provenance.CAPABILITY_HISTORY_ID, historyId)
                .set(provenance.SOURCE_SNAPSHOT_ID, value.sourceSnapshotId)
                .set(provenance.SOURCE_OBSERVATION_ID, observationId)
                .set(provenance.OBSERVED_AT, now)
                .set(provenance.CREATED_AT, now)
                .onConflict(provenance.SOURCE_OBSERVATION_ID)
                .doNothing()
                .execute()
        if (inserted == 1) return

        // 한 관측은 최초 수락 이력에만 연결할 수 있다. 같은 대상의 직전 수락이 아닌 중복은 전체 결정을 되돌린다.
        val history = COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
        val previousAcceptance =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(provenance)
                    .join(history)
                    .on(history.ID.eq(provenance.CAPABILITY_HISTORY_ID))
                    .where(provenance.CAPABILITY_ENTRY_ID.eq(value.entryId))
                    .and(provenance.SOURCE_SNAPSHOT_ID.eq(value.sourceSnapshotId))
                    .and(provenance.SOURCE_OBSERVATION_ID.eq(observationId))
                    .and(history.SOURCE_OBSERVATION_ID.eq(observationId))
                    .and(history.VALUE_SOURCE.eq(ACCEPTED_EXTERNAL))
                    .and(history.ACTION.eq(CompanyProfileChangeAction.UPDATE.name))
                    .and(history.RESULTING_VERSION.eq(value.resultingVersion - 1L)),
            )
        if (!previousAcceptance) persistenceError()
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "capability proposal audit 상태가 올바르지 않습니다.")

    private companion object {
        val ACCEPTED_EXTERNAL = CompanyProfileValueSource.ADMIN_ACCEPTED_EXTERNAL.name
    }
}

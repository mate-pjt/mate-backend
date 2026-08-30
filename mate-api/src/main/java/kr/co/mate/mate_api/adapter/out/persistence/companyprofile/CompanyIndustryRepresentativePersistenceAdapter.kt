package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.AddCompanyIndustryRepresentativeProvenanceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativePersistencePort
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** legacy primary를 읽기 상태로만 반영하고 NARA same-value 대표 provenance를 append하는 adapter다. */
@Repository
class CompanyIndustryRepresentativePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyIndustryRepresentativePersistencePort {
    /** 문서 등록에서 사용자가 확인한 주력업종을 현재 대표 상태와 이력에 함께 반영한다. */
    fun confirmUserSelection(
        tx: DSLContext,
        companyId: Long,
        selectedMembershipId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        requireSelectedMembership(tx, companyId, selectedMembershipId)
        val before = lockRepresentativeState(tx, companyId)
        if (before == null) {
            insertInitialUserSelection(tx, companyId, selectedMembershipId, accountId, now)
            return
        }
        if (
            before.status == CompanyIndustryRepresentativeStatus.SELECTED &&
            before.selectedCompanyIndustryId == selectedMembershipId &&
            before.valueSource == USER_CONFIRMED
        ) {
            return
        }
        val closed =
            tx
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed !in 0..1) persistenceError("열린 회사 대표 업종 이력이 둘 이상입니다.")
        val resultingVersion = before.version + 1L
        val updated =
            tx
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, CompanyIndustryRepresentativeStatus.SELECTED.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, resultingVersion)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE, USER_CONFIRMED)
                .setNull(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_RUN_ID)
                .setNull(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_STEP_ID)
                .setNull(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_OBSERVATION_ID)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION.eq(before.version))
                .execute()
        if (updated != 1) persistenceError("회사 대표 업종 상태가 다른 요청과 충돌했습니다.")
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, "UPDATE")
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_STATUS, before.status.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, CompanyIndustryRepresentativeStatus.SELECTED.name)
                .set(
                    COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_SELECTED_COMPANY_INDUSTRY_ID,
                    before.selectedCompanyIndustryId,
                ).set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, resultingVersion)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("회사 대표 업종 이력을 저장할 수 없습니다.")
    }

    private fun requireSelectedMembership(
        tx: DSLContext,
        companyId: Long,
        selectedMembershipId: Long,
    ) {
        val exists =
            tx.fetchExists(
                tx
                    .selectOne()
                    .from(COMPANY_INDUSTRIES)
                    .where(COMPANY_INDUSTRIES.ID.eq(selectedMembershipId))
                    .and(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                    .and(COMPANY_INDUSTRIES.DELETED_AT.isNull),
            )
        if (!exists) persistenceError("선택한 회사 업종을 찾을 수 없습니다.")
    }

    private fun lockRepresentativeState(
        tx: DSLContext,
        companyId: Long,
    ): LockedRepresentativeState? =
        tx
            .select(
                COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS,
                COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID,
                COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION,
                COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE,
            ).from(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
            .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
            .forUpdate()
            .fetchOne { record ->
                LockedRepresentativeState(
                    status = enumValue(record[COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS], "회사 대표 상태가 올바르지 않습니다."),
                    selectedCompanyIndustryId = record[COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID],
                    version = required(record[COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION], "회사 대표 상태 version이 없습니다."),
                    valueSource = required(record[COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE], "회사 대표 상태 출처가 없습니다."),
                )
            }

    private fun insertInitialUserSelection(
        tx: DSLContext,
        companyId: Long,
        selectedMembershipId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val insertedState =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, CompanyIndustryRepresentativeStatus.SELECTED.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CREATED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, now)
                .execute()
        if (insertedState != 1) persistenceError("회사 대표 업종 상태를 저장할 수 없습니다.")

        val insertedHistory =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, LEGACY_BASELINE)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, CompanyIndustryRepresentativeStatus.SELECTED.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now)
                .execute()
        if (insertedHistory != 1) persistenceError("회사 대표 업종 이력을 저장할 수 없습니다.")
    }

    /** 신규 미인증 회사가 공개 source로 확정할 수 있는 SELECTED·NONE 상태만 최초값으로 저장한다. */
    fun initializeFromSignupSource(
        tx: DSLContext,
        companyId: Long,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        candidate: CompanyIndustryRepresentativeCandidate,
        selectedMembershipId: Long?,
        now: OffsetDateTime,
    ) {
        if (candidate.status == CompanyIndustryRepresentativeStatus.UNDETERMINED) return
        require((candidate.status == CompanyIndustryRepresentativeStatus.SELECTED) == (selectedMembershipId != null)) {
            "Signup representative membership shape is invalid"
        }
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, candidate.status.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE, AUTO_INITIAL)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_STEP_ID, stepId)
                .set(
                    COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_OBSERVATION_ID,
                    candidate.sourceObservation?.id,
                ).set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CREATED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("가입 회사의 대표 업종 상태를 저장할 수 없습니다.")
        val insertedHistory =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, INITIAL)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, candidate.status.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_OBSERVATION_ID, candidate.sourceObservation?.id)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now)
                .execute()
        if (insertedHistory != 1) persistenceError("가입 회사의 대표 업종 이력을 저장할 수 없습니다.")
    }

    /** 번호 정정으로 비워 둔 자동 대표 상태만 확인된 정정 대상 관측 근거로 다시 채운다. */
    fun reconcileAutomaticCorrectionTarget(
        tx: DSLContext,
        companyId: Long,
        runId: java.util.UUID,
        stepId: java.util.UUID,
        candidate: CompanyIndustryRepresentativeCandidate,
        selectedMembershipId: Long?,
        now: OffsetDateTime,
    ): Boolean {
        val current =
            tx
                .selectFrom(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
                .forUpdate()
                .fetchOne() ?: return false
        if (
            current.valueSource != AUTO_INITIAL ||
            current.representativeStatus != CompanyIndustryRepresentativeStatus.UNDETERMINED.name ||
            current.selectedCompanyIndustryId != null
        ) {
            return false
        }
        if (candidate.status == CompanyIndustryRepresentativeStatus.UNDETERMINED) return false
        if ((candidate.status == CompanyIndustryRepresentativeStatus.SELECTED) != (selectedMembershipId != null)) {
            persistenceError("정정 대상 대표 업종 상태와 선택된 회사 업종이 서로 맞지 않습니다.")
        }
        val version = required(current.version, "자동 대표 업종 버전이 없습니다.")
        val closed =
            tx
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 자동 대표 업종 이력을 닫을 수 없습니다.")
        val updated =
            tx
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, candidate.status.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, version + 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SOURCE_OBSERVATION_ID, candidate.sourceObservation?.id)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION.eq(version))
                .execute()
        if (updated != 1) persistenceError("자동 대표 업종 복원이 다른 요청과 충돌했습니다.")
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, "UPDATE")
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_STATUS, CompanyIndustryRepresentativeStatus.UNDETERMINED.name)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, candidate.status.name)
                .setNull(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_SELECTED_COMPANY_INDUSTRY_ID)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, version + 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_RUN_ID, runId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_STEP_ID, stepId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_OBSERVATION_ID, candidate.sourceObservation?.id)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("자동 대표 업종 복원 이력을 저장할 수 없습니다.")
        addProvenance(
            tx,
            AddCompanyIndustryRepresentativeProvenanceCommand(
                companyId,
                runId,
                stepId,
                candidate,
                candidate.sourceObservation?.observedAt ?: now,
                now,
            ),
        )
        return true
    }

    override fun lockOrCreate(
        companyId: Long,
        now: OffsetDateTime,
    ): CompanyIndustryRepresentativeCurrent = lockOrCreate(dsl, companyId, now)

    /** 상위 jOOQ callback transaction에서 기존 USER_CONFIRMED baseline 생성 규칙을 그대로 재사용한다. */
    fun lockOrCreate(
        tx: DSLContext,
        companyId: Long,
        now: OffsetDateTime,
    ): CompanyIndustryRepresentativeCurrent {
        val existing = lockState(tx, companyId)
        if (existing != null) return existing

        val company =
            tx
                .select(COMPANIES.CREATED_AT, COMPANIES.UPDATED_AT)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .fetchOne()
                ?: persistenceError("대표 상태를 만들 회사를 찾을 수 없습니다.")
        val primaryRows =
            tx
                .select(COMPANY_INDUSTRIES.ID, COMPANY_INDUSTRIES.INDUSTRY_ID)
                .from(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.IS_PRIMARY.isTrue)
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .orderBy(COMPANY_INDUSTRIES.ID)
                .limit(2)
                .fetch()
        val selected = primaryRows.singleOrNull()
        val status =
            if (selected == null) {
                CompanyIndustryRepresentativeStatus.UNDETERMINED
            } else {
                CompanyIndustryRepresentativeStatus.SELECTED
            }
        val selectedMembershipId = selected?.get(COMPANY_INDUSTRIES.ID)
        val createdAt = required(company[COMPANIES.CREATED_AT], "회사 생성시각이 없습니다.")
        val updatedAt = required(company[COMPANIES.UPDATED_AT], "회사 수정시각이 없습니다.")
        tx
            .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID, companyId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, status.name)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, 1L)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE, USER_CONFIRMED)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CONFIRMED_AT, createdAt)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.CREATED_AT, createdAt)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, updatedAt)
            .execute()
        tx
            .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, companyId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, LEGACY_BASELINE)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, status.name)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID, selectedMembershipId)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, 1L)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, USER_CONFIRMED)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, createdAt)
            .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now.coerceAtLeast(updatedAt))
            .execute()
        return lockState(tx, companyId) ?: persistenceError("회사 대표 상태를 만들 수 없습니다.")
    }

    override fun addProvenance(command: AddCompanyIndustryRepresentativeProvenanceCommand) = addProvenance(dsl, command)

    /** 상위 jOOQ callback transaction에 대표 same-value provenance를 추가한다. */
    fun addProvenance(
        tx: DSLContext,
        command: AddCompanyIndustryRepresentativeProvenanceCommand,
    ) {
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.COMPANY_ID, command.companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SOURCE_RUN_ID, command.runId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SOURCE_STEP_ID, command.stepId)
                .set(
                    COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SELECTED_SOURCE_OBSERVATION_ID,
                    command.candidate.sourceObservation?.id,
                ).set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.OBSERVED_AT, command.observedAt)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.CREATED_AT, command.now)
                .onConflict(
                    COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.COMPANY_ID,
                    COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.SOURCE_STEP_ID,
                ).doNothing()
                .execute()
        if (inserted !in 0..1) persistenceError("회사 대표 provenance를 저장할 수 없습니다.")
    }

    private fun lockState(
        tx: DSLContext,
        companyId: Long,
    ): CompanyIndustryRepresentativeCurrent? {
        val state =
            tx
                .selectFrom(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
                .forUpdate()
                .fetchOne()
                ?: return null
        val selectedMembershipId = state.selectedCompanyIndustryId
        val selectedIndustryId =
            selectedMembershipId?.let { membershipId ->
                tx
                    .select(COMPANY_INDUSTRIES.INDUSTRY_ID)
                    .from(COMPANY_INDUSTRIES)
                    .where(COMPANY_INDUSTRIES.ID.eq(membershipId))
                    .and(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                    .fetchOne(COMPANY_INDUSTRIES.INDUSTRY_ID)
                    ?: persistenceError("선택된 회사 업종을 찾을 수 없습니다.")
            }
        return CompanyIndustryRepresentativeCurrent(
            status = enumValue(state.representativeStatus, "회사 대표 상태가 올바르지 않습니다."),
            selectedCompanyIndustryId = selectedMembershipId,
            selectedIndustryId = selectedIndustryId,
            version = required(state.version, "회사 대표 상태 version이 없습니다."),
        )
    }

    private fun OffsetDateTime.coerceAtLeast(other: OffsetDateTime): OffsetDateTime = if (isBefore(other)) other else this

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class LockedRepresentativeState(
        val status: CompanyIndustryRepresentativeStatus,
        val selectedCompanyIndustryId: Long?,
        val version: Long,
        val valueSource: String,
    )

    private companion object {
        const val USER_CONFIRMED = "USER_CONFIRMED"
        const val AUTO_INITIAL = "AUTO_INITIAL"
        const val INITIAL = "INITIAL"
        const val LEGACY_BASELINE = "LEGACY_BASELINE"
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.AddCompanyIndustryRepresentativeProvenanceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativePersistencePort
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

    private companion object {
        const val USER_CONFIRMED = "USER_CONFIRMED"
        const val LEGACY_BASELINE = "LEGACY_BASELINE"
    }
}

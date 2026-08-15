package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionLockResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionState
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.SaveCompanyIndustryProjectionStateCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROJECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** active company row 뒤에 NARA run cursor를 잠가 stale/replay 적용을 막는 adapter다. */
@Repository
class CompanyIndustryProjectionStatePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyIndustryProjectionStatePort {
    override fun lockCompanyAndFindState(companyId: Long): CompanyIndustryProjectionLockResult {
        val companyExists =
            dsl
                .select(COMPANIES.ID)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne(COMPANIES.ID) != null
        if (!companyExists) return CompanyIndustryProjectionLockResult.CompanyNotFound
        val record =
            dsl
                .selectFrom(COMPANY_INDUSTRY_PROJECTION_STATES)
                .where(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID.eq(companyId))
                .forUpdate()
                .fetchOne()
        return CompanyIndustryProjectionLockResult.Locked(
            record?.let {
                CompanyIndustryProjectionState(
                    runId = required(it.lastRunId, "회사 업종 projection run ID가 없습니다."),
                    stepId = required(it.lastStepId, "회사 업종 projection step ID가 없습니다."),
                    observedAt = required(it.observedAt, "회사 업종 projection 관측 시각이 없습니다."),
                    version = required(it.version, "회사 업종 projection version이 없습니다."),
                )
            },
        )
    }

    override fun save(command: SaveCompanyIndustryProjectionStateCommand) {
        val affected =
            if (command.expectedVersion == null) {
                dsl
                    .insertInto(COMPANY_INDUSTRY_PROJECTION_STATES)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID, command.companyId)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.SOURCE, NARA_SOURCE)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_RUN_ID, command.runId)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_STEP_ID, command.stepId)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.OBSERVED_AT, command.observedAt)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.VERSION, 1L)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.CREATED_AT, command.now)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.UPDATED_AT, command.now)
                    .execute()
            } else {
                dsl
                    .update(COMPANY_INDUSTRY_PROJECTION_STATES)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_RUN_ID, command.runId)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.LAST_STEP_ID, command.stepId)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.OBSERVED_AT, command.observedAt)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.VERSION, command.expectedVersion + 1L)
                    .set(COMPANY_INDUSTRY_PROJECTION_STATES.UPDATED_AT, command.now)
                    .where(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID.eq(command.companyId))
                    .and(COMPANY_INDUSTRY_PROJECTION_STATES.VERSION.eq(command.expectedVersion))
                    .execute()
            }
        if (affected != 1) persistenceError("회사 업종 projection cursor를 저장할 수 없습니다.")
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val NARA_SOURCE = "NARA_REGISTERED_INDUSTRIES"
    }
}

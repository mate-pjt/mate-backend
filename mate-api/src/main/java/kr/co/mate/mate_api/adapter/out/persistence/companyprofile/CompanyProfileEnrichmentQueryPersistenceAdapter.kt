package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentStepResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentQueryPort
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** polling DTO에 허용된 lifecycle 필드만 조회하는 jOOQ query adapter다. */
@Repository
class CompanyProfileEnrichmentQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileEnrichmentQueryPort {
    override fun findRun(runId: UUID): CompanyProfileEnrichmentRunResult? {
        val records =
            dsl
                .select(
                    COMPANY_PROFILE_ENRICHMENT_RUNS.ID,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT,
                    COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE,
                    COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS,
                    COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT,
                    COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT,
                    COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT,
                ).from(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .join(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .on(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(COMPANY_PROFILE_ENRICHMENT_RUNS.ID))
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(runId))
                .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE)
                .fetch()
        val run = records.firstOrNull() ?: return null
        val steps =
            records.map { record ->
                CompanyProfileEnrichmentStepResult(
                    type = enumValue(record[COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE], "보강 step 종류가 올바르지 않습니다."),
                    status = enumValue(record[COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS], "보강 step 상태가 올바르지 않습니다."),
                    attemptCount = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT], "보강 step 시도 횟수가 없습니다."),
                    nextAttemptAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT],
                    completedAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT],
                )
            }
        return CompanyProfileEnrichmentRunResult(
            id = required(run[COMPANY_PROFILE_ENRICHMENT_RUNS.ID], "보강 run ID가 없습니다."),
            triggerType = enumValue(run[COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE], "보강 trigger가 올바르지 않습니다."),
            status = enumValue(run[COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS], "보강 run 상태가 올바르지 않습니다."),
            totalSteps = required(run[COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS], "보강 전체 step 수가 없습니다."),
            completedSteps = required(run[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS], "보강 완료 step 수가 없습니다."),
            steps = steps,
            startedAt = run[COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT],
            completedAt = run[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT],
            createdAt = required(run[COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT], "보강 run 생성시각이 없습니다."),
            updatedAt = required(run[COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT], "보강 run 수정시각이 없습니다."),
        )
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

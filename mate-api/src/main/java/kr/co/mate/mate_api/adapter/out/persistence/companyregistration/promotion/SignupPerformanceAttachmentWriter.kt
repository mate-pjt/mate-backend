package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.util.UUID

/** 가입 보강의 성공 결과가 가리키는 아직 회사에 연결되지 않은 공사실적만 새 회사에 한 번 연결한다. */
@Component
class SignupPerformanceAttachmentWriter {
    /** 가입 보강 결과의 사업자번호와 관측의 수집 근거가 같은지 확인한 뒤 회사에 연결한다. */
    fun attach(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        businessNumber: String,
    ) {
        val performanceStep = run.step(CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE)
        val observationIds =
            tx
                .select(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID)
                .from(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RUN_ID.eq(run.id))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(performanceStep.id))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.eq("SUCCESS"))
                .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL)
                .limit(MAX_PERIODS + 1)
                .fetch(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID)
                .filterNotNull()
                .distinct()
        if (observationIds.size > MAX_PERIODS) persistenceError("가입 공공조달 실적 기간 수가 올바르지 않습니다.")
        if (observationIds.isEmpty()) return

        val sourceRun = COMPANY_PROFILE_ENRICHMENT_RUNS.`as`("performance_source_run")
        val sourceConnection = ACCOUNT_BUSINESS_CONNECTIONS.`as`("performance_source_connection")
        val sourceCompany = COMPANIES.`as`("performance_source_company")
        val locked =
            tx
                .select(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID,
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID,
                    sourceConnection.BUSINESS_NUMBER,
                    sourceCompany.BUSINESS_NUMBER,
                ).from(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .join(sourceRun)
                .on(sourceRun.ID.eq(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.RUN_ID))
                .leftJoin(sourceConnection)
                .on(sourceConnection.ID.eq(sourceRun.ACCOUNT_BUSINESS_CONNECTION_ID))
                .leftJoin(sourceCompany)
                .on(sourceCompany.ID.eq(sourceRun.COMPANY_ID))
                .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.`in`(observationIds))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID)
                .forUpdate()
                .of(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .fetch()
        if (locked.size != observationIds.size) persistenceError("가입 공공조달 실적 observation graph가 누락되었습니다.")
        locked.forEach { row ->
            if (row[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID] != null) {
                persistenceError("가입 공공조달 실적 observation이 이미 다른 회사에 연결되었습니다.")
            }
            val sourceBusinessNumber = row[sourceConnection.BUSINESS_NUMBER]?.trim() ?: row[sourceCompany.BUSINESS_NUMBER]?.trim()
            if (sourceBusinessNumber != businessNumber) persistenceError("가입 공공조달 실적 사업자 근거가 일치하지 않습니다.")
        }
        val updated =
            tx
                .update(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID, companyId)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.`in`(observationIds))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID.isNull)
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                .execute()
        if (updated != observationIds.size) persistenceError("가입 공공조달 실적 observation 연결 상태가 충돌했습니다.")
    }

    /** 정정 대상 번호의 완료된 기간 결과가 가리키는 실적만 현재 회사에 연결한다. */
    fun attachForCorrection(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        target: VerifiedCorrectionTargetBusinessNumber,
    ): Int {
        val performanceStep = run.step(CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE)
        if (performanceStep.status != CompanyProfileEnrichmentStepStatus.SUCCESS) return 0
        val observationIds = successfulObservationIds(tx, run, performanceStep.id)
        if (observationIds.isEmpty()) return 0

        val sourceRun = COMPANY_PROFILE_ENRICHMENT_RUNS.`as`("correction_performance_source_run")
        val locked =
            tx
                .select(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID,
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID,
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT,
                    sourceRun.BUSINESS_NUMBER,
                ).from(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .join(sourceRun)
                .on(sourceRun.ID.eq(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.RUN_ID))
                .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.`in`(observationIds))
                .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID)
                .forUpdate()
                .of(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .fetch()
        if (locked.size != observationIds.size) persistenceError("정정 대상 공공조달 실적 관측 연결이 누락되었습니다.")

        // 먼저 기간 결과가 가리키는 관측을 기록 ID 순서대로 잠가 번호와 기존 연결을 확인한다.
        // 아직 연결되지 않은 관측만 현재 회사에 붙이고, 과거 번호에서 떼어 둔 관측은 다시 붙이지 않는다.
        locked.forEach { row ->
            if (row[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT] != null) {
                persistenceError("과거 사업자번호의 공공조달 실적 관측은 다시 연결할 수 없습니다.")
            }
            if (row[sourceRun.BUSINESS_NUMBER]?.trim() != target.businessNumber.value) {
                persistenceError("정정 대상 번호와 공공조달 실적 관측의 수집 번호가 일치하지 않습니다.")
            }
            val owner = row[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID]
            if (owner != null && owner != companyId) {
                persistenceError("정정 대상 공공조달 실적 관측이 다른 회사에 연결되어 있습니다.")
            }
        }
        val unownedIds =
            locked
                .filter { it[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID] == null }
                .map { required(it[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID], "정정 대상 실적 관측 ID가 없습니다.") }
        if (unownedIds.isEmpty()) return 0
        val updated =
            tx
                .update(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID, companyId)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.`in`(unownedIds))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID.isNull)
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                .execute()
        if (updated != unownedIds.size) persistenceError("정정 대상 공공조달 실적 연결이 다른 요청과 충돌했습니다.")
        return updated
    }

    private fun successfulObservationIds(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        stepId: UUID,
    ): List<UUID> {
        val resolvedIds =
            tx
                .select(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID)
                .from(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RUN_ID.eq(run.id))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(stepId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.eq("SUCCESS"))
                .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL)
                .limit(MAX_PERIODS + 1)
                .fetch(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID)
                .filterNotNull()
        if (resolvedIds.size > MAX_PERIODS) persistenceError("정정 대상 공공조달 실적 기간 수가 올바르지 않습니다.")
        return resolvedIds.distinct()
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_PERIODS = 6
    }
}

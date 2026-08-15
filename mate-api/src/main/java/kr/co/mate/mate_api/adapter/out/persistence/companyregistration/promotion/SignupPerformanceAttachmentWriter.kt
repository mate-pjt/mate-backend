package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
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

/** Current SIGNUP period-result가 resolve한 unowned observation graph만 새 회사에 set-once 연결한다. */
@Component
class SignupPerformanceAttachmentWriter {
    /** Current SIGNUP period-result가 resolve한 unowned observation을 exact 사업자 근거로 잠가 연결한다. */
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
                .execute()
        if (updated != observationIds.size) persistenceError("가입 공공조달 실적 observation 연결 상태가 충돌했습니다.")
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_PERIODS = 6
    }
}

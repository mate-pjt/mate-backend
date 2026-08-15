package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompletedProcurementPerformanceReusePort
import kr.co.mate.mate_api.application.port.out.companyprofile.FindReusableProcurementPerformanceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ReusableProcurementPerformanceObservation
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** source run target join으로 업체번호를 검증하고 최신 완료연도 SUCCESS만 읽는다. */
@Repository
class CompletedProcurementPerformanceReusePersistenceAdapter(
    private val dsl: DSLContext,
) : CompletedProcurementPerformanceReusePort {
    override fun findReusable(command: FindReusableProcurementPerformanceCommand): List<ReusableProcurementPerformanceObservation> {
        if (command.completedPeriods.isEmpty()) return emptyList()
        val sourceRun = COMPANY_PROFILE_ENRICHMENT_RUNS.`as`("source_run")
        val sourceStep = COMPANY_PROFILE_ENRICHMENT_STEPS.`as`("source_step")
        val sourceResult = COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.`as`("source_result")
        val observation = COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.`as`("source_observation")
        val sourceCompany = COMPANIES.`as`("source_company")
        val sourceConnection = ACCOUNT_BUSINESS_CONNECTIONS.`as`("source_connection")
        val requestedByRange =
            command.completedPeriods
                .map { period ->
                    sourceResult.PERIOD_START.eq(period.start).and(sourceResult.PERIOD_END.eq(period.end))
                }.reduce(org.jooq.Condition::or)
        var condition =
            sourceRun.STATUS
                .eq("COMPLETED")
                .and(sourceStep.STEP_TYPE.eq("PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE"))
                .and(sourceResult.STATUS.eq("SUCCESS"))
                .and(sourceResult.PERIOD_TYPE.eq("COMPLETED_YEAR"))
                .and(observation.PERIOD_TYPE.eq("COMPLETED_YEAR"))
                .and(observation.BASIS_YEAR.eq(sourceResult.BASIS_YEAR))
                .and(observation.PERIOD_START.eq(sourceResult.PERIOD_START))
                .and(observation.PERIOD_END.eq(sourceResult.PERIOD_END))
                .and(requestedByRange)
                .and(
                    sourceCompany.BUSINESS_NUMBER
                        .eq(command.businessNumber.value)
                        .or(sourceConnection.BUSINESS_NUMBER.eq(command.businessNumber.value)),
                )
        if (command.claim.triggerType == CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH) {
            condition = condition.and(observation.COMPANY_ID.eq(requireNotNull(command.claim.companyId)))
        } else {
            condition = condition.and(observation.COMPANY_ID.isNull)
        }
        val records =
            dsl
                .select(
                    observation.ID,
                    observation.PERIOD_START,
                    observation.PERIOD_END,
                    observation.OBSERVED_AT,
                ).distinctOn(observation.PERIOD_START, observation.PERIOD_END)
                .from(observation)
                .join(sourceResult)
                .on(sourceResult.RESOLVED_OBSERVATION_ID.eq(observation.ID))
                .join(sourceStep)
                .on(sourceStep.ID.eq(sourceResult.STEP_ID))
                .and(sourceStep.RUN_ID.eq(sourceResult.RUN_ID))
                .join(sourceRun)
                .on(sourceRun.ID.eq(sourceResult.RUN_ID))
                .leftJoin(sourceCompany)
                .on(sourceCompany.ID.eq(sourceRun.COMPANY_ID))
                .leftJoin(sourceConnection)
                .on(sourceConnection.ID.eq(sourceRun.ACCOUNT_BUSINESS_CONNECTION_ID))
                .where(condition)
                .orderBy(
                    observation.PERIOD_START,
                    observation.PERIOD_END,
                    observation.OBSERVED_AT.desc(),
                    observation.ID.desc(),
                ).limit(5)
                .fetch()
        val ordinalByRange = command.completedPeriods.associate { (it.start to it.end) to it.ordinal }
        return records.map { record ->
            ReusableProcurementPerformanceObservation(
                periodOrdinal = requireNotNull(ordinalByRange[record[observation.PERIOD_START] to record[observation.PERIOD_END]]),
                observationId = requireNotNull(record[observation.ID]),
            )
        }
    }
}

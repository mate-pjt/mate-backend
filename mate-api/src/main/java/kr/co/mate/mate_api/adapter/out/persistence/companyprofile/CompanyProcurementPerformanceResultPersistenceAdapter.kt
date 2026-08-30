package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.BindReusableProcurementPerformanceObservationsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceFreshOutcome
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceResultPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.RecordCompanyProcurementPerformancePeriodCommand
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceAcquisitionMode
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** fresh observation/result 원자 기록과 완료연도 reuse의 exact 멱등 binding을 구현한다. */
@Repository
class CompanyProcurementPerformanceResultPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProcurementPerformanceResultPersistencePort {
    override fun recordFreshResult(command: RecordCompanyProcurementPerformancePeriodCommand): Boolean {
        val observationId =
            when (val outcome = command.outcome) {
                is CompanyProcurementPerformanceFreshOutcome.Success -> insertObservation(command, outcome)
                else -> null
            }
        val shape = command.outcome.toStoredShape(observationId)
        val updated =
            dsl
                .update(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS, shape.status.name)
                .set(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ACQUISITION_MODE,
                    PublicProcurementPerformanceAcquisitionMode.FRESH.name,
                ).set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID, observationId)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.FAILURE_CATEGORY, shape.failureCategory)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_AT, command.outcome.resolvedAt)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION, command.reservation.version + 1)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.UPDATED_AT, command.now)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ID.eq(command.reservation.id))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(command.stepId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION.eq(command.reservation.version))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO.eq(command.reservation.parentAttemptNo.toShort()))
                .and(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.`in`(
                        PublicProcurementPerformancePeriodStatus.PENDING.name,
                        PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE.name,
                    ),
                ).execute()
        if (updated != 1) persistenceError("공공조달통계 period 결과를 저장할 수 없습니다.")
        return true
    }

    override fun bindReusableObservations(command: BindReusableProcurementPerformanceObservationsCommand) {
        // 먼저 재사용할 관측을 식별번호 순서로 잠가 번호 정정과 엇갈리지 않게 한 뒤 각 기간 결과에 연결한다.
        command.observations.sortedBy { it.observationId }.forEach { reusable ->
            val availableObservation =
                dsl
                    .select(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID)
                    .from(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                    .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.eq(reusable.observationId))
                    .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                    .forUpdate()
                    .fetchOne()
            if (availableObservation == null) persistenceError("완료연도 공공조달통계 observation을 재사용할 수 없습니다.")
            val exactObservation =
                dsl
                    .selectOne()
                    .from(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                    .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.eq(reusable.observationId))
                    .and(
                        COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.BASIS_YEAR.eq(
                            COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.BASIS_YEAR,
                        ),
                    ).and(
                        COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_TYPE.eq(
                            COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_TYPE,
                        ),
                    ).and(
                        COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_START.eq(
                            COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_START,
                        ),
                    ).and(
                        COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_END.eq(
                            COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_END,
                        ),
                    ).and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
            val updated =
                dsl
                    .update(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                    .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS, PublicProcurementPerformancePeriodStatus.SUCCESS.name)
                    .set(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ACQUISITION_MODE,
                        PublicProcurementPerformanceAcquisitionMode.REUSED_COMPLETED_YEAR.name,
                    ).set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID, reusable.observationId)
                    .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.FAILURE_CATEGORY, null as String?)
                    .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_AT, command.now)
                    .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO, command.parentAttemptNo.toShort())
                    .set(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION,
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION.plus(1L),
                    ).set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.UPDATED_AT, command.now)
                    .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(command.stepId))
                    .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL.eq(reusable.periodOrdinal.toShort()))
                    .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_TYPE.eq("COMPLETED_YEAR"))
                    .andExists(exactObservation)
                    .and(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.`in`(
                            PublicProcurementPerformancePeriodStatus.PENDING.name,
                            PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE.name,
                        ),
                    ).and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO.lt(command.parentAttemptNo.toShort()))
                    .execute()
            when {
                updated == 1 -> Unit
                updated == 0 && isExactReusableBinding(command.stepId, reusable.periodOrdinal, reusable.observationId) -> Unit
                else -> persistenceError("완료연도 공공조달통계 observation을 cursor에 연결할 수 없습니다.")
            }
        }
    }

    private fun insertObservation(
        command: RecordCompanyProcurementPerformancePeriodCommand,
        outcome: CompanyProcurementPerformanceFreshOutcome.Success,
    ): UUID {
        val observationId = UUID.randomUUID()
        val value = outcome.value
        val period = command.reservation.period
        dsl
            .insertInto(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID, observationId)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID, command.companyId)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.RUN_ID, command.runId)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.STEP_ID, command.stepId)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.BASIS_YEAR, period.basisYear.toShort())
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_TYPE, period.type.name)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_START, period.start)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_END, period.end)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.LINK_SYSTEM_NAME, value.linkSystemName)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.CONSTRUCTION_CONTRACT_COUNT, value.constructionContractCount)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.CONSTRUCTION_CONTRACT_AMOUNT, value.constructionContractAmount)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.OBSERVED_AT, value.observedAt)
            .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.CREATED_AT, command.now)
            .execute()
        return observationId
    }

    private fun isExactReusableBinding(
        stepId: UUID,
        periodOrdinal: Int,
        observationId: UUID,
    ): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .join(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .on(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.eq(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID,
                    ),
                ).and(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.BASIS_YEAR.eq(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.BASIS_YEAR,
                    ),
                ).and(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_TYPE.eq(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_TYPE,
                    ),
                ).and(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_START.eq(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_START,
                    ),
                ).and(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.PERIOD_END.eq(
                        COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_END,
                    ),
                ).and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(stepId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL.eq(periodOrdinal.toShort()))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_TYPE.eq("COMPLETED_YEAR"))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.eq(PublicProcurementPerformancePeriodStatus.SUCCESS.name))
                .and(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ACQUISITION_MODE.eq(
                        PublicProcurementPerformanceAcquisitionMode.REUSED_COMPLETED_YEAR.name,
                    ),
                ).and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID.eq(observationId)),
        )

    private fun CompanyProcurementPerformanceFreshOutcome.toStoredShape(observationId: UUID?): StoredShape =
        when (this) {
            is CompanyProcurementPerformanceFreshOutcome.Success ->
                StoredShape(PublicProcurementPerformancePeriodStatus.SUCCESS, null).also { require(observationId != null) }

            is CompanyProcurementPerformanceFreshOutcome.NoData ->
                StoredShape(PublicProcurementPerformancePeriodStatus.NO_DATA, null)

            is CompanyProcurementPerformanceFreshOutcome.IdentityMismatch ->
                StoredShape(PublicProcurementPerformancePeriodStatus.IDENTITY_MISMATCH, failureCategory)

            is CompanyProcurementPerformanceFreshOutcome.Failure ->
                StoredShape(
                    if (retryable) {
                        PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE
                    } else {
                        PublicProcurementPerformancePeriodStatus.PERMANENT_FAILURE
                    },
                    failureCategory,
                )
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class StoredShape(
        val status: PublicProcurementPerformancePeriodStatus,
        val failureCategory: String?,
    )
}

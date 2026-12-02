package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceCursorPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodCandidate
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformancePeriodReservation
import kr.co.mate.mate_api.application.port.out.companyprofile.ReserveCompanyProcurementPerformancePeriodCommand
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceAcquisitionMode
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriod
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodStatus
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePolicy
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyProcurementPerformancePeriodResultsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 여섯 period cursor의 초기화 검증, 호출 예약, completion 잠금을 구현한다. */
@Repository
class CompanyProcurementPerformanceCursorPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProcurementPerformanceCursorPersistencePort {
    override fun insertMissingPeriods(
        runId: UUID,
        stepId: UUID,
        periods: List<PublicProcurementPerformancePeriod>,
        now: OffsetDateTime,
    ) {
        require(periods.map { it.ordinal } == (0..5).toList()) {
            "Public procurement performance must initialize ordered six periods"
        }
        periods.forEach { period ->
            dsl
                .insertInto(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ID, UUID.randomUUID())
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RUN_ID, runId)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID, stepId)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL, period.ordinal.toShort())
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.BASIS_YEAR, period.basisYear.toShort())
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_TYPE, period.type.name)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_START, period.start)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_END, period.end)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS, PublicProcurementPerformancePeriodStatus.PENDING.name)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO, 0.toShort())
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION, 0L)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.CREATED_AT, now)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.UPDATED_AT, now)
                .onConflict(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID,
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL,
                ).doNothing()
                .execute()
        }
        verifyStoredPeriods(runId, stepId, periods)
    }

    override fun findNextCallable(
        stepId: UUID,
        parentAttemptNo: Int,
    ): CompanyProcurementPerformancePeriodCandidate? =
        dsl
            .selectFrom(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
            .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(stepId))
            .and(
                COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.`in`(
                    PublicProcurementPerformancePeriodStatus.PENDING.name,
                    PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE.name,
                ),
            ).and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO.lt(parentAttemptNo.toShort()))
            .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL)
            .limit(1)
            .fetchOne()
            ?.let { record ->
                CompanyProcurementPerformancePeriodCandidate(
                    id = required(record.id, "공공조달통계 period ID가 없습니다."),
                    period = record.toPeriod(),
                    version = required(record.version, "공공조달통계 period version이 없습니다."),
                )
            }

    override fun reserveForHttp(
        command: ReserveCompanyProcurementPerformancePeriodCommand,
    ): CompanyProcurementPerformancePeriodReservation? {
        val record =
            dsl
                .update(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO, command.parentAttemptNo.toShort())
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION, command.expectedVersion + 1)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.UPDATED_AT, command.now)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ID.eq(command.periodId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(command.stepId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION.eq(command.expectedVersion))
                .and(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.`in`(
                        PublicProcurementPerformancePeriodStatus.PENDING.name,
                        PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE.name,
                    ),
                ).and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO.lt(command.parentAttemptNo.toShort()))
                .returning()
                .fetchOne()
                ?: return null
        return CompanyProcurementPerformancePeriodReservation(
            id = required(record.id, "예약한 공공조달통계 period ID가 없습니다."),
            period = record.toPeriod(),
            parentAttemptNo = command.parentAttemptNo,
            version = required(record.version, "예약한 공공조달통계 period version이 없습니다."),
            leaseUntil = command.leaseUntil,
        )
    }

    override fun findAllForUpdate(stepId: UUID): List<CompanyProcurementPerformancePeriodReadModel> =
        dsl
            .selectFrom(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
            .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(stepId))
            .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL)
            .limit(6)
            .forUpdate()
            .fetch { record ->
                CompanyProcurementPerformancePeriodReadModel(
                    id = required(record.id, "공공조달통계 period ID가 없습니다."),
                    ordinal = required(record.periodOrdinal, "공공조달통계 period 순서가 없습니다.").toInt(),
                    status = enumValue(record.status, "공공조달통계 period 상태가 올바르지 않습니다."),
                    lastAttemptNo = required(record.lastAttemptNo, "공공조달통계 period attempt가 없습니다.").toInt(),
                    version = required(record.version, "공공조달통계 period version이 없습니다."),
                )
            }

    override fun markRetryExhausted(
        stepId: UUID,
        ordinals: Collection<Int>,
        now: OffsetDateTime,
    ) {
        if (ordinals.isEmpty()) return
        val updated =
            dsl
                .update(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .set(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS,
                    PublicProcurementPerformancePeriodStatus.PERMANENT_FAILURE.name,
                ).set(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.ACQUISITION_MODE,
                    PublicProcurementPerformanceAcquisitionMode.FRESH.name,
                ).set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_OBSERVATION_ID, null as UUID?)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.FAILURE_CATEGORY, RETRY_EXHAUSTED_CATEGORY)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.RESOLVED_AT, now)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.LAST_ATTEMPT_NO, 4.toShort())
                .set(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION,
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.VERSION.plus(1L),
                ).set(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.UPDATED_AT, now)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(stepId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL.`in`(ordinals.map(Int::toShort)))
                .and(
                    COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STATUS.`in`(
                        PublicProcurementPerformancePeriodStatus.PENDING.name,
                        PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE.name,
                    ),
                ).execute()
        if (updated != ordinals.size) persistenceError("공공조달통계 retry-exhausted period 수가 일치하지 않습니다.")
    }

    private fun verifyStoredPeriods(
        runId: UUID,
        stepId: UUID,
        expectedPeriods: List<PublicProcurementPerformancePeriod>,
    ) {
        val expectedByOrdinal = expectedPeriods.associateBy(PublicProcurementPerformancePeriod::ordinal)
        val stored =
            dsl
                .selectFrom(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.STEP_ID.eq(stepId))
                .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_PERIOD_RESULTS.PERIOD_ORDINAL)
                .forUpdate()
                .fetch()
        val exact =
            stored.size == PublicProcurementPerformancePolicy.PERIOD_COUNT &&
                stored.all { record ->
                    record.runId == runId && record.toPeriod() == expectedByOrdinal[record.periodOrdinal?.toInt()]
                }
        if (!exact) persistenceError("저장된 공공조달통계 여섯 period가 run 기준 기간과 일치하지 않습니다.")
    }

    private fun CompanyProcurementPerformancePeriodResultsRecord.toPeriod() =
        PublicProcurementPerformancePeriod(
            ordinal = required(periodOrdinal, "공공조달통계 period 순서가 없습니다.").toInt(),
            basisYear = required(basisYear, "공공조달통계 기준연도가 없습니다.").toInt(),
            type = enumValue(periodType, "공공조달통계 period 종류가 올바르지 않습니다."),
            start = required(periodStart, "공공조달통계 시작일이 없습니다."),
            end = required(periodEnd, "공공조달통계 종료일이 없습니다."),
        )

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
        const val RETRY_EXHAUSTED_CATEGORY = "PUBLIC_STATS_RETRY_EXHAUSTED"
    }
}

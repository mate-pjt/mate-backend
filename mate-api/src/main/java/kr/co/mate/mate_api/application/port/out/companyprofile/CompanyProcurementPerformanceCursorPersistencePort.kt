package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriod
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 여섯 기간 cursor의 초기화, 호출 예약, 집계 잠금을 소유하는 persistence 경계다. */
interface CompanyProcurementPerformanceCursorPersistencePort {
    /** run 생성 월로 계산한 여섯 cursor를 멱등 생성하고 저장 shape를 검증한다. */
    fun insertMissingPeriods(
        runId: UUID,
        stepId: UUID,
        periods: List<PublicProcurementPerformancePeriod>,
        now: OffsetDateTime,
    )

    /** 현재 parent attempt에서 아직 호출하지 않은 첫 period를 bounded 조회한다. */
    fun findNextCallable(
        stepId: UUID,
        parentAttemptNo: Int,
    ): CompanyProcurementPerformancePeriodCandidate?

    /** expected version을 확인하고 한 period를 현재 parent attempt의 HTTP 호출로 예약한다. */
    fun reserveForHttp(command: ReserveCompanyProcurementPerformancePeriodCommand): CompanyProcurementPerformancePeriodReservation?

    /** 공통 completion/recovery가 여섯 cursor를 같은 transaction에서 잠가 읽는다. */
    fun findAllForUpdate(stepId: UUID): List<CompanyProcurementPerformancePeriodReadModel>

    /** attempt 4에 남은 PENDING/TRANSIENT cursor만 retry-exhausted permanent로 닫는다. */
    fun markRetryExhausted(
        stepId: UUID,
        ordinals: Collection<Int>,
        now: OffsetDateTime,
    )
}

/** HTTP permit 대기 전 식별한 호출 후보와 optimistic version이다. */
data class CompanyProcurementPerformancePeriodCandidate(
    val id: UUID,
    val period: PublicProcurementPerformancePeriod,
    val version: Long,
)

/** lease 갱신과 cursor CAS를 통과하여 외부 호출이 허용된 한 period다. */
data class CompanyProcurementPerformancePeriodReservation(
    val id: UUID,
    val period: PublicProcurementPerformancePeriod,
    val parentAttemptNo: Int,
    val version: Long,
    val leaseUntil: OffsetDateTime,
)

/** period cursor의 집계용 상태다. */
data class CompanyProcurementPerformancePeriodReadModel(
    val id: UUID,
    val ordinal: Int,
    val status: PublicProcurementPerformancePeriodStatus,
    val lastAttemptNo: Int,
    val version: Long,
)

/** 한 parent attempt에서 period 호출을 한 번만 예약하는 CAS 값이다. */
data class ReserveCompanyProcurementPerformancePeriodCommand(
    val periodId: UUID,
    val stepId: UUID,
    val expectedVersion: Long,
    val parentAttemptNo: Int,
    val leaseUntil: OffsetDateTime,
    val now: OffsetDateTime,
)

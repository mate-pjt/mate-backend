package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import java.time.OffsetDateTime
import java.util.UUID

/** fresh observation/result 기록과 완료연도 reuse binding을 소유하는 persistence 경계다. */
interface CompanyProcurementPerformanceResultPersistencePort {
    /** fresh 결과를 저장하며 SUCCESS이면 observation insert와 cursor 연결을 원자 처리한다. */
    fun recordFreshResult(command: RecordCompanyProcurementPerformancePeriodCommand): Boolean

    /** 완료연도 source observation을 복제하지 않고 current cursor에 검증된 멱등 연결한다. */
    fun bindReusableObservations(command: BindReusableProcurementPerformanceObservationsCommand)
}

/** fresh 공식 조회 결과를 cursor와 observation으로 기록하는 값이다. */
data class RecordCompanyProcurementPerformancePeriodCommand(
    val reservation: CompanyProcurementPerformancePeriodReservation,
    val runId: UUID,
    val stepId: UUID,
    val companyId: Long?,
    val outcome: CompanyProcurementPerformanceFreshOutcome,
    val now: OffsetDateTime,
)

/** 원문 없이 persistence가 저장할 수 있도록 축약한 fresh period 결과다. */
sealed interface CompanyProcurementPerformanceFreshOutcome {
    val resolvedAt: OffsetDateTime

    /** 검증된 count/amount를 append-only observation으로 만드는 성공 결과다. */
    data class Success(
        val value: PublicProcurementPerformanceValue,
    ) : CompanyProcurementPerformanceFreshOutcome {
        override val resolvedAt: OffsetDateTime = value.observedAt
    }

    /** 해당 기간의 공식 집계가 없는 정상 결과다. */
    data class NoData(
        override val resolvedAt: OffsetDateTime,
    ) : CompanyProcurementPerformanceFreshOutcome

    /** exact 응답 식별자가 요청 업체번호와 다른 결과다. */
    data class IdentityMismatch(
        override val resolvedAt: OffsetDateTime,
        val failureCategory: String,
    ) : CompanyProcurementPerformanceFreshOutcome

    /** 안전한 분류만 보존하는 transient 또는 permanent provider 실패다. */
    data class Failure(
        override val resolvedAt: OffsetDateTime,
        val retryable: Boolean,
        val failureCategory: String,
    ) : CompanyProcurementPerformanceFreshOutcome
}

/** current cursor와 완료연도 source observation의 연결 목록이다. */
data class BindReusableProcurementPerformanceObservationsCommand(
    val stepId: UUID,
    val parentAttemptNo: Int,
    val observations: List<ReusableProcurementPerformanceObservation>,
    val now: OffsetDateTime,
) {
    init {
        require(parentAttemptNo in 1..4) { "Public procurement performance parent attempt is out of range" }
        require(observations.all { it.periodOrdinal in 1..5 }) {
            "Reusable public procurement performance ordinal is out of range"
        }
        require(observations.map { it.periodOrdinal }.distinct().size == observations.size) {
            "Reusable public procurement performance ordinals must be distinct"
        }
    }
}

/** exact 기간과 업체 identity 검증을 통과한 기존 SUCCESS observation이다. */
data class ReusableProcurementPerformanceObservation(
    val periodOrdinal: Int,
    val observationId: UUID,
)

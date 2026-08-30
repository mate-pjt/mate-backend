package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

private const val ADMIN_REFRESH = "ADMIN_REFRESH"
private val ACTIVE_RUN_STATUSES = listOf(CompanyProfileEnrichmentRunStatus.PENDING.name, CompanyProfileEnrichmentRunStatus.RUNNING.name)
private val TERMINAL_STEP_STATUSES = CompanyProfileEnrichmentStepStatus.entries.filter { it.terminal }.map { it.name }

/** 사업자번호를 바로잡기 전에 시작한 관리자 공개정보 조회만 안전하게 종료한다. */
@Component
class CompanyActiveAdminRefreshCancellationWriter {
    /** 상위 거래 안에서 회사의 진행 중인 관리자 조회와 아직 끝나지 않은 단계를 취소한다. */
    fun cancel(
        tx: DSLContext,
        companyId: Long,
        now: OffsetDateTime,
    ): CompanyActiveAdminRefreshCancellationResult {
        // 먼저 조회 작업을 ID 순서대로 잠그고 그 아래의 미완료 단계도 ID 순서대로 잠근다.
        // 기존 결과는 보존하면서 진행 중인 작업만 끝낸다.
        val runIds = lockActiveRunIds(tx, companyId)
        if (runIds.isEmpty()) return CompanyActiveAdminRefreshCancellationResult(0, 0)
        val activeStepIds = lockActiveStepIds(tx, runIds)
        val cancelledSteps = cancelSteps(tx, activeStepIds, now)
        val cancelledRuns = cancelRuns(tx, runIds, now)
        return CompanyActiveAdminRefreshCancellationResult(cancelledRuns, cancelledSteps)
    }

    private fun lockActiveRunIds(
        tx: DSLContext,
        companyId: Long,
    ): List<UUID> =
        tx
            .select(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)
            .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID.eq(companyId))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq(ADMIN_REFRESH))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(ACTIVE_RUN_STATUSES))
            .orderBy(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)
            .forUpdate()
            .fetch(COMPANY_PROFILE_ENRICHMENT_RUNS.ID)
            .map { required(it, "관리자 공개정보 조회 ID가 없습니다.") }

    private fun lockActiveStepIds(
        tx: DSLContext,
        runIds: List<UUID>,
    ): List<UUID> =
        tx
            .select(COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
            .from(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .where(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.`in`(runIds))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.notIn(TERMINAL_STEP_STATUSES))
            .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
            .forUpdate()
            .fetch(COMPANY_PROFILE_ENRICHMENT_STEPS.ID)
            .map { required(it, "관리자 공개정보 조회 단계 ID가 없습니다.") }

    private fun cancelSteps(
        tx: DSLContext,
        stepIds: List<UUID>,
        now: OffsetDateTime,
    ): Int {
        if (stepIds.isEmpty()) return 0
        val updated =
            tx
                .update(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS, CompanyProfileEnrichmentStepStatus.CANCELLED.name)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_OWNER)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.LEASE_UNTIL)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.LAST_FAILURE_CATEGORY)
                .setNull(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT, now)
                .set(COMPANY_PROFILE_ENRICHMENT_STEPS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_ENRICHMENT_STEPS.ID.`in`(stepIds))
                .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.notIn(TERMINAL_STEP_STATUSES))
                .execute()
        if (updated != stepIds.size) persistenceError("관리자 공개정보 조회 단계가 다른 요청과 충돌했습니다.")
        return updated
    }

    private fun cancelRuns(
        tx: DSLContext,
        runIds: List<UUID>,
        now: OffsetDateTime,
    ): Int {
        val updated =
            tx
                .update(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS, CompanyProfileEnrichmentRunStatus.CANCELLED.name)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS, COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT, now)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.`in`(runIds))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(ACTIVE_RUN_STATUSES))
                .execute()
        if (updated != runIds.size) persistenceError("관리자 공개정보 조회가 다른 요청과 충돌했습니다.")
        return updated
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class CompanyActiveAdminRefreshCancellationResult(
    val cancelledRuns: Int,
    val cancelledSteps: Int,
)

package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.BindCompanyProfileEnrichmentRunRequestCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunRequestReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyProfileEnrichmentRunProgressCommand
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRun
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** run aggregate와 account-scoped idempotency ledger를 저장하는 jOOQ adapter다. */
@Repository
class CompanyProfileEnrichmentRunPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileEnrichmentRunPersistencePort {
    override fun findRequest(
        accountId: Long,
        idempotencyKey: UUID,
    ): CompanyProfileEnrichmentRunRequestReadModel? =
        dsl
            .selectFrom(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS)
            .where(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.REQUESTED_BY_ACCOUNT_ID.eq(accountId))
            .and(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .limit(1)
            .fetchOne()
            ?.let {
                CompanyProfileEnrichmentRunRequestReadModel(
                    accountId = required(it.requestedByAccountId, "보강 요청 계정이 없습니다."),
                    idempotencyKey = required(it.idempotencyKey, "보강 요청 키가 없습니다."),
                    companyId = required(it.companyId, "보강 요청 회사가 없습니다."),
                    runId = required(it.runId, "보강 요청 run이 없습니다."),
                )
            }

    override fun findById(runId: UUID): CompanyProfileEnrichmentRun? =
        runSelect()
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(runId))
            .limit(1)
            .fetchOne()
            ?.let(::toRun)

    override fun findByIdForUpdate(runId: UUID): CompanyProfileEnrichmentRun? =
        runSelect()
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(runId))
            .forUpdate()
            .fetchOne()
            ?.let(::toRun)

    override fun findActiveByCompany(companyId: Long): CompanyProfileEnrichmentRun? =
        runSelect()
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID.eq(companyId))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(ACTIVE_STATUSES))
            .limit(1)
            .fetchOne()
            ?.let(::toRun)

    override fun insert(run: CompanyProfileEnrichmentRun) {
        val inserted =
            dsl
                .insertInto(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.ID, run.id)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID, run.accountBusinessConnectionId)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID, run.companyId)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER, run.businessNumber.value)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.REQUESTED_BY_ACCOUNT_ID, run.requestedByAccountId)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE, run.triggerType.name)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS, run.status.name)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS, run.totalSteps)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS, run.completedSteps)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT, run.startedAt)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT, run.completedAt)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT, run.createdAt)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT, run.updatedAt)
                .execute()
        if (inserted != 1) persistenceError("회사 프로필 보강 run을 생성할 수 없습니다.")
    }

    override fun bindRequest(command: BindCompanyProfileEnrichmentRunRequestCommand): Boolean =
        dsl
            .insertInto(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS)
            .set(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.REQUESTED_BY_ACCOUNT_ID, command.accountId)
            .set(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
            .set(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.COMPANY_ID, command.companyId)
            .set(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.RUN_ID, command.runId)
            .set(COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.CREATED_AT, command.createdAt)
            .onConflict(
                COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.REQUESTED_BY_ACCOUNT_ID,
                COMPANY_PROFILE_ENRICHMENT_RUN_REQUESTS.IDEMPOTENCY_KEY,
            ).doNothing()
            .execute() == 1

    override fun markRunning(
        runId: UUID,
        startedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(COMPANY_PROFILE_ENRICHMENT_RUNS)
            .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS, CompanyProfileEnrichmentRunStatus.RUNNING.name)
            .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT, startedAt)
            .set(COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT, startedAt)
            .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(runId))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.eq(CompanyProfileEnrichmentRunStatus.PENDING.name))
            .execute() == 1

    override fun updateProgress(command: UpdateCompanyProfileEnrichmentRunProgressCommand) {
        var update =
            dsl
                .update(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS, command.status.name)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS, command.completedSteps)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT, command.now)
        if (command.status == CompanyProfileEnrichmentRunStatus.COMPLETED ||
            command.status == CompanyProfileEnrichmentRunStatus.CANCELLED
        ) {
            update = update.set(COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT, command.now)
        }
        if (command.status == CompanyProfileEnrichmentRunStatus.COMPLETED) {
            update =
                update.set(
                    COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT,
                    DSL.coalesce(COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT, command.now),
                )
        }
        val updated =
            update
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(command.runId))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.`in`(command.expectedStatuses.map { it.name }))
                .execute()
        if (updated != 1) persistenceError("회사 프로필 보강 run 진행률을 갱신할 수 없습니다.")
    }

    private fun runSelect() =
        dsl
            .select(
                COMPANY_PROFILE_ENRICHMENT_RUNS.ID,
                COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID,
                COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID,
                COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER,
                COMPANY_PROFILE_ENRICHMENT_RUNS.REQUESTED_BY_ACCOUNT_ID,
                COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE,
                COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS,
                COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS,
                COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS,
                COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT,
                COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT,
                COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT,
                COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT,
            ).from(COMPANY_PROFILE_ENRICHMENT_RUNS)

    private fun toRun(record: Record): CompanyProfileEnrichmentRun =
        CompanyProfileEnrichmentRun(
            id = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.ID], "보강 run ID가 없습니다."),
            accountBusinessConnectionId = record[COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID],
            companyId = record[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPANY_ID],
            businessNumber =
                BusinessNumber(
                    required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER], "보강 run 사업자번호가 없습니다.").trim(),
                ),
            requestedByAccountId = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.REQUESTED_BY_ACCOUNT_ID], "보강 요청자가 없습니다."),
            triggerType = enumValue(record[COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE], "보강 trigger가 올바르지 않습니다."),
            status = enumValue(record[COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS], "보강 run 상태가 올바르지 않습니다."),
            totalSteps = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS], "보강 전체 step 수가 없습니다."),
            completedSteps = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS], "보강 완료 step 수가 없습니다."),
            startedAt = record[COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT],
            completedAt = record[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT],
            createdAt = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT], "보강 run 생성시각이 없습니다."),
            updatedAt = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT], "보강 run 수정시각이 없습니다."),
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
        val ACTIVE_STATUSES =
            listOf(
                CompanyProfileEnrichmentRunStatus.PENDING.name,
                CompanyProfileEnrichmentRunStatus.RUNNING.name,
            )
    }
}

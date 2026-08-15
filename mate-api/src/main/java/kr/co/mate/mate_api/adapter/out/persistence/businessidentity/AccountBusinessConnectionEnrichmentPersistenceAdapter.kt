package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentClaim
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionIndustryCandidate
import kr.co.mate.mate_api.application.port.out.companyregistration.ClaimAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailExhaustedConnectionEnrichmentLeaseCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ScheduleAccountBusinessConnectionEnrichmentRetryCommand
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentPolicy
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBusinessConnectionEnrichmentJobsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBusinessConnectionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** connection 선잠금과 job lease fence로 해제 이후 늦은 나라장터 결과를 차단한다. */
@Repository
class AccountBusinessConnectionEnrichmentPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountBusinessConnectionEnrichmentPersistencePort {
    override fun failNextExhaustedLease(command: FailExhaustedConnectionEnrichmentLeaseCommand): Boolean =
        transitionOrFalse("만료된 사업자 연결 보강 lease를 회수할 수 없습니다.") { tx ->
            val candidate =
                tx
                    .select(
                        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID,
                        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID,
                    ).from(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                    .join(ACCOUNT_BUSINESS_CONNECTIONS)
                    .on(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID))
                    .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS.eq(AccountBusinessConnectionEnrichmentStatus.PROCESSING.name))
                    .and(
                        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT.eq(
                            AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS,
                        ),
                    ).and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL.le(DSL.currentOffsetDateTime()))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                    .and(noSignupRun())
                    .orderBy(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID)
                    .limit(1)
                    .fetchOne()
                    ?: return@transitionOrFalse false
            val connectionId =
                required(
                    candidate[ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID],
                    "회수할 connection ID가 없습니다.",
                )
            tx.lockActiveConnection(connectionId, skipLocked = true) ?: return@transitionOrFalse false
            if (tx.hasSignupRun(connectionId)) return@transitionOrFalse false
            val jobId = required(candidate[ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID], "회수할 job ID가 없습니다.")
            val lockedJob = tx.lockJob(jobId) ?: return@transitionOrFalse false
            val databaseNow = tx.databaseNow()
            if (
                lockedJob.status != AccountBusinessConnectionEnrichmentStatus.PROCESSING.name ||
                lockedJob.attemptCount != AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS ||
                lockedJob.leaseUntil?.isAfter(databaseNow) != false
            ) {
                return@transitionOrFalse false
            }
            tx
                .update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.FAILED.name)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, null as UUID?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, databaseNow)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, databaseNow)
                .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID.eq(jobId))
                .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS.eq(AccountBusinessConnectionEnrichmentStatus.PROCESSING.name))
                .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER.eq(lockedJob.leaseOwner))
                .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT.eq(AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS))
                .execute() == 1
        }

    override fun claimNext(command: ClaimAccountBusinessConnectionEnrichmentCommand): AccountBusinessConnectionEnrichmentClaim? =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val candidate =
                    tx
                        .select(
                            ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID,
                            ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID,
                        ).from(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                        .join(ACCOUNT_BUSINESS_CONNECTIONS)
                        .on(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID))
                        .where(claimableNow())
                        .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                        .and(noSignupRun())
                        .orderBy(
                            DSL.coalesce(
                                ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT,
                                ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL,
                                ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CREATED_AT,
                            ),
                            ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID,
                        ).limit(1)
                        .fetchOne()
                        ?: return@transactionResult null
                val connectionId =
                    required(
                        candidate[ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID],
                        "선점할 connection ID가 없습니다.",
                    )
                val connection = tx.lockActiveConnection(connectionId, skipLocked = true) ?: return@transactionResult null
                if (tx.hasSignupRun(connectionId)) return@transactionResult null
                val jobId = required(candidate[ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID], "선점할 job ID가 없습니다.")
                val job = tx.lockJob(jobId) ?: return@transactionResult null
                val databaseNow = tx.databaseNow()
                if (!job.isClaimableAt(databaseNow)) return@transactionResult null
                val nextAttempt = required(job.attemptCount, "보강 job 시도 횟수가 없습니다.") + 1
                val leaseUntil = databaseNow.plus(command.leaseDuration)
                val updated =
                    tx
                        .update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.PROCESSING.name)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT, nextAttempt)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, command.leaseOwner)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, leaseUntil)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_ATTEMPT_STARTED_AT, databaseNow)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, null as OffsetDateTime?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, databaseNow)
                        .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID.eq(jobId))
                        .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS.eq(job.status))
                        .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT.eq(job.attemptCount))
                        .execute()
                if (updated != 1) throw EnrichmentCasConflictException()
                AccountBusinessConnectionEnrichmentClaim(
                    jobId = jobId,
                    connectionId = connectionId,
                    leaseOwner = command.leaseOwner,
                    attemptCount = nextAttempt,
                    leaseUntil = leaseUntil,
                    businessNumber = required(connection.businessNumber, "보강 connection 사업자번호가 없습니다.").trim(),
                )
            }
        } catch (_: EnrichmentCasConflictException) {
            null
        } catch (_: DataAccessException) {
            persistenceError("사업자 연결 보강 job을 선점할 수 없습니다.")
        }

    override fun scheduleRetry(command: ScheduleAccountBusinessConnectionEnrichmentRetryCommand): Boolean =
        transitionWithFence("사업자 연결 보강 재시도를 예약할 수 없습니다.", command.connectionId) { tx, databaseNow ->
            val nextAttemptAt =
                required(
                    AccountBusinessConnectionEnrichmentPolicy.nextAttemptAt(command.attemptCount, databaseNow),
                    "사업자 연결 보강 재시도 횟수가 소진되었습니다.",
                )
            tx
                .update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT.name)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, nextAttemptAt)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, null as UUID?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, databaseNow)
                .where(processingFence(command.jobId, command.leaseOwner, command.attemptCount))
                .execute() == 1
        }

    override fun complete(command: CompleteAccountBusinessConnectionEnrichmentCommand): Boolean =
        transitionWithFence("사업자 연결 보강 결과를 저장할 수 없습니다.", command.connectionId) { tx, databaseNow ->
            val job = tx.lockJob(command.jobId) ?: return@transitionWithFence false
            if (!job.matchesFence(command.leaseOwner, command.attemptCount)) return@transitionWithFence false
            val selected = tx.selectPrimaryIndustry(command.candidates)
            tx
                .deleteFrom(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS)
                .where(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.CONNECTION_ID.eq(command.connectionId))
                .execute()
            selected?.let { industry ->
                tx
                    .insertInto(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.CONNECTION_ID, command.connectionId)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.PRIMARY_INDUSTRY_ID, industry.industryId)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.SOURCE_INDUSTRY_CODE, industry.candidate.code)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.SOURCE_INDUSTRY_NAME, industry.candidate.sourceName)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.ENRICHED_AT, databaseNow)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.CREATED_AT, databaseNow)
                    .set(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.UPDATED_AT, databaseNow)
                    .execute()
            }
            val updated =
                tx
                    .update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.SUCCEEDED.name)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, null as UUID?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, databaseNow)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, databaseNow)
                    .where(processingFence(command.jobId, command.leaseOwner, command.attemptCount))
                    .execute()
            if (updated != 1) throw EnrichmentCasConflictException()
            true
        }

    override fun markFailed(command: FailAccountBusinessConnectionEnrichmentCommand): Boolean =
        transitionWithFence("사업자 연결 보강 실패를 확정할 수 없습니다.", command.connectionId) { tx, databaseNow ->
            tx
                .update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.FAILED.name)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, null as UUID?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, databaseNow)
                .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, databaseNow)
                .where(processingFence(command.jobId, command.leaseOwner, command.attemptCount))
                .execute() == 1
        }

    private fun transitionWithFence(
        message: String,
        connectionId: UUID,
        apply: (DSLContext, OffsetDateTime) -> Boolean,
    ): Boolean =
        transitionOrFalse(message) { tx ->
            tx.lockActiveConnection(connectionId, skipLocked = false) ?: return@transitionOrFalse false
            if (tx.hasSignupRun(connectionId)) return@transitionOrFalse false
            apply(tx, tx.databaseNow())
        }

    private fun transitionOrFalse(
        message: String,
        apply: (DSLContext) -> Boolean,
    ): Boolean =
        try {
            dsl.transactionResult { configuration -> apply(DSL.using(configuration)) }
        } catch (_: EnrichmentCasConflictException) {
            false
        } catch (_: DataAccessException) {
            persistenceError(message)
        }

    private fun DSLContext.lockActiveConnection(
        connectionId: UUID,
        skipLocked: Boolean,
    ): AccountBusinessConnectionsRecord? {
        val query =
            selectFrom(ACCOUNT_BUSINESS_CONNECTIONS)
                .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
                .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                .forUpdate()
        return if (skipLocked) query.skipLocked().fetchOne() else query.fetchOne()
    }

    private fun DSLContext.lockJob(jobId: UUID): AccountBusinessConnectionEnrichmentJobsRecord? =
        selectFrom(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
            .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID.eq(jobId))
            .forUpdate()
            .fetchOne()

    private fun DSLContext.hasSignupRun(connectionId: UUID): Boolean =
        fetchExists(
            selectOne()
                .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID.eq(connectionId))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq("SIGNUP")),
        )

    private fun AccountBusinessConnectionEnrichmentJobsRecord.isClaimableAt(now: OffsetDateTime): Boolean =
        when (status) {
            AccountBusinessConnectionEnrichmentStatus.PENDING.name,
            AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT.name,
            ->
                attemptCount != null &&
                    attemptCount!! < AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS &&
                    nextAttemptAt?.let { !it.isAfter(now) } == true
            AccountBusinessConnectionEnrichmentStatus.PROCESSING.name ->
                attemptCount != null &&
                    attemptCount!! < AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS &&
                    leaseUntil?.let { !it.isAfter(now) } == true
            else -> false
        }

    private fun AccountBusinessConnectionEnrichmentJobsRecord.matchesFence(
        leaseOwner: UUID,
        attemptCount: Int,
    ): Boolean =
        status == AccountBusinessConnectionEnrichmentStatus.PROCESSING.name &&
            this.leaseOwner == leaseOwner &&
            this.attemptCount == attemptCount

    private fun processingFence(
        jobId: UUID,
        leaseOwner: UUID,
        attemptCount: Int,
    ): Condition =
        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID
            .eq(jobId)
            .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS.eq(AccountBusinessConnectionEnrichmentStatus.PROCESSING.name))
            .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER.eq(leaseOwner))
            .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT.eq(attemptCount))

    private fun claimableNow(): Condition =
        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS
            .`in`(
                AccountBusinessConnectionEnrichmentStatus.PENDING.name,
                AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT.name,
            ).and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT.le(DSL.currentOffsetDateTime()))
            .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT.lt(AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS))
            .or(
                ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS
                    .eq(AccountBusinessConnectionEnrichmentStatus.PROCESSING.name)
                    .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL.le(DSL.currentOffsetDateTime()))
                    .and(
                        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ATTEMPT_COUNT.lt(
                            AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS,
                        ),
                    ),
            )

    private fun noSignupRun(): Condition =
        DSL.notExists(
            DSL
                .selectOne()
                .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .where(
                    COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID.eq(
                        ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID,
                    ),
                ).and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq("SIGNUP")),
        )

    /** representative 우선, 같은 우선순위에서는 나라장터 등록순으로 exact active match 한 건을 고른다. */
    private fun DSLContext.selectPrimaryIndustry(candidates: List<AccountBusinessConnectionIndustryCandidate>): ResolvedIndustry? {
        if (candidates.isEmpty()) return null
        val masters =
            select(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME)
                .from(INDUSTRIES)
                .where(INDUSTRIES.CODE.`in`(candidates.map { it.code }))
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .fetch()
                .associateBy { required(it[INDUSTRIES.CODE], "업종 마스터 code가 없습니다.") }
        return candidates
            .mapNotNull { candidate ->
                masters[candidate.code]?.let { master ->
                    ResolvedIndustry(
                        candidate,
                        required(master[INDUSTRIES.ID], "업종 마스터 ID가 없습니다."),
                        required(master[INDUSTRIES.NAME], "업종 마스터 이름이 없습니다."),
                    )
                }
            }.sortedWith(
                compareByDescending<ResolvedIndustry> { it.candidate.representative }
                    .thenBy { it.candidate.registrationOrder },
            ).firstOrNull()
    }

    private fun DSLContext.databaseNow(): OffsetDateTime =
        required(
            select(DSL.currentOffsetDateTime()).fetchOne(0, OffsetDateTime::class.java),
            "DB 현재시각을 조회할 수 없습니다.",
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class ResolvedIndustry(
        val candidate: AccountBusinessConnectionIndustryCandidate,
        val industryId: Long,
        val industryName: String,
    )

    private class EnrichmentCasConflictException : RuntimeException()
}

package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobRecord
import kr.co.mate.mate_api.application.port.out.businessverification.ClaimBusinessVerificationJobCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteAcceptedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteRejectedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.ScheduleBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobStatus
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRetryPolicy
import kr.co.mate.mate_api.generated.jooq.tables.records.BusinessRegistrationVerificationJobsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import java.time.OffsetDateTime
import java.util.UUID

/** 공식 검증 queue의 생성, 조회, lease 선점과 CAS 상태 전이를 저장한다. */
internal class BusinessVerificationJobStore {
    fun insert(
        tx: DSLContext,
        jobId: UUID,
        versionId: UUID,
        ocrResultId: UUID,
        generation: Int,
        requestedByAccountId: Long?,
        idempotencyKey: UUID?,
        createdAt: OffsetDateTime,
    ) {
        tx
            .insertInto(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID, jobId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID, versionId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID, ocrResultId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION, generation)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, BusinessVerificationJobStatus.PENDING.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT, 0)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT, createdAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.REQUESTED_BY_ACCOUNT_ID, requestedByAccountId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.IDEMPOTENCY_KEY, idempotencyKey)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.CREATED_AT, createdAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, createdAt)
            .execute()
    }

    fun findInitialJob(
        tx: DSLContext,
        ocrResultId: UUID,
    ): UUID? =
        tx
            .select(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID)
            .from(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID.eq(ocrResultId))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION.eq(1))
            .fetchOne(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID)

    fun findManualRequest(
        tx: DSLContext,
        accountId: Long,
        idempotencyKey: UUID,
    ): BusinessVerificationJobRecord? =
        tx
            .select(
                BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID,
                BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID,
                BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID,
                BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION,
            ).from(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.REQUESTED_BY_ACCOUNT_ID.eq(accountId))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .fetchOne()
            ?.toJobRecord()

    fun nextGeneration(
        tx: DSLContext,
        ocrResultId: UUID,
    ): Int =
        requiredPersistenceValue(
            tx
                .select(DSL.max(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION))
                .from(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID.eq(ocrResultId))
                .fetchOne(0, Int::class.java),
            "공식 검증 이전 generation이 없습니다.",
        ) + 1

    fun claimNext(
        tx: DSLContext,
        command: ClaimBusinessVerificationJobCommand,
    ): BusinessVerificationJobClaim? {
        val databaseNow = tx.databaseNow()
        val leaseUntil = databaseNow.plus(command.leaseDuration)
        val locked =
            tx
                .selectFrom(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                .where(claimableNow())
                .and(
                    BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT.lt(
                        BusinessVerificationRetryPolicy.MAX_ATTEMPTS,
                    ),
                ).and(processablePendingVersion())
                .orderBy(
                    DSL.coalesce(
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.CREATED_AT,
                    ),
                    BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID,
                ).limit(1)
                .forUpdate()
                .skipLocked()
                .fetchOne()
                ?: return null
        val nextAttempt = requiredPersistenceValue(locked.attemptCount, "공식 검증 시도 횟수가 없습니다.") + 1
        val updated =
            tx
                .update(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, BusinessVerificationJobStatus.PROCESSING.name)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT, nextAttempt)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER, command.leaseOwner)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL, leaseUntil)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_ATTEMPT_STARTED_AT, databaseNow)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_RETRYABLE, null as Boolean?)
                .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, databaseNow)
                .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID.eq(locked.id))
                .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS.eq(locked.status))
                .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT.eq(locked.attemptCount))
                .execute()
        if (updated != 1) throw VerificationCasConflictException()

        val ocr =
            tx
                .select(
                    BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED,
                ).from(BUSINESS_REGISTRATION_OCR_RESULTS)
                .where(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(locked.ocrResultId))
                .and(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(locked.versionId))
                .fetchOne()
                ?: persistenceError("공식 검증 OCR 결과를 조회할 수 없습니다.")
        return BusinessVerificationJobClaim(
            identity =
                BusinessVerificationJobIdentity(
                    requiredPersistenceValue(locked.id, "공식 검증 job ID가 없습니다."),
                    requiredPersistenceValue(locked.versionId, "공식 검증 version ID가 없습니다."),
                    requiredPersistenceValue(locked.ocrResultId, "공식 검증 OCR 결과 ID가 없습니다."),
                ),
            verificationGeneration =
                requiredPersistenceValue(locked.verificationGeneration, "공식 검증 generation이 없습니다."),
            attemptCount = nextAttempt,
            leaseOwner = command.leaseOwner,
            leaseUntil = leaseUntil,
            businessNumber =
                requiredPersistenceValue(
                    ocr[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED],
                    "사업자번호가 없습니다.",
                ),
            representativeName =
                requiredPersistenceValue(
                    ocr[BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED],
                    "대표자명이 없습니다.",
                ),
            openingDate =
                requiredPersistenceValue(ocr[BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED], "개업일자가 없습니다."),
        )
    }

    fun scheduleRetry(
        tx: DSLContext,
        command: ScheduleBusinessVerificationRetryCommand,
        nextAttemptAt: OffsetDateTime,
        changedAt: OffsetDateTime,
    ): Boolean =
        tx
            .update(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, BusinessVerificationJobStatus.RETRY_WAIT.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT, nextAttemptAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER, null as UUID?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_RETRYABLE, true)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, changedAt)
            .whereProcessingOwner(command.identity, command.leaseOwner, command.attemptCount)
            .and(processablePendingVersion())
            .execute() == 1

    fun completeAccepted(
        tx: DSLContext,
        command: CompleteAcceptedBusinessVerificationCommand,
        completedAt: OffsetDateTime,
    ): Boolean =
        completeTerminalState(
            tx = tx,
            identity = command.identity,
            leaseOwner = command.leaseOwner,
            attemptCount = command.attemptCount,
            status = BusinessVerificationJobStatus.SUCCEEDED,
            rejectionReason = null,
            resultDigest = command.resultDigest.value,
            completedAt = completedAt,
        )

    fun completeRejected(
        tx: DSLContext,
        command: CompleteRejectedBusinessVerificationCommand,
        completedAt: OffsetDateTime,
    ): Boolean =
        completeTerminalState(
            tx = tx,
            identity = command.identity,
            leaseOwner = command.leaseOwner,
            attemptCount = command.attemptCount,
            status = BusinessVerificationJobStatus.REJECTED,
            rejectionReason = command.rejectionReason.name,
            resultDigest = command.resultDigest.value,
            completedAt = completedAt,
        )

    fun markFailed(
        tx: DSLContext,
        command: FailBusinessVerificationCommand,
        completedAt: OffsetDateTime,
    ): Boolean =
        tx
            .update(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, BusinessVerificationJobStatus.FAILED.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER, null as UUID?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_RETRYABLE, true)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.COMPLETED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, completedAt)
            .whereProcessingOwner(command.identity, command.leaseOwner, command.attemptCount)
            .and(processablePendingVersion())
            .execute() == 1

    fun lockNextExhaustedLease(tx: DSLContext): BusinessRegistrationVerificationJobsRecord? =
        tx
            .selectFrom(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS.eq(BusinessVerificationJobStatus.PROCESSING.name))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT.eq(BusinessVerificationRetryPolicy.MAX_ATTEMPTS))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL.le(DSL.currentOffsetDateTime()))
            .and(processablePendingVersion())
            .orderBy(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL, BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne()

    fun completeExhaustedLease(
        tx: DSLContext,
        locked: BusinessRegistrationVerificationJobsRecord,
        completedAt: OffsetDateTime,
    ): Boolean =
        tx
            .update(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, BusinessVerificationJobStatus.FAILED.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER, null as UUID?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(
                BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_CATEGORY,
                BusinessVerificationFailureCategory.PROCESSING_TIMEOUT.name,
            ).set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_RETRYABLE, true)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.COMPLETED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, completedAt)
            .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID.eq(locked.id))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS.eq(BusinessVerificationJobStatus.PROCESSING.name))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER.eq(locked.leaseOwner))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL.eq(locked.leaseUntil))
            .execute() == 1

    fun lockTerminalJob(
        tx: DSLContext,
        identity: BusinessVerificationJobIdentity,
    ): BusinessRegistrationVerificationJobsRecord? =
        tx
            .selectFrom(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID.eq(identity.jobId))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID.eq(identity.versionId))
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID.eq(identity.ocrResultId))
            .forUpdate()
            .fetchOne()

    private fun completeTerminalState(
        tx: DSLContext,
        identity: BusinessVerificationJobIdentity,
        leaseOwner: UUID,
        attemptCount: Int,
        status: BusinessVerificationJobStatus,
        rejectionReason: String?,
        resultDigest: String,
        completedAt: OffsetDateTime,
    ): Boolean =
        tx
            .update(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, status.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER, null as UUID?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_CATEGORY, null as String?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LAST_FAILURE_RETRYABLE, null as Boolean?)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.REJECTION_REASON, rejectionReason)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.RESULT_DIGEST, resultDigest)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.COMPLETED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, completedAt)
            .whereProcessingOwner(identity, leaseOwner, attemptCount)
            .and(processablePendingVersion())
            .execute() == 1

    private fun claimableNow() =
        BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS
            .`in`(BusinessVerificationJobStatus.PENDING.name, BusinessVerificationJobStatus.RETRY_WAIT.name)
            .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT.le(DSL.currentOffsetDateTime()))
            .or(
                BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS
                    .eq(BusinessVerificationJobStatus.PROCESSING.name)
                    .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL.le(DSL.currentOffsetDateTime())),
            )

    private fun Record.toJobRecord(): BusinessVerificationJobRecord =
        BusinessVerificationJobRecord(
            identity =
                BusinessVerificationJobIdentity(
                    requiredPersistenceValue(this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID], "공식 검증 job ID가 없습니다."),
                    requiredPersistenceValue(
                        this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID],
                        "공식 검증 version ID가 없습니다.",
                    ),
                    requiredPersistenceValue(
                        this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID],
                        "공식 검증 OCR 결과 ID가 없습니다.",
                    ),
                ),
            verificationGeneration =
                requiredPersistenceValue(
                    this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION],
                    "공식 검증 generation이 없습니다.",
                ),
        )
}

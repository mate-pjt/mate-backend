package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProfileBasicInformationProposalSource
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProfileBasicInformationProposalWriter
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessRegistrationVerificationPersistencePort
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationCompletionOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationEnqueueOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobRecord
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationManualRetryOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.ClaimBusinessVerificationJobCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteAcceptedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteRejectedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CreateManualBusinessVerificationRetryCommand
import kr.co.mate.mate_api.application.port.out.businessverification.EnqueueInitialBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailExhaustedBusinessVerificationLeaseCommand
import kr.co.mate.mate_api.application.port.out.businessverification.RecoverOrphanedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.ScheduleBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobStatus
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRetryPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 공식 검증 port 호출마다 하나의 jOOQ transaction을 열고 tx-scoped persistence 협력 객체를 조합한다. */
@Repository
class BusinessRegistrationVerificationPersistenceAdapter(
    private val dsl: DSLContext,
) : BusinessRegistrationVerificationPersistencePort {
    private val jobStore = BusinessVerificationJobStore()
    private val documentTransitionPolicy = BusinessVerificationDocumentTransitionPolicy()
    private val resultWriter = BusinessVerificationResultWriter(BusinessVerificationIndustryResolver())
    private val basicInformationProposalWriter = CompanyProfileBasicInformationProposalWriter()

    override fun enqueueInitial(command: EnqueueInitialBusinessVerificationCommand): BusinessVerificationEnqueueOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val databaseNow = tx.databaseNow()
                if (jobStore.findInitialJob(tx, command.ocrResultId) != null) {
                    return@transactionResult BusinessVerificationEnqueueOutcome.ALREADY_ENQUEUED
                }

                val locked =
                    tx
                        .select(COMPANY_DOCUMENT_VERSIONS.ID)
                        .from(BUSINESS_REGISTRATION_OCR_RESULTS)
                        .join(COMPANY_DOCUMENT_VERSIONS)
                        .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID))
                        .join(COMPANY_DOCUMENTS)
                        .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                        .where(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(command.ocrResultId))
                        .and(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(command.versionId))
                        .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                        .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_OCR_SUCCEEDED))
                        .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
                        .and(documentReferencesVersion(command.versionId))
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult if (jobStore.findInitialJob(tx, command.ocrResultId) != null) {
                            BusinessVerificationEnqueueOutcome.ALREADY_ENQUEUED
                        } else {
                            BusinessVerificationEnqueueOutcome.REJECTED
                        }

                jobStore.insert(
                    tx = tx,
                    jobId = command.jobId,
                    versionId = command.versionId,
                    ocrResultId = command.ocrResultId,
                    generation = 1,
                    requestedByAccountId = null,
                    idempotencyKey = null,
                    createdAt = databaseNow,
                )
                val versionId =
                    requiredPersistenceValue(locked[COMPANY_DOCUMENT_VERSIONS.ID], "공식 검증 version ID가 없습니다.")
                if (!documentTransitionPolicy.transitionOcrSucceededToPending(tx, versionId, databaseNow, clearFailure = true)) {
                    throw VerificationCasConflictException()
                }
                BusinessVerificationEnqueueOutcome.APPLIED
            }
        } catch (_: VerificationCasConflictException) {
            BusinessVerificationEnqueueOutcome.REJECTED
        } catch (_: DataAccessException) {
            if (jobStore.findInitialJob(dsl, command.ocrResultId) != null) {
                BusinessVerificationEnqueueOutcome.ALREADY_ENQUEUED
            } else {
                persistenceError("사업자등록 공식 검증 job을 생성할 수 없습니다.")
            }
        }

    override fun recoverNextOrphanedOcrSuccess(command: RecoverOrphanedBusinessVerificationCommand): BusinessVerificationEnqueueOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val databaseNow = tx.databaseNow()
                val locked =
                    tx
                        .select(
                            COMPANY_DOCUMENT_VERSIONS.ID,
                            BUSINESS_REGISTRATION_OCR_RESULTS.ID,
                        ).from(COMPANY_DOCUMENT_VERSIONS)
                        .join(COMPANY_DOCUMENTS)
                        .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                        .join(BUSINESS_REGISTRATION_OCR_RESULTS)
                        .on(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                        .where(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_OCR_SUCCEEDED))
                        .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
                        .and(documentReferencesVersion(COMPANY_DOCUMENT_VERSIONS.ID))
                        .and(
                            DSL.notExists(
                                DSL
                                    .selectOne()
                                    .from(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                                    .where(
                                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID.eq(
                                            BUSINESS_REGISTRATION_OCR_RESULTS.ID,
                                        ),
                                    ).and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION.eq(1)),
                            ),
                        ).orderBy(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, COMPANY_DOCUMENT_VERSIONS.ID)
                        .limit(1)
                        .forUpdate()
                        .skipLocked()
                        .fetchOne()
                        ?: return@transactionResult BusinessVerificationEnqueueOutcome.REJECTED
                val versionId = requiredPersistenceValue(locked[COMPANY_DOCUMENT_VERSIONS.ID], "복구할 문서 version ID가 없습니다.")
                val ocrResultId =
                    requiredPersistenceValue(locked[BUSINESS_REGISTRATION_OCR_RESULTS.ID], "복구할 OCR 결과 ID가 없습니다.")
                jobStore.insert(tx, command.jobId, versionId, ocrResultId, 1, null, null, databaseNow)
                if (!documentTransitionPolicy.transitionOcrSucceededToPending(tx, versionId, databaseNow, clearFailure = false)) {
                    throw VerificationCasConflictException()
                }
                BusinessVerificationEnqueueOutcome.APPLIED
            }
        } catch (_: VerificationCasConflictException) {
            BusinessVerificationEnqueueOutcome.REJECTED
        } catch (_: DataAccessException) {
            persistenceError("OCR 성공 뒤 공식 검증 job을 복구할 수 없습니다.")
        }

    override fun createManualRetry(command: CreateManualBusinessVerificationRetryCommand): BusinessVerificationManualRetryOutcome {
        return try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val databaseNow = tx.databaseNow()
                val locked =
                    documentTransitionPolicy.lockManualRetryTarget(tx, command)
                        ?: return@transactionResult BusinessVerificationManualRetryOutcome.NotFound
                jobStore.findManualRequest(tx, command.ownerAccountId, command.idempotencyKey)?.let { existing ->
                    return@transactionResult existing.toManualOutcome(command)
                }

                if (locked.status != VERSION_VERIFICATION_FAILED) {
                    return@transactionResult BusinessVerificationManualRetryOutcome.NotEligible
                }
                val retryExpiresAt =
                    requiredPersistenceValue(locked.retryExpiresAt, "공식 검증 수동 재시도 만료시각이 없습니다.")
                if (!retryExpiresAt.isAfter(databaseNow)) {
                    return@transactionResult BusinessVerificationManualRetryOutcome.RetryExpired
                }
                val generation = jobStore.nextGeneration(tx, locked.ocrResultId)
                jobStore.insert(
                    tx = tx,
                    jobId = command.jobId,
                    versionId = command.versionId,
                    ocrResultId = locked.ocrResultId,
                    generation = generation,
                    requestedByAccountId = command.ownerAccountId,
                    idempotencyKey = command.idempotencyKey,
                    createdAt = databaseNow,
                )
                if (!documentTransitionPolicy.transitionManualRetryToPending(tx, command, databaseNow)) {
                    throw VerificationCasConflictException()
                }
                BusinessVerificationManualRetryOutcome.Created(
                    BusinessVerificationJobRecord(
                        BusinessVerificationJobIdentity(command.jobId, command.versionId, locked.ocrResultId),
                        generation,
                    ),
                )
            }
        } catch (_: VerificationCasConflictException) {
            BusinessVerificationManualRetryOutcome.NotEligible
        } catch (_: DataAccessException) {
            findAuthorizedManualRequest(command)?.toManualOutcome(command)
                ?: persistenceError("사업자등록 공식 검증 수동 재시도를 생성할 수 없습니다.")
        }
    }

    override fun claimNext(command: ClaimBusinessVerificationJobCommand): BusinessVerificationJobClaim? =
        try {
            dsl.transactionResult { configuration -> jobStore.claimNext(DSL.using(configuration), command) }
        } catch (_: VerificationCasConflictException) {
            null
        } catch (_: DataAccessException) {
            persistenceError("사업자등록 공식 검증 job을 선점할 수 없습니다.")
        }

    override fun scheduleRetry(command: ScheduleBusinessVerificationRetryCommand): Boolean =
        transitionOrFalse("사업자등록 공식 검증 재시도를 예약할 수 없습니다.") { tx ->
            if (documentTransitionPolicy.lockProcessablePendingVersion(tx, command.identity.versionId) == null) {
                return@transitionOrFalse false
            }
            val databaseNow = tx.databaseNow()
            val nextAttemptAt =
                requiredPersistenceValue(
                    BusinessVerificationRetryPolicy.nextAttemptAt(command.attemptCount, databaseNow),
                    "공식 검증 재시도 횟수가 소진되었습니다.",
                )
            jobStore.scheduleRetry(tx, command, nextAttemptAt, databaseNow)
        }

    override fun completeAccepted(command: CompleteAcceptedBusinessVerificationCommand): BusinessVerificationCompletionOutcome =
        completeTerminal(command.identity, command.resultDigest.value) { tx, databaseNow, target ->
            if (
                target.isAttachedCandidate &&
                !documentTransitionPolicy.matchesVerifiedCompanyIdentity(tx, command.identity, target)
            ) {
                return@completeTerminal BusinessVerificationCompletionOutcome.REJECTED
            }
            if (!jobStore.completeAccepted(tx, command, databaseNow)) {
                return@completeTerminal BusinessVerificationCompletionOutcome.REJECTED
            }
            resultWriter.writeAccepted(tx, command, databaseNow)
            if (target.isAttachedCandidate) {
                // 최신 증명서 제안과 이전 미결 supersession을 포인터 승격 전에 같은 transaction으로 확정한다.
                basicInformationProposalWriter.replaceForVerifiedCertificate(
                    tx = tx,
                    source =
                        CompanyProfileBasicInformationProposalSource(
                            companyId = requireNotNull(target.companyId),
                            documentId = target.documentId,
                            documentVersionId = command.identity.versionId,
                            ocrResultId = command.identity.ocrResultId,
                        ),
                    now = databaseNow,
                )
            }
            documentTransitionPolicy.applyAcceptedVersionTransition(tx, command.identity.versionId, target, databaseNow)
            BusinessVerificationCompletionOutcome.APPLIED
        }

    override fun completeRejected(command: CompleteRejectedBusinessVerificationCommand): BusinessVerificationCompletionOutcome =
        completeTerminal(command.identity, command.resultDigest.value) { tx, databaseNow, _ ->
            if (!jobStore.completeRejected(tx, command, databaseNow)) {
                return@completeTerminal BusinessVerificationCompletionOutcome.REJECTED
            }
            resultWriter.writeRejected(tx, command, databaseNow)
            documentTransitionPolicy.requireVersionTransition(
                tx,
                command.identity.versionId,
                VERSION_VERIFICATION_REJECTED,
                command.rejectionReason.name,
                null,
                databaseNow,
                managedCleanupPending = true,
            )
            BusinessVerificationCompletionOutcome.APPLIED
        }

    override fun markFailed(command: FailBusinessVerificationCommand): Boolean =
        transitionOrFalse("사업자등록 공식 검증 실패를 확정할 수 없습니다.") { tx ->
            if (documentTransitionPolicy.lockProcessablePendingVersion(tx, command.identity.versionId) == null) {
                return@transitionOrFalse false
            }
            val databaseNow = tx.databaseNow()
            if (!jobStore.markFailed(tx, command, databaseNow)) return@transitionOrFalse false
            documentTransitionPolicy.requireVersionTransition(
                tx,
                command.identity.versionId,
                VERSION_VERIFICATION_FAILED,
                command.failureCategory.name,
                databaseNow.plusHours(24),
                databaseNow,
            )
            true
        }

    override fun failNextExhaustedLease(command: FailExhaustedBusinessVerificationLeaseCommand): Boolean =
        transitionOrFalse("만료된 사업자등록 공식 검증 lease를 실패 처리할 수 없습니다.") { tx ->
            val databaseNow = tx.databaseNow()
            val locked = jobStore.lockNextExhaustedLease(tx) ?: return@transitionOrFalse false
            val versionId = requiredPersistenceValue(locked.versionId, "공식 검증 version ID가 없습니다.")
            if (documentTransitionPolicy.lockProcessablePendingVersion(tx, versionId) == null) {
                return@transitionOrFalse false
            }
            if (!jobStore.completeExhaustedLease(tx, locked, databaseNow)) return@transitionOrFalse false
            documentTransitionPolicy.requireVersionTransition(
                tx,
                versionId,
                VERSION_VERIFICATION_FAILED,
                BusinessVerificationFailureCategory.PROCESSING_TIMEOUT.name,
                databaseNow.plusHours(24),
                databaseNow,
            )
            true
        }

    private fun completeTerminal(
        identity: BusinessVerificationJobIdentity,
        resultDigest: String,
        apply: (DSLContext, OffsetDateTime, VerificationTarget) -> BusinessVerificationCompletionOutcome,
    ): BusinessVerificationCompletionOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val databaseNow = tx.databaseNow()
                val locked =
                    jobStore.lockTerminalJob(tx, identity)
                        ?: return@transactionResult BusinessVerificationCompletionOutcome.REJECTED
                if (locked.status in setOf(BusinessVerificationJobStatus.SUCCEEDED.name, BusinessVerificationJobStatus.REJECTED.name)) {
                    return@transactionResult if (locked.resultDigest == resultDigest) {
                        BusinessVerificationCompletionOutcome.ALREADY_APPLIED
                    } else {
                        BusinessVerificationCompletionOutcome.REJECTED
                    }
                }
                val target =
                    documentTransitionPolicy.lockProcessablePendingVersion(tx, identity.versionId)
                        ?: return@transactionResult BusinessVerificationCompletionOutcome.REJECTED
                apply(tx, databaseNow, target)
            }
        } catch (_: DataAccessException) {
            persistenceError("사업자등록 공식 검증 결과를 저장할 수 없습니다.")
        } catch (_: VerificationCasConflictException) {
            BusinessVerificationCompletionOutcome.REJECTED
        }

    private fun transitionOrFalse(
        message: String,
        block: (DSLContext) -> Boolean,
    ): Boolean =
        try {
            dsl.transactionResult { configuration -> block(DSL.using(configuration)) }
        } catch (_: VerificationCasConflictException) {
            false
        } catch (_: DataAccessException) {
            persistenceError(message)
        }

    private fun findAuthorizedManualRequest(command: CreateManualBusinessVerificationRetryCommand): BusinessVerificationJobRecord? =
        dsl.transactionResult { configuration ->
            val tx = DSL.using(configuration)
            documentTransitionPolicy.lockManualRetryTarget(tx, command) ?: return@transactionResult null
            jobStore.findManualRequest(tx, command.ownerAccountId, command.idempotencyKey)
        }

    private fun BusinessVerificationJobRecord.toManualOutcome(
        command: CreateManualBusinessVerificationRetryCommand,
    ): BusinessVerificationManualRetryOutcome =
        if (identity.versionId == command.versionId) {
            BusinessVerificationManualRetryOutcome.Replayed(this)
        } else {
            BusinessVerificationManualRetryOutcome.IdempotencyConflict
        }
}

package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentOcrJobCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrCompletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailExhaustedCompanyDocumentOcrLeaseCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ScheduleCompanyDocumentOcrRetryCommand
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobIdentity
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobStatus
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrManualRetryPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrRetryPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyDocumentOcrJobsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_MANAGED_PROMOTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_OCR_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.SelectWhereStep
import org.jooq.UpdateSetMoreStep
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** OCR job의 claim lease와 결과 전이를 PostgreSQL row lock·CAS로 구현하는 jOOQ adapter다. */
@Repository
class CompanyDocumentOcrJobPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentOcrJobPersistencePort {
    /** 한 transaction에서 due row 하나만 SKIP LOCKED로 잠그고 lease와 version 상태를 함께 갱신한다. */
    override fun claimNext(command: ClaimCompanyDocumentOcrJobCommand): CompanyDocumentOcrJobClaim? =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val locked =
                    tx
                        .selectFrom(COMPANY_DOCUMENT_OCR_JOBS)
                        .where(claimableAt(command.claimedAt))
                        .and(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT.lt(CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS))
                        .and(noUnresolvedManagedPromotion())
                        .and(
                            processableVersionIn(
                                CompanyDocumentVersionStatus.OCR_PENDING,
                                CompanyDocumentVersionStatus.OCR_RETRY_WAIT,
                                CompanyDocumentVersionStatus.OCR_PROCESSING,
                            ),
                        ).orderBy(
                            DSL
                                .coalesce(
                                    COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT,
                                    COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL,
                                    COMPANY_DOCUMENT_OCR_JOBS.CREATED_AT,
                                ).asc(),
                            COMPANY_DOCUMENT_OCR_JOBS.ID.asc(),
                        ).limit(1)
                        .forUpdate()
                        .skipLocked()
                        .fetchOne()
                        ?: return@transactionResult null

                claimLocked(tx, locked, command)
            }
        } catch (_: OcrCasConflictException) {
            null
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 OCR job을 선점할 수 없습니다.")
        }

    /** retry policy로 계산된 시각과 현재 lease가 모두 일치할 때만 작업권을 반납한다. */
    override fun scheduleRetry(command: ScheduleCompanyDocumentOcrRetryCommand): Boolean =
        transitionOrFalse("회사 문서 OCR 재시도를 예약할 수 없습니다.") { tx ->
            val updated =
                tx
                    .update(COMPANY_DOCUMENT_OCR_JOBS)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, CompanyDocumentOcrJobStatus.RETRY_WAIT.name)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, command.nextAttemptAt)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER, null as UUID?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_RETRYABLE, true)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.failedAt)
                    .whereProcessingOwner(
                        command.identity,
                        command.leaseOwner,
                        command.attemptCount,
                    ).and(processableVersionIn(CompanyDocumentVersionStatus.OCR_PROCESSING))
                    .execute()
            if (updated == 0) return@transitionOrFalse false

            requireVersionTransition(
                tx = tx,
                identity = command.identity,
                expected = CompanyDocumentVersionStatus.OCR_PROCESSING,
                target = CompanyDocumentVersionStatus.OCR_RETRY_WAIT,
                failureCategory = command.failureCategory,
                changedAt = command.failedAt,
            )
            true
        }

    /** 현재 작업이 아직 유효한지 확인한 뒤 문서 상태, 판독 결과, 사업자 진위 확인 작업을 한 번에 저장한다. */
    override fun completeSuccess(command: CompleteCompanyDocumentOcrCommand): CompanyDocumentOcrCompletionOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)

                // 같은 작업이 동시에 끝나지 않도록 현재 상태를 잠그고, 이미 끝났다면 저장된 결과가 같은지 확인한다.
                val locked =
                    tx
                        .selectFrom(COMPANY_DOCUMENT_OCR_JOBS)
                        .whereIdentity(command.identity)
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentOcrCompletionOutcome.REJECTED

                if (locked.status == CompanyDocumentOcrJobStatus.SUCCEEDED.name) {
                    return@transactionResult if (locked.resultDigest == command.result.resultDigest) {
                        CompanyDocumentOcrCompletionOutcome.ALREADY_APPLIED
                    } else {
                        CompanyDocumentOcrCompletionOutcome.REJECTED
                    }
                }
                if (locked.status != CompanyDocumentOcrJobStatus.PROCESSING.name) {
                    return@transactionResult CompanyDocumentOcrCompletionOutcome.REJECTED
                }
                // 처리 도중 회사의 사업자번호가 바뀌었다면 이전 번호로 읽은 결과를 적용하지 않는다.
                if (!tx.isProcessableBusinessNumberMatch(command)) {
                    return@transactionResult CompanyDocumentOcrCompletionOutcome.REJECTED
                }

                // 앞에서 복사한 파일이 이번 작업의 문서와 실제 보관 위치까지 일치하는지 확인한다.
                val promotion =
                    tx
                        .selectFrom(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.managedPromotionId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.OCR_JOB_ID.eq(command.identity.jobId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.VERSION_ID.eq(command.identity.versionId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ATTEMPT_COUNT.eq(command.attemptCount))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE.eq(MANAGED_PROMOTION_COPIED))
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentOcrCompletionOutcome.REJECTED
                if (
                    promotion.targetBucket != command.managedObject.location.bucket ||
                    promotion.targetKey != command.managedObject.location.key ||
                    promotion.targetVersionId != command.managedObject.storageVersionId.value
                ) {
                    return@transactionResult CompanyDocumentOcrCompletionOutcome.REJECTED
                }

                // 아직 이 작업의 실행 권한을 가진 경우에만 OCR 작업을 성공으로 바꾼다.
                val updated =
                    tx
                        .update(COMPANY_DOCUMENT_OCR_JOBS)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, CompanyDocumentOcrJobStatus.SUCCEEDED.name)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER, null as UUID?)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_RETRYABLE, null as Boolean?)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.ENGINE, command.result.engine)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.ENGINE_VERSION, command.result.engineVersion)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.MODEL_VERSION, command.result.modelVersion)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.RESULT_DIGEST, command.result.resultDigest)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.PROCESSED_AT, command.completedAt)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.completedAt)
                        .whereProcessingOwner(
                            command.identity,
                            command.leaseOwner,
                            command.attemptCount,
                        ).and(processableVersionIn(CompanyDocumentVersionStatus.OCR_PROCESSING))
                        .execute()
                if (updated == 0) return@transactionResult CompanyDocumentOcrCompletionOutcome.REJECTED

                // 문서가 앞으로 읽을 위치를 임시 위치에서 영구 보관 위치로 바꾼다.
                val managed = command.managedObject
                val promoted =
                    tx
                        .update(COMPANY_DOCUMENT_VERSIONS)
                        .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.OCR_SUCCEEDED.name)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET, managed.location.bucket)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY, managed.location.key)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID, managed.storageVersionId.value)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_ENCRYPTION, managed.encryption.name)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_UPLOADED_AT, managed.uploadedAt)
                        .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, null as String?)
                        .set(COMPANY_DOCUMENT_VERSIONS.OCR_RETRY_EXPIRES_AT, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENT_VERSIONS.SOURCE_CLEANUP_PENDING, true)
                        .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.completedAt)
                        .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.identity.versionId))
                        .and(COMPANY_DOCUMENT_VERSIONS.SHA256.eq(command.identity.sha256))
                        .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.OCR_PROCESSING.name))
                        .and(activeProcessableDocument())
                        .execute()
                if (promoted != 1) throw OcrCasConflictException()

                // 판독 결과를 저장하고 바로 다음 사업자 진위 확인 작업을 대기 상태로 만든다.
                insertResult(tx, command)
                tx
                    .insertInto(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID, command.verificationJobId)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID, command.identity.versionId)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID, command.resultId)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERIFICATION_GENERATION, 1)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS, "PENDING")
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT, 0)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.NEXT_ATTEMPT_AT, command.completedAt)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.CREATED_AT, command.completedAt)
                    .set(BUSINESS_REGISTRATION_VERIFICATION_JOBS.UPDATED_AT, command.completedAt)
                    .execute()
                // 화면에서 현재 문서가 진위 확인을 기다리는 중임을 조회할 수 있게 상태를 바꾼다.
                val verificationPending =
                    tx
                        .update(COMPANY_DOCUMENT_VERSIONS)
                        .set(COMPANY_DOCUMENT_VERSIONS.STATUS, "VERIFICATION_PENDING")
                        .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.completedAt)
                        .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.identity.versionId))
                        .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.OCR_SUCCEEDED.name))
                        .execute()
                if (verificationPending != 1) throw OcrCasConflictException()
                // 파일 복사 기록이 OCR 결과와 정상적으로 연결됐음을 마지막으로 확정한다.
                val committed =
                    tx
                        .update(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE, MANAGED_PROMOTION_COMMITTED)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_OWNER, null as UUID?)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_UNTIL, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.UPDATED_AT, command.completedAt)
                        .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.managedPromotionId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE.eq(MANAGED_PROMOTION_COPIED))
                        .execute()
                if (committed != 1) throw OcrCasConflictException()
                CompanyDocumentOcrCompletionOutcome.APPLIED
            }
        } catch (_: OcrCasConflictException) {
            CompanyDocumentOcrCompletionOutcome.REJECTED
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 OCR 성공 결과를 저장할 수 없습니다.")
        }

    /** retryable 오류는 네 번째 시도에서만 OCR_FAILED로, 영구 오류는 REUPLOAD_REQUIRED로 확정한다. */
    override fun markFailed(command: FailCompanyDocumentOcrCommand): Boolean =
        transitionOrFalse("회사 문서 OCR 실패를 확정할 수 없습니다.") { tx ->
            val updated =
                tx
                    .update(COMPANY_DOCUMENT_OCR_JOBS)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, CompanyDocumentOcrJobStatus.FAILED.name)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER, null as UUID?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_CATEGORY, command.failureCategory.name)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_RETRYABLE, command.failureCategory.retryable)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.PROCESSED_AT, command.failedAt)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.failedAt)
                    .whereProcessingOwner(
                        command.identity,
                        command.leaseOwner,
                        command.attemptCount,
                    ).and(processableVersionIn(CompanyDocumentVersionStatus.OCR_PROCESSING))
                    .execute()
            if (updated == 0) return@transitionOrFalse false

            val target =
                if (command.failureCategory.requiresReupload) {
                    CompanyDocumentVersionStatus.REUPLOAD_REQUIRED
                } else {
                    CompanyDocumentVersionStatus.OCR_FAILED
                }
            requireVersionTransition(
                tx = tx,
                identity = command.identity,
                expected = CompanyDocumentVersionStatus.OCR_PROCESSING,
                target = target,
                failureCategory = command.failureCategory,
                changedAt = command.failedAt,
            )
            true
        }

    /** 네 번째 PROCESSING lease가 만료되면 새 외부 호출 없이 PROCESSING_TIMEOUT으로 종료한다. */
    override fun failNextExhaustedLease(command: FailExhaustedCompanyDocumentOcrLeaseCommand): Boolean =
        transitionOrFalse("만료된 회사 문서 OCR lease를 종료할 수 없습니다.") { tx ->
            val locked =
                tx
                    .selectFrom(COMPANY_DOCUMENT_OCR_JOBS)
                    .where(COMPANY_DOCUMENT_OCR_JOBS.STATUS.eq(CompanyDocumentOcrJobStatus.PROCESSING.name))
                    .and(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT.ge(CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS))
                    .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.le(command.failedAt))
                    .and(processableVersionIn(CompanyDocumentVersionStatus.OCR_PROCESSING))
                    .orderBy(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL, COMPANY_DOCUMENT_OCR_JOBS.ID)
                    .limit(1)
                    .forUpdate()
                    .skipLocked()
                    .fetchOne()
                    ?: return@transitionOrFalse false
            val identity = locked.toIdentity()
            val leaseOwner = required(locked.leaseOwner, "만료된 회사 문서 OCR lease owner가 없습니다.")
            val leaseUntil = required(locked.leaseUntil, "만료된 회사 문서 OCR lease 만료 시각이 없습니다.")

            val updated =
                tx
                    .update(COMPANY_DOCUMENT_OCR_JOBS)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, CompanyDocumentOcrJobStatus.FAILED.name)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER, null as UUID?)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                    .set(
                        COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_CATEGORY,
                        CompanyDocumentOcrFailureCategory.PROCESSING_TIMEOUT.name,
                    ).set(COMPANY_DOCUMENT_OCR_JOBS.LAST_FAILURE_RETRYABLE, true)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.PROCESSED_AT, command.failedAt)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.failedAt)
                    .whereIdentity(identity)
                    .and(COMPANY_DOCUMENT_OCR_JOBS.STATUS.eq(CompanyDocumentOcrJobStatus.PROCESSING.name))
                    .and(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT.eq(CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS))
                    .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER.eq(leaseOwner))
                    .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.eq(leaseUntil))
                    .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.le(command.failedAt))
                    .and(processableVersionIn(CompanyDocumentVersionStatus.OCR_PROCESSING))
                    .execute()
            if (updated == 0) return@transitionOrFalse false

            requireVersionTransition(
                tx = tx,
                identity = identity,
                expected = CompanyDocumentVersionStatus.OCR_PROCESSING,
                target = CompanyDocumentVersionStatus.OCR_FAILED,
                failureCategory = CompanyDocumentOcrFailureCategory.PROCESSING_TIMEOUT,
                changedAt = command.failedAt,
            )
            true
        }

    /** 잠근 row의 이전 상태·시도 횟수를 다시 확인해 새 fencing owner로 lease한다. */
    private fun claimLocked(
        tx: DSLContext,
        locked: CompanyDocumentOcrJobsRecord,
        command: ClaimCompanyDocumentOcrJobCommand,
    ): CompanyDocumentOcrJobClaim {
        val identity = locked.toIdentity()
        val previousStatus = locked.status.toJobStatus()
        val previousAttemptCount = required(locked.attemptCount, "회사 문서 OCR job 시도 횟수가 없습니다.")
        val nextAttemptCount = previousAttemptCount + 1
        val expectedVersionStatus = previousStatus.toVersionStatus()
        val previousLeaseFence =
            if (previousStatus == CompanyDocumentOcrJobStatus.PROCESSING) {
                COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER
                    .eq(required(locked.leaseOwner, "회수할 회사 문서 OCR lease owner가 없습니다."))
                    .and(
                        COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.eq(
                            required(locked.leaseUntil, "회수할 회사 문서 OCR lease 만료 시각이 없습니다."),
                        ),
                    )
            } else {
                COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER.isNull.and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.isNull)
            }

        val updated =
            tx
                .update(COMPANY_DOCUMENT_OCR_JOBS)
                .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, CompanyDocumentOcrJobStatus.PROCESSING.name)
                .set(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT, nextAttemptCount)
                .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER, command.leaseOwner)
                .set(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL, command.leaseUntil)
                .set(COMPANY_DOCUMENT_OCR_JOBS.LAST_ATTEMPT_STARTED_AT, command.claimedAt)
                .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.claimedAt)
                .whereIdentity(identity)
                .and(COMPANY_DOCUMENT_OCR_JOBS.STATUS.eq(previousStatus.name))
                .and(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT.eq(previousAttemptCount))
                .and(previousLeaseFence)
                .and(claimableAt(command.claimedAt))
                .and(processableVersionIn(expectedVersionStatus))
                .execute()
        if (updated != 1) throw OcrCasConflictException()

        requireVersionTransition(
            tx = tx,
            identity = identity,
            expected = expectedVersionStatus,
            target = CompanyDocumentVersionStatus.OCR_PROCESSING,
            failureCategory = null,
            changedAt = command.claimedAt,
        )
        return loadClaim(tx, identity, nextAttemptCount, command)
    }

    /** 처리 중인 작업과 동일한 문서 버전·파일에서 나온 결과만 저장한다. */
    private fun insertResult(
        tx: DSLContext,
        command: CompleteCompanyDocumentOcrCommand,
    ) {
        val result = command.result
        tx
            .insertInto(BUSINESS_REGISTRATION_OCR_RESULTS)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.ID, command.resultId)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.OCR_JOB_ID, command.identity.jobId)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID, command.identity.versionId)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.SHA256, command.identity.sha256)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.DETECTED_DOCUMENT_KIND, result.detectedDocumentKind.name)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.DOCUMENT_KIND_CONFIDENCE, result.documentKindConfidence)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED, result.businessNumber.normalizedValue)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_CONFIDENCE, result.businessNumber.confidence)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_RAW, result.companyName.rawValue)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED, result.companyName.normalizedValue)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_CONFIDENCE, result.companyName.confidence)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_PROVENANCE, result.companyName.provenance.name)
            .set(
                BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED,
                result.representativeName.normalizedValue,
            ).set(
                BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_CONFIDENCE,
                result.representativeName.confidence,
            ).set(BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED, result.openingDate.normalizedValue)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_CONFIDENCE, result.openingDate.confidence)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_RAW, result.businessAddress.rawValue)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED, result.businessAddress.normalizedValue)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_CONFIDENCE, result.businessAddress.confidence)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_PROVENANCE, result.businessAddress.provenance.name)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE, result.issueDate.value)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE_CONFIDENCE, result.issueDate.confidence)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.DETECTED_CONTENT_TYPE, result.detectedContentType)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.PAGE_COUNT, result.pageCount)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.ENGINE, result.engine)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.ENGINE_VERSION, result.engineVersion)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.MODEL_VERSION, result.modelVersion)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.DURATION_MS, result.durationMs)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.RESULT_DIGEST, result.resultDigest)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.EXTRACTED_AT, result.extractedAt)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.CREATED_AT, result.extractedAt)
            .set(BUSINESS_REGISTRATION_OCR_RESULTS.UPDATED_AT, result.extractedAt)
            .execute()
    }

    /** claim 결과에 필요한 문서·불변 object metadata만 join으로 읽고 jOOQ record를 밖으로 내보내지 않는다. */
    private fun loadClaim(
        tx: DSLContext,
        identity: CompanyDocumentOcrJobIdentity,
        attemptCount: Int,
        command: ClaimCompanyDocumentOcrJobCommand,
    ): CompanyDocumentOcrJobClaim {
        val record =
            tx
                .select(
                    COMPANY_DOCUMENTS.ID,
                    COMPANY_DOCUMENTS.DOCUMENT_TYPE,
                    COMPANY_DOCUMENT_OCR_JOBS.PROCESSING_GENERATION,
                    COMPANY_DOCUMENT_VERSIONS.CONFIRMED_CONTENT_TYPE,
                    COMPANY_DOCUMENT_VERSIONS.CONFIRMED_SIZE_BYTES,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID,
                    COMPANIES.BUSINESS_NUMBER,
                ).from(COMPANY_DOCUMENT_OCR_JOBS)
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID))
                .and(COMPANY_DOCUMENT_VERSIONS.SHA256.eq(COMPANY_DOCUMENT_OCR_JOBS.SHA256))
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .leftJoin(COMPANIES)
                .on(COMPANIES.ID.eq(COMPANY_DOCUMENTS.COMPANY_ID))
                .whereIdentity(identity)
                .and(
                    COMPANY_DOCUMENTS.CURRENT_VERSION_ID
                        .eq(identity.versionId)
                        .or(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(identity.versionId)),
                ).and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                .fetchOne()
                ?: throw OcrCasConflictException()
        val storageVersionId =
            CompanyDocumentStorageVersionId.from(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID])
                ?: persistenceError("회사 문서 OCR object version이 없습니다.")

        return CompanyDocumentOcrJobClaim(
            identity = identity,
            documentId = required(record[COMPANY_DOCUMENTS.ID], "회사 문서 ID가 없습니다."),
            documentType = record[COMPANY_DOCUMENTS.DOCUMENT_TYPE].toDocumentType(),
            processingGeneration =
                required(
                    record[COMPANY_DOCUMENT_OCR_JOBS.PROCESSING_GENERATION],
                    "회사 문서 OCR generation이 없습니다.",
                ),
            attemptCount = attemptCount,
            leaseOwner = command.leaseOwner,
            leaseUntil = command.leaseUntil,
            contentType =
                required(
                    record[COMPANY_DOCUMENT_VERSIONS.CONFIRMED_CONTENT_TYPE],
                    "회사 문서 OCR MIME이 없습니다.",
                ),
            sizeBytes =
                required(
                    record[COMPANY_DOCUMENT_VERSIONS.CONFIRMED_SIZE_BYTES],
                    "회사 문서 OCR 크기가 없습니다.",
                ),
            expectedBusinessNumber = record[COMPANIES.BUSINESS_NUMBER].toExpectedBusinessNumber(),
            storageLocation =
                CompanyDocumentStorageLocation(
                    required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET], "회사 문서 OCR bucket이 없습니다."),
                    required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY], "회사 문서 OCR key가 없습니다."),
                ),
            storageVersionId = storageVersionId,
        )
    }

    /** job 갱신 뒤 현재 또는 교체 후보 version의 기대 상태가 다르면 전체 transaction을 rollback한다. */
    private fun requireVersionTransition(
        tx: DSLContext,
        identity: CompanyDocumentOcrJobIdentity,
        expected: CompanyDocumentVersionStatus,
        target: CompanyDocumentVersionStatus,
        failureCategory: CompanyDocumentOcrFailureCategory?,
        changedAt: OffsetDateTime,
    ) {
        val updated =
            tx
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.STATUS, target.name)
                .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, failureCategory?.name)
                .set(
                    COMPANY_DOCUMENT_VERSIONS.OCR_RETRY_EXPIRES_AT,
                    if (target == CompanyDocumentVersionStatus.OCR_FAILED) {
                        changedAt.plus(CompanyDocumentOcrManualRetryPolicy.RETENTION_DURATION)
                    } else {
                        null
                    },
                ).set(
                    COMPANY_DOCUMENT_VERSIONS.SOURCE_CLEANUP_PENDING,
                    target == CompanyDocumentVersionStatus.REUPLOAD_REQUIRED,
                ).set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, changedAt)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(identity.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.SHA256.eq(identity.sha256))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(expected.name))
                .and(activeProcessableDocument())
                .execute()
        if (updated != 1) throw OcrCasConflictException()
    }

    /** PENDING·due RETRY_WAIT 또는 만료 PROCESSING lease만 claim 후보로 본다. */
    private fun claimableAt(now: OffsetDateTime): Condition =
        COMPANY_DOCUMENT_OCR_JOBS.STATUS
            .eq(CompanyDocumentOcrJobStatus.PENDING.name)
            .and(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT.le(now))
            .or(
                COMPANY_DOCUMENT_OCR_JOBS.STATUS
                    .eq(CompanyDocumentOcrJobStatus.RETRY_WAIT.name)
                    .and(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT.le(now)),
            ).or(
                COMPANY_DOCUMENT_OCR_JOBS.STATUS
                    .eq(CompanyDocumentOcrJobStatus.PROCESSING.name)
                    .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.le(now)),
            )

    /** 이전 attempt의 managed copy 결론이 나기 전에는 새 attempt를 소모하지 않는다. */
    private fun noUnresolvedManagedPromotion(): Condition =
        DSL.notExists(
            DSL
                .selectOne()
                .from(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.OCR_JOB_ID.eq(COMPANY_DOCUMENT_OCR_JOBS.ID))
                .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.VERSION_ID.eq(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID))
                .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE.`in`("PREPARED", "COPIED", "RECONCILING")),
        )

    /** 상위 문서의 current 또는 교체 후보이면서 삭제되지 않은 상태인지 job query 안에서 함께 확인한다. */
    private fun processableVersionIn(vararg statuses: CompanyDocumentVersionStatus): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(COMPANY_DOCUMENT_VERSIONS)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID))
                .and(COMPANY_DOCUMENT_VERSIONS.SHA256.eq(COMPANY_DOCUMENT_OCR_JOBS.SHA256))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.`in`(statuses.map { it.name }))
                .and(currentOrReplacementCandidateVersion())
                .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull),
        )

    /** version UPDATE가 같은 ACTIVE 문서의 current 또는 교체 후보 한 건에만 적용되게 한다. */
    private fun activeProcessableDocument(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(COMPANY_DOCUMENTS)
                .where(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .and(currentOrReplacementCandidateVersion())
                .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull),
        )

    private fun currentOrReplacementCandidateVersion(): Condition =
        COMPANY_DOCUMENTS.CURRENT_VERSION_ID
            .eq(COMPANY_DOCUMENT_VERSIONS.ID)
            .or(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))

    /** application 선검사를 우회한 성공도 귀속 회사의 현재 사업자번호와 다르면 transaction 진입을 거부한다. */
    private fun DSLContext.isProcessableBusinessNumberMatch(command: CompleteCompanyDocumentOcrCommand): Boolean =
        fetchExists(
            selectOne()
                .from(COMPANY_DOCUMENT_VERSIONS)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .leftJoin(COMPANIES)
                .on(COMPANIES.ID.eq(COMPANY_DOCUMENTS.COMPANY_ID))
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.identity.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.SHA256.eq(command.identity.sha256))
                .and(
                    COMPANY_DOCUMENTS.CURRENT_VERSION_ID
                        .eq(COMPANY_DOCUMENT_VERSIONS.ID)
                        .or(
                            COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(
                                COMPANY_DOCUMENT_VERSIONS.ID,
                            ),
                        ),
                ).and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                .and(
                    COMPANY_DOCUMENTS.COMPANY_ID
                        .isNull
                        .or(COMPANIES.BUSINESS_NUMBER.eq(command.result.businessNumber.normalizedValue)),
                ),
        )

    /** PROCESSING 결과 반영은 job·version·checksum·lease owner·attempt와 lease 유효시간을 모두 fence한다. */
    private fun UpdateSetMoreStep<CompanyDocumentOcrJobsRecord>.whereProcessingOwner(
        identity: CompanyDocumentOcrJobIdentity,
        leaseOwner: UUID,
        attemptCount: Int,
    ) = whereIdentity(identity)
        .and(COMPANY_DOCUMENT_OCR_JOBS.STATUS.eq(CompanyDocumentOcrJobStatus.PROCESSING.name))
        .and(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT.eq(attemptCount))
        .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_OWNER.eq(leaseOwner))
        .and(COMPANY_DOCUMENT_OCR_JOBS.LEASE_UNTIL.gt(DSL.currentOffsetDateTime()))

    private fun UpdateSetMoreStep<CompanyDocumentOcrJobsRecord>.whereIdentity(identity: CompanyDocumentOcrJobIdentity) =
        where(COMPANY_DOCUMENT_OCR_JOBS.ID.eq(identity.jobId))
            .and(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID.eq(identity.versionId))
            .and(COMPANY_DOCUMENT_OCR_JOBS.SHA256.eq(identity.sha256))

    private fun <R : Record> SelectWhereStep<R>.whereIdentity(identity: CompanyDocumentOcrJobIdentity) =
        where(COMPANY_DOCUMENT_OCR_JOBS.ID.eq(identity.jobId))
            .and(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID.eq(identity.versionId))
            .and(COMPANY_DOCUMENT_OCR_JOBS.SHA256.eq(identity.sha256))

    /** 원자 전이에서 CAS가 어긋나면 rollback하고 false로 수렴시킨다. */
    private fun transitionOrFalse(
        errorMessage: String,
        transition: (DSLContext) -> Boolean,
    ): Boolean =
        try {
            dsl.transactionResult { configuration -> transition(DSL.using(configuration)) }
        } catch (_: OcrCasConflictException) {
            false
        } catch (_: DataAccessException) {
            persistenceError(errorMessage)
        }

    private fun CompanyDocumentOcrJobsRecord.toIdentity(): CompanyDocumentOcrJobIdentity =
        CompanyDocumentOcrJobIdentity(
            jobId = required(id, "회사 문서 OCR job ID가 없습니다."),
            versionId = required(versionId, "회사 문서 OCR version ID가 없습니다."),
            sha256 = required(sha256, "회사 문서 OCR checksum이 없습니다."),
        )

    private fun String?.toJobStatus(): CompanyDocumentOcrJobStatus =
        runCatching { CompanyDocumentOcrJobStatus.valueOf(required(this, "회사 문서 OCR job 상태가 없습니다.")) }
            .getOrElse { persistenceError("회사 문서 OCR job 상태가 올바르지 않습니다.") }

    private fun CompanyDocumentOcrJobStatus.toVersionStatus(): CompanyDocumentVersionStatus =
        when (this) {
            CompanyDocumentOcrJobStatus.PENDING -> CompanyDocumentVersionStatus.OCR_PENDING
            CompanyDocumentOcrJobStatus.RETRY_WAIT -> CompanyDocumentVersionStatus.OCR_RETRY_WAIT
            CompanyDocumentOcrJobStatus.PROCESSING -> CompanyDocumentVersionStatus.OCR_PROCESSING
            CompanyDocumentOcrJobStatus.SUCCEEDED,
            CompanyDocumentOcrJobStatus.FAILED,
            -> persistenceError("종료된 회사 문서 OCR job은 다시 선점할 수 없습니다.")
        }

    private fun String?.toDocumentType(): CompanyDocumentType =
        runCatching { CompanyDocumentType.valueOf(required(this, "회사 문서 종류가 없습니다.")) }
            .getOrElse { persistenceError("회사 문서 종류가 올바르지 않습니다.") }

    private fun String?.toExpectedBusinessNumber(): String? =
        this?.let { raw ->
            runCatching { BusinessNumber.of(raw).value }
                .getOrElse { persistenceError("귀속 회사 사업자등록번호가 올바르지 않습니다.") }
        }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private class OcrCasConflictException : RuntimeException()

    private companion object {
        const val ACTIVE_DOCUMENT_STATUS = "ACTIVE"
        const val MANAGED_PROMOTION_COPIED = "COPIED"
        const val MANAGED_PROMOTION_COMMITTED = "COMMITTED"
    }
}

package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentOcrUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.BusinessRegistrationOcrResult
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentOcrJobCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedPromotionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrCompletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailExhaustedCompanyDocumentOcrLeaseCommand
import kr.co.mate.mate_api.application.port.out.companydocument.PrepareCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.PromoteCompanyDocumentObjectCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RecordCopiedCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ScheduleCompanyDocumentOcrRetryCommand
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrRetryPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/** 짧은 DB lease 사이에서 storage·HTTP를 호출하고 fenced transaction으로 결과만 확정한다. */
@Service
class ProcessCompanyDocumentOcrService(
    private val persistencePort: CompanyDocumentOcrJobPersistencePort,
    private val promotionPersistencePort: CompanyDocumentManagedPromotionPersistencePort,
    private val storagePort: CompanyDocumentOcrStoragePort,
    private val executionPort: CompanyDocumentOcrExecutionPort,
    private val properties: CompanyDocumentOcrProperties,
    private val clock: Clock,
) : ProcessCompanyDocumentOcrUseCase {
    override fun processNext(): Boolean {
        val currentAt = OffsetDateTime.now(clock)
        if (persistencePort.failNextExhaustedLease(FailExhaustedCompanyDocumentOcrLeaseCommand(currentAt))) return true
        val claim =
            persistencePort.claimNext(
                ClaimCompanyDocumentOcrJobCommand(
                    leaseOwner = UUID.randomUUID(),
                    claimedAt = currentAt,
                    leaseUntil = currentAt.plus(properties.leaseDuration),
                ),
            ) ?: return false
        process(claim)
        return true
    }

    private fun process(claim: CompanyDocumentOcrJobClaim) {
        try {
            val ticket =
                storagePort.createOcrDownloadTicket(
                    CompanyDocumentOcrDownloadPresignCommand(
                        claim.storageLocation,
                        claim.storageVersionId,
                        CompanyDocumentUploadPolicy.OCR_DOWNLOAD_DURATION,
                    ),
                )
            when (
                val outcome =
                    executionPort.execute(
                        CompanyDocumentOcrExecutionCommand(
                            claim.identity.jobId,
                            claim.documentId,
                            claim.identity.versionId,
                            claim.attemptCount,
                            claim.documentType,
                            ticket.url,
                            claim.identity.sha256,
                            claim.contentType,
                        ),
                    )
            ) {
                is CompanyDocumentOcrExecutionOutcome.Succeeded -> completeSuccess(claim, outcome)
                is CompanyDocumentOcrExecutionOutcome.Failed ->
                    completeFailure(claim, outcome.category.toDomainCategory(), outcome.retryable)
            }
        } catch (exception: CompanyDocumentOcrExecutionException) {
            completeFailure(claim, exception.category.toDomainCategory(), exception.retryable)
        } catch (exception: MateException) {
            if (exception.errorCode != CompanyDocumentErrorCode.STORAGE_UNAVAILABLE) throw exception
            completeFailure(claim, CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE, retryable = true)
        } catch (_: RuntimeException) {
            completeFailure(claim, CompanyDocumentOcrFailureCategory.INTERNAL_ERROR, retryable = true)
        }
    }

    private fun completeSuccess(
        claim: CompanyDocumentOcrJobClaim,
        outcome: CompanyDocumentOcrExecutionOutcome.Succeeded,
    ) {
        if (outcome.detectedContentType != claim.contentType) {
            completeFailure(claim, CompanyDocumentOcrFailureCategory.UNSUPPORTED_ACTUAL_TYPE, retryable = false)
            return
        }
        val normalizedBusinessNumber =
            try {
                BusinessNumber.of(outcome.fields.businessNumber.value).value
            } catch (_: MateException) {
                completeFailure(claim, CompanyDocumentOcrFailureCategory.INVALID_RESPONSE, retryable = false)
                return
            }
        if (claim.expectedBusinessNumber != null && normalizedBusinessNumber != claim.expectedBusinessNumber) {
            completeFailure(claim, CompanyDocumentOcrFailureCategory.BUSINESS_NUMBER_MISMATCH, retryable = false)
            return
        }
        val extractedAt = OffsetDateTime.now(clock)
        val result =
            BusinessRegistrationOcrResult(
                businessNumber =
                    CompanyDocumentOcrExtractedField(
                        normalizedBusinessNumber,
                        outcome.fields.businessNumber.confidence,
                    ),
                representativeName =
                    CompanyDocumentOcrExtractedField(
                        outcome.fields.representativeName.value,
                        outcome.fields.representativeName.confidence,
                    ),
                openingDate =
                    CompanyDocumentOcrExtractedField(
                        outcome.fields.openingDate.value,
                        outcome.fields.openingDate.confidence,
                    ),
                detectedContentType = outcome.detectedContentType,
                pageCount = outcome.pageCount,
                engine = outcome.engine,
                engineVersion = outcome.engineVersion,
                modelVersion = outcome.modelVersion,
                durationMs = outcome.durationMs,
                resultDigest = outcome.resultDigest,
                extractedAt = extractedAt,
            )
        val promotionId = UUID.randomUUID()
        val targetLocation = storagePort.resolveManagedLocation(claim.storageLocation, promotionId)
        if (
            !promotionPersistencePort.prepare(
                PrepareCompanyDocumentManagedPromotionCommand(
                    promotionId = promotionId,
                    ocrJobId = claim.identity.jobId,
                    versionId = claim.identity.versionId,
                    attemptCount = claim.attemptCount,
                    targetLocation = targetLocation,
                    reconcileAfter = claim.leaseUntil.plus(PROMOTION_RECONCILIATION_GRACE),
                    preparedAt = extractedAt,
                ),
            )
        ) {
            throw IllegalStateException("Managed promotion intent could not be prepared")
        }
        val managed =
            try {
                storagePort.promoteToManaged(
                    PromoteCompanyDocumentObjectCommand(
                        promotionId = promotionId,
                        sourceLocation = claim.storageLocation,
                        sourceVersionId = claim.storageVersionId,
                        targetLocation = targetLocation,
                        expectedContentType = claim.contentType,
                        expectedSizeBytes = claim.sizeBytes,
                        expectedChecksumSha256Base64 = claim.identity.sha256.toBase64(),
                    ),
                )
            } catch (exception: RuntimeException) {
                // 원격 copy가 timeout 뒤에도 완료될 수 있으므로 PREPARED의 원래 grace를 앞당기지 않는다.
                throw exception
            }
        val copyRecorded =
            try {
                promotionPersistencePort.recordCopied(
                    RecordCopiedCompanyDocumentManagedPromotionCommand(promotionId, managed, OffsetDateTime.now(clock)),
                )
            } catch (exception: RuntimeException) {
                // copy는 완료됐으므로 DB 기록 결과가 불명확하면 즉시 exact reconciliation 대상으로 돌린다.
                requestPromotionReconciliation(promotionId)
                throw exception
            }
        if (!copyRecorded) {
            promotionPersistencePort.requestReconciliation(
                RequestCompanyDocumentPromotionReconciliationCommand(promotionId, OffsetDateTime.now(clock)),
            )
            throw IllegalStateException("Managed promotion copy could not be recorded")
        }
        val completion =
            try {
                val completedAt = OffsetDateTime.now(clock)
                persistencePort.completeSuccess(
                    CompleteCompanyDocumentOcrCommand(
                        identity = claim.identity,
                        leaseOwner = claim.leaseOwner,
                        attemptCount = claim.attemptCount,
                        resultId = UUID.randomUUID(),
                        verificationJobId = UUID.randomUUID(),
                        managedPromotionId = promotionId,
                        result = result,
                        managedObject = managed,
                        completedAt = completedAt,
                    ),
                )
            } catch (exception: RuntimeException) {
                requestPromotionReconciliation(promotionId)
                throw exception
            }
        when (completion) {
            CompanyDocumentOcrCompletionOutcome.APPLIED -> Unit
            CompanyDocumentOcrCompletionOutcome.ALREADY_APPLIED,
            CompanyDocumentOcrCompletionOutcome.REJECTED,
            -> requestPromotionReconciliation(promotionId)
        }
    }

    private fun requestPromotionReconciliation(promotionId: UUID) {
        promotionPersistencePort.requestReconciliation(
            RequestCompanyDocumentPromotionReconciliationCommand(
                promotionId,
                OffsetDateTime.now(clock),
            ),
        )
    }

    private fun completeFailure(
        claim: CompanyDocumentOcrJobClaim,
        category: CompanyDocumentOcrFailureCategory,
        retryable: Boolean,
    ) {
        val failedAt = OffsetDateTime.now(clock)
        if (retryable && category.retryable && claim.attemptCount < CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS) {
            val retryAt = requireNotNull(CompanyDocumentOcrRetryPolicy.nextAttemptAt(claim.attemptCount, failedAt))
            persistencePort.scheduleRetry(
                ScheduleCompanyDocumentOcrRetryCommand(
                    claim.identity,
                    claim.leaseOwner,
                    claim.attemptCount,
                    category,
                    failedAt,
                    retryAt,
                ),
            )
            return
        }
        val terminalCategory =
            if (category.retryable && claim.attemptCount < CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS) {
                CompanyDocumentOcrFailureCategory.INVALID_RESPONSE
            } else {
                category
            }
        persistencePort.markFailed(
            FailCompanyDocumentOcrCommand(
                claim.identity,
                claim.leaseOwner,
                claim.attemptCount,
                terminalCategory,
                failedAt,
            ),
        )
    }

    private fun kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory.toDomainCategory():
        CompanyDocumentOcrFailureCategory =
        runCatching { CompanyDocumentOcrFailureCategory.valueOf(name) }
            .getOrDefault(CompanyDocumentOcrFailureCategory.INVALID_RESPONSE)

    private fun String.toBase64(): String = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(this))

    private companion object {
        val PROMOTION_RECONCILIATION_GRACE: Duration = Duration.ofMinutes(1)
    }
}

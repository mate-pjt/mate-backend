package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentOcrUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.BusinessRegistrationOcrResult
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentOcrJobCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedPromotionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrCompletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDetectedDocumentKind
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedDate
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedTextField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrTextField
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailExhaustedCompanyDocumentOcrLeaseCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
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
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory as ApplicationCompanyDocumentOcrFailureCategory

/** 처리할 OCR 작업 하나를 가져와 Mate AI 판독, 실패 재시도, 정상 결과 저장까지 조정한다. */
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

    /** 문서 종류·발급일·사업자번호를 먼저 확인하고 통과한 문서만 영구 보관한 뒤 성공 상태로 확정한다. */
    private fun completeSuccess(
        claim: CompanyDocumentOcrJobClaim,
        outcome: CompanyDocumentOcrExecutionOutcome.Succeeded,
    ) {
        // 먼저 실제 파일 형식, 문서 종류, 발급일, 사업자번호를 확인해 보관해도 되는 문서인지 결정한다.
        val normalizedBusinessNumber = validateSuccessfulResult(claim, outcome) ?: return
        val extractedAt = OffsetDateTime.now(clock)

        // 확인을 마친 값을 이후 저장 단계에서 사용할 결과로 묶는다.
        val result = createBusinessRegistrationResult(outcome, normalizedBusinessNumber, extractedAt)

        // 검증된 원본을 영구 위치에 복사하고 복사가 끝났다는 사실까지 기록한다.
        val storedDocument = storeValidatedDocument(claim, extractedAt)

        // 결과와 보관된 파일을 연결하고 사업자 진위 확인 작업을 만들며, 확정되지 않으면 재확인 대상으로 남긴다.
        finalizeSuccess(claim, result, storedDocument)
    }

    /** 문서와 사업자번호를 확인하고 실패 이유를 기록하거나 정규화된 사업자번호를 반환한다. */
    private fun validateSuccessfulResult(
        claim: CompanyDocumentOcrJobClaim,
        outcome: CompanyDocumentOcrExecutionOutcome.Succeeded,
    ): String? {
        if (outcome.detectedContentType != claim.contentType) {
            completeFailure(claim, CompanyDocumentOcrFailureCategory.UNSUPPORTED_ACTUAL_TYPE, retryable = false)
            return null
        }
        certificateValidityFailure(outcome)?.let { failure ->
            completeFailure(claim, failure, retryable = false)
            return null
        }
        val normalizedBusinessNumber =
            try {
                BusinessNumber.of(outcome.fields.businessNumber.value).value
            } catch (_: MateException) {
                completeFailure(claim, CompanyDocumentOcrFailureCategory.INVALID_RESPONSE, retryable = false)
                return null
            }
        if (claim.expectedBusinessNumber != null && normalizedBusinessNumber != claim.expectedBusinessNumber) {
            completeFailure(claim, CompanyDocumentOcrFailureCategory.BUSINESS_NUMBER_MISMATCH, retryable = false)
            return null
        }
        return normalizedBusinessNumber
    }

    /** 확인을 마친 AI 판독값을 저장 가능한 사업자등록 결과로 만든다. */
    private fun createBusinessRegistrationResult(
        outcome: CompanyDocumentOcrExecutionOutcome.Succeeded,
        normalizedBusinessNumber: String,
        extractedAt: OffsetDateTime,
    ): BusinessRegistrationOcrResult =
        BusinessRegistrationOcrResult(
            detectedDocumentKind = outcome.detectedDocumentKind,
            documentKindConfidence = outcome.documentKindConfidence,
            businessNumber =
                CompanyDocumentOcrExtractedField(
                    normalizedBusinessNumber,
                    outcome.fields.businessNumber.confidence,
                ),
            companyName = outcome.fields.companyName.toPersistenceField(),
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
            businessAddress = outcome.fields.businessAddress.toPersistenceField(),
            issueDate =
                CompanyDocumentOcrExtractedDate(
                    outcome.fields.issueDate.value,
                    outcome.fields.issueDate.confidence,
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

    /** wire 원문과 Backend 정규화값의 짝을 바꾸지 않고 OCR 결과 저장 모델로 옮긴다. */
    private fun CompanyDocumentOcrTextField.toPersistenceField(): CompanyDocumentOcrExtractedTextField =
        CompanyDocumentOcrExtractedTextField(
            rawValue = rawValue,
            normalizedValue = normalizedValue,
            confidence = confidence,
            provenance = provenance,
        )

    /** 검증된 원본을 영구 위치에 복사하고 복사 완료 기록을 남긴다. */
    private fun storeValidatedDocument(
        claim: CompanyDocumentOcrJobClaim,
        preparedAt: OffsetDateTime,
    ): StoredCompanyDocument {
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
                    preparedAt = preparedAt,
                ),
            )
        ) {
            throw IllegalStateException("Managed promotion intent could not be prepared")
        }

        // 원격 복사는 응답이 늦어도 끝날 수 있으므로 실패 시 준비해 둔 재확인 시각을 그대로 둔다.
        val managed =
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

        // 파일 복사는 끝났으므로 기록 결과가 불명확하면 즉시 실제 상태를 다시 확인하게 한다.
        val copyRecorded =
            try {
                promotionPersistencePort.recordCopied(
                    RecordCopiedCompanyDocumentManagedPromotionCommand(promotionId, managed, OffsetDateTime.now(clock)),
                )
            } catch (exception: RuntimeException) {
                requestPromotionReconciliation(promotionId)
                throw exception
            }
        if (!copyRecorded) {
            requestPromotionReconciliation(promotionId)
            throw IllegalStateException("Managed promotion copy could not be recorded")
        }
        return StoredCompanyDocument(promotionId, managed)
    }

    /** 판독 결과와 영구 보관 파일을 연결하고 사업자 진위 확인 작업을 만들어 OCR 성공을 확정한다. */
    private fun finalizeSuccess(
        claim: CompanyDocumentOcrJobClaim,
        result: BusinessRegistrationOcrResult,
        storedDocument: StoredCompanyDocument,
    ) {
        // 파일이 이미 복사됐으므로 성공 기록 결과를 알 수 없으면 재확인 요청을 남긴다.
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
                        managedPromotionId = storedDocument.promotionId,
                        result = result,
                        managedObject = storedDocument.managedObject,
                        completedAt = completedAt,
                    ),
                )
            } catch (exception: RuntimeException) {
                requestPromotionReconciliation(storedDocument.promotionId)
                throw exception
            }

        // 다른 작업이 먼저 확정했거나 현재 작업이 거절되면 복사된 파일의 연결 상태를 다시 확인한다.
        when (completion) {
            CompanyDocumentOcrCompletionOutcome.APPLIED -> Unit
            CompanyDocumentOcrCompletionOutcome.ALREADY_APPLIED,
            CompanyDocumentOcrCompletionOutcome.REJECTED,
            -> requestPromotionReconciliation(storedDocument.promotionId)
        }
    }

    /** 공식 사업자등록증명만 허용하고 한국 날짜 기준 발급 후 30일 이내인지 판정한다. */
    private fun certificateValidityFailure(outcome: CompanyDocumentOcrExecutionOutcome.Succeeded): CompanyDocumentOcrFailureCategory? {
        if (outcome.detectedDocumentKind != CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE) {
            return CompanyDocumentOcrFailureCategory.DOCUMENT_TYPE_MISMATCH
        }
        val today = LocalDate.now(clock)
        return when {
            outcome.fields.issueDate.value
                .isAfter(today) -> CompanyDocumentOcrFailureCategory.ISSUE_DATE_IN_FUTURE

            outcome.fields.issueDate.value
                .isBefore(today.minusDays(CERTIFICATE_VALIDITY_DAYS)) ->
                CompanyDocumentOcrFailureCategory.ISSUE_DATE_EXPIRED

            else -> null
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

    private fun ApplicationCompanyDocumentOcrFailureCategory.toDomainCategory(): CompanyDocumentOcrFailureCategory =
        runCatching { CompanyDocumentOcrFailureCategory.valueOf(name) }
            .getOrDefault(CompanyDocumentOcrFailureCategory.INVALID_RESPONSE)

    private fun String.toBase64(): String = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(this))

    private data class StoredCompanyDocument(
        val promotionId: UUID,
        val managedObject: ManagedCompanyDocumentObject,
    )

    private companion object {
        val PROMOTION_RECONCILIATION_GRACE: Duration = Duration.ofMinutes(1)
        const val CERTIFICATE_VALIDITY_DAYS: Long = 30
    }
}

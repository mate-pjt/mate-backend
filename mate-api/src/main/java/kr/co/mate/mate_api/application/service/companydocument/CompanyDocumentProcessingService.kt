package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.BusinessRegistrationFieldsResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentProcessingResult
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetInProgressCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrResult
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrRetryOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingSnapshot
import kr.co.mate.mate_api.application.port.out.companydocument.FindCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentOcrRetryPersistenceCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 후보 우선 polling과 OCR_FAILED 수동 재시도를 같은 권한·상태 계약으로 제공한다. */
@Service
class CompanyDocumentProcessingService(
    private val persistencePort: CompanyDocumentProcessingPersistencePort,
    private val clock: Clock,
) : GetCompanyDocumentProcessingUseCase,
    GetInProgressCompanyDocumentUseCase,
    RetryCompanyDocumentOcrUseCase {
    override fun get(command: GetCompanyDocumentProcessingCommand): CompanyDocumentProcessingResult {
        val snapshot =
            persistencePort.findCurrentProcessing(
                FindCompanyDocumentProcessingCommand(command.accountId, command.documentId),
            ) ?: throw MateException(CompanyDocumentErrorCode.NOT_FOUND)
        return snapshot.toResult(OffsetDateTime.now(clock))
    }

    override fun getInProgress(accountId: Long): CompanyDocumentProcessingResult? =
        persistencePort
            .findInProgressProcessing(accountId)
            ?.toResult(OffsetDateTime.now(clock), requireExtractedFields = false)

    override fun retry(command: RetryCompanyDocumentOcrCommand): RetryCompanyDocumentOcrResult {
        val requestedAt = OffsetDateTime.now(clock)
        return when (
            val outcome =
                persistencePort.requestManualRetry(
                    RequestCompanyDocumentOcrRetryPersistenceCommand(
                        accountId = command.accountId,
                        documentId = command.documentId,
                        versionId = command.versionId,
                        idempotencyKey = command.idempotencyKey,
                        jobId = UUID.randomUUID(),
                        requestedAt = requestedAt,
                    ),
                )
        ) {
            is CompanyDocumentOcrRetryOutcome.Accepted ->
                RetryCompanyDocumentOcrResult(
                    outcome.snapshot.documentId,
                    outcome.snapshot.versionId,
                    outcome.snapshot.versionNumber,
                    outcome.snapshot.status,
                )

            CompanyDocumentOcrRetryOutcome.NotFound -> throw MateException(CompanyDocumentErrorCode.NOT_FOUND)
            CompanyDocumentOcrRetryOutcome.InvalidState -> throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
            CompanyDocumentOcrRetryOutcome.Expired -> throw MateException(CompanyDocumentErrorCode.OCR_RETRY_EXPIRED)
            CompanyDocumentOcrRetryOutcome.IdempotencyConflict ->
                throw MateException(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
        }
    }

    /**
     * 원본 열람 범위와 선택된 판본의 처리 단계에 맞춰 판독값, 회사 확인 정보와 현재 시각 기준 재시도 가능 여부를 결정한다.
     * @param requireExtractedFields true면 판독을 마쳤는데 판독값이 없는 과거 기록을 판본 충돌로 거절하고, false면 판독값을 null로 둔다.
     */
    private fun CompanyDocumentProcessingSnapshot.toResult(
        now: OffsetDateTime,
        requireExtractedFields: Boolean = true,
    ): CompanyDocumentProcessingResult {
        val fields =
            if (canViewOriginal && status in OCR_COMPLETED_STATUSES) {
                extractedFields?.let {
                    BusinessRegistrationFieldsResult(
                        it.businessNumber,
                        it.companyName,
                        it.representativeName,
                        it.openingDate,
                        it.businessAddress,
                    )
                } ?: if (requireExtractedFields) throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT) else null
            } else {
                null
            }
        val canRetry =
            canViewOriginal &&
                status in MANUALLY_RETRYABLE_STATUSES &&
                retryExpiresAt?.isAfter(now) == true
        // 이미 인증된 회사는 등록 제안 조회가 거절되므로 본인 서류 확인 단계에서 제안에 연결된 번호를 전달한다.
        val showTelephone =
            current && canViewOriginal && status == CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED && proposalId != null
        return CompanyDocumentProcessingResult(
            documentId,
            versionId,
            versionNumber,
            documentType,
            status,
            failureCode,
            canRetry,
            retryExpiresAt,
            proposalId.takeIf { canViewOriginal },
            updatedAt,
            fields,
            filename,
            contentType,
            sizeBytes,
            pageCount,
            uploaderAccountId,
            uploaderDisplayName,
            uploadedAt,
            modifiedAt,
            validFrom,
            validUntil,
            current,
            proposedTelephoneNumber = if (showTelephone) proposedTelephoneNumber?.trim()?.ifEmpty { null } else null,
            verificationEvidence = verificationEvidence,
        )
    }

    private companion object {
        val OCR_COMPLETED_STATUSES =
            setOf(
                CompanyDocumentVersionStatus.OCR_SUCCEEDED,
                CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                CompanyDocumentVersionStatus.VERIFICATION_FAILED,
                CompanyDocumentVersionStatus.VERIFICATION_REJECTED,
                CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
                CompanyDocumentVersionStatus.VERIFIED,
            )
        val MANUALLY_RETRYABLE_STATUSES =
            setOf(
                CompanyDocumentVersionStatus.OCR_FAILED,
                CompanyDocumentVersionStatus.VERIFICATION_FAILED,
            )
    }
}

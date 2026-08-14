package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationResult
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationUseCase
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessRegistrationVerificationPersistencePort
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationManualRetryOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.CreateManualBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.util.UUID

/** owner의 VERIFICATION_FAILED version에 같은 OCR 결과를 사용하는 검증 job만 멱등 생성한다. */
@Service
class RetryBusinessRegistrationVerificationService(
    private val persistencePort: BusinessRegistrationVerificationPersistencePort,
) : RetryBusinessRegistrationVerificationUseCase {
    override fun retry(command: RetryBusinessRegistrationVerificationCommand): RetryBusinessRegistrationVerificationResult =
        when (
            persistencePort.createManualRetry(
                CreateManualBusinessVerificationRetryCommand(
                    jobId = UUID.randomUUID(),
                    ownerAccountId = command.accountId,
                    documentId = command.documentId,
                    versionId = command.versionId,
                    idempotencyKey = command.idempotencyKey,
                ),
            )
        ) {
            is BusinessVerificationManualRetryOutcome.Created,
            is BusinessVerificationManualRetryOutcome.Replayed,
            ->
                RetryBusinessRegistrationVerificationResult(
                    command.documentId,
                    command.versionId,
                    CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                )

            BusinessVerificationManualRetryOutcome.NotFound -> throw MateException(CompanyDocumentErrorCode.NOT_FOUND)
            BusinessVerificationManualRetryOutcome.NotEligible -> throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
            BusinessVerificationManualRetryOutcome.RetryExpired ->
                throw MateException(CompanyDocumentErrorCode.BUSINESS_VERIFICATION_RETRY_EXPIRED)
            BusinessVerificationManualRetryOutcome.IdempotencyConflict ->
                throw MateException(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
        }
}

package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.util.UUID

/** OCR 결과를 다시 만들지 않고 실패한 국세청·나라장터 검증 generation만 재시작한다. */
fun interface RetryBusinessRegistrationVerificationUseCase {
    fun retry(command: RetryBusinessRegistrationVerificationCommand): RetryBusinessRegistrationVerificationResult
}

data class RetryBusinessRegistrationVerificationCommand(
    val accountId: Long,
    val documentId: UUID,
    val versionId: UUID,
    val idempotencyKey: UUID,
) {
    init {
        require(accountId > 0L) { "Verification retry account ID must be positive" }
    }
}

data class RetryBusinessRegistrationVerificationResult(
    val documentId: UUID,
    val versionId: UUID,
    val status: CompanyDocumentVersionStatus,
)

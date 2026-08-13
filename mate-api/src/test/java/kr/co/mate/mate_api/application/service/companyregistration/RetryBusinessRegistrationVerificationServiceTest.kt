package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessRegistrationVerificationPersistencePort
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobRecord
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationManualRetryOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.CreateManualBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID

class RetryBusinessRegistrationVerificationServiceTest {
    private val persistence = mock(BusinessRegistrationVerificationPersistencePort::class.java)
    private val service = RetryBusinessRegistrationVerificationService(persistence)

    @Test
    fun `같은 OCR 결과의 새 검증 generation을 principal과 멱등 키로 생성한다`() {
        `when`(persistence.createManualRetry(anyManualRetryCommand()))
            .thenReturn(
                BusinessVerificationManualRetryOutcome.Created(
                    BusinessVerificationJobRecord(
                        BusinessVerificationJobIdentity(UUID.randomUUID(), VERSION_ID, UUID.randomUUID()),
                        2,
                    ),
                ),
            )

        val result = service.retry(COMMAND)

        assertThat(result.status).isEqualTo(CompanyDocumentVersionStatus.VERIFICATION_PENDING)
        val captured = ArgumentCaptor.forClass(CreateManualBusinessVerificationRetryCommand::class.java)
        verify(persistence).createManualRetry(captured.capture() ?: manualRetryCommandPlaceholder())
        assertThat(captured.value.ownerAccountId).isEqualTo(ACCOUNT_ID)
        assertThat(captured.value.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(captured.value.versionId).isEqualTo(VERSION_ID)
        assertThat(captured.value.idempotencyKey).isEqualTo(IDEMPOTENCY_KEY)
    }

    @Test
    fun `검증 재시도 보존 만료는 새 OCR 업로드가 필요한 안전한 오류로 반환한다`() {
        `when`(persistence.createManualRetry(anyManualRetryCommand()))
            .thenReturn(BusinessVerificationManualRetryOutcome.RetryExpired)

        assertThatThrownBy { service.retry(COMMAND) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.BUSINESS_VERIFICATION_RETRY_EXPIRED)
            }
    }

    private fun anyManualRetryCommand(): CreateManualBusinessVerificationRetryCommand =
        any(CreateManualBusinessVerificationRetryCommand::class.java) ?: manualRetryCommandPlaceholder()

    private fun manualRetryCommandPlaceholder(): CreateManualBusinessVerificationRetryCommand =
        CreateManualBusinessVerificationRetryCommand(
            UUID.randomUUID(),
            ACCOUNT_ID,
            DOCUMENT_ID,
            VERSION_ID,
            IDEMPOTENCY_KEY,
        )

    private companion object {
        const val ACCOUNT_ID = 42L
        val DOCUMENT_ID: UUID = UUID.randomUUID()
        val VERSION_ID: UUID = UUID.randomUUID()
        val IDEMPOTENCY_KEY: UUID = UUID.randomUUID()
        val COMMAND =
            RetryBusinessRegistrationVerificationCommand(
                ACCOUNT_ID,
                DOCUMENT_ID,
                VERSION_ID,
                IDEMPOTENCY_KEY,
            )
    }
}

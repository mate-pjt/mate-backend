package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class DeleteCompanyDocumentServiceTest {
    @Test
    fun `삭제 성공은 persistence가 확정한 deletedAt과 purgeAt을 그대로 반환한다`() {
        var received: DeleteCompanyDocumentPersistenceCommand? = null
        val service =
            DeleteCompanyDocumentService(
                CompanyDocumentDeletionPersistencePort { command ->
                    received = command
                    CompanyDocumentDeletionOutcome.Deleted(DELETED_AT, PURGE_AT, verificationRevoked = true)
                },
            )

        val result = service.delete(COMMAND)

        assertThat(received?.accountId).isEqualTo(42L)
        assertThat(received?.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(result.deletedAt).isEqualTo(DELETED_AT)
        assertThat(result.purgeAt).isEqualTo(PURGE_AT)
        assertThat(result.verificationRevoked).isTrue()
    }

    @Test
    fun `미존재와 권한 없음은 동일한 회사 문서 NOT_FOUND로 변환한다`() {
        val service =
            DeleteCompanyDocumentService(
                CompanyDocumentDeletionPersistencePort { CompanyDocumentDeletionOutcome.NotFound },
            )

        assertThatThrownBy { service.delete(COMMAND) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.NOT_FOUND)
            }
    }

    private companion object {
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val DELETED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-13T12:00:00+09:00")
        val PURGE_AT: OffsetDateTime = DELETED_AT.plusDays(30)
        val COMMAND = DeleteCompanyDocumentCommand(42L, DOCUMENT_ID)
    }
}

package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RenewCompanyDocumentUploadUrlCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

class CreateCompanyDocumentVersionServiceTest {
    @Test
    fun `accepted candidate는 v2 PUT 티켓을 반환하고 storage identity를 문자열에 노출하지 않는다`() {
        val storage = FakeStorage()
        val service = service(CompanyDocumentReplacementOutcome.Accepted(RECORD), storage)

        val result = service.create(COMMAND)

        assertThat(result.versionNumber).isEqualTo(2)
        assertThat(result.status).isEqualTo(CompanyDocumentVersionStatus.UPLOAD_READY)
        assertThat(result.upload.url).isEqualTo(PRESIGNED_URL)
        assertThat(storage.lastCommand.contentLength).isEqualTo(1024L)
        assertThat(result.toString()).doesNotContain(PRESIGNED_URL, "private-bucket", "private-key", SHA256)
        assertThat(storage.lastCommand.toString()).doesNotContain("private-bucket", "private-key", SHA256)
        assertThat(COMMAND.toString()).doesNotContain("document.pdf", SHA256)
    }

    @Test
    fun `권한 없음과 stale current 및 멱등 충돌을 안전한 외부 오류로 변환한다`() {
        assertError(CompanyDocumentReplacementOutcome.NotFound, GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertError(CompanyDocumentReplacementOutcome.StaleCurrent, CompanyDocumentErrorCode.VERSION_CONFLICT)
        assertError(CompanyDocumentReplacementOutcome.CandidateConflict, CompanyDocumentErrorCode.VERSION_CONFLICT)
        assertError(CompanyDocumentReplacementOutcome.IdempotencyConflict, CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
    }

    @Test
    fun `같은 키의 만료 candidate replay는 session expired이고 새 key 충돌은 persistence 결과를 따른다`() {
        val expired = RECORD.copy(uploadSessionExpiresAt = NOW)
        assertThatThrownBy {
            service(CompanyDocumentReplacementOutcome.Accepted(expired)).create(COMMAND)
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }

        assertError(CompanyDocumentReplacementOutcome.CandidateConflict, CompanyDocumentErrorCode.VERSION_CONFLICT)
    }

    private fun assertError(
        outcome: CompanyDocumentReplacementOutcome,
        errorCode: kr.co.mate.mate_api.global.exception.ErrorCode,
    ) {
        assertThatThrownBy { service(outcome).create(COMMAND) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(errorCode) }
    }

    private fun service(
        outcome: CompanyDocumentReplacementOutcome,
        storage: FakeStorage = FakeStorage(),
    ) = CreateCompanyDocumentVersionService(
        CompanyDocumentReplacementPersistencePort { outcome },
        storage,
        CompanyDocumentUploadTicketIssuer(NoopUploadPersistence(), storage),
        Clock.fixed(NOW.toInstant(), NOW.offset),
    )

    private class NoopUploadPersistence : CompanyDocumentUploadPersistencePort {
        override fun createOrFind(command: InitialCompanyDocumentSaveCommand): CompanyDocumentUploadRecord = error("unused")

        override fun renewUploadUrl(command: RenewCompanyDocumentUploadUrlCommand): CompanyDocumentUploadRecord? = null
    }

    private class FakeStorage : CompanyDocumentStoragePort {
        lateinit var lastCommand: CompanyDocumentPresignCommand

        override fun resolveUploadLocation(
            documentId: UUID,
            versionId: UUID,
            createdAt: OffsetDateTime,
        ) = LOCATION

        override fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket {
            lastCommand = command
            return CompanyDocumentUploadTicket("PUT", PRESIGNED_URL, emptyMap(), command.expiresAt)
        }

        override fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection = error("unused")

        override fun deleteRejectedObjectVersion(
            location: CompanyDocumentStorageLocation,
            versionId: CompanyDocumentStorageVersionId,
        ) = false
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T12:00:00+09:00")
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val CURRENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000074")
        val CANDIDATE_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000075")
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("30000000-0000-0000-0000-000000000074")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val PRESIGNED_URL = "https://storage.example/presigned-secret"
        val UPLOAD = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1024, SHA256)
        val LOCATION = CompanyDocumentStorageLocation("private-bucket", "private-key")
        val COMMAND = CreateCompanyDocumentVersionCommand(42L, DOCUMENT_ID, CURRENT_ID, IDEMPOTENCY_KEY, UPLOAD)
        val RECORD =
            CompanyDocumentUploadRecord(
                DOCUMENT_ID,
                CANDIDATE_ID,
                2,
                42L,
                IDEMPOTENCY_KEY,
                CompanyDocumentVersionStatus.UPLOAD_READY,
                UPLOAD,
                LOCATION,
                NOW,
                NOW.plusMinutes(10),
                NOW.plusMinutes(30),
                CURRENT_ID,
            )
    }
}

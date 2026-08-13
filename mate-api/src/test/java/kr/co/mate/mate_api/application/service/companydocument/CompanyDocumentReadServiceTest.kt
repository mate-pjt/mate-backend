package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsCommand
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentAccessSnapshot
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentAccessStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUserAccessPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUserAccessTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentVersionReadSnapshot
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

class CompanyDocumentReadServiceTest {
    private val persistence = FakePersistence()
    private val storage = FakeStorage()
    private val service = CompanyDocumentReadService(persistence, storage)

    @Test
    fun `versions snapshot을 input result로 매핑한다`() {
        persistence.versions = listOf(versionSnapshot())

        val result = service.get(GetCompanyDocumentVersionsCommand(42L, DOCUMENT_ID)).single()

        assertThat(result.versionId).isEqualTo(VERSION_ID)
        assertThat(result.modifiedAt).isEqualTo(NOW)
        assertThat(result.current).isTrue()
    }

    @Test
    fun `허용되지 않은 상태는 storage 호출 전에 VERSION_CONFLICT다`() {
        persistence.access = accessSnapshot(CompanyDocumentVersionStatus.OCR_FAILED)

        assertThatThrownBy {
            service.issue(IssueCompanyDocumentAccessTicketCommand(42L, DOCUMENT_ID, VERSION_ID, CompanyDocumentAccessPurpose.PREVIEW))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.VERSION_CONFLICT)
        }
    }

    @Test
    fun `무권한 exact version은 NOT_FOUND다`() {
        assertThatThrownBy {
            service.issue(IssueCompanyDocumentAccessTicketCommand(42L, DOCUMENT_ID, VERSION_ID, CompanyDocumentAccessPurpose.DOWNLOAD))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.NOT_FOUND)
        }
    }

    @Test
    fun `허용 상태는 exact version 2분 presign 결과만 반환한다`() {
        persistence.access = accessSnapshot(CompanyDocumentVersionStatus.VERIFIED)
        storage.ticket = CompanyDocumentUserAccessTicket("https://storage.example/secret", NOW.plusMinutes(2))

        val result =
            service.issue(
                IssueCompanyDocumentAccessTicketCommand(
                    42L,
                    DOCUMENT_ID,
                    VERSION_ID,
                    CompanyDocumentAccessPurpose.DOWNLOAD,
                ),
            )

        val captured = requireNotNull(storage.command)
        assertThat(captured.storageVersionId.value).isEqualTo("exact-version")
        assertThat(captured.signatureDuration).isEqualTo(Duration.ofMinutes(2))
        assertThat(result.toString()).doesNotContain("https://storage.example/secret")
    }

    @Test
    fun `REPLACED history도 권한 확인된 exact version 원본을 발급한다`() {
        persistence.access = accessSnapshot(CompanyDocumentVersionStatus.REPLACED)
        storage.ticket = CompanyDocumentUserAccessTicket("https://storage.example/replaced", NOW.plusMinutes(2))

        service.issue(
            IssueCompanyDocumentAccessTicketCommand(
                42L,
                DOCUMENT_ID,
                VERSION_ID,
                CompanyDocumentAccessPurpose.PREVIEW,
            ),
        )

        assertThat(storage.command?.storageVersionId?.value).isEqualTo("exact-version")
    }

    private class FakePersistence : CompanyDocumentReadPersistencePort {
        var versions: List<CompanyDocumentVersionReadSnapshot>? = null
        var access: CompanyDocumentAccessSnapshot? = null

        override fun findAuthorizedVersions(
            accountId: Long,
            documentId: UUID,
        ) = versions

        override fun findAuthorizedAccessVersion(
            accountId: Long,
            documentId: UUID,
            versionId: UUID,
        ) = access
    }

    private class FakeStorage : CompanyDocumentAccessStoragePort {
        var command: CompanyDocumentUserAccessPresignCommand? = null
        var ticket: CompanyDocumentUserAccessTicket? = null

        override fun createUserAccessTicket(command: CompanyDocumentUserAccessPresignCommand): CompanyDocumentUserAccessTicket {
            this.command = command
            return requireNotNull(ticket)
        }
    }

    private fun versionSnapshot() =
        CompanyDocumentVersionReadSnapshot(
            VERSION_ID,
            "document.pdf",
            "application/pdf",
            10L,
            1,
            1,
            42L,
            null,
            NOW,
            NOW,
            null,
            null,
            CompanyDocumentVersionStatus.VERIFIED,
            null,
            true,
        )

    private fun accessSnapshot(status: CompanyDocumentVersionStatus) =
        CompanyDocumentAccessSnapshot(
            status,
            "document.pdf",
            "application/pdf",
            CompanyDocumentStorageLocation("private", "managed/company-documents/document"),
            CompanyDocumentStorageVersionId.from("exact-version")!!,
        )

    private companion object {
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000074")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T12:00:00+09:00")
    }
}

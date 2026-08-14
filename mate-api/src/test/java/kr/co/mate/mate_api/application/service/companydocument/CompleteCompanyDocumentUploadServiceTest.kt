package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionCandidate
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionRecord
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.ConfirmCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RejectCompanyDocumentUploadCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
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

class CompleteCompanyDocumentUploadServiceTest {
    @Test
    fun `유효한 HEAD는 OCR_PENDING과 durable job 하나를 만들고 중복 요청은 HEAD 없이 같은 결과를 반환한다`() {
        val persistence = InMemoryCompletionPersistence()
        val storage = FakeCompletionStorage(VALID_INSPECTION)
        val service = CompleteCompanyDocumentUploadService(persistence, storage, CLOCK)

        val first = service.complete(COMMAND)
        val duplicate = service.complete(COMMAND)

        assertThat(first.status).isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING)
        assertThat(duplicate).isEqualTo(first)
        assertThat(persistence.jobCount).isEqualTo(1)
        assertThat(storage.inspectCount).isEqualTo(1)
        assertThat(storage.deleteCount).isZero()
        assertThat(persistence.events).containsExactly("find", "confirm", "find")
    }

    @Test
    fun `object가 없으면 UPLOAD_READY를 유지하고 재시도 가능한 422를 반환한다`() {
        val persistence = InMemoryCompletionPersistence()
        val storage = FakeCompletionStorage(CompanyDocumentObjectInspection.Missing)

        assertIntegrityFailure { CompleteCompanyDocumentUploadService(persistence, storage, CLOCK).complete(COMMAND) }

        assertThat(persistence.status).isEqualTo(CompanyDocumentVersionStatus.UPLOAD_READY)
        assertThat(persistence.jobCount).isZero()
        assertThat(storage.deleteCount).isZero()
        assertThat(persistence.events).containsExactly("find")
    }

    @Test
    fun `checksum 등 metadata가 다르면 REUPLOAD_REQUIRED로 바꾸고 정확한 object version 삭제를 시도한다`() {
        val persistence = InMemoryCompletionPersistence()
        val mismatched =
            CompanyDocumentObjectInspection.Found(
                contentType = "application/pdf",
                sizeBytes = 1024,
                checksumSha256Base64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                versionId = STORAGE_VERSION_ID,
                encryption = CompanyDocumentStorageEncryption.AES256,
                uploadedAt = NOW.minusSeconds(1),
            )
        val storage = FakeCompletionStorage(mismatched)

        assertIntegrityFailure { CompleteCompanyDocumentUploadService(persistence, storage, CLOCK).complete(COMMAND) }

        assertThat(persistence.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        assertThat(persistence.jobCount).isZero()
        assertThat(storage.deleteCount).isEqualTo(1)
        assertThat(storage.deletedVersion).isEqualTo(STORAGE_VERSION_ID)
    }

    @Test
    fun `무결성 거절 exact 삭제가 실패해도 durable REUPLOAD 상태를 유지한다`() {
        val persistence = InMemoryCompletionPersistence()
        val mismatched = found(sizeBytes = 1025)
        val storage = FakeCompletionStorage(mismatched, deleteSuccessful = false)

        assertIntegrityFailure { CompleteCompanyDocumentUploadService(persistence, storage, CLOCK).complete(COMMAND) }

        assertThat(persistence.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        assertThat(persistence.events).containsExactly("find", "reject")
        assertThat(storage.deleteCount).isEqualTo(1)
        assertThat(storage.deletedVersion).isEqualTo(STORAGE_VERSION_ID)
    }

    @Test
    fun `MIME 크기 암호화가 하나라도 다르면 각각 OCR job 없이 거부한다`() {
        val mismatches =
            listOf(
                found(contentType = "image/png"),
                found(sizeBytes = 1025),
                found(encryption = null),
            )

        mismatches.forEach { inspection ->
            val persistence = InMemoryCompletionPersistence()
            val storage = FakeCompletionStorage(inspection)

            assertIntegrityFailure { CompleteCompanyDocumentUploadService(persistence, storage, CLOCK).complete(COMMAND) }

            assertThat(persistence.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
            assertThat(persistence.jobCount).isZero()
            assertThat(storage.deleteCount).isEqualTo(1)
        }
    }

    @Test
    fun `version ID나 암호화 확인값이 없으면 OCR job을 만들지 않는다`() {
        val persistence = InMemoryCompletionPersistence()
        val storage =
            FakeCompletionStorage(
                CompanyDocumentObjectInspection.Found(
                    contentType = "application/pdf",
                    sizeBytes = 1024,
                    checksumSha256Base64 = CHECKSUM_BASE64,
                    versionId = null,
                    encryption = null,
                    uploadedAt = NOW.minusSeconds(1),
                ),
            )

        assertIntegrityFailure { CompleteCompanyDocumentUploadService(persistence, storage, CLOCK).complete(COMMAND) }

        assertThat(persistence.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        assertThat(persistence.jobCount).isZero()
        assertThat(storage.deleteCount).isZero()
    }

    @Test
    fun `저장소 장애는 상태를 보존한 채 503으로 전달한다`() {
        val persistence = InMemoryCompletionPersistence()
        val storage = FakeCompletionStorage(VALID_INSPECTION, isUnavailable = true)

        assertThatThrownBy { CompleteCompanyDocumentUploadService(persistence, storage, CLOCK).complete(COMMAND) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
            }
        assertThat(persistence.status).isEqualTo(CompanyDocumentVersionStatus.UPLOAD_READY)
        assertThat(persistence.jobCount).isZero()
    }

    @Test
    fun `다른 Account이거나 session이 만료되면 저장소 HEAD 전에 거부한다`() {
        val notOwnedPersistence = InMemoryCompletionPersistence(ownerAccountId = 99L)
        val notOwnedStorage = FakeCompletionStorage(VALID_INSPECTION)
        assertThatThrownBy {
            CompleteCompanyDocumentUploadService(notOwnedPersistence, notOwnedStorage, CLOCK).complete(COMMAND)
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        }
        assertThat(notOwnedStorage.inspectCount).isZero()

        val expiredPersistence = InMemoryCompletionPersistence(sessionExpiresAt = NOW)
        val expiredStorage = FakeCompletionStorage(VALID_INSPECTION)
        assertThatThrownBy {
            CompleteCompanyDocumentUploadService(expiredPersistence, expiredStorage, CLOCK).complete(COMMAND)
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }
        assertThat(expiredStorage.inspectCount).isZero()
    }

    private fun assertIntegrityFailure(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_INTEGRITY_FAILED)
            }
    }

    private fun found(
        contentType: String = "application/pdf",
        sizeBytes: Long = 1024,
        encryption: CompanyDocumentStorageEncryption? = CompanyDocumentStorageEncryption.AES256,
    ) = CompanyDocumentObjectInspection.Found(
        contentType = contentType,
        sizeBytes = sizeBytes,
        checksumSha256Base64 = CHECKSUM_BASE64,
        versionId = STORAGE_VERSION_ID,
        encryption = encryption,
        uploadedAt = NOW.minusSeconds(1),
    )

    private class InMemoryCompletionPersistence(
        private val ownerAccountId: Long = COMMAND.accountId,
        private val sessionExpiresAt: OffsetDateTime = NOW.plusMinutes(30),
    ) : CompanyDocumentCompletionPersistencePort {
        var status: CompanyDocumentVersionStatus = CompanyDocumentVersionStatus.UPLOAD_READY
        var jobCount: Int = 0
        val events = mutableListOf<String>()

        override fun findCompletionCandidate(query: CompanyDocumentCompletionQuery): CompanyDocumentCompletionCandidate? {
            events += "find"
            if (query.accountId != ownerAccountId || query.documentId != DOCUMENT_ID || query.versionId != VERSION_ID) return null
            return CompanyDocumentCompletionCandidate(
                DOCUMENT_ID,
                VERSION_ID,
                1,
                status,
                UPLOAD,
                LOCATION,
                sessionExpiresAt,
            )
        }

        override fun confirmAndEnqueue(command: ConfirmCompanyDocumentUploadCommand): CompanyDocumentCompletionRecord? {
            events += "confirm"
            if (status == CompanyDocumentVersionStatus.UPLOAD_READY) {
                status = CompanyDocumentVersionStatus.OCR_PENDING
                jobCount += 1
            }
            return CompanyDocumentCompletionRecord(DOCUMENT_ID, VERSION_ID, 1, status)
        }

        override fun rejectIntegrity(command: RejectCompanyDocumentUploadCommand): CompanyDocumentCompletionRecord? {
            events += "reject"
            if (status == CompanyDocumentVersionStatus.UPLOAD_READY) {
                status = CompanyDocumentVersionStatus.REUPLOAD_REQUIRED
            }
            return CompanyDocumentCompletionRecord(DOCUMENT_ID, VERSION_ID, 1, status)
        }
    }

    private class FakeCompletionStorage(
        private val inspection: CompanyDocumentObjectInspection,
        private val isUnavailable: Boolean = false,
        private val deleteSuccessful: Boolean = true,
    ) : CompanyDocumentStoragePort {
        var inspectCount: Int = 0
        var deleteCount: Int = 0
        var deletedVersion: CompanyDocumentStorageVersionId? = null

        override fun resolveUploadLocation(
            documentId: UUID,
            versionId: UUID,
            createdAt: OffsetDateTime,
        ): CompanyDocumentStorageLocation = LOCATION

        override fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket = error("사용하지 않는 경계")

        override fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection {
            inspectCount += 1
            if (isUnavailable) throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
            return inspection
        }

        override fun deleteRejectedObjectVersion(
            location: CompanyDocumentStorageLocation,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean {
            deleteCount += 1
            deletedVersion = versionId
            return deleteSuccessful
        }
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), NOW.offset)
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000074")
        val COMMAND = CompleteCompanyDocumentUploadCommand(42L, DOCUMENT_ID, VERSION_ID)
        val LOCATION = CompanyDocumentStorageLocation("private-bucket", "private-key")
        val STORAGE_VERSION_ID: CompanyDocumentStorageVersionId = requireNotNull(CompanyDocumentStorageVersionId.from("v1"))
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val CHECKSUM_BASE64 = "ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8="
        val UPLOAD = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1024, SHA256)
        val VALID_INSPECTION =
            CompanyDocumentObjectInspection.Found(
                contentType = "application/pdf",
                sizeBytes = 1024,
                checksumSha256Base64 = CHECKSUM_BASE64,
                versionId = STORAGE_VERSION_ID,
                encryption = CompanyDocumentStorageEncryption.AES256,
                uploadedAt = NOW.minusSeconds(1),
            )
    }
}

package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ActiveCompanyDocumentSeriesConflictException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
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
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

class CreateCompanyDocumentServiceTest {
    @Test
    fun `같은 Account 멱등 키와 normalized payload는 같은 document version을 반환한다`() {
        val persistence = InMemoryPersistence()
        val storage = FakeStorage()
        val service = service(persistence, storage, CLOCK)
        val command = command(upload = upload(filename = "  사업자등록증.pdf  "))

        val first = service.create(command)
        val second = service.create(command.copy(upload = upload(filename = "사업자등록증.pdf")))

        assertThat(second.documentId).isEqualTo(first.documentId)
        assertThat(second.versionId).isEqualTo(first.versionId)
        assertThat(second.versionNumber).isEqualTo(1)
        assertThat(second.status).isEqualTo(CompanyDocumentVersionStatus.UPLOAD_READY)
        assertThat(first.upload.expiresAt).isEqualTo(NOW.plusMinutes(10))
        assertThat(first.sessionExpiresAt).isEqualTo(NOW.plusMinutes(30))
        assertThat(storage.lastPresign?.checksumSha256Base64).isEqualTo(CHECKSUM_BASE64)
        assertThat(storage.lastPresign?.contentLength).isEqualTo(1L)
    }

    @Test
    fun `같은 멱등 키의 payload가 다르면 URL을 발급하지 않고 409를 반환한다`() {
        val persistence = InMemoryPersistence()
        val storage = FakeStorage()
        val service = service(persistence, storage, CLOCK)
        service.create(command(upload = upload()))
        storage.lastPresign = null

        assertThatThrownBy { service.create(command(upload = upload(sizeBytes = 2L))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
            }
        assertThat(storage.lastPresign).isNull()
    }

    @Test
    fun `다른 멱등 키로 ACTIVE series를 만들면 version conflict로 바꾼다`() {
        val service =
            service(
                object : CompanyDocumentUploadPersistencePort {
                    override fun createOrFind(command: InitialCompanyDocumentSaveCommand): CompanyDocumentUploadRecord =
                        throw ActiveCompanyDocumentSeriesConflictException(IllegalStateException())

                    override fun renewUploadUrl(command: RenewCompanyDocumentUploadUrlCommand): CompanyDocumentUploadRecord? = null
                },
                FakeStorage(),
                CLOCK,
            )

        assertThatThrownBy { service.create(command(upload = upload())) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.VERSION_CONFLICT)
            }
    }

    @Test
    fun `PUT URL 만료 뒤 session이 남아 있으면 10분 이내로 URL 창을 갱신한다`() {
        val persistence = InMemoryPersistence()
        val storage = FakeStorage()
        service(persistence, storage, CLOCK).create(command(upload = upload()))

        val replayNow = NOW.plusMinutes(11)
        val replay =
            service(persistence, storage, fixedClock(replayNow))
                .create(command(upload = upload()))

        assertThat(replay.upload.expiresAt).isEqualTo(replayNow.plusMinutes(10))
        assertThat(storage.lastPresign?.signatureDuration).isEqualTo(java.time.Duration.ofMinutes(10))
        assertThat(persistence.renewCount).isEqualTo(1)
    }

    @Test
    fun `30분 session이 만료되면 같은 멱등 요청도 URL을 발급하지 않는다`() {
        val persistence = InMemoryPersistence()
        val storage = FakeStorage()
        service(persistence, storage, CLOCK).create(command(upload = upload()))
        storage.lastPresign = null

        assertThatThrownBy {
            service(persistence, storage, fixedClock(NOW.plusMinutes(30).minusNanos(500_000_000)))
                .create(command(upload = upload()))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }
        assertThat(storage.lastPresign).isNull()
    }

    @Test
    fun `완료된 version의 생성 멱등 요청은 presigned PUT URL을 다시 발급하지 않는다`() {
        val persistence = InMemoryPersistence()
        val storage = FakeStorage()
        val service = service(persistence, storage, CLOCK)
        service.create(command(upload = upload()))
        persistence.status = CompanyDocumentVersionStatus.OCR_PENDING
        storage.lastPresign = null

        assertThatThrownBy { service.create(command(upload = upload())) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.VERSION_CONFLICT)
            }
        assertThat(storage.lastPresign).isNull()
    }

    private fun service(
        persistence: CompanyDocumentUploadPersistencePort,
        storage: CompanyDocumentStoragePort,
        clock: Clock,
    ) = CreateCompanyDocumentService(persistence, storage, CompanyDocumentUploadTicketIssuer(persistence, storage), clock)

    private class InMemoryPersistence : CompanyDocumentUploadPersistencePort {
        private var record: CompanyDocumentUploadRecord? = null
        var renewCount: Int = 0
        var status: CompanyDocumentVersionStatus
            get() = requireNotNull(record).status
            set(value) {
                record = requireNotNull(record).copy(status = value)
            }

        override fun createOrFind(command: InitialCompanyDocumentSaveCommand): CompanyDocumentUploadRecord {
            record?.let { return it }
            return CompanyDocumentUploadRecord(
                documentId = command.documentId,
                versionId = command.versionId,
                versionNumber = 1,
                uploaderAccountId = command.uploaderAccountId,
                idempotencyKey = command.idempotencyKey,
                status = CompanyDocumentVersionStatus.UPLOAD_READY,
                upload = command.upload,
                storageLocation = command.storageLocation,
                uploadUrlIssuedAt = command.uploadUrlIssuedAt,
                uploadUrlExpiresAt = command.uploadUrlExpiresAt,
                uploadSessionExpiresAt = command.uploadSessionExpiresAt,
            ).also { record = it }
        }

        override fun renewUploadUrl(command: RenewCompanyDocumentUploadUrlCommand): CompanyDocumentUploadRecord? {
            val existing = record ?: return null
            if (!existing.uploadSessionExpiresAt.isAfter(command.issuedAt)) return null
            return existing
                .copy(uploadUrlIssuedAt = command.issuedAt, uploadUrlExpiresAt = command.expiresAt)
                .also {
                    record = it
                    renewCount += 1
                }
        }
    }

    private class FakeStorage : CompanyDocumentStoragePort {
        var lastPresign: CompanyDocumentPresignCommand? = null

        override fun resolveUploadLocation(
            documentId: UUID,
            versionId: UUID,
            createdAt: OffsetDateTime,
        ): CompanyDocumentStorageLocation = CompanyDocumentStorageLocation("private-bucket", "safe-key")

        override fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket {
            lastPresign = command
            return CompanyDocumentUploadTicket(
                "PUT",
                "https://storage.example/presigned",
                mapOf("Content-Type" to command.contentType, "x-amz-checksum-sha256" to command.checksumSha256Base64),
                command.expiresAt,
            )
        }

        override fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection = error("사용하지 않는 경계")

        override fun deleteRejectedObjectVersion(
            location: CompanyDocumentStorageLocation,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean = error("사용하지 않는 경계")
    }

    private fun command(upload: CompanyDocumentUpload) = CreateCompanyDocumentCommand(42L, IDEMPOTENCY_KEY, upload)

    private fun fixedClock(now: OffsetDateTime): Clock = Clock.fixed(now.toInstant(), now.offset)

    private fun upload(
        filename: String = "document.pdf",
        sizeBytes: Long = 1L,
    ) = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", filename, "application/pdf", sizeBytes, SHA256)

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-12T12:00:00Z"), ZoneId.of("Asia/Seoul"))
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("00000000-0000-0000-0000-000000000074")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val CHECKSUM_BASE64 = "ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8="
    }
}

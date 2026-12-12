package kr.co.mate.mate_api.application.service.companyprofile.photo

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUploadTicketCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoViewUrlPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PromoteCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.PromotedCompanyProfilePhoto
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

class CompanyProfilePhotoServiceTest {
    @Test
    fun `업로드 세션은 EDIT 권한 뒤 형식과 checksum을 서명한 10분 PUT 티켓을 발급한다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val storage = FakeStorage()

        val result = service(authorization, storage).first.create(sessionCommand())

        assertThat(authorization.calls.single().permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_EDIT)
        val ticketCommand = storage.ticketCommands.single()
        assertThat(ticketCommand.companyId).isEqualTo(COMPANY_ID)
        assertThat(ticketCommand.uploadId).isEqualTo(result.uploadId)
        assertThat(ticketCommand.contentType).isEqualTo("image/png")
        assertThat(ticketCommand.checksumSha256Base64).isEqualTo("ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8=")
        assertThat(ticketCommand.signatureDuration).isEqualTo(Duration.ofMinutes(10))
        assertThat(ticketCommand.contentLength).isEqualTo(1024L)
        assertThat(ticketCommand.expiresAt).isEqualTo(OffsetDateTime.now(CLOCK).plusMinutes(10))
        assertThat(result.upload).isSameAs(storage.ticket)
    }

    @Test
    fun `JPG·PNG가 아니거나 5MB를 넘거나 checksum 형식이 틀리면 티켓을 만들지 않는다`() {
        mapOf(
            sessionCommand(contentType = "image/gif") to CompanyProfilePhotoErrorCode.TYPE_NOT_ALLOWED,
            sessionCommand(sizeBytes = 5L * 1024 * 1024 + 1) to CompanyProfilePhotoErrorCode.TOO_LARGE,
            sessionCommand(sha256 = "not-hex") to GlobalErrorCode.INVALID_INPUT_VALUE,
        ).forEach { (command, expected) ->
            val storage = FakeStorage()

            val error = assertThrows<MateException> { service(RecordingCompanyAuthorization(COMPANY_ID), storage).first.create(command) }

            assertThat(error.errorCode).isEqualTo(expected)
            assertThat(storage.ticketCommands).isEmpty()
        }
        val exactlyFiveMegabytes = sessionCommand(contentType = "image/jpeg", sizeBytes = 5L * 1024 * 1024)
        service(RecordingCompanyAuthorization(COMPANY_ID), FakeStorage()).first.create(exactlyFiveMegabytes)
    }

    @Test
    fun `다른 회사는 잘못된 입력보다 먼저 403이다`() {
        val storage = FakeStorage()

        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID + 1), storage).first.create(sessionCommand(contentType = "image/gif"))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(storage.ticketCommands).isEmpty()
    }

    @Test
    fun `확인한 사진을 영구 보관 위치로 옮긴 뒤 회사 행을 잠그고 권한을 다시 확인해 사진 key를 바꾼다`() {
        val events = mutableListOf<String>()
        val storage = FakeStorage(events = events)
        val update = RecordingUpdatePort(events)

        val result = service(recordingAuthorization(events), storage, update, locks = locks(events)).first.replace(replaceCommand())

        assertThat(events).containsExactly(
            "permission",
            "inspect:$COMPANY_ID:$UPLOAD_ID",
            "promote",
            "lock:$COMPANY_ID",
            "permission",
            "update:$COMPANY_ID:$MANAGED_KEY",
            "discard-upload",
        )
        val promoted = storage.promoted.single()
        assertThat(promoted.versionId).isEqualTo(VERSION_ID)
        assertThat(promoted.contentType).isEqualTo("image/png")
        assertThat(promoted.sizeBytes).isEqualTo(1024L)
        assertThat(update.changedAt).isEqualTo(OffsetDateTime.now(CLOCK))
        assertThat(result.profilePhotoUrl).isEqualTo("https://storage.example.invalid/$MANAGED_KEY")
        assertThat(storage.discarded).containsExactly(VERSION_ID)
        assertThat(storage.discardedPromoted).isEmpty()
    }

    @Test
    fun `DB 저장이 실패하면 영구 보관 복사본만 지우고 임시 파일은 남겨 같은 uploadId로 다시 확정할 수 있다`() {
        listOf(
            service(storage = FakeStorage(), locks = { false }),
            service(storage = FakeStorage(), update = RecordingUpdatePort(updated = false)),
            service(revokedAfterFirstCheck(), FakeStorage()),
        ).forEach { (photoService, storage) ->
            assertThrows<MateException> { photoService.replace(replaceCommand()) }

            assertThat(storage.discardedPromoted).containsExactly(MANAGED_VERSION_ID)
            assertThat(storage.discarded).isEmpty()
        }
    }

    @Test
    fun `올린 파일이 없으면 422이고 아무것도 바꾸지 않는다`() {
        val storage = FakeStorage(inspection = CompanyDocumentObjectInspection.Missing)
        val update = RecordingUpdatePort()

        val error = assertThrows<MateException> { service(storage = storage, update = update).first.replace(replaceCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(storage.promoted).isEmpty()
        assertThat(storage.discarded).isEmpty()
        assertThat(update.keys).isEmpty()
    }

    @Test
    fun `실제로 올린 파일이 5MB를 넘거나 형식이 다르면 그 version만 지우고 기존 사진을 유지한다`() {
        mapOf(
            found(sizeBytes = 5L * 1024 * 1024 + 1) to CompanyProfilePhotoErrorCode.TOO_LARGE,
            found(contentType = "application/pdf") to CompanyProfilePhotoErrorCode.TYPE_NOT_ALLOWED,
            found(checksum = null) to CompanyProfilePhotoErrorCode.UPLOAD_INVALID,
        ).forEach { (inspection, expected) ->
            val storage = FakeStorage(inspection = inspection)
            val update = RecordingUpdatePort()

            val error = assertThrows<MateException> { service(storage = storage, update = update).first.replace(replaceCommand()) }

            assertThat(error.errorCode).isEqualTo(expected)
            assertThat(storage.discarded).containsExactly(VERSION_ID)
            assertThat(storage.promoted).isEmpty()
            assertThat(update.keys).isEmpty()
        }
    }

    @Test
    fun `version이 없는 파일은 지울 대상을 특정할 수 없어 지우지 않고 422다`() {
        val storage = FakeStorage(inspection = found(versionId = null))

        val error = assertThrows<MateException> { service(storage = storage).first.replace(replaceCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(storage.discarded).isEmpty()
    }

    @Test
    fun `권한이 없으면 저장소를 보지 않고 403이다`() {
        val storage = FakeStorage()

        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID + 1), storage).first.replace(replaceCommand())
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(storage.inspected).isEmpty()
    }

    @Test
    fun `잠글 회사가 없거나 바꿀 회사가 없으면 404다`() {
        listOf(
            service(locks = { false }),
            service(update = RecordingUpdatePort(updated = false)),
        ).forEach { (photoService) ->
            val error = assertThrows<MateException> { photoService.replace(replaceCommand()) }

            assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        }
    }

    @Test
    fun `로그에 남는 명령 문자열은 checksum과 저장 위치를 가린다`() {
        val texts =
            listOf(
                sessionCommand().toString(),
                PromoteCompanyProfilePhotoCommand(COMPANY_ID, UPLOAD_ID, VERSION_ID, "image/png", 1024L, CHECKSUM_BASE64).toString(),
                PromotedCompanyProfilePhoto(MANAGED_KEY, MANAGED_VERSION_ID).toString(),
            )

        texts.forEach { text ->
            assertThat(text).contains("[REDACTED]").doesNotContain(SHA256, CHECKSUM_BASE64, MANAGED_KEY, "managed-version")
        }
    }

    private fun service(
        authorization: CompanyAuthorizationUseCase = RecordingCompanyAuthorization(COMPANY_ID),
        storage: FakeStorage = FakeStorage(),
        update: RecordingUpdatePort = RecordingUpdatePort(),
        locks: CompanyMutationLockPort = CompanyMutationLockPort { true },
    ) = CompanyProfilePhotoService(
        authorization = authorization,
        companyLocks = locks,
        storage = storage,
        viewUrls = CompanyProfilePhotoViewUrlPort { _, key -> "https://storage.example.invalid/$key" },
        updatePort = update,
        readPort = CompanyBasicProfileReadPort { STORED.copy(profilePhotoKey = update.keys.lastOrNull()) },
        transactionManager = NoTransactionManager,
        clock = CLOCK,
    ) to storage

    private fun recordingAuthorization(events: MutableList<String>) =
        object : CompanyAuthorizationUseCase {
            override fun requirePermission(
                accountId: Long,
                companyId: Long,
                permission: CompanyPermission,
            ): CompanyAuthorizationContext {
                assertThat(permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_EDIT)
                events += "permission"
                return CompanyAuthorizationContext(1L, accountId, companyId)
            }
        }

    /** 처음 확인은 통과하고 회사 행을 잠근 뒤 다시 확인할 때 권한이 회수된 상황이다. */
    private fun revokedAfterFirstCheck() =
        object : CompanyAuthorizationUseCase {
            private var checks = 0

            override fun requirePermission(
                accountId: Long,
                companyId: Long,
                permission: CompanyPermission,
            ): CompanyAuthorizationContext {
                checks += 1
                if (checks > 1) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
                return CompanyAuthorizationContext(1L, accountId, companyId)
            }
        }

    private fun locks(events: MutableList<String>) =
        CompanyMutationLockPort { companyId ->
            events += "lock:$companyId"
            true
        }

    private fun sessionCommand(
        contentType: String = "image/png",
        sizeBytes: Long = 1024L,
        sha256: String = SHA256,
    ) = CreateCompanyProfilePhotoUploadSessionCommand(ACCOUNT_ID, COMPANY_ID, contentType, sizeBytes, sha256)

    private fun replaceCommand() = ReplaceCompanyProfilePhotoCommand(ACCOUNT_ID, COMPANY_ID, UPLOAD_ID)

    private fun found(
        contentType: String? = "image/png",
        sizeBytes: Long = 1024L,
        checksum: String? = CHECKSUM_BASE64,
        versionId: CompanyDocumentStorageVersionId? = VERSION_ID,
    ) = CompanyDocumentObjectInspection.Found(
        contentType = contentType,
        sizeBytes = sizeBytes,
        checksumSha256Base64 = checksum,
        versionId = versionId,
        encryption = CompanyDocumentStorageEncryption.AES256,
        uploadedAt = OffsetDateTime.now(CLOCK),
    )

    private inner class FakeStorage(
        private val inspection: CompanyDocumentObjectInspection = found(),
        private val events: MutableList<String> = mutableListOf(),
    ) : CompanyProfilePhotoStoragePort {
        val ticket = CompanyDocumentUploadTicket("PUT", "https://storage.example.invalid/upload", emptyMap(), OffsetDateTime.now(CLOCK))
        val ticketCommands = mutableListOf<CompanyProfilePhotoUploadTicketCommand>()
        val inspected = mutableListOf<UUID>()
        val promoted = mutableListOf<PromoteCompanyProfilePhotoCommand>()
        val discarded = mutableListOf<CompanyDocumentStorageVersionId>()
        val discardedPromoted = mutableListOf<CompanyDocumentStorageVersionId>()

        override fun createUploadTicket(command: CompanyProfilePhotoUploadTicketCommand): CompanyDocumentUploadTicket {
            ticketCommands += command
            return ticket
        }

        override fun inspectUpload(
            companyId: Long,
            uploadId: UUID,
        ): CompanyDocumentObjectInspection {
            events += "inspect:$companyId:$uploadId"
            inspected += uploadId
            return inspection
        }

        override fun promoteUpload(command: PromoteCompanyProfilePhotoCommand): PromotedCompanyProfilePhoto {
            events += "promote"
            promoted += command
            return PromotedCompanyProfilePhoto(MANAGED_KEY, MANAGED_VERSION_ID)
        }

        override fun discardPromoted(photo: PromotedCompanyProfilePhoto): Boolean {
            discardedPromoted += photo.versionId
            return true
        }

        override fun discardUpload(
            companyId: Long,
            uploadId: UUID,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean {
            events += "discard-upload"
            discarded += versionId
            return true
        }
    }

    /** DB 없이 transaction 경계만 통과시키는 대역이다. */
    private object NoTransactionManager : PlatformTransactionManager {
        override fun getTransaction(definition: TransactionDefinition?): TransactionStatus = SimpleTransactionStatus()

        override fun commit(status: TransactionStatus) = Unit

        override fun rollback(status: TransactionStatus) = Unit
    }

    private class RecordingUpdatePort(
        private val events: MutableList<String> = mutableListOf(),
        private val updated: Boolean = true,
    ) : CompanyProfilePhotoUpdatePort {
        val keys = mutableListOf<String>()
        var changedAt: OffsetDateTime? = null

        override fun replace(
            companyId: Long,
            storageKey: String,
            changedAt: OffsetDateTime,
        ): Boolean {
            events += "update:$companyId:$storageKey"
            if (updated) {
                keys += storageKey
                this.changedAt = changedAt
            }
            return updated
        }
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val CHECKSUM_BASE64 = "ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8="
        const val MANAGED_KEY = "managed/company-documents/9/profile-photo/upload/promotion"
        val MANAGED_VERSION_ID: CompanyDocumentStorageVersionId = requireNotNull(CompanyDocumentStorageVersionId.from("managed-version"))
        val UPLOAD_ID: UUID = UUID.fromString("40000000-0000-0000-0000-000000000281")
        val VERSION_ID: CompanyDocumentStorageVersionId = requireNotNull(CompanyDocumentStorageVersionId.from("exact-version"))
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-05T01:00:00Z"), ZoneId.of("Asia/Seoul"))
        val STORED =
            CompanyBasicProfileReadModel(
                companyId = COMPANY_ID,
                companyName = "메이트건설",
                businessNumber = "1234567890",
                representativeName = null,
                verificationStatus = CompanyVerificationStatus.VERIFIED,
                zipCode = null,
                baseAddress = null,
                detailAddress = null,
                telephoneNumber = null,
                establishedYear = null,
                openingDate = null,
                profilePhotoKey = null,
                primaryIndustry = null,
                primaryIndustries = emptyList(),
                updatedAt = OffsetDateTime.parse("2026-12-05T10:00:00+09:00"),
            )
    }
}

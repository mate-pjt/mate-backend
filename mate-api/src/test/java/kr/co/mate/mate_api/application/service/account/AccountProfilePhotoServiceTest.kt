package kr.co.mate.mate_api.application.service.account

import kr.co.mate.mate_api.application.port.input.account.CreateAccountProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoTicketCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.account.VerifiedAccountPhoto
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationStateRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountPhotoCommitResult
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.AccountProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

class AccountProfilePhotoServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val photos = FakePhotos()
    private val urls = mock(AccountProfilePhotoUrlPort::class.java)
    private val service = AccountProfilePhotoService(accounts, photos, urls, Clock.fixed(now.toInstant(), now.offset))

    @BeforeEach
    fun setup() {
        `when`(accounts.findAuthenticationStateById(OWNER)).thenReturn(AccountAuthenticationStateRecord(OWNER, AccountStatus.ACTIVE))
        `when`(accounts.isProfilePhotoUploadPending(upload.uploadId)).thenReturn(true)
        `when`(urls.resolve(OWNER, KEY)).thenReturn("https://example.test/new")
    }

    @Test
    fun `사진 주소를 만드는 사이 탈퇴하면 업로드 주소를 반환하지 않는다`() {
        `when`(accounts.findAuthenticationStateById(OWNER)).thenReturn(
            AccountAuthenticationStateRecord(OWNER, AccountStatus.ACTIVE),
            AccountAuthenticationStateRecord(OWNER, AccountStatus.WITHDRAWN),
        )
        val failure =
            assertThrows<MateException> {
                service.createUploadSession(CreateAccountProfilePhotoUploadSessionCommand(OWNER, "image/png", 12, hash))
            }
        assertThat(failure.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
    }

    @Test
    fun `발급할 때 로그인 계정과 사진 크기 해시 10분 만료를 서명한다`() {
        val result = service.createUploadSession(CreateAccountProfilePhotoUploadSessionCommand(OWNER, "image/jpeg", 5_242_880L, hash))
        assertThat(photos.command.upload).isEqualTo(AccountPhotoUpload(OWNER, result.uploadId))
        assertThat(photos.command.sizeBytes).isEqualTo(5_242_880L)
        assertThat(photos.command.contentType).isEqualTo("image/jpeg")
        assertThat(photos.command.checksumSha256Base64).isEqualTo(checksum)
        assertThat(result.upload.expiresAt).isEqualTo(now.plusMinutes(10))
        verify(accounts).registerProfilePhotoUpload(result.uploadId, result.upload.expiresAt)
    }

    @Test
    fun `파일 형식과 크기 및 SHA 형식이 잘못되면 주소 발급을 거부한다`() {
        fun failure(
            type: String,
            size: Long,
            sha: String = hash,
        ) = assertThrows<MateException> {
            service.createUploadSession(CreateAccountProfilePhotoUploadSessionCommand(OWNER, type, size, sha))
        }.errorCode
        assertThat(failure("image/svg+xml", 1L)).isEqualTo(AccountProfilePhotoErrorCode.TYPE_NOT_ALLOWED)
        assertThat(failure("image/png", 0L)).isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(failure("image/png", 5_242_881L)).isEqualTo(AccountProfilePhotoErrorCode.TOO_LARGE)
        assertThat(failure("image/png", 10L, "invalid")).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    @Test
    fun `활성 계정이 아니면 파일 조회와 발급을 시작하지 않는다`() {
        `when`(accounts.findAuthenticationStateById(OWNER)).thenReturn(AccountAuthenticationStateRecord(OWNER, AccountStatus.SUSPENDED))
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        assertThat(
            assertThrows<MateException> {
                service.createUploadSession(CreateAccountProfilePhotoUploadSessionCommand(OWNER, "image/png", 12, hash))
            }.errorCode,
        ).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        assertThat(photos.calls).isEmpty()
    }

    @Test
    fun `발급하지 않은 번호와 만료된 번호는 파일을 읽기 전에 거절한다`() {
        val failure = assertThrows<MateException> { service.replace(OWNER, UUID.randomUUID()) }
        assertThat(failure.errorCode).isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(photos.calls).isEmpty()
    }

    @Test
    fun `검사 중 번호가 만료되면 복사본만 정리하고 기존 사진은 유지한다`() {
        `when`(accounts.replaceProfilePhoto(upload, KEY)).thenReturn(AccountPhotoCommitResult.INVALID_UPLOAD)
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(photos.calls).containsExactly("inspect", "promote", "discardCopy")
    }

    @Test
    fun `다른 계정의 업로드 번호로 확정할 수 없다`() {
        `when`(accounts.findAuthenticationStateById(20)).thenReturn(AccountAuthenticationStateRecord(20, AccountStatus.ACTIVE))
        assertThat(assertThrows<MateException> { service.replace(20, upload.uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(photos.calls).containsExactly("inspect")
    }

    @Test
    fun `실제 파일이 허용된 크기를 넘으면 복사하지 않고 검사한 버전만 지운다`() {
        photos.size = 5_242_881L
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.TOO_LARGE)
        assertThat(photos.calls).containsExactly("inspect", "discardUpload")
    }

    @Test
    fun `서명 주소를 만들 수 없으면 새 복사본만 정리하고 기존 사진이 유지된다`() {
        `when`(urls.resolve(OWNER, KEY)).thenReturn(null)
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        verify(accounts).findAuthenticationStateById(OWNER)
        verify(accounts).isProfilePhotoUploadPending(upload.uploadId)
        verifyNoMoreInteractions(accounts)
        assertThat(photos.calls).containsExactly("inspect", "promote", "discardCopy")
    }

    @Test
    fun `복사 중 계정이 정지되면 DB 반영을 거절하고 복사본만 지운다`() {
        `when`(accounts.replaceProfilePhoto(upload, KEY)).thenReturn(AccountPhotoCommitResult.INACTIVE)
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        assertThat(photos.calls).containsExactly("inspect", "promote", "discardCopy")
    }

    @Test
    fun `저장에는 영구 키를 쓰고 응답에만 서명 주소를 보낸다`() {
        `when`(accounts.replaceProfilePhoto(upload, KEY)).thenReturn(AccountPhotoCommitResult.APPLIED)
        val result = service.replace(OWNER, upload.uploadId)
        assertThat(result.profileImageUrl).isEqualTo("https://example.test/new")
        assertThat(photos.calls).containsExactly("inspect", "promote", "discardUpload")
    }

    @Test
    fun `검사와 복사 사이에 첫 요청이 확정 후 파일을 제거하면 이미 쓴 번호로 거절한다`() {
        `when`(accounts.isProfilePhotoUploadPending(upload.uploadId)).thenReturn(true, false)
        photos.copyFailure = MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(photos.calls).containsExactly("inspect", "promote")
    }

    @Test
    fun `유효한 번호의 복사 오류는 저장소 장애로 알린다`() {
        photos.copyFailure = MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        assertThat(assertThrows<MateException> { service.replace(OWNER, upload.uploadId) }.errorCode)
            .isEqualTo(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        assertThat(photos.calls).containsExactly("inspect", "promote")
    }

    @Test
    fun `DB 저장 결과가 불분명하면 임시 파일과 영구 보관 사진을 모두 보존한다`() {
        `when`(accounts.replaceProfilePhoto(upload, KEY)).thenThrow(IllegalStateException("최종 결과 확인 실패"))
        assertThrows<IllegalStateException> { service.replace(OWNER, upload.uploadId) }
        assertThat(photos.calls).containsExactly("inspect", "promote")
    }

    private class FakePhotos : AccountProfilePhotoStoragePort {
        val calls = mutableListOf<String>()
        lateinit var command: AccountPhotoTicketCommand
        var size = 5L
        var copyFailure: MateException? = null

        override fun createTicket(command: AccountPhotoTicketCommand): CompanyDocumentUploadTicket {
            calls += "create"
            this.command = command
            return CompanyDocumentUploadTicket("PUT", "https://example.test/upload", emptyMap(), command.expiresAt)
        }

        override fun inspect(upload: AccountPhotoUpload): CompanyDocumentObjectInspection {
            calls += "inspect"
            if (upload != AccountProfilePhotoServiceTest.upload) return CompanyDocumentObjectInspection.Missing
            return CompanyDocumentObjectInspection.Found("image/png", size, checksum, version, CompanyDocumentStorageEncryption.AES256, now)
        }

        override fun promote(photo: VerifiedAccountPhoto): ManagedCompanyDocumentObject {
            calls += "promote"
            copyFailure?.let { throw it }
            assertThat(photo.versionId).isEqualTo(version)
            assertThat(photo.checksumSha256Base64).isEqualTo(checksum)
            return copy
        }

        override fun discardUpload(
            upload: AccountPhotoUpload,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean {
            calls += "discardUpload"
            assertThat(versionId).isEqualTo(version)
            return true
        }

        override fun discardCopy(photo: ManagedCompanyDocumentObject): Boolean {
            calls += "discardCopy"
            assertThat(photo).isEqualTo(copy)
            return true
        }
    }

    private companion object {
        const val OWNER = 7L
        const val KEY = "managed-KEY"
        val hash = "0".repeat(64)
        val checksum = "A".repeat(43) + "="
        val now: OffsetDateTime = OffsetDateTime.parse("2026-12-01T09:00:00Z")
        val upload = AccountPhotoUpload(OWNER, UUID.randomUUID())
        val version = requireNotNull(CompanyDocumentStorageVersionId.from("upload"))
        val copy =
            ManagedCompanyDocumentObject(
                CompanyDocumentStorageLocation("test", KEY),
                requireNotNull(CompanyDocumentStorageVersionId.from("managed")),
                CompanyDocumentStorageEncryption.AES256,
                now,
            )
    }
}

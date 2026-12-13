package kr.co.mate.mate_api.application.service.account

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.account.CreateAccountProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoTicketCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.account.VerifiedAccountPhoto
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountPhotoCommitResult
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.global.exception.AccountProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 저장소의 임시 사진 삭제가 매번 실패해도 PostgreSQL이 중복 확정을 막는지 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountProfilePhotoCommitTest {
    @Autowired
    private lateinit var accounts: AccountPort

    private val storage = Photos()
    private val urls = AccountProfilePhotoUrlPort { _, key -> "https://example.test/$key" }

    @Autowired
    private lateinit var clock: Clock

    @Test
    fun `같은 사진 두 건이 복사까지 마쳐도 한 번만 확정하고 중복은 422로 거절한다`() {
        val accountId = createAccount()
        val uploadId = issue(accountId)
        val service = AccountProfilePhotoService(accounts, storage, urls, clock)
        storage.bothCopied = CyclicBarrier(2)
        val results =
            Executors.newFixedThreadPool(2).use { pool ->
                val requests =
                    List(2) {
                        pool.submit<String> {
                            try {
                                service.replace(accountId, uploadId).profileImageUrl
                            } catch (failure: MateException) {
                                failure.errorCode.code
                            }
                        }
                    }
                requests.map { it.get(20, TimeUnit.SECONDS) }
            }
        val key = requireNotNull(accounts.findById(accountId)?.profileImageUrl)
        assertThat(results).containsExactlyInAnyOrder("https://example.test/$key", AccountProfilePhotoErrorCode.UPLOAD_INVALID.code)
        assertThat(storage.copies).containsExactly(key)
        assertThat(accounts.isProfilePhotoUploadPending(uploadId)).isFalse()
    }

    @Test
    fun `임시 파일이 남아 있어도 즉시 재확정과 다른 사진 교체 뒤 과거 번호 사용을 거절한다`() {
        val accountId = createAccount()
        val uploadId = issue(accountId)
        val service = AccountProfilePhotoService(accounts, storage, urls, clock)
        service.replace(accountId, uploadId)
        assertThat(assertThrows<MateException> { service.replace(accountId, uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        val next = service.replace(accountId, issue(accountId))
        assertThat(assertThrows<MateException> { service.replace(accountId, uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        assertThat(next.profileImageUrl).isEqualTo("https://example.test/${accounts.findById(accountId)?.profileImageUrl}")
        assertThat(storage.copies).hasSize(2)
    }

    @Test
    fun `커밋 직후 결과 전달이 실패해도 계정이 가리키는 파일은 남는다`() {
        val accountId = createAccount()
        val uploadId = issue(accountId)
        val lostResponse =
            object : AccountPort by accounts {
                override fun replaceProfilePhoto(
                    upload: AccountPhotoUpload,
                    storageKey: String,
                ): AccountPhotoCommitResult {
                    assertThat(accounts.replaceProfilePhoto(upload, storageKey)).isEqualTo(AccountPhotoCommitResult.APPLIED)
                    throw IllegalStateException("커밋 응답 유실")
                }
            }
        val service = AccountProfilePhotoService(lostResponse, storage, urls, clock)
        assertThrows<IllegalStateException> { service.replace(accountId, uploadId) }
        val key = requireNotNull(accounts.findById(accountId)?.profileImageUrl)
        assertThat(storage.copies).containsExactly(key)
        assertThat(assertThrows<MateException> { service.replace(accountId, uploadId) }.errorCode)
            .isEqualTo(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
    }

    private fun issue(accountId: Long): UUID {
        val command = CreateAccountProfilePhotoUploadSessionCommand(accountId, "image/jpeg", 128, "0".repeat(64))
        return AccountProfilePhotoService(accounts, storage, urls, clock).createUploadSession(command).uploadId
    }

    private fun createAccount(): Long =
        accounts
            .insert(
                AccountInsertCommand(
                    Email.of("${UUID.randomUUID()}@example.test"),
                    null,
                    null,
                    null,
                    null,
                    false,
                    AccountStatus.ACTIVE,
                    now,
                ),
            ).id

    private class Photos : AccountProfilePhotoStoragePort {
        val copies = ConcurrentHashMap.newKeySet<String>()
        var bothCopied: CyclicBarrier? = null
        private val version = requireNotNull(CompanyDocumentStorageVersionId.from("test"))
        private val encryption = CompanyDocumentStorageEncryption.AES256

        override fun createTicket(command: AccountPhotoTicketCommand): CompanyDocumentUploadTicket =
            CompanyDocumentUploadTicket("PUT", "https://example.test/upload", emptyMap(), command.expiresAt)

        override fun inspect(upload: AccountPhotoUpload) =
            CompanyDocumentObjectInspection.Found("image/jpeg", 128, "test-checksum", version, encryption, now)

        override fun promote(photo: VerifiedAccountPhoto): ManagedCompanyDocumentObject {
            val key = "managed/${photo.upload.uploadId}/${UUID.randomUUID()}"
            copies.add(key)
            bothCopied?.await(10, TimeUnit.SECONDS)
            return ManagedCompanyDocumentObject(CompanyDocumentStorageLocation("test", key), version, encryption, now)
        }

        override fun discardUpload(
            upload: AccountPhotoUpload,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean = false

        override fun discardCopy(photo: ManagedCompanyDocumentObject): Boolean = copies.remove(photo.location.key)
    }

    private companion object {
        val now: OffsetDateTime = OffsetDateTime.parse("2026-12-13T09:00:00Z")
    }
}

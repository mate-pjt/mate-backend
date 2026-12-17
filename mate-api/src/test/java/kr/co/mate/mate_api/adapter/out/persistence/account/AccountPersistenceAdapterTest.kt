package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountPhotoCommitResult
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountPersistenceAdapterTest {
    @Autowired
    private lateinit var accountPort: AccountPort

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("본인 사진 저장 후 정지된 계정에는 사진을 덮어쓸 수 없다")
    fun replaceProfilePhoto_statusChanged_preservesPhoto() {
        val now = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")
        val account = accountPort.insert(command(createdAt = now))
        val first = AccountPhotoUpload(account.id, UUID.randomUUID())
        val photos = AccountPersistenceAdapter(dsl, Clock.fixed(now.plusSeconds(1).toInstant(), now.offset))
        photos.registerProfilePhotoUpload(first.uploadId, now.plusMinutes(10))
        assertThat(photos.replaceProfilePhoto(first, "new-photo")).isEqualTo(AccountPhotoCommitResult.APPLIED)
        assertThat(photos.isProfilePhotoUploadPending(first.uploadId)).isFalse()
        val updated = requireNotNull(accountPort.findById(account.id))
        // DB가 돌려준 시각의 시간대에 맞추고 동일한 순간에 갱신됐는지 다른 필드와 함께 검증한다.
        val expectedAt = now.plusSeconds(1).withOffsetSameInstant(updated.updatedAt.offset)
        assertThat(updated).isEqualTo(account.copy(profileImageUrl = "new-photo", updatedAt = expectedAt))

        accountPort.updateStatus(account.id, AccountStatus.ACTIVE, AccountStatus.SUSPENDED, now.plusSeconds(2))
        val late = AccountPhotoUpload(account.id, UUID.randomUUID())
        photos.registerProfilePhotoUpload(late.uploadId, now.plusMinutes(10))
        assertThat(photos.replaceProfilePhoto(late, "late-photo")).isEqualTo(AccountPhotoCommitResult.INACTIVE)
        assertThat(photos.isProfilePhotoUploadPending(late.uploadId)).isTrue()
        assertThat(accountPort.findById(account.id)?.profileImageUrl).isEqualTo("new-photo")
    }

    @Test
    @DisplayName("만료 직전까지만 확정하고 만료 시각부터는 거절하며 다음 발급 시 기한이 지난 번호를 지운다")
    fun replaceProfilePhoto_expiryBoundary_consumesOnlyPendingUploads() {
        val now = OffsetDateTime.parse("2026-08-07T10:00:00.123456+09:00")
        val expiresAt = now.plusMinutes(10)
        val account = accountPort.insert(command(createdAt = now))
        val first = AccountPhotoUpload(account.id, UUID.randomUUID())
        val second = AccountPhotoUpload(account.id, UUID.randomUUID())
        val issuer = AccountPersistenceAdapter(dsl, Clock.fixed(now.toInstant(), now.offset))
        issuer.registerProfilePhotoUpload(first.uploadId, expiresAt)
        issuer.registerProfilePhotoUpload(second.uploadId, expiresAt)

        fun count(upload: AccountPhotoUpload) =
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM account_profile_photo_pending_uploads WHERE upload_id = ?",
                Int::class.java,
                upload.uploadId,
            )

        val before = AccountPersistenceAdapter(dsl, Clock.fixed(expiresAt.minusNanos(1).toInstant(), now.offset))
        assertThat(before.isProfilePhotoUploadPending(first.uploadId)).isTrue()
        assertThat(before.replaceProfilePhoto(first, "first")).isEqualTo(AccountPhotoCommitResult.APPLIED)
        assertThat(count(first)).isZero()
        assertThat(before.isProfilePhotoUploadPending(second.uploadId)).isTrue()

        // 파일을 확인한 후 행 잠금을 얻기 전에 만료될 수 있으므로 확정 단계에서 다시 검사한다.
        val boundary = AccountPersistenceAdapter(dsl, Clock.fixed(expiresAt.toInstant(), now.offset))
        assertThat(boundary.isProfilePhotoUploadPending(second.uploadId)).isFalse()
        assertThat(boundary.replaceProfilePhoto(second, "second")).isEqualTo(AccountPhotoCommitResult.INVALID_UPLOAD)
        assertThat(count(second)).isOne()

        val newId = UUID.randomUUID()
        boundary.registerProfilePhotoUpload(newId, expiresAt.plusMinutes(10))
        assertThat(count(second)).isZero()
        assertThat(boundary.isProfilePhotoUploadPending(newId)).isTrue()
        assertThat(accountPort.findById(account.id)?.profileImageUrl).isEqualTo("first")
    }

    @Test
    @DisplayName("먼저 요청한 사진이 나중에 잠금을 얻어도 최종 시각은 두 번째로 확정한 시각이다")
    fun replaceProfilePhoto_reverseLockOrder_usesTimeAfterLock() {
        val now = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")
        val account = accountPort.insert(command(createdAt = now))
        val first = AccountPhotoUpload(account.id, UUID.randomUUID())
        val second = AccountPhotoUpload(account.id, UUID.randomUUID())
        val issuer = AccountPersistenceAdapter(dsl, Clock.fixed(now.toInstant(), now.offset))
        issuer.registerProfilePhotoUpload(first.uploadId, now.plusMinutes(10))
        issuer.registerProfilePhotoUpload(second.uploadId, now.plusMinutes(10))
        val firstWaiting = CountDownLatch(1)
        val secondCommitted = CountDownLatch(1)

        // 첫 요청이 행 잠금 SQL을 보내기 직전에 멈추고, 별도 연결의 둘째 요청이 먼저 저장한다.
        val listener =
            object : ExecuteListener {
                override fun executeStart(ctx: ExecuteContext) {
                    firstWaiting.countDown()
                    check(secondCommitted.await(10, TimeUnit.SECONDS))
                }
            }
        val firstDsl = DSL.using(dsl.configuration().deriveAppending(DefaultExecuteListenerProvider(listener)))
        val clock = mock(Clock::class.java)
        `when`(clock.zone).thenReturn(now.offset)
        `when`(clock.instant()).thenAnswer { now.plusSeconds(if (secondCommitted.count == 0L) 3L else 1L).toInstant() }
        val waiting = AccountPersistenceAdapter(firstDsl, clock)
        val other = AccountPersistenceAdapter(dsl, Clock.fixed(now.plusSeconds(2).toInstant(), now.offset))

        Executors.newSingleThreadExecutor().use { pool ->
            val delayed = pool.submit<AccountPhotoCommitResult> { waiting.replaceProfilePhoto(first, "first") }
            try {
                assertThat(firstWaiting.await(10, TimeUnit.SECONDS)).isTrue()
                assertThat(other.replaceProfilePhoto(second, "second")).isEqualTo(AccountPhotoCommitResult.APPLIED)
                assertThat(accountPort.findById(account.id)?.updatedAt).isEqualTo(now.plusSeconds(2))
            } finally {
                secondCommitted.countDown()
            }
            assertThat(delayed.get(10, TimeUnit.SECONDS)).isEqualTo(AccountPhotoCommitResult.APPLIED)
        }

        val latest = requireNotNull(accountPort.findById(account.id))
        assertThat(latest.profileImageUrl).isEqualTo("first")
        assertThat(latest.updatedAt).isEqualTo(now.plusSeconds(3))
    }

    @Test
    @DisplayName("사진 저장을 DB가 거절하면 대기 번호를 다시 사용할 수 있다")
    fun replaceProfilePhoto_invalidKey_rollsBackUploadUse() {
        val now = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")
        val account = accountPort.insert(command(profileImageUrl = "previous", createdAt = now))
        val upload = AccountPhotoUpload(account.id, UUID.randomUUID())
        val photos = AccountPersistenceAdapter(dsl, Clock.fixed(now.toInstant(), now.offset))
        photos.registerProfilePhotoUpload(upload.uploadId, now.plusMinutes(10))
        assertThatThrownBy { photos.replaceProfilePhoto(upload, " ") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(photos.isProfilePhotoUploadPending(upload.uploadId)).isTrue()
        assertThat(accountPort.findById(account.id)?.profileImageUrl).isEqualTo("previous")
    }

    @Test
    @DisplayName("회사 없이 nullable 프로필 Account를 저장하고 조회한다")
    fun insert_nullableProfile_roundTripsWithoutCompany() {
        val createdAt = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")

        val inserted = accountPort.insert(command(createdAt = createdAt))
        val found = accountPort.findById(inserted.id)

        assertThat(inserted.id).isPositive()
        assertThat(found).isEqualTo(inserted)
        assertThat(found?.name).isNull()
        assertThat(found?.mobilePhone).isNull()
        assertThat(found?.profileImageUrl).isNull()
        assertThat(found?.emailVerifiedAt).isNull()
        assertThat(found?.createdAt).isEqualTo(createdAt)
        assertThat(found?.updatedAt).isEqualTo(createdAt)
        assertThat(found?.deletedAt).isNull()
    }

    @Test
    @DisplayName("Account 전체 필드를 저장하고 Email과 PhoneNumber로 복원한다")
    fun insert_allFields_roundTripsValueObjects() {
        val createdAt = OffsetDateTime.parse("2026-08-07T11:00:00+09:00")
        val verifiedAt = OffsetDateTime.parse("2026-08-06T12:00:00+09:00")
        val inserted =
            accountPort.insert(
                command(
                    email = Email.of("  USER@EXAMPLE.COM  "),
                    name = "홍길동",
                    mobilePhone = PhoneNumber.of("010-1234-5678"),
                    profileImageUrl = "https://example.com/profile.png",
                    emailVerifiedAt = verifiedAt,
                    twoFactorEnabled = true,
                    status = AccountStatus.SUSPENDED,
                    createdAt = createdAt,
                ),
            )

        val found = accountPort.findById(inserted.id)
        val state = accountPort.findAuthenticationStateById(inserted.id)

        assertThat(found).isEqualTo(inserted)
        assertThat(found?.email).isEqualTo(Email.of("user@example.com"))
        assertThat(found?.mobilePhone).isEqualTo(PhoneNumber.of("01012345678"))
        assertThat(found?.emailVerifiedAt).isEqualTo(verifiedAt)
        assertThat(found?.twoFactorEnabled).isTrue()
        assertThat(found?.status).isEqualTo(AccountStatus.SUSPENDED)
        assertThat(state?.accountId).isEqualTo(inserted.id)
        assertThat(state?.status).isEqualTo(AccountStatus.SUSPENDED)
    }

    @Test
    @DisplayName("존재하지 않거나 soft-delete된 Account는 일반 조회와 잠금 조회에서 제외한다")
    fun find_missingOrDeleted_returnsNull() {
        val inserted = accountPort.insert(command())
        jdbcTemplate.update("UPDATE accounts SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", inserted.id)

        val locked = TransactionTemplate(transactionManager).execute { accountPort.findByIdForUpdate(inserted.id) }

        assertThat(accountPort.findById(inserted.id)).isNull()
        assertThat(accountPort.findAuthenticationStateById(inserted.id)).isNull()
        assertThat(locked).isNull()
        assertThat(accountPort.findById(Long.MAX_VALUE)).isNull()
    }

    @Test
    @DisplayName("findByIdForUpdate는 TransactionTemplate 안에서 Account를 반환한다")
    fun findByIdForUpdate_insideTransaction_returnsAccount() {
        val inserted = accountPort.insert(command())

        val found = TransactionTemplate(transactionManager).execute { accountPort.findByIdForUpdate(inserted.id) }

        assertThat(found).isEqualTo(inserted)
    }

    @Test
    @DisplayName("같은 이메일 snapshot은 서로 다른 소셜 subject Account에 중복 저장할 수 있다")
    fun insert_duplicateNormalizedEmail_allowsIndependentAccounts() {
        val first = accountPort.insert(command(email = Email.of("USER@example.com")))
        val second = accountPort.insert(command(email = Email.of(" user@EXAMPLE.com ")))

        assertThat(first.id).isNotEqualTo(second.id)
        assertThat(first.email).isEqualTo(second.email)
    }

    @Test
    fun `254 character signup email snapshot round trips through current schema`() {
        val email = Email.of("a".repeat(242) + "@example.com")

        val saved = accountPort.insert(command(email = email))

        assertThat(accountPort.findById(saved.id)?.email).isEqualTo(email)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT character_maximum_length FROM information_schema.columns " +
                    "WHERE table_schema = 'public' AND table_name = 'social_signup_transactions' AND column_name = 'verified_email'",
                Int::class.java,
            ),
        ).isEqualTo(254)
    }

    @Test
    @DisplayName("소셜 Account도 일반 조회와 잠금 조회로 profile을 복원한다")
    fun insert_socialAccount_roundTripsProfile() {
        val inserted =
            accountPort.insert(
                command(
                    name = "소셜 사용자",
                    mobilePhone = PhoneNumber.of("02-123-4567"),
                ),
            )

        val locked = TransactionTemplate(transactionManager).execute { accountPort.findByIdForUpdate(inserted.id) }

        assertThat(locked).isEqualTo(inserted)
        assertThat(locked?.name).isEqualTo("소셜 사용자")
    }

    @Test
    fun `final schema removes customer password flow while preserving operator credential`() {
        fun columnExists(
            table: String,
            column: String,
        ): Boolean =
            jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = ? AND column_name = ?
                )
                """.trimIndent(),
                Boolean::class.java,
                table,
                column,
            ) ?: false

        fun tableExists(table: String): Boolean =
            jdbcTemplate.queryForObject(
                "SELECT to_regclass('public.' || ?) IS NOT NULL",
                Boolean::class.java,
                table,
            ) ?: false

        assertThat(columnExists("accounts", "password_hash")).isFalse()
        assertThat(columnExists("platform_operators", "password_hash")).isTrue()
        assertThat(tableExists("email_verification_challenges")).isFalse()
        assertThat(tableExists("signup_grants")).isFalse()
        assertThat(tableExists("auth_rate_limit_counters")).isFalse()
    }

    @Test
    @DisplayName("Account DB 제약 위반은 DataIntegrityViolation로 유지한다")
    fun insert_nonEmailConstraintViolation_remainsDataIntegrityViolation() {
        assertThatThrownBy { accountPort.insert(command(name = "가".repeat(51))) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("DB는 허용되지 않은 Account 상태를 CHECK 제약으로 거부한다")
    fun insert_invalidRawStatus_throwsDataIntegrityViolation() {
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO accounts (email, status) VALUES (?, ?)",
                "invalid-status@example.com",
                "PENDING",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("현재 상태가 expected와 같으면 상태와 updatedAt을 변경한다")
    fun updateStatus_matchingExpected_updatesOneRow() {
        val inserted = accountPort.insert(command())
        val updatedAt = OffsetDateTime.parse("2026-08-07T13:00:00+09:00")

        val updated =
            accountPort.updateStatus(
                accountId = inserted.id,
                expected = AccountStatus.ACTIVE,
                next = AccountStatus.SUSPENDED,
                updatedAt = updatedAt,
            )

        val found = accountPort.findById(inserted.id)
        assertThat(updated).isTrue()
        assertThat(found?.status).isEqualTo(AccountStatus.SUSPENDED)
        assertThat(found?.updatedAt).isEqualTo(updatedAt)
    }

    @Test
    @DisplayName("현재 상태가 expected와 다르면 변경하지 않고 false를 반환한다")
    fun updateStatus_staleExpected_returnsFalse() {
        val inserted = accountPort.insert(command(status = AccountStatus.SUSPENDED))

        val updated =
            accountPort.updateStatus(
                accountId = inserted.id,
                expected = AccountStatus.ACTIVE,
                next = AccountStatus.WITHDRAWN,
                updatedAt = OffsetDateTime.parse("2026-08-07T13:00:00+09:00"),
            )

        assertThat(updated).isFalse()
        assertThat(accountPort.findById(inserted.id)?.status).isEqualTo(AccountStatus.SUSPENDED)
        assertThat(accountPort.findById(inserted.id)?.updatedAt).isEqualTo(inserted.updatedAt)
    }

    @Test
    @DisplayName("잘못된 ID와 금지된 상태 전이는 SQL 실행 전에 거부한다")
    fun updateStatus_invalidRequest_throwsBeforeUpdate() {
        val inserted = accountPort.insert(command(status = AccountStatus.WITHDRAWN))
        val updatedAt = OffsetDateTime.parse("2026-08-07T13:00:00+09:00")

        assertThatThrownBy {
            accountPort.updateStatus(0L, AccountStatus.ACTIVE, AccountStatus.SUSPENDED, updatedAt)
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThatThrownBy {
            accountPort.updateStatus(inserted.id, AccountStatus.WITHDRAWN, AccountStatus.ACTIVE, updatedAt)
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(AccountErrorCode.INVALID_STATUS_TRANSITION)
        }
        assertThat(accountPort.findById(inserted.id)?.status).isEqualTo(AccountStatus.WITHDRAWN)
    }

    @Test
    @DisplayName("독립 트랜잭션의 동시 ACTIVE 상태 변경은 정확히 하나만 성공한다")
    fun updateStatus_concurrentTransactions_onlyOneSucceeds() {
        val inserted = accountPort.insert(command())
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val nextStatuses = listOf(AccountStatus.SUSPENDED, AccountStatus.WITHDRAWN)
            val futures =
                nextStatuses.mapIndexed { index, next ->
                    executor.submit<Boolean> {
                        TransactionTemplate(transactionManager).execute {
                            ready.countDown()
                            check(start.await(10, TimeUnit.SECONDS))
                            accountPort.updateStatus(
                                accountId = inserted.id,
                                expected = AccountStatus.ACTIVE,
                                next = next,
                                updatedAt = inserted.updatedAt.plusSeconds((index + 1).toLong()),
                            )
                        } ?: false
                    }
                }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }
            val finalStatus = accountPort.findById(inserted.id)?.status

            assertThat(results.count { it }).isEqualTo(1)
            assertThat(results.count { !it }).isEqualTo(1)
            assertThat(finalStatus).isIn(AccountStatus.SUSPENDED, AccountStatus.WITHDRAWN)
            assertThat(results[nextStatuses.indexOf(finalStatus)]).isTrue()
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun command(
        email: Email = Email.of("user@example.com"),
        name: String? = null,
        mobilePhone: PhoneNumber? = null,
        profileImageUrl: String? = null,
        emailVerifiedAt: OffsetDateTime? = null,
        twoFactorEnabled: Boolean = false,
        status: AccountStatus = AccountStatus.ACTIVE,
        createdAt: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00+09:00"),
    ): AccountInsertCommand =
        AccountInsertCommand(
            email = email,
            name = name,
            mobilePhone = mobilePhone,
            profileImageUrl = profileImageUrl,
            emailVerifiedAt = emailVerifiedAt,
            twoFactorEnabled = twoFactorEnabled,
            status = status,
            createdAt = createdAt,
        )
}

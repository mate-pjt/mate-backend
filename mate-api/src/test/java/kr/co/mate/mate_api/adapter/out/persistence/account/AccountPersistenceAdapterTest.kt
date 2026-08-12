package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.exception.AccountEmailConflictException
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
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
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts RESTART IDENTITY CASCADE")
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
                    passwordHash = "  encoded-hash  ",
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
        val credential = accountPort.findAuthenticationCredentialByEmail(Email.of("USER@EXAMPLE.COM"))
        val state = accountPort.findAuthenticationStateById(inserted.id)

        assertThat(found).isEqualTo(inserted)
        assertThat(found?.email).isEqualTo(Email.of("user@example.com"))
        assertThat(found?.passwordHash).isEqualTo("  encoded-hash  ")
        assertThat(found?.mobilePhone).isEqualTo(PhoneNumber.of("01012345678"))
        assertThat(found?.emailVerifiedAt).isEqualTo(verifiedAt)
        assertThat(found?.twoFactorEnabled).isTrue()
        assertThat(found?.status).isEqualTo(AccountStatus.SUSPENDED)
        assertThat(credential?.accountId).isEqualTo(inserted.id)
        assertThat(credential?.passwordHash).isEqualTo("  encoded-hash  ")
        assertThat(credential?.status).isEqualTo(AccountStatus.SUSPENDED)
        assertThat(state?.accountId).isEqualTo(inserted.id)
        assertThat(state?.status).isEqualTo(AccountStatus.SUSPENDED)
        assertThat(accountPort.existsByEmail(Email.of("USER@EXAMPLE.COM"))).isTrue()
    }

    @Test
    @DisplayName("존재하지 않거나 soft-delete된 Account는 일반 조회와 잠금 조회에서 제외한다")
    fun find_missingOrDeleted_returnsNull() {
        val inserted = accountPort.insert(command())
        jdbcTemplate.update("UPDATE accounts SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", inserted.id)

        val locked = TransactionTemplate(transactionManager).execute { accountPort.findByIdForUpdate(inserted.id) }

        assertThat(accountPort.findById(inserted.id)).isNull()
        assertThat(accountPort.existsByEmail(inserted.email)).isFalse()
        assertThat(accountPort.findAuthenticationCredentialByEmail(inserted.email)).isNull()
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
    @DisplayName("정규화된 같은 이메일의 accounts_email_key 위반만 전용 기술 예외로 변환한다")
    fun insert_duplicateNormalizedEmail_translatesExactConstraint() {
        accountPort.insert(command(email = Email.of("USER@example.com")))

        assertThatThrownBy { accountPort.insert(command(email = Email.of(" user@EXAMPLE.com "))) }
            .isInstanceOfSatisfying(AccountEmailConflictException::class.java) { exception ->
                assertThat(exception.email).isEqualTo(Email.of("user@example.com"))
                assertThat(exception.cause).isInstanceOf(DataIntegrityViolationException::class.java)
                assertThat(exception.message).doesNotContain("user@example.com")
            }
    }

    @Test
    @DisplayName("accounts_email_key가 아닌 DB 제약 위반은 이메일 충돌로 오인하지 않는다")
    fun insert_nonEmailConstraintViolation_remainsDataIntegrityViolation() {
        assertThatThrownBy { accountPort.insert(command(name = "가".repeat(21))) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .isNotInstanceOf(AccountEmailConflictException::class.java)
    }

    @Test
    @DisplayName("정규화된 같은 이메일의 동시 가입 저장은 하나만 성공하고 하나만 이메일 충돌이 된다")
    fun insert_concurrentNormalizedEmail_onlyOneSucceeds() {
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val emails = listOf("USER@EXAMPLE.COM", " user@example.com ")
            val futures =
                emails.map { rawEmail ->
                    executor.submit<Any> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        runCatching { accountPort.insert(command(email = Email.of(rawEmail))) }.fold({ it }, { it })
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(results.count { it is kr.co.mate.mate_api.application.port.out.account.result.AccountRecord }).isOne()
            assertThat(results.count { it is AccountEmailConflictException }).isOne()
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    @DisplayName("DB는 허용되지 않은 Account 상태를 CHECK 제약으로 거부한다")
    fun insert_invalidRawStatus_throwsDataIntegrityViolation() {
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, ?, ?)",
                "invalid-status@example.com",
                "encoded-hash",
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
        passwordHash: String = "encoded-hash",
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
            passwordHash = passwordHash,
            name = name,
            mobilePhone = mobilePhone,
            profileImageUrl = profileImageUrl,
            emailVerifiedAt = emailVerifiedAt,
            twoFactorEnabled = twoFactorEnabled,
            status = status,
            createdAt = createdAt,
        )
}

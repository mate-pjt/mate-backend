package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.EmailVerificationPort
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class EmailVerificationFinalizationConcurrencyTest {
    @Autowired
    private lateinit var transactions: EmailVerificationTransactionService

    @Autowired
    private lateinit var secrets: AuthenticationSecretPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var accountPort: AccountPort

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @MockitoSpyBean
    private lateinit var verificationPort: EmailVerificationPort

    @MockitoSpyBean
    private lateinit var signupGrantPort: SignupGrantPort

    @BeforeEach
    fun setUp() {
        reset(verificationPort, signupGrantPort)
        jdbcTemplate.execute(
            "TRUNCATE TABLE signup_grants, email_verification_challenges, auth_rate_limit_counters, accounts RESTART IDENTITY CASCADE",
        )
    }

    @Test
    fun `confirmation rechecks account after concurrent signup consumes the locked grant`() {
        val email = Email.of("signup-confirm-race@example.com")
        val now = OffsetDateTime.now()
        val verifiedId = UUID.randomUUID()
        val activeGrantId = UUID.randomUUID()
        insertVerified(verifiedId, email, now.minusMinutes(4))
        insertActiveGrant(activeGrantId, verifiedId, email, now.minusMinutes(3))
        val confirmingId = UUID.randomUUID()
        val confirmingCode = secrets.generateVerificationCode(confirmingId, email)
        insertSent(confirmingId, email, confirmingCode, now.minusMinutes(1))

        val signupHasGrantLock = CountDownLatch(1)
        val confirmationReachedGrant = CountDownLatch(1)
        val releaseSignup = CountDownLatch(1)
        val grantTarget = AopTestUtils.getUltimateTargetObject<SignupGrantPort>(signupGrantPort)
        doAnswer { invocation ->
            if (Thread.currentThread().name == CONFIRM_ACCOUNT_THREAD) confirmationReachedGrant.countDown()
            invocation.callRealMethod()
        }.`when`(grantTarget).findActiveByEmailForUpdate(email)

        val executor = Executors.newFixedThreadPool(2)
        try {
            val signup =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbcTemplate.queryForObject(
                            "SELECT id FROM signup_grants WHERE id = ? FOR UPDATE",
                            UUID::class.java,
                            activeGrantId,
                        )
                        signupHasGrantLock.countDown()
                        check(releaseSignup.await(5, TimeUnit.SECONDS)) { "가입 transaction이 해제되지 않았습니다." }
                        accountPort.insert(
                            AccountInsertCommand(
                                email,
                                "concurrent-signup-password-hash",
                                null,
                                null,
                                null,
                                now,
                                false,
                                AccountStatus.ACTIVE,
                                now,
                            ),
                        )
                        jdbcTemplate.update(
                            "UPDATE signup_grants SET token_digest = NULL, consumed_at = ?, updated_at = ? WHERE id = ?",
                            now,
                            now,
                            activeGrantId,
                        )
                    }
                }
            assertThat(signupHasGrantLock.await(5, TimeUnit.SECONDS)).isTrue()
            val confirmation =
                executor.submit<ConfirmationOutcome> {
                    Thread.currentThread().name = CONFIRM_ACCOUNT_THREAD
                    transactions.confirm(confirmingId, confirmingCode.value, "127.0.0.82")
                }
            assertThat(confirmationReachedGrant.await(5, TimeUnit.SECONDS)).isTrue()
            releaseSignup.countDown()

            signup.get(10, TimeUnit.SECONDS)
            assertThat(confirmation.get(10, TimeUnit.SECONDS)).isEqualTo(ConfirmationOutcome.EmailRegistered)
        } finally {
            releaseSignup.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }

        assertThat(statusOf(confirmingId)).isEqualTo("SUPERSEDED")
        assertThat(activeGrantChallengeIds()).isEmpty()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM signup_grants WHERE verification_challenge_id = ?",
                Int::class.java,
                confirmingId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts WHERE email = ?",
                Int::class.java,
                email.value,
            ),
        ).isEqualTo(1)
    }

    @AfterEach
    fun tearDown() {
        reset(verificationPort, signupGrantPort)
    }

    @Test
    fun `confirmation and send finalization complete without reversing request and grant locks`() {
        val email = Email.of("confirm-finalize-race@example.com")
        val now = OffsetDateTime.now()
        val verifiedId = UUID.randomUUID()
        val activeGrantId = UUID.randomUUID()
        insertVerified(verifiedId, email, now.minusMinutes(4))
        insertActiveGrant(activeGrantId, verifiedId, email, now.minusMinutes(3))

        val confirmingId = UUID.randomUUID()
        val confirmingCode = secrets.generateVerificationCode(confirmingId, email)
        insertSent(confirmingId, email, confirmingCode, now.minusMinutes(2))
        val pendingId = UUID.randomUUID()
        val pendingCode = secrets.generateVerificationCode(pendingId, email)
        insertPending(pendingId, email, pendingCode, now.minusMinutes(1))
        val pending = PreparedEmailVerification(pendingId, email, pendingCode, activeGrantId)

        val confirmReachedGrant = CountDownLatch(1)
        val openRequestLockStarted = CountDownLatch(1)
        val verificationTarget = AopTestUtils.getUltimateTargetObject<EmailVerificationPort>(verificationPort)
        val grantTarget = AopTestUtils.getUltimateTargetObject<SignupGrantPort>(signupGrantPort)
        doAnswer { invocation ->
            if (Thread.currentThread().name == CONFIRM_THREAD) {
                confirmReachedGrant.countDown()
                check(openRequestLockStarted.await(5, TimeUnit.SECONDS)) {
                    "메일 발송 결과 저장이 열린 인증 요청 잠금을 시작하지 않았습니다."
                }
            }
            invocation.callRealMethod()
        }.`when`(grantTarget).findActiveByEmailForUpdate(email)
        doAnswer { invocation ->
            if (Thread.currentThread().name == FINALIZE_THREAD) {
                openRequestLockStarted.countDown()
            }
            invocation.callRealMethod()
        }.`when`(verificationTarget).findOpenByEmailForUpdate(email)

        val executor = Executors.newFixedThreadPool(2)
        try {
            val confirmation =
                executor.submit<ConfirmationOutcome> {
                    Thread.currentThread().name = CONFIRM_THREAD
                    transactions.confirm(confirmingId, confirmingCode.value, "127.0.0.81")
                }
            assertThat(confirmReachedGrant.await(5, TimeUnit.SECONDS)).isTrue()
            val finalization =
                executor.submit<SendFinalizationOutcome> {
                    Thread.currentThread().name = FINALIZE_THREAD
                    transactions.finalizeSent(pending)
                }

            assertThat(confirmation.get(10, TimeUnit.SECONDS)).isInstanceOf(ConfirmationOutcome.Confirmed::class.java)
            assertThat(finalization.get(10, TimeUnit.SECONDS)).isEqualTo(SendFinalizationOutcome.Superseded)
        } finally {
            openRequestLockStarted.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }

        assertThat(statusOf(confirmingId)).isEqualTo("VERIFIED")
        assertThat(statusOf(pendingId)).isEqualTo("SUPERSEDED")
        assertThat(activeGrantChallengeIds()).containsExactly(confirmingId)
    }

    @Test
    fun `two send finalizations lock requests in the same order and leave only the newest usable`() {
        val email = Email.of("finalize-race@example.com")
        val requestedAt = OffsetDateTime.now().minusMinutes(1)
        val older = insertPendingPrepared(UUID.randomUUID(), email, requestedAt)
        val newer = insertPendingPrepared(UUID.randomUUID(), email, requestedAt.plusSeconds(1))
        val bothReady = CyclicBarrier(2)
        val openLockCalls = CountDownLatch(2)
        val verificationTarget = AopTestUtils.getUltimateTargetObject<EmailVerificationPort>(verificationPort)
        doAnswer { invocation ->
            if (Thread.currentThread().name.startsWith(FINALIZE_RACE_THREAD_PREFIX)) {
                openLockCalls.countDown()
                bothReady.await(5, TimeUnit.SECONDS)
            }
            invocation.callRealMethod()
        }.`when`(verificationTarget).findOpenByEmailForUpdate(email)

        val executor = Executors.newFixedThreadPool(2)
        try {
            val olderResult =
                executor.submit<SendFinalizationOutcome> {
                    Thread.currentThread().name = "${FINALIZE_RACE_THREAD_PREFIX}older"
                    transactions.finalizeSent(older)
                }
            val newerResult =
                executor.submit<SendFinalizationOutcome> {
                    Thread.currentThread().name = "${FINALIZE_RACE_THREAD_PREFIX}newer"
                    transactions.finalizeSent(newer)
                }

            assertThat(listOf(olderResult.get(10, TimeUnit.SECONDS), newerResult.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(SendFinalizationOutcome.Superseded, SendFinalizationOutcome.Sent)
            assertThat(openLockCalls.count).isZero()
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }

        assertThat(statusOf(older.verificationId)).isEqualTo("SUPERSEDED")
        assertThat(statusOf(newer.verificationId)).isEqualTo("SENT")
        assertThat(activeGrantChallengeIds()).isEmpty()
    }

    private fun insertPendingPrepared(
        id: UUID,
        email: Email,
        requestedAt: OffsetDateTime,
    ): PreparedEmailVerification {
        val code = secrets.generateVerificationCode(id, email)
        insertPending(id, email, code, requestedAt)
        return PreparedEmailVerification(id, email, code, null)
    }

    private fun insertPending(
        id: UUID,
        email: Email,
        code: GeneratedVerificationCode,
        requestedAt: OffsetDateTime,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count,
                requested_at, sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, ?, 'PENDING_SEND', 0, ?, NULL, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            email.value,
            code.digest,
            requestedAt,
            requestedAt,
            requestedAt,
        )
    }

    private fun insertSent(
        id: UUID,
        email: Email,
        code: GeneratedVerificationCode,
        requestedAt: OffsetDateTime,
    ) {
        val sentAt = requestedAt.plusSeconds(1)
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count,
                requested_at, sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, ?, 'SENT', 0, ?, ?, ?, NULL, ?, ?)
            """.trimIndent(),
            id,
            email.value,
            code.digest,
            requestedAt,
            sentAt,
            sentAt.plusMinutes(10),
            requestedAt,
            sentAt,
        )
    }

    private fun insertVerified(
        id: UUID,
        email: Email,
        requestedAt: OffsetDateTime,
    ) {
        val sentAt = requestedAt.plusSeconds(1)
        val completedAt = sentAt.plusSeconds(1)
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count,
                requested_at, sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, NULL, 'VERIFIED', 0, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            email.value,
            requestedAt,
            sentAt,
            sentAt.plusMinutes(10),
            completedAt,
            requestedAt,
            completedAt,
        )
    }

    private fun insertActiveGrant(
        id: UUID,
        verificationId: UUID,
        email: Email,
        issuedAt: OffsetDateTime,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO signup_grants (
                id, verification_challenge_id, email, token_digest,
                issued_at, expires_at, consumed_at, invalidated_at, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            verificationId,
            email.value,
            "active-grant-digest-$id",
            issuedAt,
            issuedAt.plusMinutes(30),
            issuedAt,
            issuedAt,
        )
    }

    private fun statusOf(id: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM email_verification_challenges WHERE id = ?",
                String::class.java,
                id,
            ),
        )

    private fun activeGrantChallengeIds(): List<UUID> =
        jdbcTemplate.queryForList(
            "SELECT verification_challenge_id FROM signup_grants WHERE token_digest IS NOT NULL ORDER BY issued_at",
            UUID::class.java,
        )

    private companion object {
        const val CONFIRM_THREAD = "email-confirm-race"
        const val CONFIRM_ACCOUNT_THREAD = "email-confirm-account-race"
        const val FINALIZE_THREAD = "email-finalize-race"
        const val FINALIZE_RACE_THREAD_PREFIX = "email-dual-finalize-race-"
    }
}

package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationRequestCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationUseCase
import kr.co.mate.mate_api.application.port.out.auth.VerificationMailPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class EmailVerificationFlowIntegrationTest {
    @Autowired
    private lateinit var useCase: EmailVerificationUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactions: EmailVerificationTransactionService

    @Autowired
    private lateinit var clock: Clock

    @MockitoBean
    private lateinit var mailPort: VerificationMailPort

    private var sentCode: String? = null

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute(
            "TRUNCATE TABLE account_login_sessions, signup_grants, email_verification_challenges, auth_rate_limit_counters, accounts RESTART IDENTITY CASCADE",
        )
        reset(mailPort)
        sentCode = null
        doAnswer { invocation ->
            sentCode = (invocation.arguments[1] as GeneratedVerificationCode).value
            null
        }.`when`(mailPort).sendVerificationCode(anyEmail(), anyCode())
    }

    @Test
    fun `leading zero code confirms and fifth mismatch commits locked state`() {
        val issued = useCase.request(EmailVerificationRequestCommand(Email.of("flow@example.com"), "127.0.0.1"))
        val code = requireNotNull(sentCode)
        assertThat(code).matches("\\d{4}")
        val confirmed = useCase.confirm(EmailVerificationConfirmCommand(issued.verificationId, code, "127.0.0.1"))
        assertThat(confirmed.signupToken).doesNotContain(code)
        assertThat(confirmed.toString()).doesNotContain(confirmed.signupToken)

        val lockedIssued = useCase.request(EmailVerificationRequestCommand(Email.of("locked@example.com"), "127.0.0.2"))
        repeat(4) {
            assertThatThrownBy {
                useCase.confirm(EmailVerificationConfirmCommand(lockedIssued.verificationId, "9999", "127.0.0.2"))
            }.isInstanceOf(MateException::class.java)
        }
        assertThatThrownBy {
            useCase.confirm(EmailVerificationConfirmCommand(lockedIssued.verificationId, "9999", "127.0.0.2"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.VERIFICATION_LOCKED)
            assertThat(it.retryAfterSeconds).isEqualTo(60)
        }
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM email_verification_challenges WHERE id = ?",
                String::class.java,
                lockedIssued.verificationId,
            ),
        ).isEqualTo("LOCKED")
    }

    @Test
    fun confirm_atExactExpiration_expiresChallengeWithoutIssuingGrant() {
        val issued = useCase.request(EmailVerificationRequestCommand(Email.of("expired@example.com"), "127.0.0.8"))
        val code = requireNotNull(sentCode)
        // SENT lifecycle의 expires_at > sent_at을 유지하는 최소 시각으로 만료시켜 DB와 JVM clock 정밀도 차이를 제거한다.
        jdbcTemplate.update(
            "UPDATE email_verification_challenges SET expires_at = sent_at + INTERVAL '1 microsecond' WHERE id = ?",
            issued.verificationId,
        )

        assertThatThrownBy {
            useCase.confirm(EmailVerificationConfirmCommand(issued.verificationId, code, "127.0.0.8"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.VERIFICATION_EXPIRED)
        }
        assertThat(verificationStateOf(issued.verificationId)["status"]).isEqualTo("EXPIRED")
        assertThat(verificationStateOf(issued.verificationId)["code_digest"]).isNull()
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM signup_grants", Int::class.java)).isZero()
    }

    @Test
    fun confirm_accountRegisteredAfterSend_supersedesChallengeWithoutIssuingGrant() {
        val email = Email.of("registered-during-verification@example.com")
        val issued = useCase.request(EmailVerificationRequestCommand(email, "127.0.0.9"))
        val code = requireNotNull(sentCode)
        jdbcTemplate.update(
            "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'bcrypt-hash', 'ACTIVE')",
            email.value,
        )

        assertThatThrownBy {
            useCase.confirm(EmailVerificationConfirmCommand(issued.verificationId, code, "127.0.0.9"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
        }
        assertThat(verificationStateOf(issued.verificationId)["status"]).isEqualTo("SUPERSEDED")
        assertThat(verificationStateOf(issued.verificationId)["code_digest"]).isNull()
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM signup_grants", Int::class.java)).isZero()
    }

    @Test
    fun `preexisting grant id permits resend but a grant created during SMTP supersedes it`() {
        val email = Email.of("grant-race@example.com")
        val first = useCase.request(EmailVerificationRequestCommand(email, "127.0.0.10"))
        useCase.confirm(EmailVerificationConfirmCommand(first.verificationId, requireNotNull(sentCode), "127.0.0.10"))

        jdbcTemplate.execute("TRUNCATE TABLE auth_rate_limit_counters")
        val second = useCase.request(EmailVerificationRequestCommand(email, "127.0.0.10"))
        val secondCode = requireNotNull(sentCode)

        jdbcTemplate.execute("TRUNCATE TABLE auth_rate_limit_counters")
        doAnswer {
            useCase.confirm(EmailVerificationConfirmCommand(second.verificationId, secondCode, "127.0.0.10"))
            null
        }.`when`(mailPort).sendVerificationCode(anyEmail(), anyCode())

        assertThatThrownBy {
            useCase.request(EmailVerificationRequestCommand(email, "127.0.0.10"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.VERIFICATION_ALREADY_COMPLETED)
        }
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM email_verification_challenges ORDER BY requested_at DESC, id DESC LIMIT 1",
                String::class.java,
            ),
        ).isEqualTo("SUPERSEDED")
    }

    @Test
    fun `SMTP failure consumes five quotas and keeps previous sent challenge`() {
        val email = Email.of("smtp-failure@example.com")
        useCase.request(EmailVerificationRequestCommand(email, "127.0.0.20"))
        jdbcTemplate.execute("TRUNCATE TABLE auth_rate_limit_counters")
        doAnswer { throw RuntimeException("smtp unavailable") }
            .`when`(mailPort)
            .sendVerificationCode(anyEmail(), anyCode())

        assertThatThrownBy {
            useCase.request(EmailVerificationRequestCommand(email, "127.0.0.20"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.EMAIL_DELIVERY_FAILED)
            assertThat(it.message).doesNotContain(email.value)
        }
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_rate_limit_counters", Int::class.java)).isEqualTo(5)
        assertThat(jdbcTemplate.queryForObject("SELECT SUM(attempt_count) FROM auth_rate_limit_counters", Int::class.java)).isEqualTo(5)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT status FROM email_verification_challenges ORDER BY requested_at",
                String::class.java,
            ),
        ).containsExactly("SENT", "SEND_FAILED")
    }

    @Test
    fun `one blocked send counter leaves all five attempt counts unchanged`() {
        val email = Email.of("atomic-limit@example.com")
        useCase.request(EmailVerificationRequestCommand(email, "127.0.0.30"))
        jdbcTemplate.update("UPDATE auth_rate_limit_counters SET next_allowed_at = NULL")
        jdbcTemplate.update("UPDATE auth_rate_limit_counters SET attempt_count = 5 WHERE scope = 'EMAIL_SEND_HOURLY'")
        val before = counterAttempts()

        assertThatThrownBy {
            useCase.request(EmailVerificationRequestCommand(email, "127.0.0.30"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED)
        }
        assertThat(counterAttempts()).isEqualTo(before)
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_verification_challenges", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `missing verification increments IP failure and limit blocks without another increment`() {
        val missingId = UUID.randomUUID()
        assertThatThrownBy {
            useCase.confirm(EmailVerificationConfirmCommand(missingId, "0123", "127.0.0.40"))
        }.isInstanceOf(MateException::class.java)
        assertThat(counterAttempts()).isEqualTo(1)
        jdbcTemplate.update("UPDATE auth_rate_limit_counters SET attempt_count = 50")

        assertThatThrownBy {
            useCase.confirm(EmailVerificationConfirmCommand(missingId, "0123", "127.0.0.40"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED)
        }
        assertThat(counterAttempts()).isEqualTo(50)
    }

    @Test
    fun `new grant insert failure rolls back challenge verification and old grant invalidation`() {
        val email = Email.of("grant-rollback@example.com")
        val first = useCase.request(EmailVerificationRequestCommand(email, "127.0.0.50"))
        useCase.confirm(EmailVerificationConfirmCommand(first.verificationId, requireNotNull(sentCode), "127.0.0.50"))
        jdbcTemplate.execute("TRUNCATE TABLE auth_rate_limit_counters")
        val second = useCase.request(EmailVerificationRequestCommand(email, "127.0.0.50"))
        val secondCode = requireNotNull(sentCode)
        jdbcTemplate.update(
            """
            INSERT INTO signup_grants (
                id, verification_challenge_id, email, token_digest, issued_at, expires_at,
                consumed_at, invalidated_at, created_at, updated_at
            ) VALUES (?, ?, ?, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '10 minutes',
                NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """.trimIndent(),
            UUID.randomUUID(),
            second.verificationId,
            email.value,
        )

        assertThatThrownBy {
            useCase.confirm(EmailVerificationConfirmCommand(second.verificationId, secondCode, "127.0.0.50"))
        }.isInstanceOf(RuntimeException::class.java)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM email_verification_challenges WHERE id = ?",
                String::class.java,
                second.verificationId,
            ),
        ).isEqualTo("SENT")
        assertThat(
            jdbcTemplate.queryForObject("SELECT COUNT(*) FROM signup_grants WHERE token_digest IS NOT NULL", Int::class.java),
        ).isEqualTo(1)
    }

    @Test
    fun `successful resend supersedes a stale pending request`() {
        val email = Email.of("stale-pending@example.com")
        val stale =
            insertPendingVerification(
                UUID.randomUUID(),
                email,
                OffsetDateTime.now(clock).minusMinutes(1),
            )
        val current = useCase.request(EmailVerificationRequestCommand(email, "127.0.0.60"))
        val currentState = verificationStateOf(current.verificationId)

        assertThat(statusOf(stale.verificationId)).isEqualTo("SUPERSEDED")
        assertThat(currentState["status"]).isEqualTo("SENT")
        assertThat(currentState["code_digest"]).isNotNull()
    }

    @Test
    fun `late older SMTP success supersedes only itself and leaves the newer request pending`() {
        val email = Email.of("late-older@example.com")
        val requestedAt = OffsetDateTime.now().minusMinutes(1)
        val older = insertPendingVerification(UUID.randomUUID(), email, requestedAt)
        val newer = insertPendingVerification(UUID.randomUUID(), email, requestedAt.plusSeconds(1))

        assertThat(transactions.finalizeSent(older)).isEqualTo(SendFinalizationOutcome.Superseded)
        assertThat(statusOf(older.verificationId)).isEqualTo("SUPERSEDED")
        assertThat(statusOf(newer.verificationId)).isEqualTo("PENDING_SEND")

        assertThat(transactions.finalizeSent(newer)).isEqualTo(SendFinalizationOutcome.Sent)
        assertThat(statusOf(newer.verificationId)).isEqualTo("SENT")
    }

    @Test
    fun `late older SMTP result cannot change a newer request that already succeeded`() {
        val email = Email.of("newer-first@example.com")
        val requestedAt = OffsetDateTime.now().minusMinutes(1)
        val older = insertPendingVerification(UUID.randomUUID(), email, requestedAt)
        val newer = insertPendingVerification(UUID.randomUUID(), email, requestedAt.plusSeconds(1))

        assertThat(transactions.finalizeSent(newer)).isEqualTo(SendFinalizationOutcome.Sent)
        assertThat(transactions.finalizeSent(older)).isEqualTo(SendFinalizationOutcome.Superseded)

        assertThat(statusOf(older.verificationId)).isEqualTo("SUPERSEDED")
        assertThat(statusOf(newer.verificationId)).isEqualTo("SENT")
    }

    @Test
    fun `repeated SMTP success leaves an already sent request unchanged`() {
        val email = Email.of("repeated-success@example.com")
        val prepared = insertPendingVerification(UUID.randomUUID(), email, OffsetDateTime.now().minusMinutes(1))
        assertThat(transactions.finalizeSent(prepared)).isEqualTo(SendFinalizationOutcome.Sent)
        val before = verificationStateOf(prepared.verificationId)

        assertThat(transactions.finalizeSent(prepared)).isEqualTo(SendFinalizationOutcome.Sent)

        assertThat(verificationStateOf(prepared.verificationId)).isEqualTo(before)
        assertThat(before["status"]).isEqualTo("SENT")
    }

    @Test
    fun `repeated success for an older sent request does not discard it when a newer send fails`() {
        val email = Email.of("older-sent-newer-failed@example.com")
        val requestedAt = OffsetDateTime.now().minusMinutes(1)
        val older = insertPendingVerification(UUID.randomUUID(), email, requestedAt)
        assertThat(transactions.finalizeSent(older)).isEqualTo(SendFinalizationOutcome.Sent)
        val olderSentState = verificationStateOf(older.verificationId)
        val newer = insertPendingVerification(UUID.randomUUID(), email, requestedAt.plusSeconds(1))

        assertThat(transactions.finalizeSent(older)).isEqualTo(SendFinalizationOutcome.Sent)
        assertThat(statusOf(older.verificationId)).isEqualTo("SENT")
        assertThat(statusOf(newer.verificationId)).isEqualTo("PENDING_SEND")

        assertThat(transactions.finalizeFailed(newer)).isEqualTo(SendFinalizationOutcome.SendFailed)
        assertThat(verificationStateOf(older.verificationId)).isEqualTo(olderSentState)
        assertThat(statusOf(newer.verificationId)).isEqualTo("SEND_FAILED")
    }

    @Test
    fun `request id breaks ties when two pending requests have the same requested time`() {
        val email = Email.of("same-time@example.com")
        val requestedAt = OffsetDateTime.now().minusMinutes(1)
        val lowerId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val higherId = UUID.fromString("80000000-0000-0000-0000-000000000002")
        val older = insertPendingVerification(lowerId, email, requestedAt)
        val newer = insertPendingVerification(higherId, email, requestedAt)

        assertThat(transactions.finalizeSent(older)).isEqualTo(SendFinalizationOutcome.Superseded)
        assertThat(statusOf(older.verificationId)).isEqualTo("SUPERSEDED")
        assertThat(statusOf(newer.verificationId)).isEqualTo("PENDING_SEND")

        assertThat(transactions.finalizeSent(newer)).isEqualTo(SendFinalizationOutcome.Sent)
        assertThat(statusOf(newer.verificationId)).isEqualTo("SENT")
    }

    @Test
    fun `late SMTP failure never revives or rewrites a terminal challenge`() {
        doAnswer {
            jdbcTemplate.update(
                """
                UPDATE email_verification_challenges
                SET status = 'SUPERSEDED', code_digest = NULL,
                    completed_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                WHERE status = 'PENDING_SEND'
                """.trimIndent(),
            )
            throw RuntimeException("late smtp failure")
        }.`when`(mailPort).sendVerificationCode(anyEmail(), anyCode())

        assertThatThrownBy {
            useCase.request(EmailVerificationRequestCommand(Email.of("terminal@example.com"), "127.0.0.70"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.VERIFICATION_ALREADY_COMPLETED)
        }
        assertThat(
            jdbcTemplate.queryForObject("SELECT status FROM email_verification_challenges", String::class.java),
        ).isEqualTo("SUPERSEDED")
    }

    private fun counterAttempts(): Int =
        jdbcTemplate.queryForObject("SELECT COALESCE(SUM(attempt_count), 0) FROM auth_rate_limit_counters", Int::class.java) ?: 0

    private fun insertPendingVerification(
        id: UUID,
        email: Email,
        requestedAt: OffsetDateTime,
    ): PreparedEmailVerification {
        val digest = "verification-digest-$id"
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count,
                requested_at, sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, ?, 'PENDING_SEND', 0, ?, NULL, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            email.value,
            digest,
            requestedAt,
            requestedAt,
            requestedAt,
        )
        return PreparedEmailVerification(id, email, GeneratedVerificationCode("0123", digest), null)
    }

    private fun statusOf(verificationId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM email_verification_challenges WHERE id = ?",
                String::class.java,
                verificationId,
            ),
        )

    private fun verificationStateOf(verificationId: UUID): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT status, code_digest, sent_at, expires_at, completed_at, updated_at
            FROM email_verification_challenges
            WHERE id = ?
            """.trimIndent(),
            verificationId,
        )

    private fun anyEmail(): Email {
        org.mockito.ArgumentMatchers.any<Email>()
        return Email.of("matcher@example.com")
    }

    private fun anyCode(): GeneratedVerificationCode {
        org.mockito.ArgumentMatchers.any<GeneratedVerificationCode>()
        return GeneratedVerificationCode("0000", "matcher-digest")
    }
}

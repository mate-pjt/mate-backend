package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthCleanupBatchResult
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.application.service.auth.AuthCleanupTransactionService
import kr.co.mate.mate_api.application.service.auth.EmailVerificationTransactionService
import kr.co.mate.mate_api.application.service.auth.PreparedEmailVerification
import kr.co.mate.mate_api.application.service.auth.SendFinalizationOutcome
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class AuthCleanupPersistenceAdapterTest {
    @Autowired
    private lateinit var cleanupTransactions: AuthCleanupTransactionService

    @Autowired
    private lateinit var verificationTransactions: EmailVerificationTransactionService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `one batch performs all retention transitions while preserving FK referenced rows`() {
        val stalePending = insertPending(NOW.minusMinutes(15))
        val expiredSent = insertSent(NOW.minusHours(1), NOW)
        val deletableChallenge = insertVerified(NOW.minusDays(9))
        insertConsumedGrant(deletableChallenge, NOW.minusDays(8))
        val referencedChallenge = insertVerified(NOW.minusDays(9))
        insertActiveGrant(referencedChallenge, NOW.minusDays(6), NOW.plusDays(1))
        insertExpiredCounter(NOW.minusHours(48))

        val accountId = insertAccount()
        val expiredSession = insertActiveSession(accountId, NOW.minusDays(8), NOW)
        val deletableSession = insertRevokedSession(accountId, NOW.minusDays(400), NOW.minusDays(365), null)
        val referencedSession = insertRevokedSession(accountId, NOW.minusDays(400), NOW.minusDays(365), null)
        insertRevokedSession(accountId, NOW.minusDays(2), NOW.minusDays(1), referencedSession)

        val result = cleanupTransactions.cleanupBatch(command(batchSize = 10))

        assertThat(result.stalePendingFailed).isEqualTo(1)
        assertThat(result.expiredChallenges).isEqualTo(1)
        assertThat(result.expiredSessionsRevoked).isEqualTo(1)
        assertThat(result.grantsDeleted).isEqualTo(1)
        assertThat(result.challengesDeleted).isEqualTo(1)
        assertThat(result.countersDeleted).isEqualTo(1)
        assertThat(result.sessionsDeleted).isEqualTo(1)
        assertThat(challengeStatus(stalePending)).isEqualTo("SEND_FAILED")
        assertThat(challengeStatus(expiredSent)).isEqualTo("EXPIRED")
        assertThat(challengeStatus(referencedChallenge)).isEqualTo("VERIFIED")
        assertThat(sessionReason(expiredSession)).isEqualTo("REFRESH_TOKEN_EXPIRED")
        assertThat(exists("account_login_sessions", deletableSession)).isFalse()
        assertThat(exists("account_login_sessions", referencedSession)).isTrue()
    }

    @Test
    fun `each of the seven tasks stops at batch size and reports possible backlog`() {
        val pendingIds = List(3) { insertPending(NOW.minusHours(2).plusSeconds(it.toLong())) }
        val expiredSentIds =
            List(3) {
                insertSent(NOW.minusHours(2).plusSeconds(it.toLong()), NOW.minusHours(1).plusSeconds(it.toLong()))
            }
        val expiredSessionIds =
            List(3) {
                insertActiveSession(
                    insertAccount(),
                    NOW.minusDays(8).plusSeconds(it.toLong()),
                    NOW.minusHours(1).plusSeconds(it.toLong()),
                )
            }
        val retainedChallengeIds = mutableListOf<UUID>()
        val grantIds =
            List(3) {
                val challengeId = insertVerified(NOW.minusDays(9).plusSeconds(it.toLong()))
                retainedChallengeIds += challengeId
                insertConsumedGrant(challengeId, NOW.minusDays(8).plusSeconds(it.toLong()))
            }
        val counterDigests = List(3) { insertExpiredCounter(NOW.minusDays(3).plusSeconds(it.toLong())) }
        val revokedSessionIds =
            List(3) {
                insertRevokedSession(
                    insertAccount(),
                    NOW.minusDays(400).plusSeconds(it.toLong()),
                    NOW.minusDays(366).plusSeconds(it.toLong()),
                    null,
                )
            }

        val result = cleanupTransactions.cleanupBatch(command(batchSize = 2))

        assertThat(result.stalePendingFailed).isEqualTo(2)
        assertThat(result.expiredChallenges).isEqualTo(2)
        assertThat(result.expiredSessionsRevoked).isEqualTo(2)
        assertThat(result.grantsDeleted).isEqualTo(2)
        assertThat(result.challengesDeleted).isEqualTo(2)
        assertThat(result.countersDeleted).isEqualTo(2)
        assertThat(result.sessionsDeleted).isEqualTo(2)
        assertThat(result.mayHaveBacklog(2)).isTrue()
        assertThat(challengeStatus(pendingIds.last())).isEqualTo("PENDING_SEND")
        assertThat(challengeStatus(expiredSentIds.last())).isEqualTo("SENT")
        assertThat(sessionReasonOrNull(expiredSessionIds.last())).isNull()
        assertThat(exists("signup_grants", grantIds.last())).isTrue()
        assertThat(exists("email_verification_challenges", retainedChallengeIds.last())).isTrue()
        assertThat(counterExists(counterDigests.last())).isTrue()
        assertThat(exists("account_login_sessions", revokedSessionIds.last())).isTrue()
    }

    @Test
    fun `challenge remains during the ten minute interval in which its grant has not reached retention`() {
        val challengeId = insertVerified(NOW.minusDays(7).minusMinutes(7))
        val grantId = insertActiveGrant(challengeId, NOW.minusDays(7).minusMinutes(5), NOW.minusDays(7).plusMinutes(5))

        val result = cleanupTransactions.cleanupBatch(command(batchSize = 10))

        assertThat(result.grantsDeleted).isZero()
        assertThat(result.challengesDeleted).isZero()
        assertThat(exists("signup_grants", grantId)).isTrue()
        assertThat(exists("email_verification_challenges", challengeId)).isTrue()
    }

    @Test
    fun `cleanup terminal SEND_FAILED rejects late SMTP success and failure without rewriting timestamps`() {
        val verificationId = insertPending(NOW.minusHours(1))
        cleanupTransactions.cleanupBatch(command(batchSize = 10))
        val completedAt = completedAt(verificationId)
        val prepared =
            PreparedEmailVerification(
                verificationId,
                Email.of(emailOf(verificationId)),
                GeneratedVerificationCode("0123", "digest"),
                null,
            )

        assertThat(verificationTransactions.finalizeSent(prepared)).isEqualTo(SendFinalizationOutcome.SendFailed)
        assertThat(verificationTransactions.finalizeFailed(prepared)).isEqualTo(SendFinalizationOutcome.SendFailed)
        assertThat(challengeStatus(verificationId)).isEqualTo("SEND_FAILED")
        assertThat(completedAt(verificationId)).isEqualTo(completedAt)
    }

    @Test
    fun `rows immediately after every cleanup cutoff remain unchanged`() {
        val afterCutoff = 1_000L
        val pending = insertPending(NOW.minusMinutes(15).plusNanos(afterCutoff))
        val sent = insertSent(NOW.minusHours(1), NOW.plusNanos(afterCutoff))
        val terminalChallenge = insertVerified(NOW.minusDays(7).minusMinutes(2).plusNanos(afterCutoff))
        val grantChallenge = insertVerified(NOW.minusDays(8))
        val grant = insertConsumedGrant(grantChallenge, NOW.minusDays(7).minusMinutes(1).plusNanos(afterCutoff))
        val counter = insertExpiredCounter(NOW.minusHours(48).plusNanos(afterCutoff))
        val accountId = insertAccount()
        val activeSession = insertActiveSession(accountId, NOW.minusDays(6), NOW.plusNanos(afterCutoff))
        val revokedSession =
            insertRevokedSession(
                accountId,
                NOW.minusDays(400),
                NOW.minusDays(365).plusNanos(afterCutoff),
                null,
            )

        val result = cleanupTransactions.cleanupBatch(command(batchSize = 10))

        assertThat(result).isEqualTo(AuthCleanupBatchResult.ZERO)
        assertThat(challengeStatus(pending)).isEqualTo("PENDING_SEND")
        assertThat(challengeStatus(sent)).isEqualTo("SENT")
        assertThat(exists("email_verification_challenges", terminalChallenge)).isTrue()
        assertThat(exists("signup_grants", grant)).isTrue()
        assertThat(counterExists(counter)).isTrue()
        assertThat(sessionReasonOrNull(activeSession)).isNull()
        assertThat(exists("account_login_sessions", revokedSession)).isTrue()
    }

    private fun command(batchSize: Int) =
        AuthCleanupBatchCommand(
            now = NOW,
            pendingSendCutoff = NOW.minusMinutes(15),
            challengeRetentionCutoff = NOW.minusDays(7),
            counterRetentionCutoff = NOW.minusHours(48),
            sessionRetentionCutoff = NOW.minusDays(365),
            batchSize = batchSize,
        )

    private fun insertPending(requestedAt: OffsetDateTime): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count, requested_at,
                sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, 'digest', 'PENDING_SEND', 0, ?, NULL, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            "cleanup-$id@example.com",
            requestedAt,
            requestedAt,
            requestedAt,
        )
        return id
    }

    private fun insertSent(
        requestedAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ): UUID {
        val id = UUID.randomUUID()
        val sentAt = requestedAt.plusMinutes(1)
        jdbc.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count, requested_at,
                sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, 'digest', 'SENT', 0, ?, ?, ?, NULL, ?, ?)
            """.trimIndent(),
            id,
            "cleanup-$id@example.com",
            requestedAt,
            sentAt,
            expiresAt,
            requestedAt,
            sentAt,
        )
        return id
    }

    private fun insertVerified(requestedAt: OffsetDateTime): UUID {
        val id = UUID.randomUUID()
        val sentAt = requestedAt.plusMinutes(1)
        jdbc.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count, requested_at,
                sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, NULL, 'VERIFIED', 0, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            "cleanup-$id@example.com",
            requestedAt,
            sentAt,
            sentAt.plusMinutes(10),
            sentAt.plusMinutes(1),
            requestedAt,
            sentAt.plusMinutes(1),
        )
        return id
    }

    private fun insertConsumedGrant(
        challengeId: UUID,
        issuedAt: OffsetDateTime,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO signup_grants (
                id, verification_challenge_id, email, token_digest, issued_at, expires_at,
                consumed_at, invalidated_at, created_at, updated_at
            ) VALUES (?, ?, ?, NULL, ?, ?, ?, NULL, ?, ?)
            """.trimIndent(),
            id,
            challengeId,
            emailOf(challengeId),
            issuedAt,
            issuedAt.plusMinutes(10),
            issuedAt.plusMinutes(1),
            issuedAt,
            issuedAt.plusMinutes(1),
        )
        return id
    }

    private fun insertActiveGrant(
        challengeId: UUID,
        issuedAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO signup_grants (
                id, verification_challenge_id, email, token_digest, issued_at, expires_at,
                consumed_at, invalidated_at, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            challengeId,
            emailOf(challengeId),
            "grant-$challengeId",
            issuedAt,
            expiresAt,
            issuedAt,
            issuedAt,
        )
        return id
    }

    private fun insertExpiredCounter(expiresAt: OffsetDateTime): String {
        val digest = "counter-${UUID.randomUUID()}"
        jdbc.update(
            """
            INSERT INTO auth_rate_limit_counters (
                scope, subject_digest, window_started_at, expires_at, attempt_count, next_allowed_at, updated_at
            ) VALUES ('IP_SEND_HOURLY', ?, ?, ?, 1, NULL, ?)
            """.trimIndent(),
            digest,
            expiresAt.minusHours(1),
            expiresAt,
            expiresAt,
        )
        return digest
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'hash', 'ACTIVE') RETURNING id",
                Long::class.java,
                "cleanup-account-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertActiveSession(
        accountId: Long,
        createdAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO account_login_sessions (
                id, account_id, client_type, refresh_token_digest, refresh_expires_at,
                last_refreshed_at, revoked_at, revoke_reason, replaced_by_session_id, created_at, updated_at
            ) VALUES (?, ?, 'WEB', ?, ?, ?, NULL, NULL, NULL, ?, ?)
            """.trimIndent(),
            id,
            accountId,
            "session-$id",
            expiresAt,
            createdAt,
            createdAt,
            createdAt,
        )
        return id
    }

    private fun insertRevokedSession(
        accountId: Long,
        createdAt: OffsetDateTime,
        revokedAt: OffsetDateTime,
        replacementId: UUID?,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO account_login_sessions (
                id, account_id, client_type, refresh_token_digest, refresh_expires_at,
                last_refreshed_at, revoked_at, revoke_reason, replaced_by_session_id, created_at, updated_at
            ) VALUES (?, ?, 'WEB', NULL, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            accountId,
            createdAt.plusDays(7),
            createdAt,
            revokedAt,
            if (replacementId == null) "USER_LOGOUT" else "REPLACED_BY_NEW_LOGIN",
            replacementId,
            createdAt,
            revokedAt,
        )
        return id
    }

    private fun challengeStatus(id: UUID): String =
        requireNotNull(jdbc.queryForObject("SELECT status FROM email_verification_challenges WHERE id = ?", String::class.java, id))

    private fun sessionReason(id: UUID): String =
        requireNotNull(jdbc.queryForObject("SELECT revoke_reason FROM account_login_sessions WHERE id = ?", String::class.java, id))

    private fun sessionReasonOrNull(id: UUID): String? =
        jdbc.queryForObject("SELECT revoke_reason FROM account_login_sessions WHERE id = ?", String::class.java, id)

    private fun counterExists(subjectDigest: String): Boolean =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM auth_rate_limit_counters WHERE subject_digest = ?)",
            Boolean::class.java,
            subjectDigest,
        ) == true

    private fun completedAt(id: UUID): OffsetDateTime =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT completed_at FROM email_verification_challenges WHERE id = ?",
                OffsetDateTime::class.java,
                id,
            ),
        )

    private fun emailOf(id: UUID): String = "cleanup-$id@example.com"

    private fun exists(
        table: String,
        id: UUID,
    ): Boolean = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM $table WHERE id = ?)", Boolean::class.java, id) == true

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-10T12:00:00Z")
    }
}

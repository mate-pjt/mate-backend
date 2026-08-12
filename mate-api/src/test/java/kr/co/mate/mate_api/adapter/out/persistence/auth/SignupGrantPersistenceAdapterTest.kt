package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.domain.auth.entity.SignupGrant
import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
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
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class SignupGrantPersistenceAdapterTest {
    @Autowired
    private lateinit var port: SignupGrantPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE signup_grants, email_verification_challenges CASCADE")
    }

    @Test
    fun `grant saves queries and locks by id token and active email`() {
        val challengeId = insertVerifiedChallenge("user@example.com")
        val command = activeCommand(challengeId, "user@example.com", "token-digest")
        val inserted = port.insert(command)

        assertThat(port.findById(command.id)).isEqualTo(inserted)
        TransactionTemplate(transactionManager).executeWithoutResult {
            assertThat(port.findByIdForUpdate(command.id)).isEqualTo(inserted)
            assertThat(port.findByTokenDigestForUpdate("token-digest")).isEqualTo(inserted)
            assertThat(port.findActiveByEmailForUpdate(Email.of("USER@EXAMPLE.COM"))).isEqualTo(inserted)
        }
    }

    @Test
    fun `verification success transaction invalidates old grant before inserting new grant`() {
        val first = port.insert(activeCommand(insertVerifiedChallenge("user@example.com"), "user@example.com", "first"))
        val secondChallengeId = insertVerifiedChallenge("user@example.com")
        val secondId = UUID.randomUUID()

        TransactionTemplate(transactionManager).executeWithoutResult {
            val active = requireNotNull(port.findActiveByEmailForUpdate(Email.of("user@example.com")))
            val grant = active.toDomain()
            grant.invalidate(NOW.plusMinutes(1))
            check(
                port.update(
                    SignupGrantUpdateCommand(
                        id = active.id,
                        tokenDigest = grant.tokenDigest,
                        consumedAt = grant.consumedAt,
                        invalidatedAt = grant.invalidatedAt,
                        updatedAt = NOW.plusMinutes(1),
                    ),
                ),
            )
            port.insert(activeCommand(secondChallengeId, "user@example.com", "second", secondId))
        }

        assertThat(port.findById(first.id)?.status).isEqualTo(SignupGrantStatus.INVALIDATED)
        assertThat(port.findById(first.id)?.consumedAt).isNull()
        assertThat(port.findById(secondId)?.status).isEqualTo(SignupGrantStatus.ACTIVE)
    }

    @Test
    fun `active grant unique differs from consumed lifecycle`() {
        val first = port.insert(activeCommand(insertVerifiedChallenge("user@example.com"), "user@example.com", "first"))
        val secondCommand = activeCommand(insertVerifiedChallenge("user@example.com"), "user@example.com", "second")

        assertThatThrownBy { port.insert(secondCommand) }.isInstanceOf(DataIntegrityViolationException::class.java)

        val grant = first.toDomain()
        grant.consume(NOW.plusMinutes(1))
        assertThat(
            port.update(
                SignupGrantUpdateCommand(
                    id = first.id,
                    tokenDigest = grant.tokenDigest,
                    consumedAt = grant.consumedAt,
                    invalidatedAt = grant.invalidatedAt,
                    updatedAt = NOW.plusMinutes(1),
                ),
            ),
        ).isTrue()
        assertThat(port.insert(secondCommand).status).isEqualTo(SignupGrantStatus.ACTIVE)
        assertThat(port.findById(first.id)?.status).isEqualTo(SignupGrantStatus.CONSUMED)
    }

    private fun kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord.toDomain() =
        SignupGrant(
            verificationChallengeId = verificationChallengeId,
            email = email,
            tokenDigest = tokenDigest,
            issuedAt = issuedAt,
            expiresAt = expiresAt,
            consumedAt = consumedAt,
            invalidatedAt = invalidatedAt,
        )

    private fun activeCommand(
        challengeId: UUID,
        email: String,
        digest: String,
        id: UUID = UUID.randomUUID(),
    ) = SignupGrantInsertCommand(
        id = id,
        verificationChallengeId = challengeId,
        email = Email.of(email),
        tokenDigest = digest,
        issuedAt = NOW,
        expiresAt = NOW.plusMinutes(10),
        consumedAt = null,
        invalidatedAt = null,
        createdAt = NOW,
    )

    private fun insertVerifiedChallenge(email: String): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges
                (id, email, code_digest, status, failed_attempt_count, requested_at,
                 sent_at, expires_at, completed_at, created_at, updated_at)
            VALUES (?, ?, NULL, 'VERIFIED', 0, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            Email.of(email).value,
            NOW.minusMinutes(1),
            NOW.minusSeconds(30),
            NOW.plusMinutes(3),
            NOW,
            NOW.minusMinutes(1),
            NOW,
        )
        return id
    }

    companion object {
        private val NOW = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}

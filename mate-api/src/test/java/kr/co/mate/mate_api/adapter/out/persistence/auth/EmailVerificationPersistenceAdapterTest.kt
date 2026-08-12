package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.EmailVerificationPort
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeUpdateCommand
import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class EmailVerificationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: EmailVerificationPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE email_verification_challenges CASCADE")
    }

    @Test
    fun `challenge saves queries locks and updates lifecycle`() {
        val id = UUID.randomUUID()
        val inserted = port.insert(pendingCommand(id))
        val locked = TransactionTemplate(transactionManager).execute { port.findByIdForUpdate(id) }

        assertThat(port.findById(id)).isEqualTo(inserted)
        assertThat(locked).isEqualTo(inserted)
        assertThat(
            TransactionTemplate(transactionManager).execute {
                port.findLatestSentByEmailForUpdate(Email.of("user@example.com"))
            },
        ).isNull()

        val sentAt = NOW.plusSeconds(1)
        assertThat(
            port.update(
                EmailVerificationChallengeUpdateCommand(
                    id = id,
                    codeDigest = "code-digest",
                    status = EmailVerificationChallengeStatus.SENT,
                    failedAttemptCount = 0,
                    sentAt = sentAt,
                    expiresAt = sentAt.plusMinutes(3),
                    completedAt = null,
                    updatedAt = sentAt,
                ),
            ),
        ).isTrue()
        assertThat(
            TransactionTemplate(transactionManager)
                .execute {
                    port.findLatestSentByEmailForUpdate(Email.of("USER@EXAMPLE.COM"))
                }?.id,
        ).isEqualTo(id)
    }

    private fun pendingCommand(id: UUID) =
        EmailVerificationChallengeInsertCommand(
            id = id,
            email = Email.of("USER@EXAMPLE.COM"),
            codeDigest = "code-digest",
            status = EmailVerificationChallengeStatus.PENDING_SEND,
            failedAttemptCount = 0,
            requestedAt = NOW,
            sentAt = null,
            expiresAt = null,
            completedAt = null,
            createdAt = NOW,
        )

    companion object {
        private val NOW = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}

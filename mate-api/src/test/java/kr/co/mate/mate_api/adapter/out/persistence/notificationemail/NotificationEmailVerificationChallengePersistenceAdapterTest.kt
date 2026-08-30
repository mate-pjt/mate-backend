package kr.co.mate.mate_api.adapter.out.persistence.notificationemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengePort
import kr.co.mate.mate_api.application.port.out.notificationemail.ReplaceNotificationEmailVerificationChallengeCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NotificationEmailVerificationChallengePersistenceAdapterTest {
    @Autowired
    private lateinit var port: NotificationEmailVerificationChallengePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
    }

    @AfterEach
    fun tearDown() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
    }

    @Test
    fun `replace는 계정의 이전 challenge를 새 ID로 교체하고 CAS 실패 횟수와 ID fence 삭제를 지킨다`() {
        val accountId = insertAccount()
        port.replace(command(FIRST_ID, accountId, REQUESTED_AT))

        val replaced = port.replace(command(SECOND_ID, accountId, REQUESTED_AT.plusMinutes(1)))

        assertThat(replaced.id).isEqualTo(SECOND_ID)
        assertThat(port.findByIdForUpdate(FIRST_ID)).isNull()
        assertThat(port.updateFailedAttemptCount(SECOND_ID, 1, 2, REQUESTED_AT.plusMinutes(1))).isFalse()
        assertThat(port.updateFailedAttemptCount(SECOND_ID, 0, 1, REQUESTED_AT.plusMinutes(1))).isTrue()
        assertThat(port.deleteById(FIRST_ID, accountId)).isFalse()
        assertThat(port.deleteById(SECOND_ID, accountId)).isTrue()
    }

    private fun command(
        id: UUID,
        accountId: Long,
        requestedAt: OffsetDateTime,
    ) = ReplaceNotificationEmailVerificationChallengeCommand(
        id = id,
        accountId = accountId,
        targetEmail = TARGET_EMAIL,
        codeDigest = DIGEST,
        requestedAt = requestedAt,
        expiresAt = requestedAt.plusMinutes(3),
    )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES ('signup@example.com', 'ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private companion object {
        val FIRST_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000172")
        val SECOND_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000173")
        val TARGET_EMAIL: Email = Email.of("alternate@example.com")
        const val DIGEST = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val REQUESTED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:00:00+09:00")
    }
}

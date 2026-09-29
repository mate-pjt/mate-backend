package kr.co.mate.mate_api.adapter.out.persistence.auth.socialsignup

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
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
class SocialSignupTransactionPersistenceAdapterTest {
    @Autowired
    private lateinit var port: SocialSignupTransactionPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE social_signup_transactions")
    }

    @Test
    fun `replacement and consumption remove digest while allowing only one pending transaction per subject`() {
        val first = transaction { port.insertIfAbsent(command(FIRST_ID, "first-digest")) }
        assertThat(first?.status).isEqualTo(SocialSignupStatus.PENDING)
        assertThat(port.findById(FIRST_ID)?.id).isEqualTo(FIRST_ID)
        assertThat(transaction { port.insertIfAbsent(command(CONFLICT_ID, "conflict-digest")) }).isNull()

        assertThat(
            transaction {
                port.markReplaced(FIRST_ID, SocialSignupFailureReason.REPLACED_BY_NEW_AUTHORIZATION, NOW.plusSeconds(1))
            },
        ).isTrue()
        assertThat(port.findById(FIRST_ID)?.tokenDigest).isNull()

        val second = transaction { port.insertIfAbsent(command(SECOND_ID, "second-digest")) }
        assertThat(second?.id).isEqualTo(SECOND_ID)
        assertThat(transaction { port.markConsumed(SECOND_ID, NOW.plusSeconds(2)) }).isTrue()
        assertThat(port.findById(SECOND_ID)?.tokenDigest).isNull()

        val terminalRows =
            jdbc.queryForList(
                "SELECT status, token_digest FROM social_signup_transactions ORDER BY created_at, id",
            )
        assertThat(terminalRows.map { it["status"] }).containsExactlyInAnyOrder("REPLACED", "CONSUMED")
        assertThat(terminalRows.map { it["token_digest"] }).containsOnlyNulls()
    }

    private fun command(
        id: UUID,
        digest: String,
    ) = SocialSignupTransactionInsertCommand(
        id,
        SocialAuthProvider.GOOGLE,
        SUBJECT,
        digest,
        Email.of("verified@example.com"),
        "가입자",
        null,
        "/bids",
        "https://local.mate-bid.com:3000",
        NOW,
        NOW.plusMinutes(15),
    )

    private fun <T> transaction(block: () -> T): T? = TransactionTemplate(transactionManager).execute { block() }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val SUBJECT: SocialSubject = SocialSubject.of("google-subject")
        val FIRST_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val CONFLICT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000150")
        val SECOND_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000151")
    }
}

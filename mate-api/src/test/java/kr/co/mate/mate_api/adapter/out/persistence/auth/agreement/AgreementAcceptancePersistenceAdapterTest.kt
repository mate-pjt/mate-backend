package kr.co.mate.mate_api.adapter.out.persistence.auth.agreement

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptanceInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptancePort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AgreementAcceptancePersistenceAdapterTest {
    @Autowired
    private lateinit var port: AgreementAcceptancePort

    @Autowired
    private lateinit var terms: AgreementTermPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `acceptances preserve exact current code version and timestamp`() {
        val accountId =
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status, created_at, updated_at) VALUES ('social@example.com', 'ACTIVE', ?, ?) RETURNING id",
                Long::class.java,
                NOW,
                NOW,
            )!!

        port.insertAll(
            AgreementCode.entries.map { AgreementAcceptanceInsertCommand(accountId, it, "v1", NOW) },
        )

        val rows =
            jdbc.queryForList(
                "SELECT agreement_code, agreement_version, accepted_at FROM account_agreement_acceptances WHERE account_id = ? ORDER BY agreement_code",
                accountId,
            )
        assertThat(rows.map { it["agreement_code"] }).containsExactly("PRIVACY_POLICY", "TERMS_OF_SERVICE")
        assertThat(rows.map { it["agreement_version"] }).containsOnly("v1")
        assertThat(rows.map { it["accepted_at"] }).allSatisfy { assertThat(it.toString()).contains("2026-08-24") }
    }

    @Test
    fun `current required catalog returns the same immutable code versions with and without share lock`() {
        val visible = terms.findCurrentRequired()
        val locked = terms.findCurrentRequiredForShare()

        assertThat(visible).containsExactlyElementsOf(locked)
        assertThat(visible.map { it.code }).containsExactly(AgreementCode.PRIVACY_POLICY, AgreementCode.TERMS_OF_SERVICE)
        assertThat(visible.map { it.version }).containsOnly("v1")
        assertThat(visible.map { it.title }).containsExactly("개인정보 처리방침", "서비스 이용약관")
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}

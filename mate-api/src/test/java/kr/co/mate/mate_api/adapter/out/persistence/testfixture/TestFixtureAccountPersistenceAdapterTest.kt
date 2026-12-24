package kr.co.mate.mate_api.adapter.out.persistence.testfixture

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.application.service.testfixture.TestFixtureSessionService
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** 실제 스키마에서 테스트 계정을 한 번만 만들고, 다시 로그인하면 같은 계정의 이전 세션을 끊는지 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class TestFixtureAccountPersistenceAdapterTest {
    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var accounts: AccountPort

    @Autowired private lateinit var secrets: AuthenticationSecretPort

    @Autowired private lateinit var issuer: BrowserLoginSessionIssuer

    @Autowired private lateinit var accessTokens: AccessTokenIssuerPort

    @Autowired private lateinit var memberships: CompanyMembershipQueryPort

    @Autowired private lateinit var clock: Clock

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
    }

    @Test
    fun `테스트 계정은 한 번만 만들고 다시 로그인하면 이전 세션을 끊는다`() {
        val service =
            TestFixtureSessionService(
                TestFixtureAccountPersistenceAdapter(dsl),
                accounts,
                secrets,
                issuer,
                accessTokens,
                memberships,
                clock,
            )
        val transaction = TransactionTemplate(transactionManager)

        val first = transaction.execute { service.start("T1") }!!
        val second = transaction.execute { service.start("T1") }!!

        assertThat(second.accountId).isEqualTo(first.accountId)
        assertThat(second.loginSessionId).isNotEqualTo(first.loginSessionId)
        assertThat(count("SELECT count(*) FROM accounts WHERE email = 't1@mate-test-fixture.invalid'")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM account_login_sessions WHERE account_id = ? AND revoked_at IS NULL", first.accountId))
            .isEqualTo(1)
        assertThat(count("SELECT count(*) FROM account_login_sessions WHERE id = ? AND revoked_at IS NOT NULL", first.loginSessionId))
            .isEqualTo(1)
    }

    private fun count(
        sql: String,
        vararg args: Any,
    ): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!
}

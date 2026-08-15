package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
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
class CompanyProfileEnrichmentTargetBusinessNumberPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyProfileEnrichmentTargetBusinessNumberPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `SIGNUP claim은 active connection의 exact business number만 반환한다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId, SIGNUP_BUSINESS_NUMBER, "ACTIVE")

        val target = port.findFor(signupClaim(connectionId))

        assertThat(target?.value).isEqualTo(SIGNUP_BUSINESS_NUMBER)
        assertThat(target.toString()).doesNotContain(SIGNUP_BUSINESS_NUMBER)
    }

    @Test
    fun `ADMIN claim은 active company의 exact business number만 반환한다`() {
        val companyId = insertCompany(ADMIN_BUSINESS_NUMBER)

        val target = port.findFor(adminClaim(companyId))

        assertThat(target?.value).isEqualTo(ADMIN_BUSINESS_NUMBER)
        assertThat(target.toString()).doesNotContain(ADMIN_BUSINESS_NUMBER)
    }

    @Test
    fun `inactive connection과 존재하지 않는 company에는 외부 조회 target이 없다`() {
        val accountId = insertAccount()
        val clearedConnectionId = insertConnection(accountId, CLEARED_BUSINESS_NUMBER, "CLEARED")

        assertThat(port.findFor(signupClaim(clearedConnectionId))).isNull()
        assertThat(port.findFor(adminClaim(Long.MAX_VALUE))).isNull()
    }

    private fun signupClaim(connectionId: UUID) =
        claim(
            triggerType = CompanyProfileEnrichmentTriggerType.SIGNUP,
            accountBusinessConnectionId = connectionId,
            companyId = null,
        )

    private fun adminClaim(companyId: Long) =
        claim(
            triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            accountBusinessConnectionId = null,
            companyId = companyId,
        )

    private fun claim(
        triggerType: CompanyProfileEnrichmentTriggerType,
        accountBusinessConnectionId: UUID?,
        companyId: Long?,
    ) = CompanyProfileEnrichmentStepClaim(
        stepId = UUID.randomUUID(),
        runId = UUID.randomUUID(),
        type = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
        attemptCount = 1,
        leaseOwner = UUID.randomUUID(),
        triggerType = triggerType,
        accountBusinessConnectionId = accountBusinessConnectionId,
        companyId = companyId,
    )

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,password_hash,status) VALUES (?,'encoded','ACTIVE') RETURNING id",
                Long::class.java,
                "target-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertConnection(
        accountId: Long,
        businessNumber: String,
        status: String,
    ): UUID {
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) " +
                "VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            NOW,
            NOW,
        )
        return UUID.randomUUID().also { connectionId ->
            jdbc.update(
                "INSERT INTO account_business_connections(id,account_id,business_number,status,source,connected_at," +
                    "cleared_at,clear_reason,created_at,updated_at) VALUES (?,?,?,?,'NUMBER_ONLY',?,?,?,?,?)",
                connectionId,
                accountId,
                businessNumber,
                status,
                NOW,
                NOW.takeIf { status == "CLEARED" },
                "USER_DISCONNECTED".takeIf { status == "CLEARED" },
                NOW,
                NOW,
            )
        }
    }

    private fun insertCompany(businessNumber: String): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status," +
                    "created_at,updated_at) VALUES ('CONSTRUCTION','target-company',?,'representative','LEGACY',?,?) " +
                    "RETURNING id",
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
            ),
        )

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private companion object {
        const val SIGNUP_BUSINESS_NUMBER = "1234500001"
        const val ADMIN_BUSINESS_NUMBER = "1234500002"
        const val CLEARED_BUSINESS_NUMBER = "1234500003"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T01:00:00Z")
    }
}

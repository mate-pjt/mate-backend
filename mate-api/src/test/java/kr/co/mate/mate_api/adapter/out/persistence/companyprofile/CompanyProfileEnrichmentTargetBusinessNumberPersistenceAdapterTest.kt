package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupBusinessStatusWritePort
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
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
    private lateinit var statusWritePort: SignupBusinessStatusWritePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `SIGNUP claim은 run을 만들 때 저장한 사업자번호를 반환한다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId, SIGNUP_BUSINESS_NUMBER, "ACTIVE")
        val runId = insertSignupRun(accountId, connectionId, SIGNUP_BUSINESS_NUMBER)
        jdbc.update(
            "UPDATE account_business_connections SET status='CLEARED',cleared_at=?,clear_reason='USER_DISCONNECTED',updated_at=? WHERE id=?",
            NOW.plusSeconds(1),
            NOW.plusSeconds(1),
            connectionId,
        )

        val target = port.findFor(signupClaim(runId, connectionId))

        assertThat(target?.value).isEqualTo(SIGNUP_BUSINESS_NUMBER)
        assertThat(target.toString()).doesNotContain(SIGNUP_BUSINESS_NUMBER)
    }

    @Test
    @DisplayName("가입 보강 작업의 사업자 상태는 국세청 조회 결과를 저장한 뒤에만 확인된다")
    fun findFor_signupBusinessStatusSaved_returnsUpdatedStatusPresence() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId, SIGNUP_BUSINESS_NUMBER, "ACTIVE")
        val runId = insertSignupRun(accountId, connectionId, SIGNUP_BUSINESS_NUMBER)
        val claim = signupClaim(runId, connectionId)
        assertThat(port.findFor(claim)?.hasBusinessStatus).isFalse()

        statusWritePort.saveBusinessStatus(runId, NtsBusinessStatus.ACTIVE)

        assertThat(port.findFor(claim)?.hasBusinessStatus).isTrue()
    }

    @Test
    fun `ADMIN claim은 run을 만들 때 저장한 사업자번호를 반환한다`() {
        val accountId = insertAccount()
        val companyId = insertCompany(ADMIN_BUSINESS_NUMBER)
        val runId = insertAdminRun(accountId, companyId, ADMIN_BUSINESS_NUMBER)

        val target = port.findFor(adminClaim(runId, companyId))

        assertThat(target?.value).isEqualTo(ADMIN_BUSINESS_NUMBER)
        assertThat(target.toString()).doesNotContain(ADMIN_BUSINESS_NUMBER)
    }

    @Test
    fun `존재하지 않는 run에는 외부 조회 번호가 없다`() {
        assertThat(port.findFor(signupClaim(UUID.randomUUID(), UUID.randomUUID()))).isNull()
    }

    private fun signupClaim(
        runId: UUID,
        connectionId: UUID,
    ) = claim(
        runId = runId,
        triggerType = CompanyProfileEnrichmentTriggerType.SIGNUP,
        accountBusinessConnectionId = connectionId,
        companyId = null,
    )

    private fun adminClaim(
        runId: UUID,
        companyId: Long,
    ) = claim(
        runId = runId,
        triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
        accountBusinessConnectionId = null,
        companyId = companyId,
    )

    private fun claim(
        runId: UUID,
        triggerType: CompanyProfileEnrichmentTriggerType,
        accountBusinessConnectionId: UUID?,
        companyId: Long?,
    ) = CompanyProfileEnrichmentStepClaim(
        stepId = UUID.randomUUID(),
        runId = runId,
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
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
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

    private fun insertCompany(businessNumber: String): Long {
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            NOW,
            NOW,
        )
        return required(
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
    }

    private fun insertSignupRun(
        accountId: Long,
        connectionId: UUID,
        businessNumber: String,
    ): UUID = insertRun(accountId, businessNumber, "SIGNUP", connectionId, null)

    private fun insertAdminRun(
        accountId: Long,
        companyId: Long,
        businessNumber: String,
    ): UUID = insertRun(accountId, businessNumber, "ADMIN_REFRESH", null, companyId)

    private fun insertRun(
        accountId: Long,
        businessNumber: String,
        triggerType: String,
        connectionId: UUID?,
        companyId: Long?,
    ): UUID =
        UUID.randomUUID().also { runId ->
            jdbc.update(
                "INSERT INTO company_profile_enrichment_runs(" +
                    "id,account_business_connection_id,company_id,business_number,requested_by_account_id,trigger_type," +
                    "status,total_steps,completed_steps,created_at,updated_at) " +
                    "VALUES (?,?,?,?,?,?,'PENDING',3,0,?,?)",
                runId,
                connectionId,
                companyId,
                businessNumber,
                accountId,
                triggerType,
                NOW,
                NOW,
            )
        }

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private companion object {
        const val SIGNUP_BUSINESS_NUMBER = "1234500001"
        const val ADMIN_BUSINESS_NUMBER = "1234500002"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T01:00:00Z")
    }
}

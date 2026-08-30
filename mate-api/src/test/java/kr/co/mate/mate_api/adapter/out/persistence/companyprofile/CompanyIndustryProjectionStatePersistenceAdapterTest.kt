package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionLockResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.SaveCompanyIndustryProjectionStateCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
class CompanyIndustryProjectionStatePersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyIndustryProjectionStatePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `active company의 신규 cursor를 저장하고 같은 source state를 exact 조회한다`() {
        val fixture = fixture()
        assertThat(port.lockCompanyAndFindState(fixture.companyId))
            .isEqualTo(CompanyIndustryProjectionLockResult.Locked(null))

        port.save(command(fixture, expectedVersion = null, observedAt = NOW))

        assertState(port.lockCompanyAndFindState(fixture.companyId), fixture, NOW, 1L)
        assertThat(port.lockCompanyAndFindState(Long.MAX_VALUE))
            .isEqualTo(CompanyIndustryProjectionLockResult.CompanyNotFound)
    }

    @Test
    fun `expected version update 뒤 stale cursor save는 persistence error이고 최신 state를 보존한다`() {
        val fixture = fixture()
        port.save(command(fixture, expectedVersion = null, observedAt = NOW))
        port.save(command(fixture, expectedVersion = 1L, observedAt = NOW.plusSeconds(1)))

        val error =
            assertThrows<MateException> {
                port.save(command(fixture, expectedVersion = 1L, observedAt = NOW.plusSeconds(2)))
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertState(port.lockCompanyAndFindState(fixture.companyId), fixture, NOW.plusSeconds(1), 2L)
    }

    private fun assertState(
        result: CompanyIndustryProjectionLockResult,
        fixture: Fixture,
        observedAt: OffsetDateTime,
        version: Long,
    ) {
        val state = (result as CompanyIndustryProjectionLockResult.Locked).state
        assertThat(state?.runId).isEqualTo(fixture.runId)
        assertThat(state?.stepId).isEqualTo(fixture.stepId)
        assertThat(state?.observedAt?.toInstant()).isEqualTo(observedAt.toInstant())
        assertThat(state?.version).isEqualTo(version)
    }

    private fun command(
        fixture: Fixture,
        expectedVersion: Long?,
        observedAt: OffsetDateTime,
    ) = SaveCompanyIndustryProjectionStateCommand(
        companyId = fixture.companyId,
        runId = fixture.runId,
        stepId = fixture.stepId,
        observedAt = observedAt,
        expectedVersion = expectedVersion,
        now = observedAt,
    )

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status," +
                "total_steps,completed_steps,created_at,updated_at) " +
                "VALUES (?,?,?,'ADMIN_REFRESH','PENDING',3,0,?,?)",
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,next_attempt_at," +
                "created_at,updated_at) VALUES (?,?,'NARA_REGISTERED_INDUSTRIES','PENDING',0,?,?,?)",
            stepId,
            runId,
            NOW,
            NOW,
            NOW,
        )
        return Fixture(companyId, runId, stepId)
    }

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "projection-state-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(): Long {
        val businessNumber = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            NOW,
            NOW,
        )
        return required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status," +
                    "created_at,updated_at) VALUES ('CONSTRUCTION','projection-state',?,'representative','LEGACY',?,?) " +
                    "RETURNING id",
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
            ),
        )
    }

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '4')
            .take(10)

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val companyId: Long,
        val runId: UUID,
        val stepId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T01:00:00Z")
    }
}

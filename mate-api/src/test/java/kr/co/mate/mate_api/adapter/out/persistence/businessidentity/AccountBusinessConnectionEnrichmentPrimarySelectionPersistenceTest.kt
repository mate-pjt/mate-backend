package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionIndustryCandidate
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class AccountBusinessConnectionEnrichmentPrimarySelectionPersistenceTest {
    @Autowired
    private lateinit var persistencePort: AccountBusinessConnectionEnrichmentPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `후보가 없으면 context 없이 legacy job만 성공한다`() {
        val fixture = insertProcessingJob("7100000001")

        assertThat(persistencePort.complete(fixture.command(emptyList()))).isTrue()

        assertThat(contextCount(fixture.connectionId)).isZero()
        assertThat(jobStatus(fixture.jobId)).isEqualTo("SUCCEEDED")
    }

    @Test
    fun `active current code 한 건은 exact source provenance로 primary context가 된다`() {
        val fixture = insertProcessingJob("7100000002")
        val expectedIndustryId = industryId("4989")

        assertThat(
            persistencePort.complete(
                fixture.command(listOf(candidate(1, "4989", "지반조성·포장공사업", representative = false))),
            ),
        ).isTrue()

        assertThat(
            jdbc.queryForMap(
                "SELECT primary_industry_id,source_industry_code,source_industry_name FROM account_business_connection_filter_contexts WHERE connection_id=?",
                fixture.connectionId,
            ),
        ).containsEntry("primary_industry_id", expectedIndustryId)
            .containsEntry("source_industry_code", "4989")
            .containsEntry("source_industry_name", "지반조성·포장공사업")
    }

    @Test
    fun `복수 active 후보는 representative 우선 뒤 등록순으로 하나를 고른다`() {
        val fixture = insertProcessingJob("7100000003")
        val expectedIndustryId = industryId("4989")
        val candidates =
            listOf(
                candidate(3, "4992", "도장공사업", representative = false),
                candidate(2, "4991", "금속창호공사업", representative = true),
                candidate(1, "4989", "토공사업", representative = true),
            )

        assertThat(persistencePort.complete(fixture.command(candidates))).isTrue()

        assertThat(
            jdbc.queryForObject(
                "SELECT primary_industry_id FROM account_business_connection_filter_contexts WHERE connection_id=?",
                Long::class.java,
                fixture.connectionId,
            ),
        ).isEqualTo(expectedIndustryId)
        assertThat(contextCount(fixture.connectionId)).isEqualTo(1)
    }

    @Test
    fun `inactive 또는 unmapped 후보만 있으면 context를 만들지 않고 성공한다`() {
        val fixture = insertProcessingJob("7100000004")

        assertThat(
            persistencePort.complete(
                fixture.command(listOf(candidate(1, "9997", "미확인업종", representative = true))),
            ),
        ).isTrue()

        assertThat(contextCount(fixture.connectionId)).isZero()
        assertThat(jobStatus(fixture.jobId)).isEqualTo("SUCCEEDED")
    }

    private fun insertProcessingJob(businessNumber: String): LegacyJobFixture {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,password_hash,status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "legacy-primary-$businessNumber@example.com",
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?, 'UNVERIFIED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            businessNumber,
        )
        val connectionId = UUID.randomUUID()
        jdbc.update(
            """
            WITH lifecycle AS (SELECT clock_timestamp()-INTERVAL '10 seconds' AS connected_at)
            INSERT INTO account_business_connections(
                id,account_id,business_number,status,source,connected_at,created_at,updated_at
            ) SELECT ?,?,?,'ACTIVE','NUMBER_ONLY',connected_at,connected_at,connected_at FROM lifecycle
            """.trimIndent(),
            connectionId,
            accountId,
            businessNumber,
        )
        val fixture = LegacyJobFixture(UUID.randomUUID(), connectionId, UUID.randomUUID())
        jdbc.update(
            """
            WITH lifecycle AS (SELECT clock_timestamp() AS current_at)
            INSERT INTO account_business_connection_enrichment_jobs(
                id,connection_id,status,attempt_count,next_attempt_at,lease_owner,lease_until,
                last_attempt_started_at,created_at,updated_at
            ) SELECT ?,?,'PROCESSING',1,NULL,?,current_at+INTERVAL '1 minute',
                   current_at-INTERVAL '5 seconds',current_at-INTERVAL '10 seconds',
                   current_at-INTERVAL '5 seconds' FROM lifecycle
            """.trimIndent(),
            fixture.jobId,
            fixture.connectionId,
            fixture.leaseOwner,
        )
        return fixture
    }

    private fun LegacyJobFixture.command(candidates: List<AccountBusinessConnectionIndustryCandidate>) =
        CompleteAccountBusinessConnectionEnrichmentCommand(jobId, connectionId, leaseOwner, 1, candidates)

    private fun candidate(
        order: Int,
        code: String,
        name: String,
        representative: Boolean,
    ) = AccountBusinessConnectionIndustryCandidate(order, code, name, representative)

    private fun industryId(code: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun contextCount(connectionId: UUID): Long =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_business_connection_filter_contexts WHERE connection_id=?",
                Long::class.java,
                connectionId,
            ),
        )

    private fun jobStatus(jobId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id=?",
                String::class.java,
                jobId,
            ),
        )

    private data class LegacyJobFixture(
        val jobId: UUID,
        val connectionId: UUID,
        val leaseOwner: UUID,
    )
}

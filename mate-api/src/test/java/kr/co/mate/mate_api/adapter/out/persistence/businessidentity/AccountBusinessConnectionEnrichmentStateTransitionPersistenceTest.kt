package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClaimAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ScheduleAccountBusinessConnectionEnrichmentRetryCommand
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class AccountBusinessConnectionEnrichmentStateTransitionPersistenceTest {
    @Autowired
    private lateinit var persistencePort: AccountBusinessConnectionEnrichmentPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `expired processing lease는 같은 job의 다음 attempt로 다시 claim한다`() {
        val fixture = insertProcessingJob("7000000001", attemptCount = 1)
        jdbc.update(
            """
            WITH lifecycle AS (SELECT clock_timestamp() AS current_at)
            UPDATE account_business_connection_enrichment_jobs
            SET lease_until=lifecycle.current_at - INTERVAL '1 second',
                last_attempt_started_at=lifecycle.current_at - INTERVAL '2 seconds',
                updated_at=lifecycle.current_at - INTERVAL '2 seconds'
            FROM lifecycle
            WHERE id=?
            """.trimIndent(),
            fixture.jobId,
        )
        val nextOwner = UUID.randomUUID()

        val claim =
            persistencePort.claimNext(
                ClaimAccountBusinessConnectionEnrichmentCommand(nextOwner, Duration.ofMinutes(1)),
            )

        assertThat(claim?.jobId).isEqualTo(fixture.jobId)
        assertThat(claim?.attemptCount).isEqualTo(2)
        assertThat(claim?.leaseOwner).isEqualTo(nextOwner)
        assertThat(claim.toString()).doesNotContain("7000000001")
    }

    @Test
    fun `retry wait가 due이면 failure를 지우고 다음 attempt로 한 번만 claim한다`() {
        val fixture = insertProcessingJob("7000000002", attemptCount = 2)
        assertThat(
            persistencePort.scheduleRetry(
                ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
                    fixture.jobId,
                    fixture.connectionId,
                    fixture.leaseOwner,
                    2,
                    AccountBusinessConnectionEnrichmentFailureCategory.NARA_RATE_LIMITED,
                ),
            ),
        ).isTrue()
        jdbc.update(
            """
            UPDATE account_business_connection_enrichment_jobs
            SET updated_at=clock_timestamp() - INTERVAL '2 seconds',
                next_attempt_at=clock_timestamp() - INTERVAL '1 second'
            WHERE id=?
            """.trimIndent(),
            fixture.jobId,
        )
        val nextOwner = UUID.randomUUID()

        val claim =
            persistencePort.claimNext(
                ClaimAccountBusinessConnectionEnrichmentCommand(nextOwner, Duration.ofMinutes(1)),
            )
        val stored =
            jdbc.queryForMap(
                "SELECT status, attempt_count, lease_owner, next_attempt_at, last_failure_category FROM account_business_connection_enrichment_jobs WHERE id=?",
                fixture.jobId,
            )

        assertThat(claim?.attemptCount).isEqualTo(3)
        assertThat(stored).containsEntry("status", "PROCESSING")
        assertThat(stored).containsEntry("attempt_count", 3)
        assertThat(stored).containsEntry("lease_owner", nextOwner)
        assertThat(stored).containsEntry("next_attempt_at", null)
        assertThat(stored).containsEntry("last_failure_category", null)
    }

    @Test
    fun `attempt 4 exact fence만 terminal failure를 기록하고 replay는 거부한다`() {
        val fixture = insertProcessingJob("7000000003", attemptCount = 4)
        val command =
            FailAccountBusinessConnectionEnrichmentCommand(
                fixture.jobId,
                fixture.connectionId,
                fixture.leaseOwner,
                4,
                AccountBusinessConnectionEnrichmentFailureCategory.NARA_INVALID_RESPONSE,
            )

        assertThat(persistencePort.markFailed(command)).isTrue()
        assertThat(persistencePort.markFailed(command)).isFalse()

        assertThat(
            jdbc.queryForMap(
                "SELECT status, lease_owner, lease_until, last_failure_category, completed_at FROM account_business_connection_enrichment_jobs WHERE id=?",
                fixture.jobId,
            ),
        ).containsEntry("status", "FAILED")
            .containsEntry("lease_owner", null)
            .containsEntry("lease_until", null)
            .containsEntry("last_failure_category", "NARA_INVALID_RESPONSE")
        assertThat(
            jdbc.queryForObject(
                "SELECT completed_at IS NOT NULL FROM account_business_connection_enrichment_jobs WHERE id=?",
                Boolean::class.java,
                fixture.jobId,
            ),
        ).isTrue()
    }

    @Test
    fun `active legacy job도 stale owner와 attempt의 retry complete fail을 모두 거부한다`() {
        val fixture = insertProcessingJob("7000000004", attemptCount = 3)
        val staleOwner = UUID.randomUUID()

        assertThat(
            persistencePort.scheduleRetry(
                ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
                    fixture.jobId,
                    fixture.connectionId,
                    staleOwner,
                    3,
                    AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
                ),
            ),
        ).isFalse()
        assertThat(
            persistencePort.complete(
                CompleteAccountBusinessConnectionEnrichmentCommand(
                    fixture.jobId,
                    fixture.connectionId,
                    staleOwner,
                    3,
                    emptyList(),
                ),
            ),
        ).isFalse()
        assertThat(
            persistencePort.markFailed(
                FailAccountBusinessConnectionEnrichmentCommand(
                    fixture.jobId,
                    fixture.connectionId,
                    fixture.leaseOwner,
                    4,
                    AccountBusinessConnectionEnrichmentFailureCategory.INTERNAL_ERROR,
                ),
            ),
        ).isFalse()
        assertThat(jobStatus(fixture.jobId)).isEqualTo("PROCESSING")
    }

    private fun insertProcessingJob(
        businessNumber: String,
        attemptCount: Int,
    ): LegacyJobFixture {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,password_hash,status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "legacy-state-$businessNumber@example.com",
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
        val jobId = UUID.randomUUID()
        val leaseOwner = UUID.randomUUID()
        jdbc.update(
            """
            WITH lifecycle AS (SELECT clock_timestamp() AS current_at)
            INSERT INTO account_business_connection_enrichment_jobs(
                id,connection_id,status,attempt_count,next_attempt_at,lease_owner,lease_until,
                last_attempt_started_at,created_at,updated_at
            ) SELECT ?,?,'PROCESSING',?,NULL,?,current_at+INTERVAL '1 minute',
                   current_at-INTERVAL '5 seconds',current_at-INTERVAL '10 seconds',
                   current_at-INTERVAL '5 seconds' FROM lifecycle
            """.trimIndent(),
            jobId,
            connectionId,
            attemptCount,
            leaseOwner,
        )
        return LegacyJobFixture(jobId, connectionId, leaseOwner)
    }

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

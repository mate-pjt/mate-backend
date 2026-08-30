package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

@Testcontainers
class PublicProcurementPerformanceMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase()
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `V66 SUCCESS cursor는 observation FK와 acquisition mode를 강제한다`() {
        val fixture = insertProcessingAdminFixture()

        assertThrows<DataAccessException> {
            insertPeriodResult(
                fixture,
                ordinal = 0,
                type = "CURRENT_YTD",
                start = "2026-01-01",
                end = "2026-08-31",
                status = "SUCCESS",
                acquisitionMode = "FRESH",
                observationId = null,
                lastAttemptNo = 1,
            )
        }

        val observationId = insertObservation(fixture, null)
        insertPeriodResult(
            fixture,
            ordinal = 0,
            type = "CURRENT_YTD",
            start = "2026-01-01",
            end = "2026-08-31",
            status = "SUCCESS",
            acquisitionMode = "FRESH",
            observationId = observationId,
            lastAttemptNo = 1,
        )
        assertThat(
            jdbc.queryForObject(
                "SELECT resolved_observation_id FROM company_procurement_performance_period_results WHERE step_id=?",
                UUID::class.java,
                fixture.stepId,
            ),
        ).isEqualTo(observationId)
    }

    @Test
    fun `V66 SUCCESS cursor는 observation ID와 exact 같은 기간만 연결한다`() {
        val fixture = insertProcessingAdminFixture()
        val otherPeriodObservationId =
            insertObservation(
                fixture = fixture,
                companyId = fixture.companyId,
                basisYear = 2025,
                periodType = "COMPLETED_YEAR",
                periodStart = "2025-01-01",
                periodEnd = "2025-12-31",
            )

        assertThrows<DataAccessException> {
            insertPeriodResult(
                fixture,
                ordinal = 0,
                type = "CURRENT_YTD",
                start = "2026-01-01",
                end = "2026-08-31",
                status = "SUCCESS",
                acquisitionMode = "FRESH",
                observationId = otherPeriodObservationId,
                lastAttemptNo = 1,
            )
        }
    }

    @Test
    fun `V66 observation은 company ownership만 null에서 한 번 설정할 수 있다`() {
        val fixture = insertProcessingAdminFixture()
        val observationId = insertObservation(fixture, null)

        assertThat(
            jdbc.update(
                "UPDATE company_procurement_performance_observations SET company_id=? WHERE id=? AND company_id IS NULL",
                fixture.companyId,
                observationId,
            ),
        ).isEqualTo(1)
        assertThrows<DataAccessException> {
            jdbc.update(
                "UPDATE company_procurement_performance_observations SET company_id=? WHERE id=?",
                insertCompany(),
                observationId,
            )
        }
        assertThrows<DataAccessException> {
            jdbc.update(
                "UPDATE company_procurement_performance_observations SET construction_contract_amount=2 WHERE id=?",
                observationId,
            )
        }
    }

    @Test
    fun `V66 period attempt와 numeric bounds를 DB에서 거부한다`() {
        val fixture = insertProcessingAdminFixture()

        assertThrows<DataAccessException> {
            insertPeriodResult(
                fixture,
                ordinal = 0,
                type = "CURRENT_YTD",
                start = "2026-01-01",
                end = "2026-08-31",
                status = "PENDING",
                acquisitionMode = null,
                observationId = null,
                lastAttemptNo = 5,
            )
        }
        assertThrows<DataAccessException> {
            jdbc.update(
                """
                INSERT INTO company_procurement_performance_observations
                    (id, company_id, run_id, step_id, basis_year, period_type, period_start, period_end,
                     link_system_name, construction_contract_count, construction_contract_amount, observed_at, created_at)
                VALUES (?, ?, ?, ?, 2026, 'CURRENT_YTD', DATE '2026-01-01', DATE '2026-08-31',
                        '전체', 1, -1, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                fixture.companyId,
                fixture.runId,
                fixture.stepId,
                fixture.now,
                fixture.now,
            )
        }
    }

    private fun insertPeriodResult(
        fixture: RunFixture,
        ordinal: Int,
        type: String,
        start: String,
        end: String,
        status: String,
        acquisitionMode: String?,
        observationId: UUID?,
        lastAttemptNo: Int,
    ) {
        val failure = if (status.endsWith("FAILURE") || status == "IDENTITY_MISMATCH") "SAFE_FAILURE" else null
        val resolvedAt = if (status == "PENDING") null else fixture.now
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_period_results
                (id, run_id, step_id, period_ordinal, basis_year, period_type, period_start, period_end,
                 status, last_attempt_no, acquisition_mode, resolved_observation_id,
                 failure_category, resolved_at, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, 2026, ?, ?::date, ?::date, ?, ?, ?, ?, ?, ?, 0, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            fixture.runId,
            fixture.stepId,
            ordinal,
            type,
            start,
            end,
            status,
            lastAttemptNo,
            acquisitionMode,
            observationId,
            failure,
            resolvedAt,
            fixture.now,
            fixture.now,
        )
    }

    private fun insertObservation(
        fixture: RunFixture,
        companyId: Long?,
        basisYear: Int = 2026,
        periodType: String = "CURRENT_YTD",
        periodStart: String = "2026-01-01",
        periodEnd: String = "2026-08-31",
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id, company_id, run_id, step_id, basis_year, period_type, period_start, period_end,
                 link_system_name, construction_contract_count, construction_contract_amount, observed_at, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?::date, ?::date, '전체', 1, 0, ?, ?)
            """.trimIndent(),
            id,
            companyId,
            fixture.runId,
            fixture.stepId,
            basisYear,
            periodType,
            periodStart,
            periodEnd,
            fixture.now,
            fixture.now,
        )
        return id
    }

    private fun insertProcessingAdminFixture(): RunFixture {
        val companyId = insertCompany()
        val accountId = insertAccount()
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        val now = OffsetDateTime.parse("2026-08-15T00:00:00Z")
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, company_id, requested_by_account_id, trigger_type, status, total_steps,
                 completed_steps, started_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ADMIN_REFRESH', 'RUNNING', 3, 0, ?, ?, ?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            now.minusSeconds(2),
            now.minusSeconds(3),
            now.minusSeconds(1),
        )
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, lease_owner, lease_until,
                 last_attempt_started_at, created_at, updated_at)
            VALUES (?, ?, 'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE', 'PROCESSING', 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            UUID.randomUUID(),
            now.plusSeconds(30),
            now.minusSeconds(1),
            now.minusSeconds(3),
            now.minusSeconds(1),
        )
        return RunFixture(companyId, runId, stepId, now)
    }

    private fun insertCompany(): Long {
        val businessNumber = sequence.getAndIncrement().toString().padStart(10, '0')
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                    VALUES ('CONSTRUCTION', 'statistics-company', ?, 'representative', 'LEGACY') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            businessNumber,
            companyId,
        )
        return companyId
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "statistics-migration-${UUID.randomUUID()}@example.com",
            ),
        )

    private data class RunFixture(
        val companyId: Long,
        val runId: UUID,
        val stepId: UUID,
        val now: OffsetDateTime,
    )

    private companion object {
        @Container
        val postgres: PostgreSQLContainer =
            kr.co.mate.mate_api.SharedPostgresTestServers.migration.container

        val sequence = AtomicLong(8_000_000_000L)
    }
}

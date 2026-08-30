package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyProfileEnrichmentFoundationMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase()
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `V60는 run step 상태와 동시성 index의 승인된 계약을 선언한다`() {
        val tables =
            jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
                String::class.java,
            )
        assertThat(tables).contains("company_profile_enrichment_runs", "company_profile_enrichment_steps")

        assertThat(indexes("company_profile_enrichment_runs"))
            .contains(
                "uq_company_profile_enrichment_runs_signup_connection",
                "uq_company_profile_enrichment_runs_active_company",
            )
        assertThat(indexes("company_profile_enrichment_steps"))
            .contains(
                "uq_company_profile_enrichment_steps_run_type",
                "idx_company_profile_enrichment_steps_due",
                "idx_company_profile_enrichment_steps_stale_lease",
            )

        val runConstraints = constraintDefinitions("company_profile_enrichment_runs").joinToString(" ")
        assertThat(runConstraints).contains("'PENDING'", "'RUNNING'", "'COMPLETED'", "'CANCELLED'", "'SIGNUP'", "'ADMIN_REFRESH'")
        val stepConstraints = constraintDefinitions("company_profile_enrichment_steps").joinToString(" ")
        assertThat(stepConstraints).contains(
            "'PENDING'",
            "'PROCESSING'",
            "'TRANSIENT_FAILURE'",
            "'SUCCESS'",
            "'NO_DATA'",
            "'IDENTITY_MISMATCH'",
            "'PERMANENT_FAILURE'",
            "'CANCELLED'",
            "'NARA_REGISTERED_INDUSTRIES'",
            "'G2B_CAPABILITY_REPORT'",
            "'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE'",
        )
    }

    @Test
    fun `signup refresh target XOR와 active partial unique를 실제 PostgreSQL이 강제한다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId)
        val companyId = insertCompany()
        val signupRunId = insertPendingRun(accountId, "SIGNUP", connectionId, null)
        insertPendingRun(accountId, "ADMIN_REFRESH", null, companyId)

        assertThatThrownBy { insertPendingRun(accountId, "SIGNUP", null, companyId) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertPendingRun(accountId, "ADMIN_REFRESH", connectionId, companyId) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertPendingRun(accountId, "SIGNUP", connectionId, null) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertPendingRun(accountId, "ADMIN_REFRESH", null, companyId) }
            .isInstanceOf(DataAccessException::class.java)

        jdbc.update(
            """
            UPDATE company_profile_enrichment_runs
            SET status='COMPLETED', completed_steps=3, started_at=?, completed_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            STARTED_AT,
            COMPLETED_AT,
            COMPLETED_AT,
            signupRunId,
        )
        assertThatThrownBy { insertPendingRun(accountId, "SIGNUP", connectionId, null) }
            .isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `run step unique와 retry lease lifecycle을 실제 PostgreSQL이 강제한다`() {
        val accountId = insertAccount()
        val runId = insertPendingRun(accountId, "SIGNUP", insertConnection(accountId), null)
        insertPendingStep(runId, "NARA_REGISTERED_INDUSTRIES")

        assertThatThrownBy { insertPendingStep(runId, "NARA_REGISTERED_INDUSTRIES") }
            .isInstanceOf(DataAccessException::class.java)

        insertTransientFailureStep(runId, "G2B_CAPABILITY_REPORT", FAILED_AT.plusSeconds(10))
        assertThatThrownBy {
            val otherRunId = insertPendingRun(accountId, "ADMIN_REFRESH", null, insertCompany())
            insertTransientFailureStep(otherRunId, "G2B_CAPABILITY_REPORT", FAILED_AT.plusSeconds(9))
        }.isInstanceOf(DataAccessException::class.java)

        assertThatThrownBy {
            val otherRunId = insertPendingRun(accountId, "ADMIN_REFRESH", null, insertCompany("2222222228"))
            jdbc.update(
                """
                INSERT INTO company_profile_enrichment_steps
                    (id, run_id, step_type, status, attempt_count, next_attempt_at,
                     lease_owner, lease_until, last_attempt_started_at, last_failure_category,
                     completed_at, created_at, updated_at)
                VALUES (?, ?, 'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE', 'PROCESSING', 1, NULL,
                        ?, NULL, ?, NULL, NULL, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                otherRunId,
                LEASE_OWNER,
                STARTED_AT,
                CREATED_AT,
                STARTED_AT,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `terminal step은 failure category와 completed timestamp 조합을 강제한다`() {
        val accountId = insertAccount()
        val runId = insertPendingRun(accountId, "SIGNUP", insertConnection(accountId), null)
        insertTerminalStep(runId, "NARA_REGISTERED_INDUSTRIES", "SUCCESS", null, COMPLETED_AT)
        insertTerminalStep(runId, "G2B_CAPABILITY_REPORT", "IDENTITY_MISMATCH", "IDENTITY_MISMATCH", COMPLETED_AT)

        assertThatThrownBy {
            val otherRunId = insertPendingRun(accountId, "ADMIN_REFRESH", null, insertCompany())
            insertTerminalStep(otherRunId, "NARA_REGISTERED_INDUSTRIES", "PERMANENT_FAILURE", null, COMPLETED_AT)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            val otherRunId = insertPendingRun(accountId, "ADMIN_REFRESH", null, insertCompany("2222222228"))
            insertTerminalStep(otherRunId, "NARA_REGISTERED_INDUSTRIES", "NO_DATA", null, COMPLETED_AT.plusSeconds(1))
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertPendingRun(
        accountId: Long,
        triggerType: String,
        connectionId: UUID?,
        companyId: Long?,
    ): UUID {
        val runId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, account_business_connection_id, company_id, requested_by_account_id,
                 trigger_type, status, total_steps, completed_steps,
                 started_at, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'PENDING', 3, 0, NULL, NULL, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            companyId,
            accountId,
            triggerType,
            CREATED_AT,
            CREATED_AT,
        )
        return runId
    }

    private fun insertPendingStep(
        runId: UUID,
        stepType: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, next_attempt_at,
                 lease_owner, lease_until, last_attempt_started_at, last_failure_category,
                 completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'PENDING', 0, ?, NULL, NULL, NULL, NULL, NULL, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            stepType,
            CREATED_AT,
            CREATED_AT,
            CREATED_AT,
        )
    }

    private fun insertTransientFailureStep(
        runId: UUID,
        stepType: String,
        nextAttemptAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, next_attempt_at,
                 lease_owner, lease_until, last_attempt_started_at, last_failure_category,
                 completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'TRANSIENT_FAILURE', 2, ?, NULL, NULL, ?, 'UPSTREAM_UNAVAILABLE', NULL, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            stepType,
            nextAttemptAt,
            STARTED_AT,
            CREATED_AT,
            FAILED_AT,
        )
    }

    private fun insertTerminalStep(
        runId: UUID,
        stepType: String,
        status: String,
        failureCategory: String?,
        completedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, next_attempt_at,
                 lease_owner, lease_until, last_attempt_started_at, last_failure_category,
                 completed_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 1, NULL, NULL, NULL, ?, ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            stepType,
            status,
            STARTED_AT,
            failureCategory,
            completedAt,
            CREATED_AT,
            COMPLETED_AT,
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "profile-foundation-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertConnection(accountId: Long): UUID {
        jdbc.update(
            """
            INSERT INTO business_identities (business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            """.trimIndent(),
            SIGNUP_BUSINESS_NUMBER,
            CREATED_AT,
            CREATED_AT,
        )
        val connectionId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            accountId,
            SIGNUP_BUSINESS_NUMBER,
            CREATED_AT,
            CREATED_AT,
            CREATED_AT,
        )
        return connectionId
    }

    private fun insertCompany(businessNumber: String = REFRESH_BUSINESS_NUMBER): Long {
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name, verification_status)
                    VALUES ('CONSTRUCTION', '프로필 테스트 회사', ?, '대표자', 'LEGACY')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                ),
            )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number, status, verified_company_id, created_at, updated_at)
            VALUES (?, 'VERIFIED', ?, ?, ?)
            """.trimIndent(),
            businessNumber,
            companyId,
            CREATED_AT,
            CREATED_AT,
        )
        return companyId
    }

    private fun indexes(tableName: String): List<String> =
        jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname='public' AND tablename=?",
            String::class.java,
            tableName,
        )

    private fun constraintDefinitions(tableName: String): List<String> =
        jdbc.queryForList(
            """
            SELECT pg_get_constraintdef(constraint_row.oid)
            FROM pg_constraint constraint_row
            JOIN pg_class table_row ON table_row.oid = constraint_row.conrelid
            WHERE table_row.relname = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"
        const val SIGNUP_BUSINESS_NUMBER = "1234567891"
        const val REFRESH_BUSINESS_NUMBER = "1111111119"
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
        val STARTED_AT: OffsetDateTime = CREATED_AT.plusSeconds(1)
        val FAILED_AT: OffsetDateTime = STARTED_AT.plusSeconds(1)
        val COMPLETED_AT: OffsetDateTime = FAILED_AT.plusSeconds(1)
        val LEASE_OWNER: UUID = UUID.fromString("40000000-0000-0000-0000-000000000077")

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class SignupEnrichmentCompatibilityMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var dataSource: DriverManagerDataSource

    @BeforeEach
    fun setUp() {
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        migrateTo60()
    }

    @Test
    fun `V61은 active connection을 legacy terminal 여부와 무관하게 pending signup run으로 backfill한다`() {
        val pendingConnection = insertConnection(insertAccount(), "1234567891")
        val terminalConnection = insertConnection(insertAccount(), "1111111119")
        val pendingJob = insertLegacyJob(pendingConnection, "PROCESSING")
        val terminalJob = insertLegacyJob(terminalConnection, "SUCCEEDED")

        migrateAll()

        assertSignupBackfill(pendingConnection)
        assertSignupBackfill(terminalConnection)
        assertThat(jobStatus(pendingJob)).isEqualTo("CANCELLED")
        assertThat(jobStatus(terminalJob)).isEqualTo("SUCCEEDED")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_enrichment_steps WHERE status='PENDING'",
                Long::class.java,
            ),
        ).isEqualTo(6)
    }

    @Test
    fun `V61은 connection 역사 전체에서 SIGNUP run을 한 건만 허용한다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId, "1234567891")
        migrateAll()

        assertThatThrownBy {
            jdbc.update(
                """
                INSERT INTO company_profile_enrichment_runs
                    (id, account_business_connection_id, requested_by_account_id, trigger_type,
                     status, total_steps, completed_steps, created_at, updated_at)
                VALUES (?, ?, ?, 'SIGNUP', 'PENDING', 3, 0, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                connectionId,
                accountId,
                NOW.plusSeconds(1),
                NOW.plusSeconds(1),
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `V61은 active number-only connection의 cancelled signup run을 재사용하지 않는다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId, "1234567891")
        insertSignupRun(accountId, connectionId, "CANCELLED", STEP_TYPES)

        assertThatThrownBy(::migrateAll)
            .isInstanceOf(FlywayException::class.java)
            .rootCause()
            .hasMessageContaining("cannot reuse a cancelled signup enrichment run")
    }

    @Test
    fun `V61은 active signup run의 exact 세 step 집합이 아니면 거부한다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId, "1234567891")
        insertSignupRun(accountId, connectionId, "PENDING", STEP_TYPES.take(2))

        assertThatThrownBy(::migrateAll)
            .isInstanceOf(FlywayException::class.java)
            .rootCause()
            .hasMessageContaining("must have the exact three steps")
    }

    private fun assertSignupBackfill(connectionId: UUID) {
        val run =
            jdbc.queryForMap(
                """
                SELECT id, status, total_steps, completed_steps
                FROM company_profile_enrichment_runs
                WHERE account_business_connection_id=? AND trigger_type='SIGNUP'
                """.trimIndent(),
                connectionId,
            )
        assertThat(run).containsEntry("status", "PENDING").containsEntry("total_steps", 3).containsEntry("completed_steps", 0)
        assertThat(
            jdbc.queryForList(
                "SELECT step_type FROM company_profile_enrichment_steps WHERE run_id=? ORDER BY step_type",
                String::class.java,
                run["id"],
            ),
        ).containsExactly(
            "G2B_CAPABILITY_REPORT",
            "NARA_REGISTERED_INDUSTRIES",
            "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
        )
    }

    private fun migrateTo60() {
        val flyway =
            Flyway
                .configure()
                .dataSource(dataSource)
                .locations(MIGRATION_LOCATION)
                .cleanDisabled(false)
                .load()
        flyway.clean()
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(MIGRATION_LOCATION)
            .target("60")
            .load()
            .migrate()
    }

    private fun migrateAll() {
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(MIGRATION_LOCATION)
            .load()
            .migrate()
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                "signup-migration-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertConnection(
        accountId: Long,
        businessNumber: String,
    ): UUID {
        jdbc.update(
            "INSERT INTO business_identities(business_number, status, created_at, updated_at) VALUES (?, 'UNVERIFIED', ?, ?)",
            businessNumber,
            NOW,
            NOW,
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
            businessNumber,
            NOW,
            NOW,
            NOW,
        )
        return connectionId
    }

    private fun insertLegacyJob(
        connectionId: UUID,
        status: String,
    ): UUID {
        val jobId = UUID.randomUUID()
        if (status == "PROCESSING") {
            jdbc.update(
                """
                INSERT INTO account_business_connection_enrichment_jobs
                    (id, connection_id, status, attempt_count, lease_owner, lease_until,
                     last_attempt_started_at, created_at, updated_at)
                VALUES (?, ?, 'PROCESSING', 1, ?, ?, ?, ?, ?)
                """.trimIndent(),
                jobId,
                connectionId,
                UUID.randomUUID(),
                NOW.plusMinutes(1),
                NOW.plusSeconds(1),
                NOW,
                NOW.plusSeconds(1),
            )
        } else {
            jdbc.update(
                """
                INSERT INTO account_business_connection_enrichment_jobs
                    (id, connection_id, status, attempt_count, last_attempt_started_at,
                     completed_at, created_at, updated_at)
                VALUES (?, ?, 'SUCCEEDED', 1, ?, ?, ?, ?)
                """.trimIndent(),
                jobId,
                connectionId,
                NOW.plusSeconds(1),
                NOW.plusSeconds(2),
                NOW,
                NOW.plusSeconds(2),
            )
        }
        return jobId
    }

    private fun insertSignupRun(
        accountId: Long,
        connectionId: UUID,
        status: String,
        stepTypes: List<String>,
    ) {
        val runId = UUID.randomUUID()
        val cancelled = status == "CANCELLED"
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, account_business_connection_id, requested_by_account_id, trigger_type,
                 status, total_steps, completed_steps, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'SIGNUP', ?, 3, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            accountId,
            status,
            if (cancelled) 3 else 0,
            NOW.plusSeconds(1).takeIf { cancelled },
            NOW,
            if (cancelled) NOW.plusSeconds(1) else NOW,
        )
        stepTypes.forEach { stepType ->
            jdbc.update(
                """
                INSERT INTO company_profile_enrichment_steps
                    (id, run_id, step_type, status, attempt_count, next_attempt_at,
                     completed_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                runId,
                stepType,
                if (cancelled) "CANCELLED" else "PENDING",
                NOW.takeUnless { cancelled },
                NOW.plusSeconds(1).takeIf { cancelled },
                NOW,
                if (cancelled) NOW.plusSeconds(1) else NOW,
            )
        }
    }

    private fun jobStatus(jobId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id=?",
                String::class.java,
                jobId,
            ),
        )

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
        val STEP_TYPES =
            listOf(
                "NARA_REGISTERED_INDUSTRIES",
                "G2B_CAPABILITY_REPORT",
                "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
            )

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}

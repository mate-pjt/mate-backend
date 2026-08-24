package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyProfileWorkerLifecycleMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var dataSource: DriverManagerDataSource

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(64)
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `V64은 cross-admin ledger와 G2B snapshot shape 및 expired attempt index를 강제한다`() {
        val companyId = insertCompany("7012345679")
        val adminA = insertAccount()
        val adminB = insertAccount()
        insertMembership(adminA, companyId)
        insertMembership(adminB, companyId)
        val runId = insertPendingRun(adminA, companyId)

        insertRequest(adminA, UUID.randomUUID(), companyId, runId)
        insertRequest(adminB, UUID.randomUUID(), companyId, runId)
        assertThat(count("company_profile_enrichment_run_requests")).isEqualTo(2)

        val snapshotId = insertProcessedSnapshot(LocalDate.of(2026, 8, 13), "a".repeat(64))
        assertThatThrownBy { insertSuccessfulG2bStep(runId, null) }
            .isInstanceOf(DataAccessException::class.java)
        insertSuccessfulG2bStep(runId, snapshotId)

        val staleIndex =
            jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname='idx_company_profile_enrichment_steps_stale_lease'",
                String::class.java,
            )
        assertThat(staleIndex).contains("lease_until", "attempt_count", "INCLUDE (run_id)", "'PROCESSING'")
    }

    @Test
    fun `V64 backfill은 최신 authoritative snapshot 한 건과 활성 등록 회사 upper bound만 사용한다`() {
        migrateTo63()
        val companyId = insertCompany("7112345678")
        val accountId = insertLegacyAccount()
        insertMembership(accountId, companyId)
        val older = insertProcessedSnapshot(LocalDate.of(2026, 8, 12), "b".repeat(64))
        val latest = insertProcessedSnapshot(LocalDate.of(2026, 8, 13), "c".repeat(64))

        migrateAll()

        assertThat(count("company_profile_report_projection_jobs")).isEqualTo(1)
        assertThat(
            jdbc.queryForMap(
                "SELECT snapshot_id, target_company_id_upper_bound FROM company_profile_report_projection_jobs",
            ),
        ).containsEntry("snapshot_id", latest)
            .containsEntry("target_company_id_upper_bound", companyId)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_report_projection_jobs WHERE snapshot_id=?",
                Long::class.java,
                older,
            ),
        ).isZero()
    }

    @Test
    fun `활성 등록 회사가 없는 backfill job은 upper bound 0으로 생성된다`() {
        migrateTo63()
        val snapshotId = insertProcessedSnapshot(LocalDate.of(2026, 8, 13), "d".repeat(64))

        migrateAll()

        assertThat(
            jdbc.queryForMap(
                "SELECT snapshot_id, target_company_id_upper_bound, cursor_company_id, status FROM company_profile_report_projection_jobs",
            ),
        ).containsEntry("snapshot_id", snapshotId)
            .containsEntry("target_company_id_upper_bound", 0L)
            .containsEntry("cursor_company_id", 0L)
            .containsEntry("status", "PENDING")
    }

    @Test
    fun `report job row lifecycle은 lease pair attempt와 failure code shape를 강제한다`() {
        val snapshotId = insertProcessedSnapshot(LocalDate.of(2026, 8, 13), "e".repeat(64))
        assertThatThrownBy {
            jdbc.update(
                """
                INSERT INTO company_profile_report_projection_jobs
                    (id, snapshot_id, status, target_company_id_upper_bound, cursor_company_id,
                     page_attempt_count, lease_version, next_attempt_at, lease_owner, lease_until,
                     processed_company_count, failed_company_count, created_at, updated_at)
                VALUES (?, ?, 'PROCESSING', 0, 0, 1, 1, NULL, ?, NULL, 0, 0, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                snapshotId,
                UUID.randomUUID(),
                NOW,
                NOW,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun migrateTo63() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(62)
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(MIGRATION_LOCATION)
            .target("63")
            .load()
            .migrate()
    }

    private fun migrateAll() =
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(MIGRATION_LOCATION)
            .load()
            .migrate()

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                "worker-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertLegacyAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                "worker-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', 'worker-test', ?, 'representative', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_memberships(account_id, company_id, role, status, joined_at, created_at, updated_at)
            VALUES (?, ?, 'ADMIN', 'ACTIVE', ?, ?, ?)
            """.trimIndent(),
            accountId,
            companyId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertPendingRun(
        accountId: Long,
        companyId: Long,
    ): UUID {
        val runId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, company_id, requested_by_account_id, trigger_type, status, total_steps,
                 completed_steps, created_at, updated_at)
            VALUES (?, ?, ?, 'ADMIN_REFRESH', 'PENDING', 3, 0, ?, ?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
        )
        return runId
    }

    private fun insertRequest(
        accountId: Long,
        key: UUID,
        companyId: Long,
        runId: UUID,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_run_requests
                (requested_by_account_id, idempotency_key, company_id, run_id, created_at)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            key,
            companyId,
            runId,
            NOW,
        )
    }

    private fun insertSuccessfulG2bStep(
        runId: UUID,
        snapshotId: UUID?,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, next_attempt_at, lease_owner,
                 lease_until, last_attempt_started_at, last_failure_category, report_snapshot_id,
                 completed_at, created_at, updated_at)
            VALUES (?, ?, 'G2B_CAPABILITY_REPORT', 'SUCCESS', 1, NULL, NULL, NULL, ?, NULL, ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            NOW,
            snapshotId,
            NOW.plusSeconds(1),
            NOW.minusSeconds(1),
            NOW.plusSeconds(1),
        )
    }

    private fun insertProcessedSnapshot(
        snapshotDate: LocalDate,
        digest: String,
    ): UUID {
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, failure_row_count, duplicate_row_count, company_count,
                 uploaded_at, processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', 'UI-ADOAAA-010R', ?, 'synthetic.tsv', ?, 'PROCESSED',
                    1, 1, 0, 0, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            snapshotDate,
            digest,
            NOW.minusSeconds(2),
            NOW.minusSeconds(1),
            NOW,
            NOW.minusSeconds(2),
            NOW,
        )
        return snapshotId
    }

    private fun count(table: String): Long = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table", Long::class.java))

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}

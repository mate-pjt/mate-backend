package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

@Testcontainers
class NaraCompanyIndustryMigrationTest {
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(64)
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `V65 representative baseline은 active primary가 정확히 하나일 때만 SELECTED다`() {
        val zeroPrimaryCompany = insertCompany()
        val onePrimaryCompany = insertCompany()
        val multiplePrimaryCompany = insertCompany()
        val firstIndustryId = industryId("4989")
        val secondIndustryId = industryId("4991")
        val selectedMembershipId = insertCompanyIndustry(onePrimaryCompany, firstIndustryId, true)

        jdbc.execute("DROP INDEX uq_company_industries_active_primary")
        insertCompanyIndustry(multiplePrimaryCompany, firstIndustryId, true)
        insertCompanyIndustry(multiplePrimaryCompany, secondIndustryId, true)

        migrateV65()

        assertThat(representativeState(zeroPrimaryCompany))
            .containsEntry("representative_status", "UNDETERMINED")
            .containsEntry("selected_company_industry_id", null)
        assertThat(representativeState(onePrimaryCompany))
            .containsEntry("representative_status", "SELECTED")
            .containsEntry("selected_company_industry_id", selectedMembershipId)
        assertThat(representativeState(multiplePrimaryCompany))
            .containsEntry("representative_status", "UNDETERMINED")
            .containsEntry("selected_company_industry_id", null)
    }

    @Test
    fun `V65 legacy baseline은 confirmer와 외부 provenance 없이 유효하다`() {
        val companyId = insertCompany()
        val membershipId = insertCompanyIndustry(companyId, industryId("4989"), true)

        migrateV65()

        assertThat(
            jdbc.queryForMap(
                """
                SELECT action, value_source, source_run_id, source_step_id,
                       source_observation_id, confirmed_by_account_id
                FROM company_industry_history WHERE company_industry_id=?
                """.trimIndent(),
                membershipId,
            ),
        ).containsEntry("action", "LEGACY_BASELINE")
            .containsEntry("value_source", "USER_CONFIRMED")
            .containsEntry("source_run_id", null)
            .containsEntry("source_step_id", null)
            .containsEntry("source_observation_id", null)
            .containsEntry("confirmed_by_account_id", null)

        jdbc.update(
            """
            UPDATE company_industry_history
            SET valid_to=valid_from + INTERVAL '1 second'
            WHERE company_industry_id=? AND valid_to IS NULL
            """.trimIndent(),
            membershipId,
        )
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                INSERT INTO company_industry_history
                    (company_industry_id, company_id, industry_id, action,
                     before_active, after_active, before_primary, after_primary,
                     resulting_version, value_source, valid_from, created_at)
                VALUES (?, ?, ?, 'ADD', FALSE, TRUE, FALSE, FALSE,
                        2, 'USER_CONFIRMED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """.trimIndent(),
                membershipId,
                companyId,
                industryId("4989"),
            )
        }
    }

    @Test
    fun `V65은 NARA source를 seed 없이 허용하고 report와 NARA proposal source XOR를 강제한다`() {
        migrateV65()

        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM industry_reference_mappings WHERE source_system='NARA_COMPANY'",
                Long::class.java,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                """
                SELECT check_clause FROM information_schema.check_constraints
                WHERE constraint_name='chk_industry_reference_mappings_source_system'
                """.trimIndent(),
                String::class.java,
            ),
        ).contains("NARA_COMPANY")

        val fixture = insertProcessingRunFixture(insertCompany())
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_type, source_run_id, source_step_id,
                 status, version, detected_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', ?, ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            fixture.companyId,
            fixture.runId,
            fixture.stepId,
            fixture.now,
            fixture.now,
            fixture.now,
        )
        val invalidFixture = insertProcessingRunFixture(insertCompany())
        val validSnapshotId = insertProcessedSnapshot()
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                INSERT INTO company_profile_change_proposals
                    (id, company_id, source_type, source_run_id, source_step_id,
                     source_snapshot_id, status, version, detected_at, created_at, updated_at)
                VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', ?, ?, ?, 'PENDING', 1, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                invalidFixture.companyId,
                invalidFixture.runId,
                invalidFixture.stepId,
                validSnapshotId,
                invalidFixture.now,
                invalidFixture.now,
                invalidFixture.now,
            )
        }
    }

    @Test
    fun `V65 INDUSTRY typed payload와 source별 supersession lifecycle을 강제한다`() {
        migrateV65()
        val companyId = insertCompany()
        val fixture = insertProcessingRunFixture(companyId)
        val industryId = industryId("4989")
        val observationId = insertIndustryObservation(fixture, industryId)
        val naraProposalId = insertNaraProposal(fixture)
        val membershipItemId = UUID.randomUUID()
        insertIndustryMembershipItem(
            naraProposalId,
            companyId,
            membershipItemId,
            industryId,
            observationId,
            "a".repeat(64),
            fixture.now,
        )
        insertIndustryRepresentativeItem(
            naraProposalId,
            companyId,
            industryId,
            observationId,
            "b".repeat(64),
            fixture.now,
        )

        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                INSERT INTO company_profile_change_proposal_items
                    (id, proposal_id, company_id, field_type, action, target_key,
                     industry_item_type, industry_id, before_industry_present, after_industry_present,
                     before_representative_status, expected_target_version,
                     source_industry_observation_id, after_value, status, created_at, updated_at)
                VALUES (?, ?, ?, 'INDUSTRY', 'ADD', ?, 'MEMBERSHIP', ?, FALSE, TRUE,
                        'NONE', 0, ?, '{"present":true}', 'PENDING', ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                naraProposalId,
                companyId,
                "c".repeat(64),
                industryId,
                observationId,
                fixture.now,
                fixture.now,
            )
        }

        val snapshotId = insertProcessedSnapshot()
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                UPDATE company_profile_change_proposal_items
                SET status='SUPERSEDED', superseded_by_snapshot_id=?, updated_at=?
                WHERE id=?
                """.trimIndent(),
                snapshotId,
                fixture.now.plusSeconds(1),
                membershipItemId,
            )
        }
        assertThat(
            jdbc.update(
                """
                UPDATE company_profile_change_proposal_items
                SET status='SUPERSEDED', superseded_by_run_id=?, updated_at=?
                WHERE id=?
                """.trimIndent(),
                fixture.runId,
                fixture.now.plusSeconds(1),
                membershipItemId,
            ),
        ).isEqualTo(1)

        val report = insertReportProposalFixture(companyId)
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                UPDATE company_profile_change_proposal_items
                SET status='SUPERSEDED', superseded_by_run_id=?, updated_at=?
                WHERE id=?
                """.trimIndent(),
                fixture.runId,
                fixture.now.plusSeconds(1),
                report.itemId,
            )
        }
        assertThat(
            jdbc.update(
                """
                UPDATE company_profile_change_proposal_items
                SET status='SUPERSEDED', superseded_by_snapshot_id=?, updated_at=?
                WHERE id=?
                """.trimIndent(),
                report.snapshotId,
                fixture.now.plusSeconds(1),
                report.itemId,
            ),
        ).isEqualTo(1)
    }

    private fun representativeState(companyId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            """
            SELECT representative_status, selected_company_industry_id
            FROM company_industry_representative_states WHERE company_id=?
            """.trimIndent(),
            companyId,
        )

    private fun insertProcessingRunFixture(companyId: Long): RunFixture {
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
            now,
            now.minusSeconds(1),
            now,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, lease_owner, lease_until,
                 last_attempt_started_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', 'PROCESSING', 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            UUID.randomUUID(),
            now.plusMinutes(1),
            now,
            now.minusSeconds(1),
            now,
        )
        return RunFixture(companyId, runId, stepId, now)
    }

    private fun insertCompany(): Long {
        val businessNumber = nextBusinessNumber()
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                    VALUES ('CONSTRUCTION', 'migration-company', ?, 'representative', 'LEGACY') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                ),
            )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number, status, verified_company_id, created_at, updated_at)
            VALUES (?, 'VERIFIED', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """.trimIndent(),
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
                "nara-migration-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertProcessedSnapshot(): UUID {
        val id = UUID.randomUUID()
        val now = OffsetDateTime.parse("2026-08-15T00:00:00Z")
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, company_count, uploaded_at,
                 processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', ?, DATE '2026-08-14', 'synthetic.tsv', ?, 'PROCESSED',
                    1, 1, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            "nara-migration-${UUID.randomUUID()}",
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
            now,
            now,
            now,
            now,
            now,
        )
        return id
    }

    private fun insertIndustryObservation(
        fixture: RunFixture,
        industryId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_industry_observations
                    (run_id, step_id, registration_order, raw_industry_code, raw_industry_name,
                     representative, normalized_source_name, resolution_status, resolution_kind,
                     matched_industry_id, observed_at, created_at)
                VALUES (?, ?, 1, '4989', '지반조성ㆍ포장공사업', TRUE, '지반조성포장공사업',
                        'RESOLVED', 'CURRENT_CODE', ?, ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                fixture.runId,
                fixture.stepId,
                industryId,
                fixture.now,
                fixture.now,
            ),
        )

    private fun insertNaraProposal(fixture: RunFixture): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_type, source_run_id, source_step_id,
                 status, version, detected_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', ?, ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            id,
            fixture.companyId,
            fixture.runId,
            fixture.stepId,
            fixture.now,
            fixture.now,
            fixture.now,
        )
        return id
    }

    private fun insertIndustryMembershipItem(
        proposalId: UUID,
        companyId: Long,
        itemId: UUID,
        industryId: Long,
        observationId: Long,
        targetKey: String,
        occurredAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposal_items
                (id, proposal_id, company_id, field_type, action, target_key,
                 industry_item_type, industry_id, before_industry_present, after_industry_present,
                 expected_target_version, source_industry_observation_id,
                 after_value, status, created_at, updated_at)
            VALUES (?, ?, ?, 'INDUSTRY', 'ADD', ?, 'MEMBERSHIP', ?, FALSE, TRUE,
                    0, ?, '{"present":true}', 'PENDING', ?, ?)
            """.trimIndent(),
            itemId,
            proposalId,
            companyId,
            targetKey,
            industryId,
            observationId,
            occurredAt,
            occurredAt,
        )
    }

    private fun insertIndustryRepresentativeItem(
        proposalId: UUID,
        companyId: Long,
        industryId: Long,
        observationId: Long,
        targetKey: String,
        occurredAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposal_items
                (id, proposal_id, company_id, field_type, action, target_key,
                 industry_item_type, before_representative_status, after_representative_status,
                 after_representative_industry_id, expected_target_version,
                 source_industry_observation_id, before_value, after_value,
                 status, created_at, updated_at)
            VALUES (?, ?, ?, 'INDUSTRY', 'UPDATE', ?, 'REPRESENTATIVE_STATE',
                    'UNDETERMINED', 'SELECTED', ?, 1, ?,
                    '{"status":"UNDETERMINED"}', '{"status":"SELECTED"}',
                    'PENDING', ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            proposalId,
            companyId,
            targetKey,
            industryId,
            observationId,
            occurredAt,
            occurredAt,
        )
    }

    private fun insertReportProposalFixture(companyId: Long): ReportProposalFixture {
        val snapshotId = UUID.randomUUID()
        val now = OffsetDateTime.parse("2026-08-15T00:00:00Z")
        val businessNumber =
            requireNotNull(
                jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId),
            )
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, company_count, uploaded_at,
                 processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', ?, DATE '2026-08-14', 'synthetic.tsv', ?, 'PROCESSED',
                    1, 1, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            "report-proposal-${UUID.randomUUID()}",
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
            now,
            now,
            now,
            now,
            now,
        )
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO procurement_company_report_companies(snapshot_id, business_number, created_at)
                    VALUES (?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    now,
                ),
            )
        val observationId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO procurement_company_certification_observations
                        (report_company_id, source_row_number, certification_type,
                         raw_value, normalized_status, created_at)
                    VALUES (?, 1, 'WOMEN_OWNED', 'Y', 'YES', ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    reportCompanyId,
                    now,
                ),
            )
        val proposalId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_type, source_snapshot_id, status, version,
                 detected_at, created_at, updated_at)
            VALUES (?, ?, 'G2B_REPORT', ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            companyId,
            snapshotId,
            now,
            now,
            now,
        )
        val itemId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposal_items
                (id, proposal_id, company_id, field_type, action, target_key,
                 certification_type, after_certification_status, expected_target_version,
                 source_certification_observation_id, after_value, status, created_at, updated_at)
            VALUES (?, ?, ?, 'PUBLIC_CERTIFICATION', 'ADD', ?, 'WOMEN_OWNED', 'YES', 0,
                    ?, '{"status":"YES"}', 'PENDING', ?, ?)
            """.trimIndent(),
            itemId,
            proposalId,
            companyId,
            "d".repeat(64),
            observationId,
            now,
            now,
        )
        return ReportProposalFixture(snapshotId, itemId)
    }

    private fun insertCompanyIndustry(
        companyId: Long,
        industryId: Long,
        primary: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_industries(company_id, industry_id, is_primary)
                VALUES (?, ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                companyId,
                industryId,
                primary,
            ),
        )

    private fun industryId(code: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun migrateV65() {
        flyway(null).migrate()
    }

    private fun flyway(target: String?): Flyway {
        val configuration =
            Flyway
                .configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .cleanDisabled(false)
        if (target != null) configuration.target(target)
        return configuration.load()
    }

    private fun nextBusinessNumber(): String = sequence.getAndIncrement().toString().padStart(10, '0')

    private data class RunFixture(
        val companyId: Long,
        val runId: UUID,
        val stepId: UUID,
        val now: OffsetDateTime,
    )

    private data class ReportProposalFixture(
        val snapshotId: UUID,
        val itemId: UUID,
    )

    private companion object {
        @Container
        val postgres: PostgreSQLContainer =
            kr.co.mate.mate_api.SharedPostgresTestServers.migration.container

        val sequence = AtomicLong(7_000_000_000L)
    }
}

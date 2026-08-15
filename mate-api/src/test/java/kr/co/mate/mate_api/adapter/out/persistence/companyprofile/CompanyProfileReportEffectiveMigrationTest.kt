package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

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
import org.testcontainers.utility.DockerImageName
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyProfileReportEffectiveMigrationTest {
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        val flyway = flyway("62")
        flyway.clean()
        flyway.migrate()
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `V63은 stable effective history provenance cursor proposal schema만 추가한다`() {
        migrateV63()

        val tables =
            jdbc.queryForList(
                """
                SELECT table_name FROM information_schema.tables
                WHERE table_schema='public'
                  AND (table_name LIKE 'company_construction_capability%'
                    OR table_name LIKE 'company_public_certification%'
                    OR table_name LIKE 'company_profile_change%'
                    OR table_name='company_profile_report_projection_states')
                ORDER BY table_name
                """.trimIndent(),
                String::class.java,
            )
        assertThat(tables).containsExactly(
            "company_construction_capability_entries",
            "company_construction_capability_entry_history",
            "company_construction_capability_provenances",
            "company_profile_change_proposal_items",
            "company_profile_change_proposals",
            "company_profile_report_projection_states",
            "company_public_certification_provenances",
            "company_public_certification_value_history",
            "company_public_certification_values",
        )
        val capabilityColumns = columns("company_construction_capability_entries")
        assertThat(capabilityColumns)
            .contains("representative_license", "is_active", "version", "assessment_year")
            .doesNotContain("representative_status", "selected")
        assertThat(columns("company_construction_capability_entry_history")).contains("confirmed_by_account_id")
        assertThat(columns("company_public_certification_value_history")).contains("confirmed_by_account_id")
        assertThat(indexes("company_profile_change_proposal_items"))
            .contains("uq_profile_items_active_pending_target")
    }

    @Test
    fun `V63 company industry dedupe는 primary row와 duplicate history를 보존하고 모두 USER_CONFIRMED다`() {
        val companyId = insertCompany()
        val industryId = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val nonPrimaryId = insertCompanyIndustry(companyId, industryId, false)
        val primaryId = insertCompanyIndustry(companyId, industryId, true)

        migrateV63()

        val rows =
            jdbc.queryForList(
                """
                SELECT id, is_primary, deleted_at IS NULL AS active, value_source, version
                FROM company_industries WHERE company_id=? AND industry_id=? ORDER BY id
                """.trimIndent(),
                companyId,
                industryId,
            )
        assertThat(rows).hasSize(2)
        assertThat(rows.single { it["id"] == primaryId })
            .containsEntry("is_primary", true)
            .containsEntry("active", true)
            .containsEntry("value_source", "USER_CONFIRMED")
        assertThat(rows.single { it["id"] == nonPrimaryId })
            .containsEntry("active", false)
            .containsEntry("value_source", "USER_CONFIRMED")
        assertThat(rows.map { it["version"] }).containsOnly(1L)
    }

    @Test
    fun `V63 effective와 history는 세 source의 올바른 provenance confirmer shape을 허용한다`() {
        migrateV63()
        val fixture = insertAuditFixture()
        val sources = listOf("AUTO_INITIAL", "ADMIN_ACCEPTED_EXTERNAL", "ADMIN_MANUAL")
        val certificationTypes = listOf("WOMEN_OWNED", "DISABLED_OWNED", "SOCIAL_ENTERPRISE")

        sources.forEachIndexed { index, source ->
            val hasExternalSource = source != "ADMIN_MANUAL"
            val confirmerId = fixture.accountId.takeIf { source != "AUTO_INITIAL" }
            val capabilityId =
                insertCapabilityEffective(
                    fixture,
                    source,
                    hasExternalSource,
                    confirmerId,
                    "shape-$index",
                )
            insertCapabilityHistory(fixture, capabilityId, source, hasExternalSource, confirmerId, "shape-$index")

            val certificationId =
                insertCertificationEffective(
                    fixture,
                    certificationTypes[index],
                    source,
                    hasExternalSource,
                    confirmerId,
                )
            insertCertificationHistory(fixture, certificationId, certificationTypes[index], source, hasExternalSource, confirmerId)
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_construction_capability_entries", Long::class.java)).isEqualTo(3)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_construction_capability_entry_history", Long::class.java)).isEqualTo(3)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_public_certification_values", Long::class.java)).isEqualTo(3)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_public_certification_value_history", Long::class.java)).isEqualTo(3)
    }

    @Test
    fun `V63 effective와 history는 source와 confirmer가 교차된 shape을 거부한다`() {
        migrateV63()

        assertThrows<DataIntegrityViolationException> {
            val fixture = insertAuditFixture()
            insertCapabilityEffective(fixture, "AUTO_INITIAL", true, fixture.accountId, "invalid-auto")
        }
        assertThrows<DataIntegrityViolationException> {
            val fixture = insertAuditFixture()
            insertCapabilityEffective(fixture, "ADMIN_ACCEPTED_EXTERNAL", true, null, "invalid-accepted")
        }
        assertThrows<DataIntegrityViolationException> {
            val fixture = insertAuditFixture()
            insertCertificationEffective(fixture, "WOMEN_OWNED", "ADMIN_MANUAL", true, fixture.accountId)
        }
        assertThrows<DataIntegrityViolationException> {
            val fixture = insertAuditFixture()
            val capabilityId = insertCapabilityEffective(fixture, "AUTO_INITIAL", true, null, "history-parent")
            insertCapabilityHistory(
                fixture,
                capabilityId,
                "ADMIN_ACCEPTED_EXTERNAL",
                true,
                null,
                "history-parent",
            )
        }
        assertThrows<DataIntegrityViolationException> {
            val fixture = insertAuditFixture()
            val certificationId =
                insertCertificationEffective(fixture, "SOCIAL_ENTERPRISE", "AUTO_INITIAL", true, null)
            insertCertificationHistory(
                fixture,
                certificationId,
                "SOCIAL_ENTERPRISE",
                "AUTO_INITIAL",
                true,
                fixture.accountId,
            )
        }
    }

    @Test
    fun `V63 proposal display JSON은 4096 bytes 이내 object만 허용한다`() {
        migrateV63()
        val fixture = insertAuditFixture()
        val proposalId = insertProposal(fixture)

        insertProposalItem(fixture, proposalId, "a".repeat(64), "{\"display\":\"bounded\"}")
        assertThrows<DataIntegrityViolationException> {
            insertProposalItem(fixture, proposalId, "b".repeat(64), "{\"display\":\"${"x".repeat(4097)}\"}")
        }

        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_change_proposal_items WHERE proposal_id=?",
                Long::class.java,
                proposalId,
            ),
        ).isEqualTo(1)
    }

    private fun insertAuditFixture(): AuditFixture {
        val companyId = insertCompany()
        val accountId = insertAccount()
        val industryId = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val businessNumber =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT business_number FROM companies WHERE id=?",
                    String::class.java,
                    companyId,
                ),
            )
        val snapshotId = UUID.randomUUID()
        val now = OffsetDateTime.parse("2026-01-01T00:00:00Z")
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, company_count, uploaded_at, processing_started_at,
                 processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', ?, ?, 'shape-synthetic.tsv', ?, 'PROCESSED',
                    1, 1, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            "shape-${UUID.randomUUID()}",
            LocalDate.of(2026, 1, 1),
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
                    INSERT INTO procurement_company_report_companies
                        (snapshot_id, business_number, created_at)
                    VALUES (?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    now,
                ),
            )
        val capabilityObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO procurement_company_capability_observations
                        (report_company_id, source_row_number, row_fingerprint, raw_industry_name,
                         normalized_source_name, raw_amount_text, amount_krw, raw_representative_license,
                         representative_license, mapping_status, target_industry_id, created_at)
                    VALUES (?, 1, ?, '토공사업', '토공사업', '100', 100, 'Y', TRUE,
                            'CURRENT_NAME', ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    reportCompanyId,
                    "c".repeat(64),
                    industryId,
                    now,
                ),
            )
        val certificationObservationIds =
            listOf("WOMEN_OWNED", "DISABLED_OWNED", "SOCIAL_ENTERPRISE").associateWith { type ->
                requireNotNull(
                    jdbc.queryForObject(
                        """
                        INSERT INTO procurement_company_certification_observations
                            (report_company_id, source_row_number, certification_type, raw_value,
                             normalized_status, created_at)
                        VALUES (?, 1, ?, 'Y', 'YES', ?) RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        reportCompanyId,
                        type,
                        now,
                    ),
                )
            }
        return AuditFixture(
            companyId = companyId,
            accountId = accountId,
            industryId = industryId,
            snapshotId = snapshotId,
            snapshotDate = LocalDate.of(2026, 1, 1),
            capabilityObservationId = capabilityObservationId,
            certificationObservationIds = certificationObservationIds,
            now = now,
        )
    }

    private fun insertCapabilityEffective(
        fixture: AuditFixture,
        valueSource: String,
        hasExternalSource: Boolean,
        confirmerId: Long?,
        normalizedSourceName: String,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entries
                (id, company_id, display_industry_id, normalized_source_name, assessment_subject_name,
                 amount_krw, representative_license, source_snapshot_date, value_source,
                 source_snapshot_id, source_observation_id, version, is_active,
                 confirmed_by_account_id, confirmed_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 'shape-subject', 100, TRUE, ?, ?, ?, ?, 1, TRUE, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            fixture.companyId,
            fixture.industryId,
            normalizedSourceName,
            fixture.snapshotDate.takeIf { hasExternalSource },
            valueSource,
            fixture.snapshotId.takeIf { hasExternalSource },
            fixture.capabilityObservationId.takeIf { hasExternalSource },
            confirmerId,
            fixture.now,
            fixture.now,
            fixture.now,
        )
        return id
    }

    private fun insertCapabilityHistory(
        fixture: AuditFixture,
        capabilityId: UUID,
        valueSource: String,
        hasExternalSource: Boolean,
        confirmerId: Long?,
        normalizedSourceName: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entry_history
                (capability_entry_id, company_id, display_industry_id, normalized_source_name,
                 action, after_amount_krw, after_representative_license, resulting_version,
                 value_source, source_snapshot_id, source_observation_id, confirmed_by_account_id,
                 valid_from, created_at)
            VALUES (?, ?, ?, ?, 'ADD', 100, TRUE, 1, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            capabilityId,
            fixture.companyId,
            fixture.industryId,
            normalizedSourceName,
            valueSource,
            fixture.snapshotId.takeIf { hasExternalSource },
            fixture.capabilityObservationId.takeIf { hasExternalSource },
            confirmerId,
            fixture.now,
            fixture.now,
        )
    }

    private fun insertCertificationEffective(
        fixture: AuditFixture,
        certificationType: String,
        valueSource: String,
        hasExternalSource: Boolean,
        confirmerId: Long?,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_public_certification_values
                (id, company_id, certification_type, certification_status, value_source,
                 source_snapshot_id, source_observation_id, source_snapshot_date, version, is_active,
                 confirmed_by_account_id, confirmed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'YES', ?, ?, ?, ?, 1, TRUE, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            fixture.companyId,
            certificationType,
            valueSource,
            fixture.snapshotId.takeIf { hasExternalSource },
            fixture.certificationObservationIds.getValue(certificationType).takeIf { hasExternalSource },
            fixture.snapshotDate.takeIf { hasExternalSource },
            confirmerId,
            fixture.now,
            fixture.now,
            fixture.now,
        )
        return id
    }

    private fun insertCertificationHistory(
        fixture: AuditFixture,
        certificationId: UUID,
        certificationType: String,
        valueSource: String,
        hasExternalSource: Boolean,
        confirmerId: Long?,
    ) {
        jdbc.update(
            """
            INSERT INTO company_public_certification_value_history
                (certification_value_id, company_id, certification_type, action, after_status,
                 resulting_version, value_source, source_snapshot_id, source_observation_id,
                 confirmed_by_account_id, valid_from, created_at)
            VALUES (?, ?, ?, 'ADD', 'YES', 1, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            certificationId,
            fixture.companyId,
            certificationType,
            valueSource,
            fixture.snapshotId.takeIf { hasExternalSource },
            fixture.certificationObservationIds.getValue(certificationType).takeIf { hasExternalSource },
            confirmerId,
            fixture.now,
            fixture.now,
        )
    }

    private fun insertProposal(fixture: AuditFixture): UUID {
        val proposalId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_snapshot_id, status, version, detected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            fixture.companyId,
            fixture.snapshotId,
            fixture.now,
            fixture.now,
            fixture.now,
        )
        return proposalId
    }

    private fun insertProposalItem(
        fixture: AuditFixture,
        proposalId: UUID,
        targetKey: String,
        afterValue: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposal_items
                (id, proposal_id, company_id, field_type, action, target_key, display_industry_id,
                 normalized_source_name, after_amount_krw, after_representative_license,
                 expected_target_version, source_capability_observation_id, after_value, status,
                 created_at, updated_at)
            VALUES (?, ?, ?, 'CAPABILITY_AMOUNT', 'ADD', ?, ?, ?, 100, TRUE, 0, ?,
                    CAST(? AS JSONB), 'PENDING', ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            proposalId,
            fixture.companyId,
            targetKey,
            fixture.industryId,
            "proposal-${targetKey.first()}",
            fixture.capabilityObservationId,
            afterValue,
            fixture.now,
            fixture.now,
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                "shape-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun migrateV63() {
        flyway("63").migrate()
    }

    private fun flyway(target: String): Flyway =
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .target(target)
            .cleanDisabled(false)
            .load()

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', 'migration-test', ?, '대표자', 'LEGACY')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                UUID
                    .randomUUID()
                    .toString()
                    .filter(Char::isDigit)
                    .padEnd(10, '1')
                    .take(10),
            ),
        )

    private fun insertCompanyIndustry(
        companyId: Long,
        industryId: Long,
        primary: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_industries(company_id, industry_id, is_primary) VALUES (?, ?, ?) RETURNING id",
                Long::class.java,
                companyId,
                industryId,
                primary,
            ),
        )

    private fun columns(table: String): List<String> =
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_schema='public' AND table_name=?",
            String::class.java,
            table,
        )

    private fun indexes(table: String): List<String> =
        jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname='public' AND tablename=?",
            String::class.java,
            table,
        )

    private companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }

    private data class AuditFixture(
        val companyId: Long,
        val accountId: Long,
        val industryId: Long,
        val snapshotId: UUID,
        val snapshotDate: LocalDate,
        val capabilityObservationId: Long,
        val certificationObservationIds: Map<String, Long>,
        val now: OffsetDateTime,
    )
}

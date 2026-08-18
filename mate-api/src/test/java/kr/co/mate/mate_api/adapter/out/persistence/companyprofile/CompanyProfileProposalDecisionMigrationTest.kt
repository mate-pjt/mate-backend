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
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyProfileProposalDecisionMigrationTest {
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(68)
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        flyway("69").migrate()
    }

    @Test
    fun `V69 item version과 proposal 조회 index를 추가한다`() {
        assertThat(
            jdbc.queryForObject(
                "SELECT column_default FROM information_schema.columns WHERE table_name='company_profile_change_proposal_items' AND column_name='version'",
                String::class.java,
            ),
        ).contains("1")
        assertThat(
            jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname='idx_profile_proposals_company_status_detected'",
                String::class.java,
            ),
        ).contains("company_id", "status", "detected_at DESC", "id DESC")
        assertThrows<DataIntegrityViolationException> {
            val fixture = reportFixture()
            val proposalId = insertReportProposal(fixture)
            jdbc.update(
                "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key,display_industry_id,normalized_source_name,after_amount_krw,expected_target_version,source_capability_observation_id,status,version,created_at,updated_at) VALUES (?,?,?,'CAPABILITY_AMOUNT','ADD',?,?, '토공사업',100,0,?,'PENDING',0,?,?)",
                UUID.randomUUID(),
                proposalId,
                fixture.companyId,
                "a".repeat(64),
                fixture.industryId,
                fixture.capabilityObservationId,
                NOW,
                NOW,
            )
        }
    }

    @Test
    fun `V69 report accepted ADD와 REMOVE provenance shape은 valid와 invalid를 구분한다`() {
        val fixture = reportFixture()
        val activeCapability = insertCapability(fixture, active = true, observationId = fixture.capabilityObservationId, suffix = "active")
        val removedCapability = insertCapability(fixture, active = false, observationId = null, suffix = "removed")
        insertCapabilityHistory(fixture, activeCapability, "ADD", fixture.capabilityObservationId, "active")
        insertCapabilityHistory(fixture, removedCapability, "REMOVE", null, "removed")
        val activeCertification = insertCertification(fixture, "WOMEN_OWNED", true, fixture.certificationObservationId)
        val removedCertification = insertCertification(fixture, "DISABLED_OWNED", false, null)
        insertCertificationHistory(fixture, activeCertification, "WOMEN_OWNED", "ADD", fixture.certificationObservationId)
        insertCertificationHistory(fixture, removedCertification, "DISABLED_OWNED", "REMOVE", null)

        assertThrows<DataIntegrityViolationException> {
            insertCapability(fixture, active = false, observationId = fixture.capabilityObservationId, suffix = "invalid")
        }
        assertThrows<DataIntegrityViolationException> {
            insertCertification(fixture, "SOCIAL_ENTERPRISE", false, fixture.certificationObservationId)
        }
        assertThrows<DataIntegrityViolationException> {
            insertCapabilityHistory(fixture, activeCapability, "REMOVE", fixture.capabilityObservationId, "bad-history", 2L)
        }
        assertThrows<DataIntegrityViolationException> {
            insertCertificationHistory(fixture, activeCertification, "WOMEN_OWNED", "REMOVE", fixture.certificationObservationId, 2L)
        }
    }

    @Test
    fun `V69 NARA REMOVE와 representative NONE shape은 observation 부재만 허용한다`() {
        val fixture = naraFixture()
        val validMembership = insertAcceptedMembership(fixture, deleted = true, observationId = null)
        insertMembershipHistory(fixture, validMembership, "REMOVE", null)
        insertRepresentativeState(fixture, "NONE", null)
        insertRepresentativeHistory(fixture, "NONE", null)

        assertThrows<DataIntegrityViolationException> {
            insertAcceptedMembership(fixture.copy(companyId = insertCompany()), deleted = true, observationId = fixture.observationId)
        }
        assertThrows<DataIntegrityViolationException> {
            insertMembershipHistory(fixture, validMembership, "REMOVE", fixture.observationId, 2L)
        }
        assertThrows<DataIntegrityViolationException> {
            insertRepresentativeState(fixture.copy(companyId = insertCompany()), "NONE", fixture.observationId)
        }
        assertThrows<DataIntegrityViolationException> {
            insertRepresentativeHistory(fixture.copy(companyId = insertCompany()), "NONE", fixture.observationId)
        }
    }

    private fun reportFixture(): ReportFixture {
        val companyId = insertCompany()
        val accountId = insertAccount()
        val industryId = industryId()
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
            snapshotId,
            "v63-${UUID.randomUUID()}",
            LocalDate.of(2026, 1, 1),
            "a".repeat(64),
            NOW,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val businessNumber = jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId)
        val reportCompanyId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    NOW,
                ),
            )
        val capabilityObservationId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint,raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,raw_representative_license,representative_license,mapping_status,target_industry_id,created_at) VALUES (?,1,?,'토공사업','토공사업','100',100,'Y',TRUE,'CURRENT_NAME',?,?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    "b".repeat(64),
                    industryId,
                    NOW,
                ),
            )
        val certificationObservationId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,1,'WOMEN_OWNED','Y','YES',?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    NOW,
                ),
            )
        return ReportFixture(companyId, accountId, industryId, snapshotId, capabilityObservationId, certificationObservationId)
    }

    private fun insertCapability(
        f: ReportFixture,
        active: Boolean,
        observationId: Long?,
        suffix: String,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,source_snapshot_date,value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_by_account_id,confirmed_at,deactivated_at,created_at,updated_at) VALUES (?,?,?,?,'토공사',100,?,'ADMIN_ACCEPTED_EXTERNAL',?,?,1,?,?,?, ?,?,?)",
                id,
                f.companyId,
                f.industryId,
                "토공사업-$suffix",
                LocalDate.of(2026, 1, 1),
                f.snapshotId,
                observationId,
                active,
                f.accountId,
                NOW,
                if (active) null else NOW,
                NOW,
                NOW,
            )
        }

    private fun insertCapabilityHistory(
        f: ReportFixture,
        id: UUID,
        action: String,
        observationId: Long?,
        suffix: String,
        version: Long = 1L,
    ) {
        jdbc.update(
            "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,before_amount_krw,after_amount_krw,resulting_version,value_source,source_snapshot_id,source_observation_id,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,?,?,?,?,?, 'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?)",
            id,
            f.companyId,
            f.industryId,
            "토공사업-$suffix",
            action,
            if (action == "REMOVE") 100 else null,
            if (action == "ADD") 100 else null,
            version,
            f.snapshotId,
            observationId,
            f.accountId,
            NOW,
            NOW,
        )
    }

    private fun insertCertification(
        f: ReportFixture,
        type: String,
        active: Boolean,
        observationId: Long?,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_by_account_id,confirmed_at,deactivated_at,created_at,updated_at) VALUES (?,?,?,'YES','ADMIN_ACCEPTED_EXTERNAL',?,?,?,1,?,?,?, ?,?,?)",
                id,
                f.companyId,
                type,
                f.snapshotId,
                observationId,
                LocalDate.of(2026, 1, 1),
                active,
                f.accountId,
                NOW,
                if (active) null else NOW,
                NOW,
                NOW,
            )
        }

    private fun insertCertificationHistory(
        f: ReportFixture,
        id: UUID,
        type: String,
        action: String,
        observationId: Long?,
        version: Long = 1L,
    ) {
        jdbc.update(
            "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,before_status,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,?,?,?,?,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?)",
            id,
            f.companyId,
            type,
            action,
            if (action == "REMOVE") "YES" else null,
            if (action == "ADD") "YES" else null,
            version,
            f.snapshotId,
            observationId,
            f.accountId,
            NOW,
            NOW,
        )
    }

    private fun naraFixture(): NaraFixture {
        val companyId = insertCompany()
        val accountId = insertAccount()
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)",
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        listOf("NARA_REGISTERED_INDUSTRIES", "G2B_CAPABILITY_REPORT", "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE").forEachIndexed {
            index,
            type,
            ->
            val status = if (index == 0) "SUCCESS" else "NO_DATA"
            jdbc.update(
                "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,?,?,1,?,?,?,?)",
                if (index ==
                    0
                ) {
                    stepId
                } else {
                    UUID.randomUUID()
                },
                runId,
                type,
                status,
                NOW,
                NOW,
                NOW,
                NOW,
            )
        }
        val observationId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO company_industry_observations(run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at) VALUES (?,?,1,'4989','토공사업',TRUE,'토공사업','RESOLVED','CURRENT_CODE',?,?,?) RETURNING id",
                    Long::class.java,
                    runId,
                    stepId,
                    industryId(),
                    NOW,
                    NOW,
                ),
            )
        return NaraFixture(companyId, accountId, runId, stepId, observationId, industryId())
    }

    private fun insertAcceptedMembership(
        f: NaraFixture,
        deleted: Boolean,
        observationId: Long?,
    ): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,source_run_id,source_step_id,source_observation_id,created_at,updated_at,deleted_at) VALUES (?,?,FALSE,'ADMIN_ACCEPTED_EXTERNAL',?, ?,1,?,?,?, ?,?,?) RETURNING id",
                Long::class.java,
                f.companyId,
                f.industryId,
                f.accountId,
                NOW,
                f.runId,
                f.stepId,
                observationId,
                NOW,
                NOW,
                if (deleted) NOW else null,
            ),
        )

    private fun insertMembershipHistory(
        f: NaraFixture,
        membershipId: Long,
        action: String,
        observationId: Long?,
        version: Long = 1L,
    ) {
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?, ?,TRUE,FALSE,FALSE,FALSE,?,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?,?)",
            membershipId,
            f.companyId,
            f.industryId,
            action,
            version,
            f.runId,
            f.stepId,
            observationId,
            f.accountId,
            NOW,
            NOW,
        )
    }

    private fun insertRepresentativeState(
        f: NaraFixture,
        status: String,
        observationId: Long?,
    ) {
        jdbc.update(
            "INSERT INTO company_industry_representative_states(company_id,representative_status,version,value_source,source_run_id,source_step_id,source_observation_id,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,1,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?,?,?)",
            f.companyId,
            status,
            f.runId,
            f.stepId,
            observationId,
            f.accountId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertRepresentativeHistory(
        f: NaraFixture,
        status: String,
        observationId: Long?,
    ) {
        jdbc.update(
            "INSERT INTO company_industry_representative_history(company_id,action,before_status,after_status,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,confirmed_by_account_id,valid_from,created_at) VALUES (?,'UPDATE','UNDETERMINED',?,1,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?,?)",
            f.companyId,
            status,
            f.runId,
            f.stepId,
            observationId,
            f.accountId,
            NOW,
            NOW,
        )
    }

    private fun insertReportProposal(f: ReportFixture): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_snapshot_id,status,version,detected_at,created_at,updated_at) VALUES (?,?,'G2B_REPORT',?,'PENDING',1,?,?,?)",
                id,
                f.companyId,
                f.snapshotId,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertCompany(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','v63',?,'representative','LEGACY') RETURNING id",
                Long::class.java,
                UUID
                    .randomUUID()
                    .toString()
                    .filter(Char::isDigit)
                    .padEnd(10, '1')
                    .take(10),
            ),
        )

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,password_hash,status) VALUES (?,'encoded','ACTIVE') RETURNING id",
                Long::class.java,
                "v63-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun industryId(): Long = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private fun flyway(target: String): Flyway =
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .target(target)
            .cleanDisabled(false)
            .load()

    private data class ReportFixture(
        val companyId: Long,
        val accountId: Long,
        val industryId: Long,
        val snapshotId: UUID,
        val capabilityObservationId: Long,
        val certificationObservationId: Long,
    )

    private data class NaraFixture(
        val companyId: Long,
        val accountId: Long,
        val runId: UUID,
        val stepId: UUID,
        val observationId: Long,
        val industryId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")

        @Container @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}

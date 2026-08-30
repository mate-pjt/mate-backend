package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyAutomaticProfileInvalidationWriterTest {
    @Autowired private lateinit var industryWriter: CompanyAutomaticIndustryInvalidationWriter

    @Autowired private lateinit var g2bWriter: CompanyAutomaticG2bProfileInvalidationWriter

    @Autowired private lateinit var runWriter: CompanyActiveAdminRefreshCancellationWriter

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionTemplate: TransactionTemplate

    @AfterEach
    fun cleanFixtures() {
        val companyScope =
            "SELECT id FROM companies WHERE company_name IN " +
                "('admin-cancellation','other-admin-cancellation','industry-reset','other-industry-cursor','g2b-reset')"
        val runScope =
            "SELECT id FROM company_profile_enrichment_runs WHERE company_id IN ($companyScope) OR " +
                "requested_by_account_id IN (SELECT id FROM accounts WHERE email LIKE 'profile-reset-%')"
        val snapshotScope = "SELECT id FROM procurement_company_report_snapshots WHERE report_name LIKE 'reset-%'"
        val reportCompanyScope = "SELECT id FROM procurement_company_report_companies WHERE snapshot_id IN ($snapshotScope)"
        jdbc.update(
            "DELETE FROM company_construction_capability_provenances WHERE capability_entry_id IN " +
                "(SELECT id FROM company_construction_capability_entries WHERE company_id IN ($companyScope))",
        )
        jdbc.update("DELETE FROM company_construction_capability_entry_history WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_construction_capability_entries WHERE company_id IN ($companyScope)")
        jdbc.update(
            "DELETE FROM company_public_certification_provenances WHERE certification_value_id IN " +
                "(SELECT id FROM company_public_certification_values WHERE company_id IN ($companyScope))",
        )
        jdbc.update("DELETE FROM company_public_certification_value_history WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_public_certification_values WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_provenances WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_representative_history WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_representative_states WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_history WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industries WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_projection_states WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_profile_report_projection_states WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_observations WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_steps WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_runs WHERE id IN ($runScope)")
        jdbc.update("DELETE FROM procurement_company_certification_observations WHERE report_company_id IN ($reportCompanyScope)")
        jdbc.update("DELETE FROM procurement_company_capability_observations WHERE report_company_id IN ($reportCompanyScope)")
        jdbc.update("DELETE FROM procurement_company_report_companies WHERE snapshot_id IN ($snapshotScope)")
        jdbc.update("DELETE FROM procurement_company_report_snapshots WHERE id IN ($snapshotScope)")
        jdbc.update(
            "WITH removed AS (" +
                "DELETE FROM account_business_connections WHERE account_id IN " +
                "(SELECT id FROM accounts WHERE email LIKE 'profile-reset-%') RETURNING business_number) " +
                "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM removed)",
        )
        jdbc.update(
            "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM companies WHERE id IN ($companyScope))",
        )
        jdbc.update("DELETE FROM companies WHERE id IN ($companyScope)")
        jdbc.update("DELETE FROM accounts WHERE email LIKE 'profile-reset-%'")
    }

    @Test
    fun `자동 업종과 대표 선택만 이력으로 해제하고 수동 업종과 근거는 보존한다`() {
        val fixture = industryFixture()

        val first = inTransaction { industryWriter.invalidate(dsl, fixture.companyId, NOW) }
        val second = inTransaction { industryWriter.invalidate(dsl, fixture.companyId, NOW.plusSeconds(1)) }

        assertThat(first).isEqualTo(CompanyAutomaticIndustryInvalidationResult(1, true, true))
        assertThat(second).isEqualTo(CompanyAutomaticIndustryInvalidationResult(0, false, false))
        assertThat(
            jdbc.queryForMap(
                "SELECT deleted_at,is_primary,value_source,source_observation_id FROM company_industries WHERE id=?",
                fixture.autoMembershipId,
            ),
        ).containsEntry("is_primary", false)
            .containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_observation_id", fixture.observationId)
        assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM company_industries WHERE id=?",
                Boolean::class.java,
                fixture.manualMembershipId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForMap(
                "SELECT representative_status,selected_company_industry_id,value_source,source_run_id " +
                    "FROM company_industry_representative_states WHERE company_id=?",
                fixture.companyId,
            ),
        ).containsEntry("representative_status", "UNDETERMINED")
            .containsEntry("selected_company_industry_id", null)
            .containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_run_id", fixture.runId)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_history WHERE company_industry_id=? AND action='REMOVE'",
                Long::class.java,
                fixture.autoMembershipId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_representative_history WHERE company_id=? AND after_status='UNDETERMINED'",
                Long::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_provenances WHERE company_industry_id=?",
                Long::class.java,
                fixture.autoMembershipId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_projection_states WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_projection_states WHERE company_id=?",
                Long::class.java,
                fixture.otherCompanyId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `자동 공사역량과 기업인증만 닫고 수동값과 조회 근거 및 회사 설정을 보존한다`() {
        val fixture = g2bFixture()

        val first = inTransaction { g2bWriter.invalidate(dsl, fixture.companyId, NOW) }
        val second = inTransaction { g2bWriter.invalidate(dsl, fixture.companyId, NOW.plusSeconds(1)) }

        assertThat(first).isEqualTo(CompanyAutomaticG2bProfileInvalidationResult(1, 1, true))
        assertThat(second).isEqualTo(CompanyAutomaticG2bProfileInvalidationResult(0, 0, false))
        assertThat(
            jdbc.queryForObject(
                "SELECT is_active FROM company_construction_capability_entries WHERE id=?",
                Boolean::class.java,
                fixture.autoCapabilityId,
            ),
        ).isFalse()
        assertThat(
            jdbc.queryForObject(
                "SELECT is_active FROM company_construction_capability_entries WHERE id=?",
                Boolean::class.java,
                fixture.manualCapabilityId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT is_active FROM company_public_certification_values WHERE id=?",
                Boolean::class.java,
                fixture.autoCertificationId,
            ),
        ).isFalse()
        assertThat(
            jdbc.queryForObject(
                "SELECT is_active FROM company_public_certification_values WHERE id=?",
                Boolean::class.java,
                fixture.acceptedCertificationId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history WHERE capability_entry_id=? AND action='REMOVE'",
                Long::class.java,
                fixture.autoCapabilityId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_value_history WHERE certification_value_id=? AND action='REMOVE'",
                Long::class.java,
                fixture.autoCertificationId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_provenances WHERE capability_entry_id=?",
                Long::class.java,
                fixture.autoCapabilityId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_provenances WHERE certification_value_id=?",
                Long::class.java,
                fixture.autoCertificationId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_report_projection_states WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT preferred_bid_notice_amount_range FROM companies WHERE id=?",
                String::class.java,
                fixture.companyId,
            ),
        ).isEqualTo("BELOW_100_MILLION")
    }

    @Test
    fun `진행 중인 관리자 조회만 취소하고 가입 조회와 완료된 관리자 조회는 보존한다`() {
        val companyId = insertCompany("admin-cancellation")
        val accountId = insertAccount()
        val activeRun = insertAdminRun(companyId, accountId, "RUNNING", completedSteps = 1)
        val terminalRun = insertAdminRun(companyId, accountId, "COMPLETED", completedSteps = 3)
        val signupRun = insertSignupRun(accountId)
        val otherCompanyId = insertCompany("other-admin-cancellation")
        val otherCompanyRun = insertAdminRun(otherCompanyId, accountId, "RUNNING", completedSteps = 1)

        val first = inTransaction { runWriter.cancel(dsl, companyId, NOW) }
        val second = inTransaction { runWriter.cancel(dsl, companyId, NOW.plusSeconds(1)) }

        assertThat(first.cancelledRuns).isEqualTo(1)
        assertThat(first.cancelledSteps).isEqualTo(2)
        assertThat(second).isEqualTo(CompanyActiveAdminRefreshCancellationResult(0, 0))
        assertThat(status("company_profile_enrichment_runs", activeRun)).isEqualTo("CANCELLED")
        assertThat(status("company_profile_enrichment_runs", terminalRun)).isEqualTo("COMPLETED")
        assertThat(status("company_profile_enrichment_runs", signupRun)).isEqualTo("PENDING")
        assertThat(status("company_profile_enrichment_runs", otherCompanyRun)).isEqualTo("RUNNING")
        assertThat(
            jdbc.queryForList("SELECT status FROM company_profile_enrichment_steps WHERE run_id=?", String::class.java, otherCompanyRun),
        ).contains("PENDING", "PROCESSING")
        assertThat(
            jdbc.queryForList(
                "SELECT status FROM company_profile_enrichment_steps WHERE run_id=? ORDER BY id",
                String::class.java,
                activeRun,
            ),
        ).containsExactlyInAnyOrder("SUCCESS", "CANCELLED", "CANCELLED")
    }

    private fun industryFixture(): IndustryFixture {
        val companyId = insertCompany("industry-reset")
        val accountId = insertAccount()
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        insertCompletedRun(companyId, accountId, runId, stepId, "NARA_REGISTERED_INDUSTRIES")
        val industryIds = jdbc.queryForList("SELECT id FROM industries ORDER BY id LIMIT 2", Long::class.java)
        val industryId = requireNotNull(industryIds.getOrNull(0))
        val manualIndustryId = requireNotNull(industryIds.getOrNull(1))
        val observationId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_industry_observations(run_id,step_id,observed_at,registration_order," +
                        "raw_industry_code,raw_industry_name,representative,normalized_source_name,resolution_status," +
                        "resolution_kind,matched_industry_id,created_at) " +
                        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id",
                    Long::class.java,
                    runId,
                    stepId,
                    BASE,
                    1,
                    "4989",
                    "자동 업종",
                    true,
                    "자동업종",
                    "RESOLVED",
                    "CURRENT_CODE",
                    industryId,
                    BASE,
                ),
            )
        val autoId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,source_run_id,source_step_id,source_observation_id,version,confirmed_at,created_at,updated_at) VALUES (?,?,TRUE,'AUTO_INITIAL',?,?,?,1,?,?,?) RETURNING id",
                    Long::class.java,
                    companyId,
                    industryId,
                    runId,
                    stepId,
                    observationId,
                    BASE,
                    BASE,
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,TRUE,1,'AUTO_INITIAL',?,?,?,?,?)",
            autoId,
            companyId,
            industryId,
            runId,
            stepId,
            observationId,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_industry_provenances(company_industry_id,company_id,source_run_id,source_step_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?,?)",
            autoId,
            companyId,
            runId,
            stepId,
            observationId,
            BASE,
            BASE,
        )
        val manualId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,version,confirmed_at,created_at,updated_at) VALUES (?,?,FALSE,'USER_CONFIRMED',1,?,?,?) RETURNING id",
                    Long::class.java,
                    companyId,
                    manualIndustryId,
                    BASE,
                    BASE,
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,FALSE,1,'USER_CONFIRMED',?,?,?)",
            manualId,
            companyId,
            manualIndustryId,
            accountId,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_industry_representative_states(company_id,representative_status,selected_company_industry_id,version,value_source,source_run_id,source_step_id,source_observation_id,confirmed_at,created_at,updated_at) VALUES (?,'SELECTED',?,1,'AUTO_INITIAL',?,?,?,?,?,?)",
            companyId,
            autoId,
            runId,
            stepId,
            observationId,
            BASE,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_industry_representative_history(company_id,action,after_status,after_selected_company_industry_id,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,valid_from,created_at) VALUES (?,'INITIAL','SELECTED',?,1,'AUTO_INITIAL',?,?,?,?,?)",
            companyId,
            autoId,
            runId,
            stepId,
            observationId,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_industry_projection_states(company_id,source,last_run_id,last_step_id,observed_at,version,created_at,updated_at) VALUES (?,'NARA_REGISTERED_INDUSTRIES',?,?,?,1,?,?)",
            companyId,
            runId,
            stepId,
            BASE,
            BASE,
            BASE,
        )
        val otherCompanyId = insertCompany("other-industry-cursor")
        val otherRunId = UUID.randomUUID()
        val otherStepId = UUID.randomUUID()
        insertCompletedRun(otherCompanyId, accountId, otherRunId, otherStepId, "NARA_REGISTERED_INDUSTRIES")
        jdbc.update(
            "INSERT INTO company_industry_projection_states(company_id,source,last_run_id,last_step_id,observed_at,version,created_at,updated_at) VALUES (?,'NARA_REGISTERED_INDUSTRIES',?,?,?,1,?,?)",
            otherCompanyId,
            otherRunId,
            otherStepId,
            BASE,
            BASE,
            BASE,
        )
        return IndustryFixture(companyId, runId, observationId, autoId, manualId, otherCompanyId)
    }

    private fun g2bFixture(): G2bFixture {
        val companyId = insertCompany("g2b-reset", "BELOW_100_MILLION")
        val accountId = insertAccount()
        val snapshotId = UUID.randomUUID()
        val capabilityObservationId = insertSnapshotAndCapabilityObservation(snapshotId)
        val displayIndustryId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT target_industry_id FROM procurement_company_capability_observations WHERE id=?",
                    Long::class.java,
                    capabilityObservationId,
                ),
            )
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM procurement_company_report_companies WHERE snapshot_id=?",
                    Long::class.java,
                    snapshotId,
                ),
            )
        val certificationObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,1,'WOMEN_OWNED','Y','YES',?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    BASE,
                ),
            )
        val acceptedObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,2,'DISABLED_OWNED','Y','YES',?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    BASE,
                ),
            )
        val autoCapabilityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,representative_license,source_snapshot_date,value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,?,'자동','자동',100,TRUE,?,'AUTO_INITIAL',?,?,1,TRUE,?,?,?)",
            autoCapabilityId,
            companyId,
            displayIndustryId,
            LocalDate.of(2026, 1, 1),
            snapshotId,
            capabilityObservationId,
            BASE,
            BASE,
            BASE,
        )
        val autoHistoryId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,after_amount_krw,after_representative_license,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,'자동','ADD',100,TRUE,1,'AUTO_INITIAL',?,?,?,?) RETURNING id",
                    Long::class.java,
                    autoCapabilityId,
                    companyId,
                    displayIndustryId,
                    snapshotId,
                    capabilityObservationId,
                    BASE,
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_construction_capability_provenances(capability_entry_id,capability_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            autoCapabilityId,
            autoHistoryId,
            snapshotId,
            capabilityObservationId,
            BASE,
            BASE,
        )
        val manualCapabilityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,?,'수동','수동',200,'ADMIN_MANUAL',1,TRUE,?,?,?,?)",
            manualCapabilityId,
            companyId,
            displayIndustryId,
            accountId,
            BASE,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,after_amount_krw,resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,'수동','ADD',200,1,'ADMIN_MANUAL',?,?,?)",
            manualCapabilityId,
            companyId,
            displayIndustryId,
            accountId,
            BASE,
            BASE,
        )
        val certificationId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,'WOMEN_OWNED','YES','AUTO_INITIAL',?,?,?,1,TRUE,?,?,?)",
            certificationId,
            companyId,
            snapshotId,
            certificationObservationId,
            LocalDate.of(2026, 1, 1),
            BASE,
            BASE,
            BASE,
        )
        val certificationHistoryId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,'WOMEN_OWNED','ADD','YES',1,'AUTO_INITIAL',?,?,?,?) RETURNING id",
                    Long::class.java,
                    certificationId,
                    companyId,
                    snapshotId,
                    certificationObservationId,
                    BASE,
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            certificationId,
            certificationHistoryId,
            snapshotId,
            certificationObservationId,
            BASE,
            BASE,
        )
        val acceptedCertificationId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,'DISABLED_OWNED','YES','ADMIN_ACCEPTED_EXTERNAL',?,?,?,1,TRUE,?,?,?,?)",
            acceptedCertificationId,
            companyId,
            snapshotId,
            acceptedObservationId,
            LocalDate.of(2026, 1, 1),
            accountId,
            BASE,
            BASE,
            BASE,
        )
        val acceptedHistoryId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,'DISABLED_OWNED','ADD','YES',1,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?) RETURNING id",
                    Long::class.java,
                    acceptedCertificationId,
                    companyId,
                    snapshotId,
                    acceptedObservationId,
                    accountId,
                    BASE,
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            acceptedCertificationId,
            acceptedHistoryId,
            snapshotId,
            acceptedObservationId,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_profile_report_projection_states(company_id,source,last_snapshot_id,last_snapshot_date,last_snapshot_processed_at,version,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,?,1,?,?)",
            companyId,
            snapshotId,
            LocalDate.of(2026, 1, 1),
            BASE,
            BASE,
            BASE,
        )
        return G2bFixture(companyId, autoCapabilityId, manualCapabilityId, certificationId, acceptedCertificationId)
    }

    private fun insertSnapshotAndCapabilityObservation(snapshotId: UUID): Long {
        val businessNumber = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,'reset.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
            snapshotId,
            "reset-${UUID.randomUUID()}",
            LocalDate.of(2026, 1, 1),
            "a".repeat(64),
            BASE,
            BASE,
            BASE,
            BASE,
            BASE,
        )
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    BASE,
                ),
            )
        val targetIndustryId = requireNotNull(jdbc.queryForObject("SELECT id FROM industries ORDER BY id LIMIT 1", Long::class.java))
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint,raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,raw_representative_license,representative_license,mapping_status,target_industry_id,created_at) VALUES (?,1,?,'자동','자동','100',100,'Y',TRUE,'CURRENT_NAME',?,?) RETURNING id",
                Long::class.java,
                reportCompanyId,
                UUID
                    .randomUUID()
                    .toString()
                    .replace("-", "")
                    .repeat(2),
                targetIndustryId,
                BASE,
            ),
        )
    }

    private fun insertAdminRun(
        companyId: Long,
        accountId: Long,
        status: String,
        completedSteps: Int,
    ): UUID {
        val runId = UUID.randomUUID()
        val terminal = status == "COMPLETED"
        jdbc
            .update(
                "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,'ADMIN_REFRESH',?,3,?,?,?,?,?)",
                runId,
                companyId,
                accountId,
                status,
                completedSteps,
                BASE,
                BASE
                    .takeIf {
                        terminal
                    },
                BASE.minusSeconds(1),
                BASE,
            )
        insertStep(runId, "NARA_REGISTERED_INDUSTRIES", "SUCCESS")
        insertStep(runId, "G2B_CAPABILITY_REPORT", if (terminal) "NO_DATA" else "PENDING")
        insertStep(runId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", if (terminal) "NO_DATA" else "PROCESSING")
        return runId
    }

    private fun insertSignupRun(accountId: Long): UUID {
        val number = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            number,
            BASE,
            BASE,
        )
        val connectionId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO account_business_connections(id,account_id,business_number,status,source,connected_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE','NUMBER_ONLY',?,?,?)",
            connectionId,
            accountId,
            number,
            BASE,
            BASE,
            BASE,
        )
        val runId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,account_business_connection_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,created_at,updated_at) VALUES (?,?,?,'SIGNUP','PENDING',3,0,?,?)",
            runId,
            connectionId,
            accountId,
            BASE,
            BASE,
        )
        return runId
    }

    private fun insertCompletedRun(
        companyId: Long,
        accountId: Long,
        runId: UUID,
        stepId: UUID,
        stepType: String,
    ) {
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)",
            runId,
            companyId,
            accountId,
            BASE,
            BASE,
            BASE.minusSeconds(1),
            BASE,
        )
        insertStep(runId, stepType, "SUCCESS", stepId)
    }

    private fun insertStep(
        runId: UUID,
        type: String,
        status: String,
        id: UUID = UUID.randomUUID(),
    ) {
        when (status) {
            "PENDING" ->
                jdbc.update(
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,next_attempt_at,created_at,updated_at) VALUES (?,?,?,? ,0,?,?,?)",
                    id,
                    runId,
                    type,
                    status,
                    BASE,
                    BASE,
                    BASE,
                )
            "PROCESSING" ->
                jdbc.update(
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,lease_owner,lease_until,last_attempt_started_at,created_at,updated_at) VALUES (?,?,?,? ,1,?,?,?,?,?)",
                    id,
                    runId,
                    type,
                    status,
                    UUID.randomUUID(),
                    BASE.plusMinutes(1),
                    BASE,
                    BASE.minusSeconds(1),
                    BASE,
                )
            else ->
                jdbc.update(
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,?,? ,1,?,?,?,?)",
                    id,
                    runId,
                    type,
                    status,
                    BASE,
                    BASE,
                    BASE.minusSeconds(1),
                    BASE,
                )
        }
    }

    private fun insertCompany(
        name: String,
        preference: String? = null,
    ): Long {
        val businessNumber = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            BASE,
            BASE,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,preferred_bid_notice_amount_range,created_at,updated_at) VALUES ('CONSTRUCTION',?,?, '대표','LEGACY',?,?,?) RETURNING id",
                Long::class.java,
                name,
                businessNumber,
                preference,
                BASE,
                BASE,
            ),
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "profile-reset-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun status(
        table: String,
        id: UUID,
    ): String = requireNotNull(jdbc.queryForObject("SELECT status FROM $table WHERE id=?", String::class.java, id))

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '5')
            .take(10)

    private fun <T> inTransaction(block: () -> T): T = requireNotNull(transactionTemplate.execute { block() })

    private data class IndustryFixture(
        val companyId: Long,
        val runId: UUID,
        val observationId: Long,
        val autoMembershipId: Long,
        val manualMembershipId: Long,
        val otherCompanyId: Long,
    )

    private data class G2bFixture(
        val companyId: Long,
        val autoCapabilityId: UUID,
        val manualCapabilityId: UUID,
        val autoCertificationId: UUID,
        val acceptedCertificationId: UUID,
    )

    private companion object {
        val BASE: OffsetDateTime = OffsetDateTime.parse("2026-08-29T01:00:00Z")
        val NOW: OffsetDateTime = BASE.plusHours(1)
    }
}

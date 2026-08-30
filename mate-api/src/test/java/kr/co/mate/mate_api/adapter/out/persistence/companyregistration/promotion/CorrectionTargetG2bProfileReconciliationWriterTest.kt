package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileStep
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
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
class CorrectionTargetG2bProfileReconciliationWriterTest {
    @Autowired private lateinit var writer: CorrectionTargetG2bProfileReconciliationWriter

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionTemplate: TransactionTemplate

    @AfterEach
    fun cleanFixtures() {
        val companyScope = "SELECT id FROM companies WHERE company_name='c3'"
        val snapshotScope = "SELECT id FROM procurement_company_report_snapshots WHERE report_name LIKE 'c3-%'"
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
        jdbc.update("DELETE FROM company_profile_report_projection_states WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM procurement_company_certification_observations WHERE report_company_id IN ($reportCompanyScope)")
        jdbc.update("DELETE FROM procurement_company_capability_observations WHERE report_company_id IN ($reportCompanyScope)")
        jdbc.update("DELETE FROM procurement_company_report_companies WHERE snapshot_id IN ($snapshotScope)")
        jdbc.update("DELETE FROM procurement_company_report_snapshots WHERE id IN ($snapshotScope)")
        jdbc.update(
            "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM companies WHERE company_name='c3')",
        )
        jdbc.update("DELETE FROM companies WHERE company_name='c3'")
        jdbc.update("DELETE FROM accounts WHERE email LIKE 'c3-%'")
    }

    @Test
    fun `닫힌 자동값만 정정 대상 보고서로 복원하고 관리자와 수동 값을 보존한다`() {
        val fixture = fixture()

        val first = inTransaction { writer.reconcile(dsl, fixture.run, fixture.companyId, fixture.target, NOW) }
        val retried = inTransaction { writer.reconcile(dsl, fixture.run, fixture.companyId, fixture.target, NOW.plusMinutes(1)) }

        assertThat(first).isEqualTo(CorrectionTargetG2bProfileReconciliationResult(1, 2))
        assertThat(retried).isEqualTo(CorrectionTargetG2bProfileReconciliationResult.EMPTY)
        assertThat(
            jdbc.queryForMap(
                "SELECT is_active,amount_krw,source_snapshot_id,source_observation_id,version FROM company_construction_capability_entries WHERE id=?",
                fixture.autoCapabilityId,
            ),
        ).containsEntry("is_active", true)
            .containsEntry("amount_krw", java.math.BigDecimal("300"))
            .containsEntry("source_snapshot_id", fixture.targetSnapshotId)
            .containsEntry("source_observation_id", fixture.targetCapabilityObservationId)
            .containsEntry("version", 3L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history WHERE capability_entry_id=?",
                Long::class.java,
                fixture.autoCapabilityId,
            ),
        ).isEqualTo(3L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_provenances WHERE capability_entry_id=?",
                Long::class.java,
                fixture.autoCapabilityId,
            ),
        ).isEqualTo(2L)
        assertThat(
            jdbc.queryForMap(
                "SELECT amount_krw,value_source,version FROM company_construction_capability_entries WHERE id=?",
                fixture.manualCapabilityId,
            ),
        ).containsEntry("amount_krw", java.math.BigDecimal("200"))
            .containsEntry("value_source", "ADMIN_MANUAL")
            .containsEntry("version", 1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history WHERE capability_entry_id=?",
                Long::class.java,
                fixture.manualCapabilityId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForMap(
                "SELECT is_active,certification_status,source_snapshot_id,version FROM company_public_certification_values WHERE id=?",
                fixture.autoCertificationId,
            ),
        ).containsEntry("is_active", true)
            .containsEntry("certification_status", "NO")
            .containsEntry("source_snapshot_id", fixture.targetSnapshotId)
            .containsEntry("version", 3L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_value_history WHERE certification_value_id=?",
                Long::class.java,
                fixture.autoCertificationId,
            ),
        ).isEqualTo(3L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_provenances WHERE certification_value_id=?",
                Long::class.java,
                fixture.autoCertificationId,
            ),
        ).isEqualTo(2L)
        assertThat(
            jdbc.queryForMap(
                "SELECT certification_status,value_source,source_snapshot_id,version FROM company_public_certification_values WHERE id=?",
                fixture.acceptedCertificationId,
            ),
        ).containsEntry("certification_status", "YES")
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("source_snapshot_id", fixture.oldSnapshotId)
            .containsEntry("version", 1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_value_history WHERE certification_value_id=?",
                Long::class.java,
                fixture.acceptedCertificationId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_provenances WHERE certification_value_id=?",
                Long::class.java,
                fixture.acceptedCertificationId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForMap(
                "SELECT value_source,source_snapshot_id FROM company_public_certification_values WHERE company_id=? AND certification_type='SOCIAL_ENTERPRISE'",
                fixture.companyId,
            ),
        ).containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_snapshot_id", fixture.targetSnapshotId)
        assertThat(
            jdbc.queryForObject(
                "SELECT last_snapshot_id FROM company_profile_report_projection_states WHERE company_id=? AND source='G2B_REPORT'",
                UUID::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(fixture.targetSnapshotId)
    }

    @Test
    fun `정정 대상 보고서 단계가 성공하지 않았으면 자동값을 만들지 않는다`() {
        val target = VerifiedCorrectionTargetBusinessNumber.fromLockedRegistrationEvidence(TARGET_NUMBER)
        val run = lockedRun(UUID.randomUUID(), CompanyProfileEnrichmentStepStatus.NO_DATA, null)

        val result = writer.reconcile(dsl, run, Long.MAX_VALUE, target, NOW)

        assertThat(result).isEqualTo(CorrectionTargetG2bProfileReconciliationResult.EMPTY)
    }

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val industryId = requireNotNull(jdbc.queryForObject("SELECT id FROM industries ORDER BY id LIMIT 1", Long::class.java))
        val oldSnapshot = insertSnapshot(randomBusinessNumber())
        val oldAutoCapabilityObservation = insertCapabilityObservation(oldSnapshot.reportCompanyId, industryId, "자동", 100)
        val oldAcceptedCertificationObservation = insertCertificationObservation(oldSnapshot.reportCompanyId, "DISABLED_OWNED", "YES", 1)
        val oldAutoCertificationObservation = insertCertificationObservation(oldSnapshot.reportCompanyId, "WOMEN_OWNED", "YES", 2)
        val autoCapabilityId = insertClosedAutoCapability(companyId, industryId, oldSnapshot.id, oldAutoCapabilityObservation)
        val manualCapabilityId = insertManualCapability(companyId, industryId, accountId)
        val autoCertificationId = insertClosedAutoCertification(companyId, oldSnapshot.id, oldAutoCertificationObservation)
        val acceptedCertificationId = insertAcceptedCertification(companyId, accountId, oldSnapshot.id, oldAcceptedCertificationObservation)

        val targetSnapshot = insertSnapshot(TARGET_NUMBER.value)
        val targetCapabilityObservation = insertCapabilityObservation(targetSnapshot.reportCompanyId, industryId, "자동", 300)
        insertCapabilityObservation(targetSnapshot.reportCompanyId, industryId, "수동", 999, 2)
        insertCertificationObservation(targetSnapshot.reportCompanyId, "WOMEN_OWNED", "NO", 1)
        insertCertificationObservation(targetSnapshot.reportCompanyId, "DISABLED_OWNED", "NO", 2)
        insertCertificationObservation(targetSnapshot.reportCompanyId, "SOCIAL_ENTERPRISE", "UNKNOWN", 3)
        val run = lockedRun(UUID.randomUUID(), CompanyProfileEnrichmentStepStatus.SUCCESS, targetSnapshot.id)
        return Fixture(
            companyId,
            run,
            VerifiedCorrectionTargetBusinessNumber.fromLockedRegistrationEvidence(TARGET_NUMBER),
            oldSnapshot.id,
            targetSnapshot.id,
            targetCapabilityObservation,
            autoCapabilityId,
            manualCapabilityId,
            autoCertificationId,
            acceptedCertificationId,
        )
    }

    private fun insertSnapshot(businessNumber: String): Snapshot {
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,'c3.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
            snapshotId,
            "c3-${UUID.randomUUID()}",
            SNAPSHOT_DATE,
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
            BASE,
            BASE,
            BASE,
            BASE,
            BASE,
        )
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    BASE,
                ),
            )
        return Snapshot(snapshotId, companyId)
    }

    private fun insertCapabilityObservation(
        reportCompanyId: Long,
        industryId: Long,
        name: String,
        amount: Long,
        row: Int = 1,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint,raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,raw_representative_license,representative_license,mapping_status,target_industry_id,created_at) VALUES (?,?,?, ?,?,?,?,'Y',TRUE,'CURRENT_NAME',?,?) RETURNING id",
                Long::class.java,
                reportCompanyId,
                row,
                UUID
                    .randomUUID()
                    .toString()
                    .replace("-", "")
                    .repeat(2),
                name,
                name,
                amount.toString(),
                amount,
                industryId,
                BASE,
            ),
        )

    private fun insertCertificationObservation(
        reportCompanyId: Long,
        type: String,
        status: String,
        row: Int,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,?,?, ?,?,?) RETURNING id",
                Long::class.java,
                reportCompanyId,
                row,
                type,
                status,
                status,
                BASE,
            ),
        )

    private fun insertClosedAutoCapability(
        companyId: Long,
        industryId: Long,
        snapshotId: UUID,
        observationId: Long,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,representative_license,source_snapshot_date,value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_at,deactivated_at,created_at,updated_at) VALUES (?,?,?,'자동','자동',100,TRUE,?,'AUTO_INITIAL',?,?,2,FALSE,?,?,?,?)",
            id,
            companyId,
            industryId,
            SNAPSHOT_DATE,
            snapshotId,
            observationId,
            BASE,
            BASE.plusMinutes(1),
            BASE,
            BASE.plusMinutes(1),
        )
        val addHistory =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,after_amount_krw,after_representative_license,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,valid_to,created_at) VALUES (?,?,?,'자동','ADD',100,TRUE,1,'AUTO_INITIAL',?,?,?,?,?) RETURNING id",
                    Long::class.java,
                    id,
                    companyId,
                    industryId,
                    snapshotId,
                    observationId,
                    BASE,
                    BASE.plusMinutes(1),
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,before_amount_krw,before_representative_license,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,'자동','REMOVE',100,TRUE,2,'AUTO_INITIAL',?,?,?,?)",
            id,
            companyId,
            industryId,
            snapshotId,
            observationId,
            BASE.plusMinutes(1),
            BASE.plusMinutes(1),
        )
        jdbc.update(
            "INSERT INTO company_construction_capability_provenances(capability_entry_id,capability_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            id,
            addHistory,
            snapshotId,
            observationId,
            BASE,
            BASE,
        )
        return id
    }

    private fun insertManualCapability(
        companyId: Long,
        industryId: Long,
        accountId: Long,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,?,'수동','수동',200,'ADMIN_MANUAL',1,TRUE,?,?,?,?)",
                id,
                companyId,
                industryId,
                accountId,
                BASE,
                BASE,
                BASE,
            )
            jdbc.update(
                "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,after_amount_krw,resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,'수동','ADD',200,1,'ADMIN_MANUAL',?,?,?)",
                id,
                companyId,
                industryId,
                accountId,
                BASE,
                BASE,
            )
        }

    private fun insertClosedAutoCertification(
        companyId: Long,
        snapshotId: UUID,
        observationId: Long,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_at,deactivated_at,created_at,updated_at) VALUES (?,?,'WOMEN_OWNED','YES','AUTO_INITIAL',?,?,?,2,FALSE,?,?,?,?)",
            id,
            companyId,
            snapshotId,
            observationId,
            SNAPSHOT_DATE,
            BASE,
            BASE.plusMinutes(1),
            BASE,
            BASE.plusMinutes(1),
        )
        val addHistory =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,valid_to,created_at) VALUES (?,?,'WOMEN_OWNED','ADD','YES',1,'AUTO_INITIAL',?,?,?,?,?) RETURNING id",
                    Long::class.java,
                    id,
                    companyId,
                    snapshotId,
                    observationId,
                    BASE,
                    BASE.plusMinutes(1),
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,before_status,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,'WOMEN_OWNED','REMOVE','YES',2,'AUTO_INITIAL',?,?,?,?)",
            id,
            companyId,
            snapshotId,
            observationId,
            BASE.plusMinutes(1),
            BASE.plusMinutes(1),
        )
        jdbc.update(
            "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            id,
            addHistory,
            snapshotId,
            observationId,
            BASE,
            BASE,
        )
        return id
    }

    private fun insertAcceptedCertification(
        companyId: Long,
        accountId: Long,
        snapshotId: UUID,
        observationId: Long,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,'DISABLED_OWNED','YES','ADMIN_ACCEPTED_EXTERNAL',?,?,?,1,TRUE,?,?,?,?)",
                id,
                companyId,
                snapshotId,
                observationId,
                SNAPSHOT_DATE,
                accountId,
                BASE,
                BASE,
                BASE,
            )
            val historyId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,'DISABLED_OWNED','ADD','YES',1,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?) RETURNING id",
                        Long::class.java,
                        id,
                        companyId,
                        snapshotId,
                        observationId,
                        accountId,
                        BASE,
                        BASE,
                    ),
                )
            jdbc.update(
                "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
                id,
                historyId,
                snapshotId,
                observationId,
                BASE,
                BASE,
            )
        }

    private fun lockedRun(
        runId: UUID,
        status: CompanyProfileEnrichmentStepStatus,
        snapshotId: UUID?,
    ): LockedSignupProfileRun =
        LockedSignupProfileRun(
            runId,
            UUID.randomUUID(),
            TARGET_NUMBER,
            1L,
            CompanyProfileEnrichmentRunStatus.COMPLETED,
            3,
            3,
            listOf(
                LockedSignupProfileStep(
                    UUID.randomUUID(),
                    CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    null,
                ),
                LockedSignupProfileStep(UUID.randomUUID(), CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT, status, snapshotId),
                LockedSignupProfileStep(
                    UUID.randomUUID(),
                    CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    null,
                ),
            ),
        )

    private fun insertCompany(): Long {
        val number = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            number,
            BASE,
            BASE,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,created_at,updated_at) VALUES ('CONSTRUCTION','c3',?,'대표','LEGACY',?,?) RETURNING id",
                Long::class.java,
                number,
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
                "c3-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '6')
            .take(10)

    private fun <T> inTransaction(block: () -> T): T = requireNotNull(transactionTemplate.execute { block() })

    private data class Snapshot(
        val id: UUID,
        val reportCompanyId: Long,
    )

    private data class Fixture(
        val companyId: Long,
        val run: LockedSignupProfileRun,
        val target: VerifiedCorrectionTargetBusinessNumber,
        val oldSnapshotId: UUID,
        val targetSnapshotId: UUID,
        val targetCapabilityObservationId: Long,
        val autoCapabilityId: UUID,
        val manualCapabilityId: UUID,
        val autoCertificationId: UUID,
        val acceptedCertificationId: UUID,
    )

    private companion object {
        val TARGET_NUMBER = BusinessNumber("1208101574")
        val SNAPSHOT_DATE: LocalDate = LocalDate.of(2026, 8, 30)
        val BASE: OffsetDateTime = OffsetDateTime.parse("2026-08-30T00:00:00Z")
        val NOW: OffsetDateTime = BASE.plusHours(1)
    }
}

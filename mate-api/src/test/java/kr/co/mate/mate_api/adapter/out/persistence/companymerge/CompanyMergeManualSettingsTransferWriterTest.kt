package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeManualSettingsTransferWriterTest {
    @Autowired private lateinit var writer: CompanyMergeManualSettingsTransferWriter

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `target 자연키를 유지하고 source 수동 현재값만 복사하며 preference는 target이 비었을 때만 채운다`() {
        val actorId = insertAccount()
        val sourceCompanyId = insertCompany("4200000001", "FROM_100_MILLION_TO_500_MILLION")
        val targetCompanyId = insertCompany("4200000002", null)
        val industries = jdbc.queryForList("SELECT id FROM industries ORDER BY id LIMIT 3", Long::class.java)
        val conflictIndustryId = industries[0]
        val copiedIndustryId = industries[1]
        insertIndustry(sourceCompanyId, conflictIndustryId, actorId)
        insertIndustry(sourceCompanyId, copiedIndustryId, actorId)
        insertIndustry(targetCompanyId, conflictIndustryId, actorId)
        insertManualCapability(sourceCompanyId, conflictIndustryId, "같은면허", 100, actorId)
        insertManualCapability(sourceCompanyId, copiedIndustryId, "새면허", 200, actorId)
        insertManualCapability(targetCompanyId, conflictIndustryId, "같은면허", 999, actorId)
        insertManualCertification(sourceCompanyId, "WOMEN_OWNED", "NO", actorId)
        insertManualCertification(sourceCompanyId, "DISABLED_OWNED", "YES", actorId)
        insertManualCertification(targetCompanyId, "WOMEN_OWNED", "YES", actorId)
        insertCollectedValues(sourceCompanyId, conflictIndustryId, actorId)

        writer.transfer(sourceCompanyId, targetCompanyId, actorId, NOW)

        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_industries WHERE company_id=? AND deleted_at IS NULL",
                Int::class.java,
                targetCompanyId,
            ),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT amount_krw FROM company_construction_capability_entries WHERE company_id=? AND normalized_source_name='같은면허'",
                Long::class.java,
                targetCompanyId,
            ),
        ).isEqualTo(999L)
        assertThat(
            jdbc.queryForObject(
                "SELECT amount_krw FROM company_construction_capability_entries WHERE company_id=? AND normalized_source_name='새면허'",
                Long::class.java,
                targetCompanyId,
            ),
        ).isEqualTo(200L)
        assertThat(
            jdbc.queryForObject(
                "SELECT representative_license FROM company_construction_capability_entries WHERE company_id=? AND normalized_source_name='새면허'",
                Boolean::class.java,
                targetCompanyId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT certification_status FROM company_public_certification_values WHERE company_id=? AND certification_type='WOMEN_OWNED'",
                String::class.java,
                targetCompanyId,
            ),
        ).isEqualTo("YES")
        assertThat(
            jdbc.queryForObject(
                "SELECT certification_status FROM company_public_certification_values WHERE company_id=? AND certification_type='DISABLED_OWNED'",
                String::class.java,
                targetCompanyId,
            ),
        ).isEqualTo("YES")
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_construction_capability_entries WHERE company_id=? AND normalized_source_name LIKE '수집-%'",
                Int::class.java,
                targetCompanyId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_public_certification_values WHERE company_id=? AND certification_type='SOCIAL_ENTERPRISE'",
                Int::class.java,
                targetCompanyId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject("SELECT preferred_bid_notice_amount_range FROM companies WHERE id=?", String::class.java, targetCompanyId),
        ).isEqualTo("FROM_100_MILLION_TO_500_MILLION")

        jdbc.update("UPDATE companies SET preferred_bid_notice_amount_range='FROM_500_MILLION_TO_1_BILLION' WHERE id=?", sourceCompanyId)
        writer.transfer(sourceCompanyId, targetCompanyId, actorId, NOW.plusMinutes(1))
        assertThat(
            jdbc.queryForList(
                "SELECT normalized_source_name FROM company_construction_capability_entry_history WHERE company_id=?",
                String::class.java,
                targetCompanyId,
            ),
        ).containsExactly("새면허")
        assertThat(
            jdbc.queryForObject("SELECT preferred_bid_notice_amount_range FROM companies WHERE id=?", String::class.java, targetCompanyId),
        ).isEqualTo("FROM_100_MILLION_TO_500_MILLION")
    }

    private fun insertCollectedValues(
        companyId: Long,
        industryId: Long,
        actorId: Long,
    ) {
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots(
                id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,
                success_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at
            ) VALUES (?,'G2B_REPORT',?,?,'merge.tsv',?,'PROCESSED',4,4,1,?,?,?,?,?)
            """.trimIndent(),
            snapshotId,
            "merge-${UUID.randomUUID()}",
            LocalDate.of(2026, 8, 26),
            "a".repeat(64),
            NOW,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val businessNumber = jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId)
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    NOW,
                ),
            )
        val autoCapabilityObservation = insertCapabilityObservation(reportCompanyId, industryId, 1, "b")
        val externalCapabilityObservation = insertCapabilityObservation(reportCompanyId, industryId, 2, "c")
        val certificationObservation =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,3,'SOCIAL_ENTERPRISE','Y','YES',?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    NOW,
                ),
            )
        insertCollectedCapability(companyId, industryId, "수집-auto", "AUTO_INITIAL", null, snapshotId, autoCapabilityObservation)
        insertCollectedCapability(
            companyId,
            industryId,
            "수집-external",
            "ADMIN_ACCEPTED_EXTERNAL",
            actorId,
            snapshotId,
            externalCapabilityObservation,
        )
        jdbc.update(
            """
            INSERT INTO company_public_certification_values(
                id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,
                source_snapshot_date,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at
            ) VALUES (?,?,'SOCIAL_ENTERPRISE','YES','ADMIN_ACCEPTED_EXTERNAL',?,?,?,1,TRUE,?,?,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            companyId,
            snapshotId,
            certificationObservation,
            LocalDate.of(2026, 8, 26),
            actorId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertCapabilityObservation(
        reportCompanyId: Long,
        industryId: Long,
        row: Int,
        digestChar: String,
    ): Long {
        val sourceName = "수집면허-$row"
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO procurement_company_capability_observations(
                    report_company_id,source_row_number,row_fingerprint,raw_industry_name,normalized_source_name,
                    raw_amount_text,amount_krw,raw_representative_license,representative_license,mapping_status,target_industry_id,created_at
                ) VALUES (?,?,?,?,?,'100',100,'N',FALSE,'CURRENT_NAME',?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                reportCompanyId,
                row,
                digestChar.repeat(64),
                sourceName,
                sourceName,
                industryId,
                NOW,
            ),
        )
    }

    private fun insertCollectedCapability(
        companyId: Long,
        industryId: Long,
        name: String,
        source: String,
        confirmerId: Long?,
        snapshotId: UUID,
        observationId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entries(
                id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,
                source_snapshot_date,value_source,source_snapshot_id,source_observation_id,version,is_active,
                confirmed_by_account_id,confirmed_at,created_at,updated_at
            ) VALUES (?,?,?,?,?,100,?,?,?,?,1,TRUE,?,?,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            companyId,
            industryId,
            name,
            name,
            LocalDate.of(2026, 8, 26),
            source,
            snapshotId,
            observationId,
            confirmerId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertManualCapability(
        companyId: Long,
        industryId: Long,
        name: String,
        amount: Long,
        actorId: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,representative_license,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,?,?,?,?,TRUE,'ADMIN_MANUAL',1,TRUE,?,?,?,?)",
            UUID.randomUUID(),
            companyId,
            industryId,
            name,
            name,
            amount,
            actorId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertManualCertification(
        companyId: Long,
        type: String,
        status: String,
        actorId: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,?,?,'ADMIN_MANUAL',1,TRUE,?,?,?,?)",
            UUID.randomUUID(),
            companyId,
            type,
            status,
            actorId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertIndustry(
        companyId: Long,
        industryId: Long,
        actorId: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,created_at,updated_at) VALUES (?,?,FALSE,'USER_CONFIRMED',?,?,1,?,?)",
            companyId,
            industryId,
            actorId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertCompany(
        businessNumber: String,
        preference: String?,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,preferred_bid_notice_amount_range) VALUES ('CONSTRUCTION','회사',?,'대표','LEGACY',?) RETURNING id",
                Long::class.java,
                businessNumber,
                preference,
            ),
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES ('merge-settings@example.com','ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}

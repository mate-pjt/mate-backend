package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyProfileCertificateProposalMigrationTest {
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(96)
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `V97 증명서 proposal은 같은 회사 문서와 OCR revision만 허용하고 version별 한 건이다`() {
        migrateToV97()
        val fixture = certificateFixture()
        val proposalId = insertCertificateProposal(fixture)

        assertThat(
            jdbc.queryForObject(
                "SELECT source_type FROM company_profile_change_proposals WHERE id=?",
                String::class.java,
                proposalId,
            ),
        ).isEqualTo("BUSINESS_REGISTRATION_CERTIFICATE")
        assertThrows<DataIntegrityViolationException> { insertCertificateProposal(fixture) }
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_document_id," +
                    "source_document_version_id,status,version,detected_at,created_at,updated_at) " +
                    "VALUES (?,?, 'BUSINESS_REGISTRATION_CERTIFICATE',?,?,'PENDING',1,?,?,?)",
                UUID.randomUUID(),
                fixture.companyId,
                fixture.documentId,
                fixture.versionId,
                NOW,
                NOW,
                NOW,
            )
        }
    }

    @Test
    fun `V97 기본정보 item은 typed 문자열 shape과 document supersession lifecycle을 강제한다`() {
        migrateToV97()
        val fixture = certificateFixture()
        val proposalId = insertCertificateProposal(fixture)
        val itemId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "basic_field,before_text_value,after_text_value,expected_target_version,status,version,created_at,updated_at) " +
                "VALUES (?,?,?,'BASIC_INFORMATION','UPDATE',?,'BASE_ADDRESS','서울 중구','서울 중구 세종대로 110'," +
                "0,'PENDING',1,?,?)",
            itemId,
            proposalId,
            fixture.companyId,
            "a".repeat(64),
            NOW,
            NOW,
        )

        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET status='SUPERSEDED', version=2," +
                "superseded_by_document_version_id=?, updated_at=? WHERE id=?",
            fixture.versionId,
            NOW.plusSeconds(1),
            itemId,
        )
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_change_proposal_items WHERE id=?",
                String::class.java,
                itemId,
            ),
        ).isEqualTo("SUPERSEDED")
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                    "basic_field,before_text_value,after_text_value,expected_target_version,status,version,created_at,updated_at) " +
                    "VALUES (?,?,?,'BASIC_INFORMATION','UPDATE',?,'OPENING_DATE','2020-01-01','2021-01-01'," +
                    "1,'PENDING',1,?,?)",
                UUID.randomUUID(),
                proposalId,
                fixture.companyId,
                "b".repeat(64),
                NOW,
                NOW,
            )
        }
    }

    @Test
    fun `V97 이전 G2B와 NARA proposal은 source 연결을 보존하고 증명서 source는 비어 있다`() {
        val fixture = legacyProposalFixture()

        migrateToV97()

        assertThat(proposalSource(fixture.g2bProposalId))
            .containsEntry("source_type", "G2B_REPORT")
            .containsEntry("source_snapshot_id", fixture.snapshotId)
            .containsEntry("source_run_id", null)
            .containsEntry("source_step_id", null)
            .containsEntry("source_document_id", null)
            .containsEntry("source_document_version_id", null)
            .containsEntry("source_ocr_result_id", null)
        assertThat(proposalSource(fixture.naraProposalId))
            .containsEntry("source_type", "NARA_REGISTERED_INDUSTRIES")
            .containsEntry("source_snapshot_id", null)
            .containsEntry("source_run_id", fixture.runId)
            .containsEntry("source_step_id", fixture.stepId)
            .containsEntry("source_document_id", null)
            .containsEntry("source_document_version_id", null)
            .containsEntry("source_ocr_result_id", null)
    }

    private fun legacyProposalFixture(): LegacyProposalFixture {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                    Long::class.java,
                    "legacy-profile-proposals-${UUID.randomUUID()}@example.com",
                ),
            )
        val g2bCompanyId = insertCompany("G2B 기존회사")
        val naraCompanyId = insertCompany("NARA 기존회사")
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                "content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at," +
                "processing_started_at,processed_at,created_at,updated_at) " +
                "VALUES (?,'G2B_REPORT',?,?,'legacy.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
            snapshotId,
            "legacy-${UUID.randomUUID()}",
            LocalDate.of(2026, 8, 18),
            SHA256,
            NOW,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status," +
                "total_steps,completed_steps,started_at,completed_at,created_at,updated_at) " +
                "VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)",
            runId,
            naraCompanyId,
            accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count," +
                "last_attempt_started_at,completed_at,created_at,updated_at) " +
                "VALUES (?,?,'NARA_REGISTERED_INDUSTRIES','SUCCESS',1,?,?,?,?)",
            stepId,
            runId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val g2bProposalId = UUID.randomUUID()
        val naraProposalId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,source_snapshot_id,source_type,status,version," +
                "detected_at,created_at,updated_at) VALUES (?,?,?,'G2B_REPORT','PENDING',1,?,?,?)",
            g2bProposalId,
            g2bCompanyId,
            snapshotId,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_run_id,source_step_id,status," +
                "version,detected_at,created_at,updated_at) " +
                "VALUES (?,?,'NARA_REGISTERED_INDUSTRIES',?,?,'PENDING',1,?,?,?)",
            naraProposalId,
            naraCompanyId,
            runId,
            stepId,
            NOW,
            NOW,
            NOW,
        )
        return LegacyProposalFixture(g2bProposalId, naraProposalId, snapshotId, runId, stepId)
    }

    private fun insertCompany(name: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION',?,?,?,'LEGACY') RETURNING id",
                Long::class.java,
                name,
                randomBusinessNumber(),
                "기존대표",
            ),
        )

    private fun proposalSource(proposalId: UUID): Map<String, Any?> =
        requireNotNull(
            jdbc.queryForMap(
                "SELECT source_type,source_snapshot_id,source_run_id,source_step_id,source_document_id," +
                    "source_document_version_id,source_ocr_result_id " +
                    "FROM company_profile_change_proposals WHERE id=?",
                proposalId,
            ),
        )

    private fun certificateFixture(): CertificateFixture =
        requireNotNull(
            TransactionTemplate(DataSourceTransactionManager(dataSource)).execute {
                val accountId =
                    requireNotNull(
                        jdbc.queryForObject(
                            "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                            Long::class.java,
                            "certificate-proposal-${UUID.randomUUID()}@example.com",
                        ),
                    )
                val companyId =
                    requireNotNull(
                        jdbc.queryForObject(
                            "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                                "VALUES ('CONSTRUCTION','기존회사',?,'기존대표','LEGACY') RETURNING id",
                            Long::class.java,
                            randomBusinessNumber(),
                        ),
                    )
                val documentId = UUID.randomUUID()
                val versionId = UUID.randomUUID()
                val ocrJobId = UUID.randomUUID()
                val ocrResultId = UUID.randomUUID()
                jdbc.update(
                    "INSERT INTO company_documents(id,document_type,owner_account_id,company_id,current_version_id,status," +
                        "created_at,updated_at) VALUES (?,'BUSINESS_REGISTRATION',?,?,?,'ACTIVE',?,?)",
                    documentId,
                    accountId,
                    companyId,
                    versionId,
                    NOW,
                    NOW,
                )
                insertVersion(documentId, versionId, accountId)
                insertOcrJob(versionId, ocrJobId)
                insertOcrResult(versionId, ocrJobId, ocrResultId)
                CertificateFixture(companyId, documentId, versionId, ocrResultId)
            },
        )

    private fun insertVersion(
        documentId: UUID,
        versionId: UUID,
        accountId: Long,
    ) {
        val quarantineKey = "quarantine/company-documents/2026/08/$documentId/$versionId"
        val managedKey = "managed/company-documents/2026/08/$documentId/$versionId"
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id,document_id,version_number,uploader_account_id,idempotency_key,status,original_filename,
                 declared_content_type,declared_size_bytes,sha256,storage_bucket,storage_key,upload_url_issued_at,
                 upload_url_expires_at,upload_session_expires_at,confirmed_content_type,confirmed_size_bytes,
                 storage_version_id,storage_encryption,storage_uploaded_at,upload_confirmed_at,quarantine_storage_bucket,
                 quarantine_storage_key,quarantine_storage_version_id,source_cleanup_pending,created_at,updated_at)
            VALUES (?,?,1,?,?,'OCR_SUCCEEDED','certificate.pdf','application/pdf',1024,?,'private-bucket',?,?,?,?
                    ,'application/pdf',1024,'managed-version','AES256',?,?,'private-bucket',?,'source-version',TRUE,?,?)
            """.trimIndent(),
            versionId,
            documentId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            NOW,
            NOW.plusMinutes(10),
            NOW.plusMinutes(30),
            NOW.plusSeconds(20),
            NOW.plusSeconds(20),
            quarantineKey,
            NOW,
            NOW.plusMinutes(1),
        )
    }

    private fun insertOcrJob(
        versionId: UUID,
        ocrJobId: UUID,
    ) {
        jdbc.update(
            "INSERT INTO company_document_ocr_jobs(id,version_id,sha256,processing_generation,status,attempt_count," +
                "last_attempt_started_at,engine,engine_version,model_version,result_digest,processed_at,created_at,updated_at) " +
                "VALUES (?,?,?,1,'SUCCEEDED',1,?,'paddleocr','3.2.0','PP-OCRv5',?,?,?,?)",
            ocrJobId,
            versionId,
            SHA256,
            NOW.plusSeconds(50),
            OCR_DIGEST,
            NOW.plusMinutes(1),
            NOW.plusSeconds(1),
            NOW.plusMinutes(1),
        )
    }

    private fun insertOcrResult(
        versionId: UUID,
        ocrJobId: UUID,
        ocrResultId: UUID,
    ) {
        jdbc.update(
            """
            INSERT INTO business_registration_ocr_results
                (id,ocr_job_id,version_id,sha256,detected_document_kind,document_kind_confidence,
                 business_number_normalized,business_number_confidence,company_name_raw,company_name_normalized,
                 company_name_confidence,company_name_provenance,representative_name_normalized,
                 representative_name_confidence,opening_date_normalized,opening_date_confidence,business_address_raw,
                 business_address_normalized,business_address_confidence,business_address_provenance,issue_date,
                 issue_date_confidence,detected_content_type,page_count,engine,engine_version,model_version,duration_ms,
                 result_digest,extracted_at,created_at,updated_at)
            VALUES (?,?,?,?,'BUSINESS_REGISTRATION_CERTIFICATE',0.9900,'1234567891',0.9900,'새회사','새회사',
                    0.9900,'BUSINESS_REGISTRATION_CERTIFICATE_OCR','새대표',0.9900,'20200101',0.9900,
                    '서울 중구 세종대로 110','서울 중구 세종대로 110',0.9900,
                    'BUSINESS_REGISTRATION_CERTIFICATE_OCR',?,0.9900,'application/pdf',1,'paddleocr','3.2.0',
                    'PP-OCRv5',1000,?,?,?,?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            ISSUE_DATE,
            OCR_DIGEST,
            NOW.plusMinutes(1),
            NOW.plusMinutes(1),
            NOW.plusMinutes(1),
        )
    }

    private fun insertCertificateProposal(fixture: CertificateFixture): UUID =
        UUID.randomUUID().also { proposalId ->
            jdbc.update(
                "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_document_id," +
                    "source_document_version_id,source_ocr_result_id,status,version,detected_at,created_at,updated_at) " +
                    "VALUES (?,?,'BUSINESS_REGISTRATION_CERTIFICATE',?,?,?,'PENDING',1,?,?,?)",
                proposalId,
                fixture.companyId,
                fixture.documentId,
                fixture.versionId,
                fixture.ocrResultId,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '1')
            .take(10)

    private fun flyway(target: String): Flyway =
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .target(target)
            .cleanDisabled(false)
            .load()

    private fun migrateToV97() {
        flyway("97").migrate()
    }

    private data class CertificateFixture(
        val companyId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val ocrResultId: UUID,
    )

    private data class LegacyProposalFixture(
        val g2bProposalId: UUID,
        val naraProposalId: UUID,
        val snapshotId: UUID,
        val runId: UUID,
        val stepId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-20T00:00:00Z")
        val ISSUE_DATE: LocalDate = LocalDate.of(2026, 8, 19)
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"

        @Container @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime
import java.util.UUID

/** V96의 증명서 회사 기본정보 OCR bundle이 rollout 이전 결과와 함께 안전하게 존재하는지 검증한다. */
@Testcontainers
class CertificateCompanyProfileOcrMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var transactionTemplate: TransactionTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(95)
        val postgres = server.container
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        transactionTemplate = TransactionTemplate(DataSourceTransactionManager(dataSource))
    }

    @DisplayName("V96은 legacy OCR을 all-null로 보존하고 신규 complete bundle만 허용한다")
    @Test
    fun v96_legacyAndCompleteBundle_preservesCompatibilityAndRejectsPartialProfile() {
        val legacyResultId = insertOcrResult(includeCompanyProfile = false)

        migrateToV96()

        assertThat(companyProfile(legacyResultId))
            .containsEntry("company_name_raw", null)
            .containsEntry("company_name_normalized", null)
            .containsEntry("company_name_confidence", null)
            .containsEntry("company_name_provenance", null)
            .containsEntry("business_address_raw", null)
            .containsEntry("business_address_normalized", null)
            .containsEntry("business_address_confidence", null)
            .containsEntry("business_address_provenance", null)

        val completeResultId = insertOcrResult(includeCompanyProfile = true)
        assertThat(companyProfile(completeResultId))
            .containsEntry("company_name_raw", " (주)테스트건설 ")
            .containsEntry("company_name_normalized", "(주)테스트건설")
            .containsEntry("company_name_provenance", CERTIFICATE_PROVENANCE)
            .containsEntry("business_address_raw", " 서울특별시 강남구 ")
            .containsEntry("business_address_normalized", "서울특별시 강남구")
            .containsEntry("business_address_provenance", CERTIFICATE_PROVENANCE)

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE business_registration_ocr_results SET business_address_provenance=NULL WHERE id=?",
                completeResultId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertOcrResult(includeCompanyProfile: Boolean): UUID =
        requireNotNull(
            transactionTemplate.execute {
                val accountId =
                    requireNotNull(
                        jdbcTemplate.queryForObject(
                            "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                            Long::class.java,
                            "migration-${UUID.randomUUID()}@example.com",
                        ),
                    )
                val documentId = UUID.randomUUID()
                val versionId = UUID.randomUUID()
                val ocrJobId = UUID.randomUUID()
                val ocrResultId = UUID.randomUUID()
                val quarantineKey = "quarantine/company-documents/2026/08/$documentId/$versionId"
                val managedKey = "managed/company-documents/2026/08/$documentId/$versionId"

                jdbcTemplate.update(
                    """
                    INSERT INTO company_documents
                        (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
                    VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
                    """.trimIndent(),
                    documentId,
                    accountId,
                    versionId,
                    NOW,
                    RESULT_TIME,
                )
                jdbcTemplate.update(
                    """
                    INSERT INTO company_document_versions
                        (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                         original_filename, declared_content_type, declared_size_bytes, sha256,
                         storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                         upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                         storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                         quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                         source_cleanup_pending, created_at, updated_at)
                    VALUES (?, ?, 1, ?, ?, 'COMPANY_CONFIRMATION_REQUIRED', 'document.pdf', 'application/pdf', 1024, ?,
                            'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                            'managed-version', 'AES256', ?, ?, 'private-bucket', ?, 'source-version', TRUE, ?, ?)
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
                    RESULT_TIME,
                )
                jdbcTemplate.update(
                    """
                    INSERT INTO company_document_ocr_jobs
                        (id, version_id, sha256, processing_generation, status, attempt_count,
                         last_attempt_started_at, engine, engine_version, model_version,
                         result_digest, processed_at, created_at, updated_at)
                    VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, 'paddleocr', '3.2.0', 'PP-OCRv5',
                            ?, ?, ?, ?)
                    """.trimIndent(),
                    ocrJobId,
                    versionId,
                    SHA256,
                    RESULT_TIME.minusSeconds(10),
                    RESULT_DIGEST,
                    RESULT_TIME.minusSeconds(9),
                    NOW.plusSeconds(21),
                    RESULT_TIME.minusSeconds(9),
                )
                if (includeCompanyProfile) {
                    insertCompleteOcrResult(ocrResultId, ocrJobId, versionId)
                } else {
                    insertLegacyOcrResult(ocrResultId, ocrJobId, versionId)
                }
                ocrResultId
            },
        )

    private fun insertLegacyOcrResult(
        ocrResultId: UUID,
        ocrJobId: UUID,
        versionId: UUID,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256,
                 business_number_normalized, business_number_confidence,
                 representative_name_normalized, representative_name_confidence,
                 opening_date_normalized, opening_date_confidence,
                 detected_content_type, page_count, engine, engine_version, model_version,
                 duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, '1234567891', 0.9800, '테스트대표', 0.9700, '20200101', 0.9600,
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5',
                    7312, ?, ?, ?, ?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            RESULT_DIGEST,
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
        )
    }

    private fun insertCompleteOcrResult(
        ocrResultId: UUID,
        ocrJobId: UUID,
        versionId: UUID,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256,
                 business_number_normalized, business_number_confidence,
                 company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                 representative_name_normalized, representative_name_confidence,
                 opening_date_normalized, opening_date_confidence,
                 business_address_raw, business_address_normalized,
                 business_address_confidence, business_address_provenance,
                 detected_content_type, page_count, engine, engine_version, model_version,
                 duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, '1234567891', 0.9800,
                    ' (주)테스트건설 ', '(주)테스트건설', 0.9700, ?,
                    '테스트대표', 0.9700, '20200101', 0.9600,
                    ' 서울특별시 강남구 ', '서울특별시 강남구', 0.9700, ?,
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5',
                    7312, ?, ?, ?, ?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            CERTIFICATE_PROVENANCE,
            CERTIFICATE_PROVENANCE,
            RESULT_DIGEST,
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
        )
    }

    private fun companyProfile(ocrResultId: UUID): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                   business_address_raw, business_address_normalized,
                   business_address_confidence, business_address_provenance
            FROM business_registration_ocr_results
            WHERE id=?
            """.trimIndent(),
            ocrResultId,
        )

    private fun migrateToV96() {
        Flyway
            .configure()
            .dataSource(jdbcTemplate.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("96"))
            .load()
            .migrate()
    }

    private companion object {
        const val CERTIFICATE_PROVENANCE = "BUSINESS_REGISTRATION_CERTIFICATE_OCR"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T00:00:00Z")
        val RESULT_TIME: OffsetDateTime = NOW.plusMinutes(2)
    }
}

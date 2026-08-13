package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyDocumentCompletionMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var transactionTemplate: TransactionTemplate

    @BeforeEach
    fun setUp() {
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        transactionTemplate = TransactionTemplate(DataSourceTransactionManager(dataSource))
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()
            .also { it.clean() }
            .migrate()
    }

    @Test
    fun `V44부터 V46은 upload 완료 metadata와 durable OCR job 제약 및 due index를 만든다`() {
        val columns =
            jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'company_document_versions'",
                String::class.java,
            )
        assertThat(columns).contains(
            "confirmed_content_type",
            "confirmed_size_bytes",
            "storage_version_id",
            "storage_encryption",
            "storage_uploaded_at",
            "upload_confirmed_at",
            "failure_code",
            "ocr_retry_expires_at",
            "quarantine_storage_bucket",
            "quarantine_storage_key",
            "quarantine_storage_version_id",
            "source_cleanup_pending",
        )
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'company_document_ocr_jobs'",
                Long::class.java,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'company_document_ocr_jobs'",
                String::class.java,
            ),
        ).contains("uq_company_document_ocr_jobs_version_generation", "idx_company_document_ocr_jobs_due")
    }

    @Test
    fun `OCR_PENDING은 일치한 metadata와 nonblank object version을 모두 요구한다`() {
        val values = insertReadyUpload()

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE company_document_versions SET status = 'OCR_PENDING', updated_at = ? WHERE id = ?",
                values.completedAt,
                values.versionId,
            )
        }.isInstanceOf(DataAccessException::class.java)

        jdbcTemplate.update(
            """
            UPDATE company_document_versions
            SET status = 'OCR_PENDING', confirmed_content_type = 'application/pdf', confirmed_size_bytes = 1024,
                storage_version_id = 'immutable-v1', storage_encryption = 'AES256',
                storage_uploaded_at = ?, upload_confirmed_at = ?,
                quarantine_storage_bucket = storage_bucket, quarantine_storage_key = storage_key,
                quarantine_storage_version_id = 'immutable-v1', updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            values.createdAt.plusSeconds(1),
            values.completedAt,
            values.completedAt,
            values.versionId,
        )
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_document_versions WHERE id = ?",
                String::class.java,
                values.versionId,
            ),
        ).isEqualTo("OCR_PENDING")

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE company_document_versions SET storage_version_id = NULL WHERE id = ?",
                values.versionId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE company_document_versions SET upload_session_expires_at = ? WHERE id = ?",
                values.createdAt.plusMinutes(31),
                values.versionId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `OCR job은 version processing generation별 한 건이며 초기 PENDING lifecycle만 허용한다`() {
        val values = insertReadyUpload()
        val firstJobId = UUID.randomUUID()
        insertJob(firstJobId, values.versionId, values.completedAt)

        assertThatThrownBy { insertJob(UUID.randomUUID(), values.versionId, values.completedAt) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE company_document_ocr_jobs SET attempt_count = 1 WHERE id = ?",
                firstJobId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertJob(UUID.randomUUID(), values.versionId, values.completedAt, "f".repeat(64)) }
            .isInstanceOf(DataAccessException::class.java)
    }

    private fun insertReadyUpload(): UploadValues {
        val values = UploadValues(UUID.randomUUID(), UUID.randomUUID(), NOW, NOW.plusSeconds(2))
        val accountId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "migration-${UUID.randomUUID()}@example.com",
                ),
            )
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                values.documentId,
                accountId,
                values.versionId,
                values.createdAt,
                values.createdAt,
            )
            jdbcTemplate.update(
                """
                INSERT INTO company_document_versions
                    (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                     original_filename, declared_content_type, declared_size_bytes, sha256,
                     storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                     upload_session_expires_at, created_at, updated_at)
                VALUES (?, ?, 1, ?, ?, 'UPLOAD_READY', 'document.pdf', 'application/pdf', 1024, ?,
                        'private-bucket', ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                values.versionId,
                values.documentId,
                accountId,
                UUID.randomUUID(),
                SHA256,
                "quarantine/company-documents/2026/08/${values.documentId}/${values.versionId}",
                values.createdAt,
                values.createdAt.plusMinutes(10),
                values.createdAt.plusMinutes(30),
                values.createdAt,
                values.createdAt,
            )
        }
        return values
    }

    private fun insertJob(
        jobId: UUID,
        versionId: UUID,
        createdAt: OffsetDateTime,
        sha256: String = SHA256,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO company_document_ocr_jobs
                (id, version_id, sha256, processing_generation, status, attempt_count, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'PENDING', 0, ?, ?, ?)
            """.trimIndent(),
            jobId,
            versionId,
            sha256,
            createdAt,
            createdAt,
            createdAt,
        )
    }

    private data class UploadValues(
        val documentId: UUID,
        val versionId: UUID,
        val createdAt: OffsetDateTime,
        val completedAt: OffsetDateTime,
    )

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}

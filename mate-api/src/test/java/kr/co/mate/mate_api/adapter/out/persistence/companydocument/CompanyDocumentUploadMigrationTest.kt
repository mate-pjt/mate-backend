package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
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
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class CompanyDocumentUploadMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var transactionTemplate: TransactionTemplate

    @BeforeEach
    fun setUp() {
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        transactionTemplate = TransactionTemplate(DataSourceTransactionManager(dataSource))
        SharedPostgresTestServers.migration.resetMigrationDatabase(44)
    }

    @Test
    fun `V44는 document와 version 두 테이블만 추가하고 OCR verification identity 테이블은 만들지 않는다`() {
        val tables =
            jdbcTemplate.queryForList(
                """
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND (table_name LIKE 'company_document%' OR table_name LIKE '%verification%' OR table_name LIKE 'business_identit%')
                """.trimIndent(),
                String::class.java,
            )

        assertThat(tables).contains("company_documents", "company_document_versions")
        assertThat(tables).doesNotContain(
            "company_document_ocr_jobs",
            "business_registration_ocr_results",
            "business_registration_verification_jobs",
            "business_registration_verification_results",
            "business_identities",
        )
    }

    @Test
    fun `Account별 미귀속 ACTIVE series와 document version uploader idempotency storage unique가 존재한다`() {
        val indexes =
            jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename IN ('company_documents', 'company_document_versions')",
                String::class.java,
            )
        assertThat(indexes).contains(
            "uq_company_documents_active_owner_type",
            "uq_company_document_versions_document_number",
            "uq_company_document_versions_uploader_idempotency",
            "uq_company_document_versions_storage_location",
        )

        val accountId = insertAccount("migration-one@example.com")
        insertUpload(accountId)
        assertThatThrownBy { insertUpload(accountId, idempotencyKey = UUID.randomUUID()) }
            .isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `DB는 MIME size lowercase SHA key와 10분 30분 lifecycle을 강제한다`() {
        val accountId = insertAccount("migration-check@example.com")
        val invalidMutations =
            listOf<(UploadValues) -> UploadValues>(
                { it.copy(contentType = "application/octet-stream") },
                { it.copy(sizeBytes = 0L) },
                { it.copy(sha256 = SHA256.uppercase()) },
                { it.copy(storageKey = "quarantine/company-documents/2026/08/secret.pdf") },
                { it.copy(urlExpiresAt = it.createdAt.plusMinutes(9)) },
                { it.copy(sessionExpiresAt = it.createdAt.plusMinutes(31)) },
            )

        invalidMutations.forEach { mutate ->
            assertThatThrownBy { insertUpload(accountId, values = mutate(validValues())) }
                .isInstanceOf(DataAccessException::class.java)
        }
    }

    @Test
    fun `PUT URL 재발급은 최대 10분이며 30분 session을 넘지 않는다`() {
        val accountId = insertAccount("migration-renew@example.com")
        val values = validValues()
        insertUpload(accountId, values = values)

        jdbcTemplate.update(
            """
            UPDATE company_document_versions
            SET upload_url_issued_at = ?, upload_url_expires_at = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            values.createdAt.plusMinutes(25),
            values.createdAt.plusMinutes(30),
            values.createdAt.plusMinutes(25),
            values.versionId,
        )

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                UPDATE company_document_versions
                SET upload_url_issued_at = ?, upload_url_expires_at = ?, updated_at = ?
                WHERE id = ?
                """.trimIndent(),
                values.createdAt.plusMinutes(25),
                values.createdAt.plusMinutes(31),
                values.createdAt.plusMinutes(25),
                values.versionId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertUpload(
        accountId: Long,
        idempotencyKey: UUID = UUID.randomUUID(),
        values: UploadValues = validValues(),
    ) {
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
                     storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at, upload_session_expires_at,
                     created_at, updated_at)
                VALUES (?, ?, 1, ?, ?, 'UPLOAD_READY', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                values.versionId,
                values.documentId,
                accountId,
                idempotencyKey,
                "document.pdf",
                values.contentType,
                values.sizeBytes,
                values.sha256,
                "private-bucket",
                values.storageKey,
                values.createdAt,
                values.urlExpiresAt,
                values.sessionExpiresAt,
                values.createdAt,
                values.createdAt,
            )
        }
    }

    private fun validValues(): UploadValues {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val createdAt = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")
        return UploadValues(
            documentId,
            versionId,
            "application/pdf",
            1024L,
            SHA256,
            "quarantine/company-documents/2026/08/$documentId/$versionId",
            createdAt,
            createdAt.plusMinutes(10),
            createdAt.plusMinutes(30),
        )
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun migrateTo(version: Int) {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion(version.toString()))
            .load()
            .migrate()
    }

    private fun flyway(): Flyway =
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()

    private data class UploadValues(
        val documentId: UUID,
        val versionId: UUID,
        val contentType: String,
        val sizeBytes: Long,
        val sha256: String,
        val storageKey: String,
        val createdAt: OffsetDateTime,
        val urlExpiresAt: OffsetDateTime,
        val sessionExpiresAt: OffsetDateTime,
    )

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}

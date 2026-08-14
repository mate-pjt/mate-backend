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
class CompanyDocumentSoftDeleteMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var transaction: TransactionTemplate

    @BeforeEach
    fun setUp() {
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        transaction = TransactionTemplate(DataSourceTransactionManager(dataSource))
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load()
            .also { it.clean() }
            .migrate()
    }

    @Test
    fun `V51은 정확한 30일 lifecycle만 허용하고 current candidate version metadata를 보존한다`() {
        val fixture = insertSeries(withCandidate = true)
        val deletedAt = CREATED_AT.plusDays(1)

        jdbc.update(
            """
            UPDATE company_documents
            SET status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            deletedAt,
            deletedAt.plusDays(30),
            deletedAt.plusDays(30),
            deletedAt,
            fixture.documentId,
        )

        val row = jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", fixture.documentId)
        assertThat(row["status"]).isEqualTo("DELETED")
        assertThat(row["current_version_id"]).isEqualTo(fixture.currentVersionId)
        assertThat(row["replacement_candidate_version_id"]).isEqualTo(fixture.candidateVersionId)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_document_versions WHERE document_id=?", Long::class.java, fixture.documentId),
        ).isEqualTo(2L)

        assertThatThrownBy {
            jdbc.update("UPDATE company_documents SET purge_after=? WHERE id=?", deletedAt.plusDays(29), fixture.documentId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update("UPDATE company_documents SET updated_at=? WHERE id=?", deletedAt.plusSeconds(1), fixture.documentId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update("UPDATE company_documents SET status='ACTIVE' WHERE id=?", fixture.documentId)
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `DELETED timestamp는 createdAt 이전이 될 수 없고 기존 ACTIVE lifecycle은 유지된다`() {
        val fixture = insertSeries()

        assertThatThrownBy {
            jdbc.update(
                """
                UPDATE company_documents
                SET status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                    purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
                WHERE id=?
                """.trimIndent(),
                CREATED_AT.minusSeconds(1),
                CREATED_AT.minusSeconds(1).plusDays(30),
                CREATED_AT.minusSeconds(1).plusDays(30),
                CREATED_AT.minusSeconds(1),
                fixture.documentId,
            )
        }.isInstanceOf(DataAccessException::class.java)

        val active = jdbc.queryForMap("SELECT status, deleted_at, purge_after FROM company_documents WHERE id=?", fixture.documentId)
        assertThat(active["status"]).isEqualTo("ACTIVE")
        assertThat(active["deleted_at"]).isNull()
        assertThat(active["purge_after"]).isNull()
    }

    @Test
    fun `soft deleted series는 ACTIVE partial unique index에서 제외된다`() {
        val first = insertSeries()
        val deletedAt = CREATED_AT.plusDays(1)
        jdbc.update(
            """
            UPDATE company_documents
            SET status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            deletedAt,
            deletedAt.plusDays(30),
            deletedAt.plusDays(30),
            deletedAt,
            first.documentId,
        )

        val second = insertSeries(accountId = first.accountId)

        assertThat(second.documentId).isNotEqualTo(first.documentId)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_documents WHERE owner_account_id=?", Long::class.java, first.accountId),
        ).isEqualTo(2L)
    }

    private fun insertSeries(
        accountId: Long = insertAccount(),
        withCandidate: Boolean = false,
    ): Fixture {
        val documentId = UUID.randomUUID()
        val currentVersionId = UUID.randomUUID()
        val candidateVersionId = UUID.randomUUID().takeIf { withCandidate }
        transaction.executeWithoutResult {
            jdbc.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                documentId,
                accountId,
                currentVersionId,
                CREATED_AT,
                CREATED_AT,
            )
            insertVersion(documentId, currentVersionId, 1, null, accountId)
            candidateVersionId?.let { candidate ->
                insertVersion(documentId, candidate, 2, currentVersionId, accountId)
                jdbc.update(
                    "UPDATE company_documents SET replacement_candidate_version_id=? WHERE id=?",
                    candidate,
                    documentId,
                )
            }
        }
        return Fixture(accountId, documentId, currentVersionId, candidateVersionId)
    }

    private fun insertVersion(
        documentId: UUID,
        versionId: UUID,
        versionNumber: Int,
        replacesVersionId: UUID?,
        accountId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, replaces_version_id, uploader_account_id, idempotency_key,
                 status, original_filename, declared_content_type, declared_size_bytes, sha256,
                 storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                 upload_session_expires_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, 'UPLOAD_READY', 'document.pdf', 'application/pdf', 1024, ?,
                    'private-bucket', ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            versionNumber,
            replacesVersionId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            "quarantine/company-documents/2026/08/$documentId/$versionId",
            CREATED_AT,
            CREATED_AT.plusMinutes(10),
            CREATED_AT.plusMinutes(30),
            CREATED_AT,
            CREATED_AT,
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                "soft-delete-${UUID.randomUUID()}@example.com",
            ),
        )

    private data class Fixture(
        val accountId: Long,
        val documentId: UUID,
        val currentVersionId: UUID,
        val candidateVersionId: UUID?,
    )

    private companion object {
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-13T09:00:00+09:00")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}

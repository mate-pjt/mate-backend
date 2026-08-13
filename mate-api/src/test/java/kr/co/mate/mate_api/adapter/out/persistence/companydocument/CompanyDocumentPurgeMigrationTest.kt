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
class CompanyDocumentPurgeMigrationTest {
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
    fun `PURGED tombstone은 상세 version 없이 최소 pointer와 durable 상태를 비운다`() {
        val fixture = insertDocumentBackedVerifiedFixture()
        softDelete(fixture.documentId)
        val startedAt = PURGED_AT.minusMinutes(1)
        jdbc.update(
            """
            UPDATE company_documents
            SET purge_state='PROCESSING', purge_attempt_count=1, purge_next_attempt_at=NULL,
                purge_lease_owner=?, purge_lease_until=?, purge_last_started_at=?,
                purge_last_failed_at=NULL, purge_last_failure_code=NULL, updated_at=?
            WHERE id=?
            """.trimIndent(),
            LEASE_OWNER,
            PURGED_AT.plusMinutes(9),
            startedAt,
            startedAt,
            fixture.documentId,
        )

        transaction.executeWithoutResult {
            jdbc.update(
                """
                UPDATE companies
                SET verified_by_document_version_id=NULL, verification_evidence_purged_at=?, updated_at=?
                WHERE id=?
                """.trimIndent(),
                PURGED_AT,
                PURGED_AT,
                fixture.companyId,
            )
            jdbc.update(
                """
                UPDATE business_identities
                SET verified_document_version_id=NULL, verification_evidence_purged_at=?, updated_at=?
                WHERE business_number=?
                """.trimIndent(),
                PURGED_AT,
                PURGED_AT,
                BUSINESS_NUMBER,
            )
            jdbc.update(
                """
                UPDATE company_documents
                SET current_version_id=NULL, replacement_candidate_version_id=NULL
                WHERE id=?
                """.trimIndent(),
                fixture.documentId,
            )
            jdbc.update("DELETE FROM company_document_versions WHERE document_id=?", fixture.documentId)
            jdbc.update(
                """
                UPDATE company_documents
                SET status='PURGED', purged_at=?, purge_state=NULL, purge_attempt_count=NULL,
                    purge_next_attempt_at=NULL, purge_lease_owner=NULL, purge_lease_until=NULL,
                    purge_last_started_at=NULL, purge_last_failed_at=NULL,
                    purge_last_failure_code=NULL, updated_at=?
                WHERE id=?
                """.trimIndent(),
                PURGED_AT,
                PURGED_AT,
                fixture.documentId,
            )
        }

        val document = jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", fixture.documentId)
        assertThat(document["status"]).isEqualTo("PURGED")
        assertThat(document["current_version_id"]).isNull()
        assertThat(document["replacement_candidate_version_id"]).isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT purged_at FROM company_documents WHERE id=?",
                OffsetDateTime::class.java,
                fixture.documentId,
            ),
        ).isEqualTo(PURGED_AT)
        assertThat(document["purge_state"]).isNull()
        assertThat(document["purge_attempt_count"]).isNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_document_versions", Long::class.java)).isZero()

        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", fixture.companyId)
        assertThat(company["verification_status"]).isEqualTo("VERIFIED")
        assertThat(timestamp("SELECT verified_at FROM companies WHERE id=?", fixture.companyId)).isEqualTo(VERIFIED_AT)
        assertThat(company["verified_by_document_version_id"]).isNull()
        assertThat(timestamp("SELECT verification_evidence_purged_at FROM companies WHERE id=?", fixture.companyId))
            .isEqualTo(PURGED_AT)
        val identity = jdbc.queryForMap("SELECT * FROM business_identities WHERE business_number=?", BUSINESS_NUMBER)
        assertThat(identity["status"]).isEqualTo("VERIFIED")
        assertThat(identity["verified_company_id"]).isEqualTo(fixture.companyId)
        assertThat(identity["verified_document_version_id"]).isNull()
        assertThat(timestamp("SELECT verified_at FROM business_identities WHERE business_number=?", BUSINESS_NUMBER))
            .isEqualTo(VERIFIED_AT)
        assertThat(
            timestamp(
                "SELECT verification_evidence_purged_at FROM business_identities WHERE business_number=?",
                BUSINESS_NUMBER,
            ),
        ).isEqualTo(PURGED_AT)
    }

    @Test
    fun `VERIFIED company와 identity는 문서 근거와 파기 근거가 섞인 상태를 거부한다`() {
        val fixture = insertDocumentBackedVerifiedFixture()

        assertThatThrownBy {
            jdbc.update("UPDATE companies SET verified_by_document_version_id=NULL WHERE id=?", fixture.companyId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE business_identities SET verified_document_version_id=NULL WHERE business_number=?",
                BUSINESS_NUMBER,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE companies SET verification_evidence_purged_at=? WHERE id=?",
                PURGED_AT,
                fixture.companyId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `DELETED purge state는 pending processing retry wait 조합만 허용한다`() {
        val fixture = insertDocumentBackedVerifiedFixture()
        softDelete(fixture.documentId)

        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_documents SET purge_state='PROCESSING', purge_next_attempt_at=NULL WHERE id=?",
                fixture.documentId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_documents SET status='PURGED', purged_at=? WHERE id=?",
                PURGED_AT,
                fixture.documentId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertDocumentBackedVerifiedFixture(): Fixture {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "purge-${UUID.randomUUID()}@example.com",
                ),
            )
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        transaction.executeWithoutResult {
            jdbc.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                documentId,
                accountId,
                versionId,
                CREATED_AT,
                CREATED_AT,
            )
            jdbc.update(
                """
                INSERT INTO company_document_versions
                    (id, document_id, version_number, uploader_account_id, idempotency_key,
                     status, original_filename, declared_content_type, declared_size_bytes, sha256,
                     storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                     upload_session_expires_at, created_at, updated_at)
                VALUES (?, ?, 1, ?, ?, 'UPLOAD_READY', 'document.pdf', 'application/pdf', 1024, ?,
                        'private-bucket', ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                versionId,
                documentId,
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
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name, opening_date,
                         verification_status, verified_at, verified_by_document_version_id, created_at, updated_at)
                    VALUES ('CONTRACTOR', '테스트회사', ?, '대표자', DATE '2020-01-01',
                            'VERIFIED', ?, ?, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    BUSINESS_NUMBER,
                    VERIFIED_AT,
                    versionId,
                    CREATED_AT,
                    VERIFIED_AT,
                ),
            )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number, status, verified_company_id, verified_document_version_id,
                 verified_at, created_at, updated_at)
            VALUES (?, 'VERIFIED', ?, ?, ?, ?, ?)
            """.trimIndent(),
            BUSINESS_NUMBER,
            companyId,
            versionId,
            VERIFIED_AT,
            CREATED_AT,
            VERIFIED_AT,
        )
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, documentId)
        return Fixture(documentId, versionId, companyId)
    }

    private fun softDelete(documentId: UUID) {
        jdbc.update(
            """
            UPDATE company_documents
            SET status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            DELETED_AT,
            PURGE_AFTER,
            PURGE_AFTER,
            DELETED_AT,
            documentId,
        )
    }

    private fun timestamp(
        sql: String,
        argument: Any,
    ): OffsetDateTime = requireNotNull(jdbc.queryForObject(sql, OffsetDateTime::class.java, argument))

    private data class Fixture(
        val documentId: UUID,
        val versionId: UUID,
        val companyId: Long,
    )

    private companion object {
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-13T00:00:00Z")
        val VERIFIED_AT: OffsetDateTime = CREATED_AT.plusHours(1)
        val DELETED_AT: OffsetDateTime = CREATED_AT.plusDays(1)
        val PURGE_AFTER: OffsetDateTime = DELETED_AT.plusDays(30)
        val PURGED_AT: OffsetDateTime = PURGE_AFTER.plusMinutes(1)
        val LEASE_OWNER: UUID = UUID.fromString("30000000-0000-0000-0000-000000000076")
        const val BUSINESS_NUMBER = "1234567891"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}

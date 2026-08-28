package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.IsolatedPostgresTestDatabase
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadQuery
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import org.assertj.core.api.Assertions.assertThat
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

class CompanyDocumentBoxQueryPersistenceAdapterTest {
    private lateinit var database: IsolatedPostgresTestDatabase
    private lateinit var jdbc: JdbcTemplate
    private lateinit var adapter: CompanyDocumentBoxQueryPersistenceAdapter
    private lateinit var transaction: TransactionTemplate
    private lateinit var fixture: Fixture

    @BeforeEach
    fun setUp() {
        database = SharedPostgresTestServers.application.createDatabase()
        val dataSource = DriverManagerDataSource(database.jdbcUrl, database.username, database.password)
        jdbc = JdbcTemplate(dataSource)
        jdbc.execute("ALTER TABLE company_document_versions DROP CONSTRAINT chk_company_document_versions_completion_lifecycle")
        adapter = CompanyDocumentBoxQueryPersistenceAdapter(DSL.using(dataSource, SQLDialect.POSTGRES))
        transaction = TransactionTemplate(DataSourceTransactionManager(dataSource))
        fixture = insertFixture()
    }

    @AfterEach
    fun tearDown() {
        database.close()
    }

    @Test
    fun `교체 후보가 있으면 current 대신 후보 상태와 metadata를 한 문서 행으로 반환한다`() {
        val result = adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 20))

        assertThat(result.totalElements).isEqualTo(1L)
        assertThat(result.content).hasSize(1)
        with(result.content.single()) {
            assertThat(documentId).isEqualTo(fixture.documentId)
            assertThat(versionId).isEqualTo(fixture.candidateVersionId)
            assertThat(versionNumber).isEqualTo(2)
            assertThat(status).isEqualTo(CompanyDocumentVersionStatus.VERIFICATION_PENDING)
            assertThat(filename).isEqualTo("replacement.pdf")
            assertThat(modifiedAt).isEqualTo(CANDIDATE_AT)
            assertThat(current).isFalse()
        }
    }

    @Test
    fun `교체 후보가 없으면 current를 표시하고 마지막 page 이후에는 total만 유지한다`() {
        jdbc.update(
            "UPDATE company_documents SET replacement_candidate_version_id=NULL WHERE id=?",
            fixture.documentId,
        )

        val first = adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 1))
        val afterLast = adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 1, 1))

        assertThat(first.totalElements).isEqualTo(1L)
        assertThat(first.content.single().versionId).isEqualTo(fixture.currentVersionId)
        assertThat(first.content.single().current).isTrue()
        assertThat(afterLast.totalElements).isEqualTo(1L)
        assertThat(afterLast.content).isEmpty()
    }

    @Test
    fun `회사 등록 확정 전 계정 소유 문서와 soft deleted 문서는 회사 서류함에서 제외한다`() {
        jdbc.update(
            "UPDATE company_documents SET company_id=NULL, replacement_candidate_version_id=NULL WHERE id=?",
            fixture.documentId,
        )
        assertThat(adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 20)).totalElements)
            .isZero()

        val deletedAt = CANDIDATE_AT.plusDays(1)
        jdbc.update(
            """
            UPDATE company_documents
            SET company_id=?, status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            fixture.companyId,
            deletedAt,
            deletedAt.plusDays(30),
            deletedAt.plusDays(30),
            deletedAt,
            fixture.documentId,
        )
        val deleted = adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 20))
        assertThat(deleted.totalElements).isZero()
        assertThat(deleted.content).isEmpty()
    }

    @Test
    fun `같은 소유자의 다른 회사 활성 문서는 회사 서류함에서 제외한다`() {
        val otherCompanyId = insertCompany("1234567891")
        val otherDocumentId = UUID.randomUUID()
        val otherVersionId = UUID.randomUUID()
        transaction.executeWithoutResult {
            jdbc.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, company_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                otherDocumentId,
                fixture.ownerId,
                otherCompanyId,
                otherVersionId,
                CURRENT_AT,
                CURRENT_AT,
            )
            insertVersion(
                otherDocumentId,
                otherVersionId,
                1,
                fixture.ownerId,
                null,
                "other-company.pdf",
                CompanyDocumentVersionStatus.VERIFIED,
                CURRENT_AT,
            )
        }

        val result = adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 20))

        assertThat(result.totalElements).isEqualTo(1L)
        assertThat(result.content.map { it.documentId }).containsExactly(fixture.documentId)
    }

    @Test
    fun `purged 문서는 회사 서류함 content와 count에서 제외한다`() {
        val deletedAt = CANDIDATE_AT.plusDays(1)
        val purgeAfter = deletedAt.plusDays(30)
        jdbc.update(
            """
            UPDATE company_documents
            SET status='PURGED', current_version_id=NULL, replacement_candidate_version_id=NULL,
                deleted_at=?, purge_after=?, purged_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            deletedAt,
            purgeAfter,
            purgeAfter,
            purgeAfter,
            fixture.documentId,
        )

        val result = adapter.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 20))

        assertThat(result.totalElements).isZero()
        assertThat(result.content).isEmpty()
    }

    private fun insertFixture(): Fixture {
        val ownerId = insertAccount()
        val companyId = insertCompany()
        val documentId = UUID.randomUUID()
        val currentVersionId = UUID.randomUUID()
        val candidateVersionId = UUID.randomUUID()
        transaction.executeWithoutResult {
            jdbc.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, company_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                documentId,
                ownerId,
                companyId,
                currentVersionId,
                CURRENT_AT,
                CURRENT_AT,
            )
            insertVersion(
                documentId,
                currentVersionId,
                1,
                ownerId,
                null,
                "current.pdf",
                CompanyDocumentVersionStatus.VERIFIED,
                CURRENT_AT,
            )
            insertVersion(
                documentId,
                candidateVersionId,
                2,
                ownerId,
                currentVersionId,
                "replacement.pdf",
                CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                CANDIDATE_AT,
            )
            jdbc.update(
                "UPDATE company_documents SET replacement_candidate_version_id=?, updated_at=? WHERE id=?",
                candidateVersionId,
                CANDIDATE_AT,
                documentId,
            )
        }
        return Fixture(ownerId, companyId, documentId, currentVersionId, candidateVersionId)
    }

    private fun insertVersion(
        documentId: UUID,
        versionId: UUID,
        number: Int,
        uploaderId: Long,
        replacesVersionId: UUID?,
        filename: String,
        status: CompanyDocumentVersionStatus,
        changedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, replaces_version_id, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256, storage_bucket, storage_key,
                 upload_url_issued_at, upload_url_expires_at, upload_session_expires_at, confirmed_content_type,
                 confirmed_size_bytes, storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                 uploader_display_name_snapshot, activated_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'application/pdf', 1024, ?, 'private-bucket', ?,
                    ?, ?, ?, 'application/pdf', 1024, ?, 'AES256', ?, ?, '홍길동', ?, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            number,
            replacesVersionId,
            uploaderId,
            UUID.randomUUID(),
            status.name,
            filename,
            SHA256,
            "managed/company-documents/2026/08/$documentId/$versionId",
            changedAt.minusMinutes(1),
            changedAt.plusMinutes(9),
            changedAt.plusMinutes(29),
            "storage-$number",
            changedAt,
            changedAt,
            changedAt.takeIf { status == CompanyDocumentVersionStatus.VERIFIED },
            changedAt.minusMinutes(1),
            changedAt,
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status,name) VALUES (?, 'ACTIVE', '홍길동') RETURNING id",
                Long::class.java,
                "owner-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(businessNumber: String = "1234567890"): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                VALUES ('CLIENT', '메이트건설', ?, '홍길동', 'LEGACY', ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                CURRENT_AT,
                CURRENT_AT,
            ),
        )

    private data class Fixture(
        val ownerId: Long,
        val companyId: Long,
        val documentId: UUID,
        val currentVersionId: UUID,
        val candidateVersionId: UUID,
    )

    private companion object {
        val CURRENT_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-28T12:00:00+09:00")
        val CANDIDATE_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-28T13:00:00+09:00")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.IsolatedPostgresTestDatabase
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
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

class CompanyDocumentReadPersistenceAdapterTest {
    private lateinit var database: IsolatedPostgresTestDatabase
    private lateinit var jdbc: JdbcTemplate
    private lateinit var adapter: CompanyDocumentReadPersistenceAdapter
    private lateinit var transaction: TransactionTemplate
    private lateinit var fixture: Fixture

    @BeforeEach
    fun setUp() {
        database = SharedPostgresTestServers.application.createDatabase()
        val dataSource = DriverManagerDataSource(database.jdbcUrl, database.username, database.password)
        jdbc = JdbcTemplate(dataSource)
        jdbc.execute("ALTER TABLE company_document_versions DROP CONSTRAINT chk_company_document_versions_completion_lifecycle")
        adapter = CompanyDocumentReadPersistenceAdapter(DSL.using(dataSource, SQLDialect.POSTGRES))
        transaction = TransactionTemplate(DataSourceTransactionManager(dataSource))
        fixture = insertFixture()
    }

    @AfterEach
    fun tearDown() {
        database.close()
    }

    @Test
    fun `pre-company owner만 metadata와 managed exact snapshot을 조회한다`() {
        assertThat(adapter.findAuthorizedVersions(fixture.ownerId, fixture.documentId)).hasSize(2)
        assertThat(adapter.findAuthorizedVersions(fixture.viewerId, fixture.documentId)).isNull()

        val exact = adapter.findAuthorizedAccessVersion(fixture.ownerId, fixture.documentId, fixture.currentVersionId)
        assertThat(exact?.storageVersionId?.value).isEqualTo("managed-v2")
        assertThat(exact?.storageLocation?.key).endsWith(fixture.currentVersionId.toString())
    }

    @Test
    fun `company metadata와 원본 leaf를 분리하고 uploader는 원본을 우회하지 못한다`() {
        attachCompany()
        insertMembership(fixture.viewerId, "VIEWER", "ACTIVE")
        insertMembership(fixture.adminId, "ADMIN", "ACTIVE")
        insertMembership(fixture.uploaderId, "AGENT", "ACTIVE")

        assertThat(adapter.findAuthorizedVersions(fixture.viewerId, fixture.documentId)).hasSize(2)
        assertThat(adapter.findAuthorizedAccessVersion(fixture.viewerId, fixture.documentId, fixture.currentVersionId)).isNull()
        assertThat(adapter.findAuthorizedAccessVersion(fixture.adminId, fixture.documentId, fixture.currentVersionId)).isNotNull()
        assertThat(adapter.findAuthorizedAccessVersion(fixture.uploaderId, fixture.documentId, fixture.currentVersionId)).isNull()
        jdbc.update(
            """
            INSERT INTO company_membership_permissions (membership_id, permission_code, created_at)
            SELECT id, ?, ? FROM company_memberships WHERE account_id=? AND company_id=?
            """.trimIndent(),
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
            NOW,
            fixture.viewerId,
            fixture.companyId,
        )
        assertThat(adapter.findAuthorizedAccessVersion(fixture.viewerId, fixture.documentId, fixture.currentVersionId)).isNotNull()
        jdbc.update(
            """
            DELETE FROM company_membership_permissions
            WHERE membership_id = (
                SELECT id FROM company_memberships WHERE account_id=? AND company_id=?
            ) AND permission_code=?
            """.trimIndent(),
            fixture.viewerId,
            fixture.companyId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
        )
        assertThat(adapter.findAuthorizedAccessVersion(fixture.viewerId, fixture.documentId, fixture.currentVersionId)).isNull()
        assertThat(adapter.findAuthorizedVersions(fixture.outsiderId, fixture.documentId)).isNull()
    }

    @Test
    fun `LEFT membership은 metadata와 access 모두 NOT_FOUND snapshot이고 history는 version 내림차순이다`() {
        attachCompany()
        insertMembership(fixture.viewerId, "VIEWER", "LEFT")

        assertThat(adapter.findAuthorizedVersions(fixture.viewerId, fixture.documentId)).isNull()
        assertThat(adapter.findAuthorizedAccessVersion(fixture.viewerId, fixture.documentId, fixture.currentVersionId)).isNull()
        insertMembership(fixture.adminId, "ADMIN", "ACTIVE")
        assertThat(adapter.findAuthorizedVersions(fixture.adminId, fixture.documentId)?.map { it.versionNumber })
            .containsExactly(2, 1)
    }

    @Test
    fun `soft deleted 문서는 보존된 version metadata와 managed object 접근을 모두 숨긴다`() {
        val deletedAt = NOW.plusDays(1)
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

        assertThat(adapter.findAuthorizedVersions(fixture.ownerId, fixture.documentId)).isNull()
        assertThat(adapter.findAuthorizedAccessVersion(fixture.ownerId, fixture.documentId, fixture.currentVersionId)).isNull()
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_document_versions WHERE document_id=?", Long::class.java, fixture.documentId),
        ).isEqualTo(2L)
    }

    private fun attachCompany() {
        jdbc.update("UPDATE company_documents SET company_id = ? WHERE id = ?", fixture.companyId, fixture.documentId)
    }

    private fun insertMembership(
        accountId: Long,
        role: String,
        status: String,
    ) {
        jdbc.insertCompanyMembershipFixture(
            accountId,
            fixture.companyId,
            role,
            status,
            NOW,
            fixture.adminId,
        )
    }

    private fun insertFixture(): Fixture {
        val owner = insertAccount("owner")
        val uploader = insertAccount("uploader")
        val viewer = insertAccount("viewer")
        val admin = insertAccount("admin")
        val outsider = insertAccount("outsider")
        val company =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                    VALUES ('CLIENT', 'Mate', ?, '대표', 'LEGACY', ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "1234567891",
                    NOW,
                    NOW,
                ),
            )
        val documentId = UUID.randomUUID()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        transaction.executeWithoutResult {
            jdbc.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                documentId,
                owner,
                second,
                NOW,
                NOW,
            )
            insertVersion(documentId, first, 1, owner, null, "managed-v1", NOW.minusHours(2))
            insertVersion(documentId, second, 2, uploader, first, "managed-v2", NOW.minusHours(1))
        }
        return Fixture(owner, uploader, viewer, admin, outsider, company, documentId, second)
    }

    private fun insertVersion(
        documentId: UUID,
        versionId: UUID,
        number: Int,
        uploaderId: Long,
        replaces: UUID?,
        storageVersion: String,
        createdAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, replaces_version_id, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256, storage_bucket, storage_key,
                 upload_url_issued_at, upload_url_expires_at, upload_session_expires_at, confirmed_content_type,
                 confirmed_size_bytes, storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                 uploader_display_name_snapshot, activated_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, 'VERIFIED', 'document.pdf', 'application/pdf', 1024, ?, 'private-bucket', ?,
                    ?, ?, ?, 'application/pdf', 1024, ?, 'AES256', ?, ?, NULL, ?, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            number,
            replaces,
            uploaderId,
            UUID.randomUUID(),
            SHA256,
            "managed/company-documents/2026/08/$documentId/$versionId",
            createdAt,
            createdAt.plusMinutes(10),
            createdAt.plusMinutes(30),
            storageVersion,
            createdAt,
            createdAt,
            createdAt,
            createdAt,
            createdAt,
        )
    }

    private fun insertAccount(prefix: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "$prefix-${UUID.randomUUID()}@example.com",
            ),
        )

    private data class Fixture(
        val ownerId: Long,
        val uploaderId: Long,
        val viewerId: Long,
        val adminId: Long,
        val outsiderId: Long,
        val companyId: Long,
        val documentId: UUID,
        val currentVersionId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T09:00:00+09:00")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}

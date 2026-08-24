package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.ConfirmCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FindCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyDocumentDeletionPersistenceAdapterTest {
    @Autowired
    private lateinit var deletionPort: CompanyDocumentDeletionPersistencePort

    @Autowired
    private lateinit var uploadPort: CompanyDocumentUploadPersistencePort

    @Autowired
    private lateinit var replacementPort: CompanyDocumentReplacementPersistencePort

    @Autowired
    private lateinit var completionPort: CompanyDocumentCompletionPersistencePort

    @Autowired
    private lateinit var processingPort: CompanyDocumentProcessingPersistencePort

    @Autowired
    private lateinit var readPort: CompanyDocumentReadPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
    }

    @Test
    fun `미귀속 owner 삭제와 재삭제는 DB가 확정한 같은 시각으로 수렴하고 pointer를 보존한다`() {
        val ownerId = insertAccount("owner")
        val outsiderId = insertAccount("outsider")
        val current = createCurrent(ownerId)
        val candidate = createCandidate(current, ownerId)

        val first = deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(ownerId, current.documentId))
        val replay = deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(ownerId, current.documentId))

        assertThat(first).isInstanceOf(CompanyDocumentDeletionOutcome.Deleted::class.java)
        assertThat(replay).isEqualTo(first)
        val deleted = first as CompanyDocumentDeletionOutcome.Deleted
        assertThat(deleted.purgeAt).isEqualTo(deleted.deletedAt.plusDays(30))
        assertThat(deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(outsiderId, current.documentId)))
            .isEqualTo(CompanyDocumentDeletionOutcome.NotFound)
        val document = jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", current.documentId)
        assertThat(document["status"]).isEqualTo("DELETED")
        assertThat(document["updated_at"]).isEqualTo(document["deleted_at"])
        assertThat(document["purge_state"]).isEqualTo("PENDING")
        assertThat(document["purge_attempt_count"]).isEqualTo(0)
        assertThat(document["purge_next_attempt_at"]).isEqualTo(document["purge_after"])
        assertThat(document["current_version_id"]).isEqualTo(current.versionId)
        assertThat(document["replacement_candidate_version_id"]).isEqualTo(candidate.versionId)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_document_versions WHERE document_id=?", Long::class.java, current.documentId),
        ).isEqualTo(2L)
    }

    @Test
    fun `회사 귀속 뒤 uploader는 우회하지 못하고 legacy VIEWER도 문서관리 leaf가 있으면 삭제한다`() {
        val currentUploader = attachedFixture("current-uploader")
        assertThat(
            deletionPort.delete(
                DeleteCompanyDocumentPersistenceCommand(currentUploader.ownerId, currentUploader.document.documentId),
            ),
        ).isEqualTo(CompanyDocumentDeletionOutcome.NotFound)

        val delegatedFixture = attachedFixture("delegated")
        val delegatedId = insertAccount("delegated")
        jdbc.insertCompanyMembershipFixture(
            delegatedId,
            delegatedFixture.companyId,
            "VIEWER",
            "ACTIVE",
            NOW,
            delegatedFixture.ownerId,
            CompanyPermissionPresetRegistry.viewerPermissions +
                CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
        )
        assertThat(
            deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(delegatedId, delegatedFixture.document.documentId)),
        ).isInstanceOf(CompanyDocumentDeletionOutcome.Deleted::class.java)

        val adminFixture = attachedFixture("admin")
        val adminId = insertAccount("admin")
        insertMembership(adminId, adminFixture.companyId, "ADMIN", "ACTIVE", adminFixture.ownerId)
        assertThat(
            deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(adminId, adminFixture.document.documentId)),
        ).isInstanceOf(CompanyDocumentDeletionOutcome.Deleted::class.java)
    }

    @Test
    fun `viewer candidate uploader LEFT outsider와 미존재 문서는 같은 NOT_FOUND다`() {
        val fixture = attachedFixture("denied")
        val candidateUploader = insertAccount("candidate-uploader")
        val viewer = insertAccount("viewer")
        val left = insertAccount("left")
        val outsider = insertAccount("outsider")
        insertMembership(candidateUploader, fixture.companyId, "ADMIN", "ACTIVE", fixture.ownerId)
        val candidate = createCandidate(fixture.document, candidateUploader)
        jdbc.update(
            """
            DELETE FROM company_membership_permissions
            WHERE membership_id = (
                SELECT id FROM company_memberships WHERE account_id=? AND company_id=?
            ) AND permission_code=?
            """.trimIndent(),
            candidateUploader,
            fixture.companyId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
        )
        insertMembership(viewer, fixture.companyId, "VIEWER", "ACTIVE", fixture.ownerId)
        insertMembership(left, fixture.companyId, "ADMIN", "LEFT", fixture.ownerId)

        listOf(candidateUploader, viewer, left, outsider).forEach { accountId ->
            assertThat(
                deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(accountId, fixture.document.documentId)),
            ).isEqualTo(CompanyDocumentDeletionOutcome.NotFound)
        }
        assertThat(deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(fixture.ownerId, UUID.randomUUID())))
            .isEqualTo(CompanyDocumentDeletionOutcome.NotFound)
        assertThat(documentStatus(fixture.document.documentId)).isEqualTo("ACTIVE")
        assertThat(documentPointer(fixture.document.documentId, "replacement_candidate_version_id"))
            .isEqualTo(candidate.versionId)
    }

    @Test
    fun `삭제 순간 read processing replacement와 upload completion이 ACTIVE fence에서 거부된다`() {
        val ownerId = insertAccount("fence-owner")
        val current = createCurrent(ownerId)
        val candidate = createCandidate(current, ownerId)
        val query = CompanyDocumentCompletionQuery(ownerId, current.documentId, candidate.versionId)

        assertThat(readPort.findAuthorizedVersions(ownerId, current.documentId)).hasSize(2)
        assertThat(processingPort.findCurrentProcessing(FindCompanyDocumentProcessingCommand(ownerId, current.documentId)))
            .isNotNull()
        assertThat(completionPort.findCompletionCandidate(query)).isNotNull()

        deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(ownerId, current.documentId))

        assertThat(readPort.findAuthorizedVersions(ownerId, current.documentId)).isNull()
        assertThat(processingPort.findCurrentProcessing(FindCompanyDocumentProcessingCommand(ownerId, current.documentId)))
            .isNull()
        assertThat(completionPort.findCompletionCandidate(query)).isNull()
        assertThat(
            completionPort.confirmAndEnqueue(
                ConfirmCompanyDocumentUploadCommand(
                    query,
                    SHA256,
                    "application/pdf",
                    1024,
                    requireNotNull(CompanyDocumentStorageVersionId.from("late-source-version")),
                    CompanyDocumentStorageEncryption.AES256,
                    NOW.plusMinutes(3),
                    NOW.plusMinutes(3),
                    UUID.randomUUID(),
                ),
            ),
        ).isNull()
        assertThat(
            replacementPort.createOrFindCandidate(
                replacementCommand(current, ownerId, NOW.plusMinutes(4)),
            ),
        ).isEqualTo(CompanyDocumentReplacementOutcome.NotFound)
    }

    private fun attachedFixture(prefix: String): AttachedFixture {
        val ownerId = insertAccount("$prefix-owner")
        val document = createCurrent(ownerId)
        val companyId = insertCompany()
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, document.documentId)
        insertMembership(ownerId, companyId, "AGENT", "ACTIVE", ownerId)
        return AttachedFixture(ownerId, companyId, document)
    }

    private fun createCurrent(accountId: Long): CompanyDocumentUploadRecord {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        return uploadPort.createOrFind(
            InitialCompanyDocumentSaveCommand(
                documentId = documentId,
                versionId = versionId,
                uploaderAccountId = accountId,
                idempotencyKey = UUID.randomUUID(),
                upload = UPLOAD,
                storageLocation = location(documentId, versionId),
                uploadUrlIssuedAt = NOW,
                uploadUrlExpiresAt = NOW.plusMinutes(10),
                uploadSessionExpiresAt = NOW.plusMinutes(30),
                createdAt = NOW,
            ),
        )
    }

    private fun createCandidate(
        current: CompanyDocumentUploadRecord,
        uploaderAccountId: Long,
    ): CompanyDocumentUploadRecord =
        (
            replacementPort.createOrFindCandidate(
                replacementCommand(current, uploaderAccountId),
            ) as CompanyDocumentReplacementOutcome.Accepted
        ).record

    private fun replacementCommand(
        current: CompanyDocumentUploadRecord,
        uploaderAccountId: Long,
        createdAt: OffsetDateTime = NOW.plusMinutes(1),
    ): CompanyDocumentReplacementSaveCommand {
        val versionId = UUID.randomUUID()
        return CompanyDocumentReplacementSaveCommand(
            documentId = current.documentId,
            versionId = versionId,
            replacesVersionId = current.versionId,
            uploaderAccountId = uploaderAccountId,
            idempotencyKey = UUID.randomUUID(),
            upload = UPLOAD,
            storageLocation = location(current.documentId, versionId),
            uploadUrlIssuedAt = createdAt,
            uploadUrlExpiresAt = createdAt.plusMinutes(10),
            uploadSessionExpiresAt = createdAt.plusMinutes(30),
            createdAt = createdAt,
        )
    }

    private fun location(
        documentId: UUID,
        versionId: UUID,
    ) = CompanyDocumentStorageLocation(
        "private-bucket",
        "quarantine/company-documents/2026/08/$documentId/$versionId",
    )

    private fun insertAccount(prefix: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, name, status) VALUES (?, ?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "$prefix-${UUID.randomUUID()}@example.com",
                prefix.take(20),
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                VALUES ('CLIENT', 'Mate', ?, '대표', 'LEGACY', ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                UUID
                    .randomUUID()
                    .toString()
                    .filter(Char::isDigit)
                    .padEnd(10, '0')
                    .take(10),
                NOW,
                NOW,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        role: String,
        status: String,
        actorId: Long,
    ) {
        jdbc.insertCompanyMembershipFixture(
            accountId,
            companyId,
            role,
            status,
            NOW,
            actorId,
        )
    }

    private fun documentStatus(documentId: UUID): String =
        requireNotNull(jdbc.queryForObject("SELECT status FROM company_documents WHERE id=?", String::class.java, documentId))

    private fun documentPointer(
        documentId: UUID,
        column: String,
    ): UUID? = jdbc.queryForObject("SELECT $column FROM company_documents WHERE id=?", UUID::class.java, documentId)

    private data class AttachedFixture(
        val ownerId: Long,
        val companyId: Long,
        val document: CompanyDocumentUploadRecord,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-01-01T09:00:00+09:00")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val UPLOAD =
            CompanyDocumentUpload.of(
                "BUSINESS_REGISTRATION",
                "document.pdf",
                "application/pdf",
                1024,
                SHA256,
            )
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxQueryPort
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
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyDocumentDeletionPersistenceAdapterTest {
    @Autowired
    private lateinit var box: CompanyDocumentBoxQueryPort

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

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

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
    fun `영구 삭제한 서류는 회사가 잠겨 있어도 NOT_FOUND다`() {
        val fixture = attachedFixture("purged")
        val admin = insertAccount("purged-admin")
        insertMembership(admin, fixture.companyId, "ADMIN", "ACTIVE", fixture.ownerId)
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val deletedAt = NOW.plusDays(1)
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
            command.documentId,
        )

        val executor = Executors.newSingleThreadExecutor()
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbc.queryForMap("SELECT id FROM companies WHERE id=? FOR UPDATE", fixture.companyId)
                val deletion = executor.submit<CompanyDocumentDeletionOutcome> { deletionPort.delete(command) }
                assertThat(deletion.get(10, TimeUnit.SECONDS)).isEqualTo(CompanyDocumentDeletionOutcome.NotFound)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `교체 승인이 서류를 잠근 동안 삭제가 회사와 사업자 잠금을 선점하지 않는다`() {
        val (fixture, admin) = verifiedFixture()
        createCandidate(fixture.document, admin)
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    jdbc.queryForMap("SELECT id FROM company_documents WHERE id=? FOR UPDATE", command.documentId)
                    val deletion = executor.submit<CompanyDocumentDeletionOutcome> { deletionPort.delete(command) }
                    awaitDeletion(deletion)
                    // 교체 승인과 같은 순서로 회사와 사업자를 기다리지 않고 잠글 수 있어야 한다.
                    jdbc.queryForMap("SELECT id FROM companies WHERE id=? FOR UPDATE NOWAIT", fixture.companyId)
                    lockBusinessIdentity(fixture.companyId)
                    deletion
                }
            val outcome = requireNotNull(future).get(10, TimeUnit.SECONDS)
            assertThat((outcome as CompanyDocumentDeletionOutcome.Deleted).verificationRevoked).isTrue()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `통합 확정이 회사를 잠근 동안 삭제가 사업자를 선점하지 않고 심사 상태를 다시 확인한다`() {
        val (fixture, admin) = verifiedFixture()
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbc.queryForMap("SELECT id FROM companies WHERE id=? FOR UPDATE", fixture.companyId)
                val deletion = executor.submit<MateException> { assertThrows<MateException> { deletionPort.delete(command) } }
                assertThat(deletion.get(10, TimeUnit.SECONDS).errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
                lockBusinessIdentity(fixture.companyId)
                startMerge(fixture.companyId, admin)
            }
            val failure = assertThrows<MateException> { deletionPort.delete(command) }
            assertThat(failure.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
            assertThat(documentStatus(command.documentId)).isEqualTo("ACTIVE")
            assertThat(currentEvidence(fixture.companyId)).isEqualTo(fixture.document.versionId)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `다른 등록이 사업자를 먼저 잠그면 인증 근거 삭제는 충돌을 알리고 원본을 보존한다`() {
        val (fixture, admin) = verifiedFixture()
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                lockBusinessIdentity(fixture.companyId)
                val deletion = executor.submit<MateException> { assertThrows<MateException> { deletionPort.delete(command) } }
                assertThat(deletion.get(10, TimeUnit.SECONDS).errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
            }
            assertThat(documentStatus(command.documentId)).isEqualTo("ACTIVE")
            assertThat(currentEvidence(fixture.companyId)).isEqualTo(fixture.document.versionId)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun lockBusinessIdentity(companyId: Long) {
        jdbc.queryForMap("SELECT business_number FROM business_identities WHERE verified_company_id=? FOR UPDATE NOWAIT", companyId)
    }

    private fun awaitDeletion(deletion: Future<*>) {
        val sql = "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))"
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (!deletion.isDone && System.nanoTime() < deadline) {
            if (jdbc.queryForObject(sql, Boolean::class.java) == true) return
            Thread.sleep(20)
        }
        error("삭제가 선행 작업을 기다리지 않았습니다.")
    }

    @Test
    fun `표시 중인 교체 후보와 다른 판본이 인증 근거여도 서류 전체 삭제로 인증만 해제한다`() {
        val (fixture, admin) = verifiedFixture()
        val candidate = createCandidate(fixture.document, admin)
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val list = box.findPage(CompanyDocumentBoxPageReadQuery(fixture.companyId, 0, 20))
        assertThat(list.content.single().versionId).isEqualTo(candidate.versionId)
        assertThat(list.content.single().verificationEvidence).isTrue()
        val detail = processingPort.findCurrentProcessing(FindCompanyDocumentProcessingCommand(admin, fixture.document.documentId))
        assertThat(detail?.verificationEvidence).isTrue()

        val result = deletionPort.delete(command) as CompanyDocumentDeletionOutcome.Deleted

        assertThat(result.verificationRevoked).isTrue()
        assertThat(result.purgeAt).isEqualTo(result.deletedAt.plusDays(30))
        assertThat(documentStatus(fixture.document.documentId)).isEqualTo("DELETED")
        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", fixture.companyId)
        assertThat(company["verification_status"]).isEqualTo("UNVERIFIED")
        assertThat(company["verified_at"]).isNull()
        assertThat(company["verified_by_document_version_id"]).isNull()
        assertThat(company["opening_date"].toString()).isEqualTo("2001-01-01")
        assertThat(company["representative_name"]).isEqualTo("대표")
        val identity = jdbc.queryForMap("SELECT * FROM business_identities WHERE unverified_company_id=?", fixture.companyId)
        assertThat(identity["status"]).isEqualTo("UNVERIFIED")
        assertThat(identity["verified_company_id"]).isNull()
        assertThat(identity["verified_document_version_id"]).isNull()

        // 새 서류로 다시 인증한 이후에도 이전 서류의 재삭제가 인증을 풀지 않아야 한다.
        val replacement = createCurrent(admin)
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", fixture.companyId, replacement.documentId)
        verifyCompany(fixture.companyId, replacement.versionId)
        val replay = deletionPort.delete(command) as CompanyDocumentDeletionOutcome.Deleted
        assertThat(replay.verificationRevoked).isFalse()
        assertThat(replay.deletedAt).isEqualTo(result.deletedAt)
        assertThat(currentEvidence(fixture.companyId)).isEqualTo(replacement.versionId)
    }

    @Test
    fun `회사 인증과 무관한 다른 서류만 삭제하면 인증은 유지한다`() {
        val (fixture, admin) = verifiedFixture()
        // 회사당 같은 유형의 활성 서류는 하나뿐이다. 과거 근거가 이미 정리된 뒤 새로 보관한 서류를 재현한다.
        jdbc.update(
            "UPDATE companies SET verified_by_document_version_id=NULL, verification_evidence_purged_at=now() WHERE id=?",
            fixture.companyId,
        )
        jdbc.update(
            "UPDATE business_identities SET verified_document_version_id=NULL, verification_evidence_purged_at=now() WHERE verified_company_id=?",
            fixture.companyId,
        )
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val result = deletionPort.delete(command) as CompanyDocumentDeletionOutcome.Deleted
        assertThat(result.verificationRevoked).isFalse()
        assertThat(jdbc.queryForMap("SELECT verification_status FROM companies WHERE id=?", fixture.companyId)["verification_status"])
            .isEqualTo("VERIFIED")
        assertThat(documentStatus(fixture.document.documentId)).isEqualTo("DELETED")
    }

    @Test
    fun `동일한 사업자번호의 미인증 회사가 이미 있으면 서류와 인증을 유지한다`() {
        val (fixture, admin) = verifiedFixture()
        jdbc.update(
            """
            INSERT INTO companies(type, company_name, business_number, verification_status)
            SELECT type, '기존 미인증 회사', business_number, 'UNVERIFIED' FROM companies WHERE id=?
            """.trimIndent(),
            fixture.companyId,
        )
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val error = assertThrows<MateException> { deletionPort.delete(command) }
        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(currentEvidence(fixture.companyId)).isEqualTo(fixture.document.versionId)
        assertThat(documentStatus(fixture.document.documentId)).isEqualTo("ACTIVE")
    }

    @Test
    fun `통합 검토가 끝나지 않으면 인증 근거와 서류를 함께 유지한다`() {
        val (fixture, admin) = verifiedFixture()
        startMerge(fixture.companyId, admin)
        val command = DeleteCompanyDocumentPersistenceCommand(admin, fixture.document.documentId)
        val error = assertThrows<MateException> { deletionPort.delete(command) }
        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        assertThat(currentEvidence(fixture.companyId)).isEqualTo(fixture.document.versionId)
        assertThat(documentStatus(fixture.document.documentId)).isEqualTo("ACTIVE")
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

    private fun startMerge(
        companyId: Long,
        admin: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_merge_cases(
                business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                initiator_membership_id,revision,review_requested_by_account_id,review_requested_by_membership_id,
                review_requested_at,manual_settings_decision,created_at,updated_at
            )
            SELECT c.business_number,'IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',c.id,c.id,m.account_id,
                   m.id,1,m.account_id,m.id,now(),'NOT_APPLICABLE',now(),now()
            FROM companies c JOIN company_memberships m ON m.company_id=c.id WHERE c.id=? AND m.account_id=?
            """.trimIndent(),
            companyId,
            admin,
        )
    }

    private fun verifiedFixture(): Pair<AttachedFixture, Long> {
        val fixture = attachedFixture("verified")
        val admin = insertAccount("admin")
        insertMembership(admin, fixture.companyId, "ADMIN", "ACTIVE", fixture.ownerId)
        verifyCompany(fixture.companyId, fixture.document.versionId)
        return fixture to admin
    }

    private fun verifyCompany(
        companyId: Long,
        versionId: UUID,
    ) {
        jdbc.update(
            """
            UPDATE companies SET verification_status='VERIFIED', opening_date='2001-01-01',
                verified_at=now(), verified_by_document_version_id=? WHERE id=?
            """.trimIndent(),
            versionId,
            companyId,
        )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number,status,verified_company_id,verified_document_version_id,verified_at,created_at,updated_at)
            SELECT business_number,'VERIFIED',id,verified_by_document_version_id,now(),now(),now() FROM companies WHERE id=?
            ON CONFLICT(business_number) DO UPDATE SET status='VERIFIED', verified_company_id=excluded.verified_company_id,
                unverified_company_id=NULL, verified_document_version_id=excluded.verified_document_version_id, verified_at=now()
            """.trimIndent(),
            companyId,
        )
    }

    private fun currentEvidence(companyId: Long): UUID? =
        jdbc.queryForObject(
            """
            SELECT c.verified_by_document_version_id FROM companies c
            JOIN business_identities i ON i.verified_company_id=c.id AND i.verified_document_version_id=c.verified_by_document_version_id
            WHERE c.id=? AND c.verification_status='VERIFIED' AND i.status='VERIFIED'
            """.trimIndent(),
            UUID::class.java,
            companyId,
        )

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

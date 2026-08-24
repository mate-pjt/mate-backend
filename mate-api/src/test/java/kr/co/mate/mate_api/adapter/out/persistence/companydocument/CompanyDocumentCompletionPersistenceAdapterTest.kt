package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.ConfirmCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RejectCompanyDocumentUploadCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadFailureCode
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyDocumentCompletionPersistenceAdapterTest {
    @Autowired
    private lateinit var completionPort: CompanyDocumentCompletionPersistencePort

    @Autowired
    private lateinit var uploadPort: CompanyDocumentUploadPersistencePort

    @Autowired
    private lateinit var replacementPort: CompanyDocumentReplacementPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private var accountId: Long = 0

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
        accountId = insertAccount("completion-persistence@example.com")
    }

    @Test
    fun `소유 Account의 current version만 완료 후보로 조회한다`() {
        val upload = createUpload(accountId)

        assertThat(completionPort.findCompletionCandidate(query(accountId, upload.documentId, upload.versionId))).isNotNull()
        assertThat(completionPort.findCompletionCandidate(query(accountId + 1, upload.documentId, upload.versionId))).isNull()
        assertThat(completionPort.findCompletionCandidate(query(accountId, UUID.randomUUID(), upload.versionId))).isNull()
    }

    @Test
    fun `완료 중복과 동시 요청은 OCR_PENDING과 job 한 건으로 수렴한다`() {
        val upload = createUpload(accountId)
        val query = query(accountId, upload.documentId, upload.versionId)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                (1..2).map {
                    executor.submit<kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionRecord?> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        completionPort.confirmAndEnqueue(confirmCommand(query, UUID.randomUUID()))
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(results).allSatisfy { assertThat(it?.status).isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING) }
            assertThat(jobCount()).isEqualTo(1L)
            assertThat(completionPort.confirmAndEnqueue(confirmCommand(query, UUID.randomUUID()))?.status)
                .isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING)
            assertThat(jobCount()).isEqualTo(1L)
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `OCR job insert가 실패하면 상태 전이도 rollback된다`() {
        val otherAccountId = insertAccount("completion-other@example.com")
        val otherUpload = createUpload(otherAccountId)
        val duplicateJobId = UUID.randomUUID()
        completionPort.confirmAndEnqueue(
            confirmCommand(query(otherAccountId, otherUpload.documentId, otherUpload.versionId), duplicateJobId),
        )
        val upload = createUpload(accountId)
        val query = query(accountId, upload.documentId, upload.versionId)

        assertThatThrownBy { completionPort.confirmAndEnqueue(confirmCommand(query, duplicateJobId)) }
            .isInstanceOf(MateException::class.java)

        assertThat(completionPort.findCompletionCandidate(query)?.status).isEqualTo(CompanyDocumentVersionStatus.UPLOAD_READY)
        assertThat(jobCount()).isEqualTo(1L)
    }

    @Test
    fun `HEAD 이후 session이 만료되면 완료 CAS와 OCR job 생성을 거부한다`() {
        val upload = createUpload(accountId)
        val query = query(accountId, upload.documentId, upload.versionId)

        val result = completionPort.confirmAndEnqueue(confirmCommand(query, UUID.randomUUID(), NOW.plusMinutes(30)))

        assertThat(result?.status).isEqualTo(CompanyDocumentVersionStatus.UPLOAD_READY)
        assertThat(jobCount()).isZero()
    }

    @Test
    fun `무결성 거절은 안전한 실패 코드만 남기고 OCR job을 만들지 않는다`() {
        val upload = createUpload(accountId)
        val query = query(accountId, upload.documentId, upload.versionId)

        val rejected =
            completionPort.rejectIntegrity(
                RejectCompanyDocumentUploadCommand(
                    query,
                    CompanyDocumentUploadFailureCode.UPLOAD_INTEGRITY_MISMATCH,
                    NOW.plusSeconds(2),
                ),
            )

        assertThat(rejected?.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        assertThat(jobCount()).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT failure_code FROM company_document_versions WHERE id = ?",
                String::class.java,
                upload.versionId,
            ),
        ).isEqualTo("UPLOAD_INTEGRITY_MISMATCH")
        assertThat(completionPort.confirmAndEnqueue(confirmCommand(query, UUID.randomUUID()))?.status)
            .isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        assertThat(jobCount()).isZero()
    }

    @Test
    fun `replacement candidate는 미귀속 owner만 완료하고 회사 귀속 후 leaf 없는 uploader와 current는 닫힌다`() {
        val upload = createUpload(accountId)
        val candidate = createCandidate(accountId, upload.documentId, upload.versionId)
        val otherUploaderId = insertAccount("completion-other-uploader@example.com")
        jdbcTemplate.update(
            "UPDATE company_document_versions SET uploader_account_id=? WHERE id=?",
            otherUploaderId,
            candidate.versionId,
        )

        assertThat(completionPort.findCompletionCandidate(query(accountId, upload.documentId, candidate.versionId))).isNotNull()
        assertThat(completionPort.findCompletionCandidate(query(otherUploaderId, upload.documentId, candidate.versionId))).isNull()

        val adminId = insertAccount("completion-admin@example.com")
        val companyId = insertCompany()
        jdbcTemplate.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, upload.documentId)
        insertMembership(accountId, companyId, "AGENT")
        insertMembership(adminId, companyId, "ADMIN")

        assertThat(completionPort.findCompletionCandidate(query(adminId, upload.documentId, candidate.versionId))).isNotNull()
        assertThat(completionPort.findCompletionCandidate(query(adminId, upload.documentId, upload.versionId))).isNull()
        assertThat(completionPort.findCompletionCandidate(query(accountId, upload.documentId, candidate.versionId))).isNull()
        val completed =
            completionPort.confirmAndEnqueue(
                confirmCommand(query(adminId, upload.documentId, candidate.versionId), UUID.randomUUID(), NOW.plusSeconds(2)),
            )
        assertThat(completed?.status).isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING)
    }

    private fun createUpload(ownerAccountId: Long): kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        return uploadPort.createOrFind(
            InitialCompanyDocumentSaveCommand(
                documentId = documentId,
                versionId = versionId,
                uploaderAccountId = ownerAccountId,
                idempotencyKey = UUID.randomUUID(),
                upload = UPLOAD,
                storageLocation =
                    CompanyDocumentStorageLocation(
                        "private-bucket",
                        "quarantine/company-documents/2026/08/$documentId/$versionId",
                    ),
                uploadUrlIssuedAt = NOW,
                uploadUrlExpiresAt = NOW.plusMinutes(10),
                uploadSessionExpiresAt = NOW.plusMinutes(30),
                createdAt = NOW,
            ),
        )
    }

    private fun createCandidate(
        uploaderAccountId: Long,
        documentId: UUID,
        currentVersionId: UUID,
    ): kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord {
        val versionId = UUID.randomUUID()
        val outcome =
            replacementPort.createOrFindCandidate(
                CompanyDocumentReplacementSaveCommand(
                    documentId,
                    versionId,
                    currentVersionId,
                    uploaderAccountId,
                    UUID.randomUUID(),
                    UPLOAD,
                    CompanyDocumentStorageLocation(
                        "private-bucket",
                        "quarantine/company-documents/2026/08/$documentId/$versionId",
                    ),
                    NOW.plusSeconds(1),
                    NOW.plusMinutes(10).plusSeconds(1),
                    NOW.plusMinutes(30).plusSeconds(1),
                    NOW.plusSeconds(1),
                ),
            )
        return (outcome as CompanyDocumentReplacementOutcome.Accepted).record
    }

    private fun insertCompany(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                VALUES ('CLIENT', 'Mate', '1234567891', '대표', 'LEGACY', ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                NOW,
                NOW,
            ),
        )

    private fun insertMembership(
        memberAccountId: Long,
        companyId: Long,
        role: String,
    ) {
        jdbcTemplate.insertCompanyMembershipFixture(
            memberAccountId,
            companyId,
            role,
            "ACTIVE",
            NOW,
        )
    }

    private fun query(
        ownerAccountId: Long,
        documentId: UUID,
        versionId: UUID,
    ) = CompanyDocumentCompletionQuery(ownerAccountId, documentId, versionId)

    private fun confirmCommand(
        query: CompanyDocumentCompletionQuery,
        jobId: UUID,
        confirmedAt: OffsetDateTime = NOW.plusSeconds(2),
    ) = ConfirmCompanyDocumentUploadCommand(
        query = query,
        sha256 = SHA256,
        contentType = "application/pdf",
        sizeBytes = 1024,
        storageVersionId = requireNotNull(CompanyDocumentStorageVersionId.from("version-${UUID.randomUUID()}")),
        storageEncryption = CompanyDocumentStorageEncryption.AES256,
        storageUploadedAt = NOW.plusSeconds(1),
        confirmedAt = confirmedAt,
        ocrJobId = jobId,
    )

    private fun jobCount(): Long =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM company_document_ocr_jobs", Long::class.java))

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val UPLOAD = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1024, SHA256)
    }
}

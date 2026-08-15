package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeFailureCode
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgePersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentPurgeCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyDocumentPurgePersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyDocumentPurgePersistencePort

    @Autowired
    private lateinit var readPort: CompanyDocumentReadPersistencePort

    @Autowired
    private lateinit var deletionPort: CompanyDocumentDeletionPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        cleanupOwnedGraph()
    }

    @AfterEach
    fun tearDown() {
        cleanupOwnedGraph()
    }

    @Test
    fun `due 문서는 한 worker만 claim하고 만료 lease는 새 owner와 증가한 attempt로 회수한다`() {
        val fixture = insertDueVerifiedDocument(includeGraph = false)
        val first = requireNotNull(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_ONE, NOW, NOW.plusMinutes(10))))

        assertThat(first.documentId).isEqualTo(fixture.documentId)
        assertThat(first.attemptCount).isEqualTo(1)
        assertThat(first.storageLocations).hasSize(2)
        assertThat(first.toString()).doesNotContain("private-bucket", fixture.managedKey, fixture.quarantineKey)
        assertThat(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_TWO, NOW.plusMinutes(1), NOW.plusMinutes(11))))
            .isNull()

        val reclaimed =
            requireNotNull(
                port.claimNext(
                    ClaimCompanyDocumentPurgeCommand(LEASE_TWO, NOW.plusMinutes(11), NOW.plusMinutes(21)),
                ),
            )
        assertThat(reclaimed.attemptCount).isEqualTo(2)
        assertThat(reclaimed.leaseOwner).isEqualTo(LEASE_TWO)
        assertThat(
            port.complete(
                CompleteCompanyDocumentPurgeCommand(fixture.documentId, LEASE_ONE, 1, NOW.plusMinutes(12)),
            ),
        ).isFalse()
    }

    @Test
    fun `실패 CAS는 상세 metadata를 보존하고 due 시각 전에는 다시 claim하지 않는다`() {
        val fixture = insertDueVerifiedDocument(includeGraph = true)
        requireNotNull(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_ONE, NOW, NOW.plusMinutes(10))))
        val failedAt = NOW.plusMinutes(1)
        val retryAt = failedAt.plusMinutes(5)

        assertThat(
            port.markFailed(
                FailCompanyDocumentPurgeCommand(
                    fixture.documentId,
                    LEASE_ONE,
                    1,
                    failedAt,
                    retryAt,
                    CompanyDocumentPurgeFailureCode.STORAGE_DELETE_FAILED,
                ),
            ),
        ).isTrue()
        assertThat(
            port.markFailed(
                FailCompanyDocumentPurgeCommand(
                    fixture.documentId,
                    LEASE_ONE,
                    1,
                    failedAt,
                    retryAt,
                    CompanyDocumentPurgeFailureCode.STORAGE_DELETE_FAILED,
                ),
            ),
        ).isFalse()
        assertThat(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_TWO, retryAt.minusSeconds(1), retryAt.plusMinutes(9))))
            .isNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_document_versions", Long::class.java)).isEqualTo(1L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_registration_ocr_results", Long::class.java)).isEqualTo(1L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_registration_requests", Long::class.java)).isEqualTo(1L)

        val retry = requireNotNull(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_TWO, retryAt, retryAt.plusMinutes(10))))
        assertThat(retry.attemptCount).isEqualTo(2)
    }

    @Test
    fun `replacement chain과 candidate pointer를 포함한 모든 version을 삭제한다`() {
        val fixture = insertDueVerifiedDocument(includeGraph = false)
        insertReplacementCandidate(fixture)
        val claim = requireNotNull(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_ONE, NOW, NOW.plusMinutes(10))))

        assertThat(claim.storageLocations).hasSize(3)
        assertThat(
            port.complete(
                CompleteCompanyDocumentPurgeCommand(fixture.documentId, LEASE_ONE, 1, NOW.plusMinutes(1)),
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_document_versions WHERE document_id=?",
                Long::class.java,
                fixture.documentId,
            ),
        ).isZero()
        val document = jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", fixture.documentId)
        assertThat(document["current_version_id"]).isNull()
        assertThat(document["replacement_candidate_version_id"]).isNull()
    }

    @Test
    fun `storage 완료 뒤 FK 순서로 상세 graph를 지우고 VERIFIED 증빙 파기와 PURGED tombstone을 남긴다`() {
        val fixture = insertDueVerifiedDocument(includeGraph = true)
        val claim = requireNotNull(port.claimNext(ClaimCompanyDocumentPurgeCommand(LEASE_ONE, NOW, NOW.plusMinutes(10))))

        assertThat(
            port.complete(
                CompleteCompanyDocumentPurgeCommand(
                    fixture.documentId,
                    claim.leaseOwner,
                    claim.attemptCount,
                    NOW.plusMinutes(1),
                ),
            ),
        ).isTrue()

        listOf(
            "company_registration_requests",
            "business_registration_verification_industry_matches",
            "business_registration_verification_results",
            "business_registration_verification_jobs",
            "business_registration_ocr_results",
            "company_document_ocr_jobs",
            "company_document_managed_promotions",
            "company_document_versions",
        ).forEach { table ->
            assertThat(jdbc.queryForObject("SELECT count(*) FROM $table", Long::class.java)).isZero()
        }
        val document = jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", fixture.documentId)
        assertThat(document["status"]).isEqualTo("PURGED")
        assertThat(document["current_version_id"]).isNull()
        assertThat(document["replacement_candidate_version_id"]).isNull()
        assertThat(timestamp("SELECT purged_at FROM company_documents WHERE id=?", fixture.documentId))
            .isEqualTo(NOW.plusMinutes(1))
        assertThat(document["purge_state"]).isNull()
        assertThat(document["purge_lease_owner"]).isNull()
        assertThat(document["owner_account_id"]).isEqualTo(fixture.accountId)
        assertThat(document["company_id"]).isEqualTo(fixture.companyId)
        assertThat(document["document_type"]).isEqualTo("BUSINESS_REGISTRATION")

        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", fixture.companyId)
        assertThat(company["verification_status"]).isEqualTo("VERIFIED")
        assertThat(timestamp("SELECT verified_at FROM companies WHERE id=?", fixture.companyId)).isEqualTo(VERIFIED_AT)
        assertThat(company["verified_by_document_version_id"]).isNull()
        assertThat(timestamp("SELECT verification_evidence_purged_at FROM companies WHERE id=?", fixture.companyId))
            .isEqualTo(NOW.plusMinutes(1))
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
        ).isEqualTo(NOW.plusMinutes(1))
        assertThat(readPort.findAuthorizedVersions(fixture.accountId, fixture.documentId)).isNull()
        assertThat(deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(fixture.accountId, fixture.documentId)))
            .isEqualTo(CompanyDocumentDeletionOutcome.NotFound)
    }

    private fun insertDueVerifiedDocument(includeGraph: Boolean): Fixture {
        val accountId = insertAccount()
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val managedKey = "managed/company-documents/2026/07/$documentId/$versionId"
        val quarantineKey = "quarantine/company-documents/2026/07/$documentId/$versionId"
        TransactionTemplate(transactionManager).executeWithoutResult {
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
                    (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                     original_filename, declared_content_type, declared_size_bytes, sha256,
                     storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                     upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                     storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                     quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                     source_cleanup_pending, activated_at, created_at, updated_at)
                VALUES (?, ?, 1, ?, ?, 'VERIFIED', 'document.pdf', 'application/pdf', 1024, ?,
                        'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                        'managed-version', 'AES256', ?, ?, 'private-bucket', ?, 'source-version',
                        FALSE, ?, ?, ?)
                """.trimIndent(),
                versionId,
                documentId,
                accountId,
                UUID.randomUUID(),
                SHA256,
                managedKey,
                CREATED_AT,
                CREATED_AT.plusMinutes(10),
                CREATED_AT.plusMinutes(30),
                CREATED_AT.plusSeconds(20),
                CREATED_AT.plusSeconds(20),
                quarantineKey,
                VERIFIED_AT,
                CREATED_AT,
                VERIFIED_AT,
            )
        }
        val companyId = insertVerifiedCompany(versionId)
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, documentId)
        insertVerifiedIdentity(companyId, versionId)
        if (includeGraph) insertRegistrationGraph(accountId, companyId, documentId, versionId)
        softDeleteDue(documentId)
        return Fixture(accountId, companyId, documentId, versionId, managedKey, quarantineKey)
    }

    private fun insertRegistrationGraph(
        accountId: Long,
        companyId: Long,
        documentId: UUID,
        versionId: UUID,
    ) {
        val ocrJobId = UUID.randomUUID()
        val ocrResultId = UUID.randomUUID()
        val verificationJobId = UUID.randomUUID()
        val verificationResultId = UUID.randomUUID()
        val industryId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM industries WHERE code = '4991' AND is_active = TRUE AND deleted_at IS NULL",
                    Long::class.java,
                ),
            )
        jdbc.update(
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
            VERIFIED_AT.minusSeconds(10),
            OCR_DIGEST,
            VERIFIED_AT,
            CREATED_AT.plusMinutes(1),
            VERIFIED_AT,
        )
        jdbc.update(
            """
            INSERT INTO company_document_managed_promotions
                (id, ocr_job_id, version_id, attempt_count, target_bucket, target_key,
                 target_version_id, state, reconcile_after, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'private-bucket', ?, 'managed-version', 'COMMITTED', ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            ocrJobId,
            versionId,
            "managed/company-documents/2026/07/$documentId/$versionId",
            VERIFIED_AT,
            CREATED_AT.plusMinutes(1),
            VERIFIED_AT,
        )
        jdbc.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256, business_number_normalized,
                 business_number_confidence, representative_name_normalized,
                 representative_name_confidence, opening_date_normalized, opening_date_confidence,
                 detected_content_type, page_count, engine, engine_version, model_version,
                 duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 0.9800, '대표자', 0.9700, '20200101', 0.9600,
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5',
                    7000, ?, ?, ?, ?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            BUSINESS_NUMBER,
            OCR_DIGEST,
            VERIFIED_AT,
            VERIFIED_AT,
            VERIFIED_AT,
        )
        val verificationCompletedAt = VERIFIED_AT.plusMinutes(1)
        jdbc.update(
            """
            INSERT INTO business_registration_verification_jobs
                (id, version_id, ocr_result_id, verification_generation, status, attempt_count,
                 last_attempt_started_at, result_digest, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            verificationJobId,
            versionId,
            ocrResultId,
            verificationCompletedAt.minusSeconds(5),
            VERIFICATION_DIGEST,
            verificationCompletedAt,
            VERIFIED_AT.plusSeconds(1),
            verificationCompletedAt,
        )
        jdbc.update(
            """
            INSERT INTO business_registration_verification_results
                (id, verification_job_id, version_id, ocr_result_id, outcome, result_digest,
                 nts_authenticity_status, nts_authenticity_code, nts_authenticity_checked_at,
                 nts_business_status, nts_business_status_code, nts_business_status_checked_at,
                 nara_lookup_status, nara_checked_at, proposed_company_name,
                 proposed_representative_name, proposed_phone_number, proposed_base_address,
                 primary_industry_id, primary_nara_industry_code, primary_source_industry_name,
                 primary_resolved_industry_name, proposal_source, proposal_revision,
                 verified_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 'ACCEPTED', ?, 'MATCHED', '01', ?, 'ACTIVE', '01', ?,
                    'REGISTERED', ?, '테스트회사', '대표자', '02-1234-5678', '서울시',
                    ?, '4991', '금속창호공사업', '금속창호공사업', 'NARA', 1, ?, ?, ?)
            """.trimIndent(),
            verificationResultId,
            verificationJobId,
            versionId,
            ocrResultId,
            VERIFICATION_DIGEST,
            verificationCompletedAt.minusSeconds(3),
            verificationCompletedAt.minusSeconds(2),
            verificationCompletedAt.minusSeconds(1),
            industryId,
            verificationCompletedAt,
            verificationCompletedAt,
            verificationCompletedAt,
        )
        jdbc.update(
            """
            INSERT INTO business_registration_verification_industry_matches
                (id, verification_result_id, registration_order, nara_industry_code,
                 nara_source_industry_name, resolved_industry_name, industry_id,
                 mapping_status, nara_representative, is_primary, created_at)
            VALUES (?, ?, 1, '4991', '금속창호공사업', '금속창호공사업', ?, 'MATCHED', TRUE, TRUE, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            verificationResultId,
            industryId,
            verificationCompletedAt,
        )
        val membershipId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_memberships
                        (account_id, company_id, role, status, joined_at, created_at, updated_at)
                    VALUES (?, ?, 'ADMIN', 'ACTIVE', ?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    accountId,
                    companyId,
                    verificationCompletedAt,
                    verificationCompletedAt,
                    verificationCompletedAt,
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_registration_requests
                (account_id, idempotency_key, request_digest, proposal_id, proposal_revision,
                 document_id, version_id, business_number, selected_primary_industry_id,
                 primary_industry_source, company_id, membership_id, created_at, completed_at)
            VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'NARA_ECHO', ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            UUID.randomUUID(),
            REQUEST_DIGEST,
            verificationResultId,
            documentId,
            versionId,
            BUSINESS_NUMBER,
            industryId,
            companyId,
            membershipId,
            verificationCompletedAt,
            verificationCompletedAt,
        )
    }

    private fun insertReplacementCandidate(fixture: Fixture) {
        val candidateVersionId = UUID.randomUUID()
        val candidateKey = "quarantine/company-documents/2026/07/${fixture.documentId}/$candidateVersionId"
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, replaces_version_id, uploader_account_id,
                 idempotency_key, status, original_filename, declared_content_type,
                 declared_size_bytes, sha256, storage_bucket, storage_key,
                 upload_url_issued_at, upload_url_expires_at, upload_session_expires_at,
                 created_at, updated_at)
            VALUES (?, ?, 2, ?, ?, ?, 'UPLOAD_READY', 'candidate.pdf', 'application/pdf',
                    1024, ?, 'private-bucket', ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            candidateVersionId,
            fixture.documentId,
            fixture.versionId,
            fixture.accountId,
            UUID.randomUUID(),
            SHA256,
            candidateKey,
            CREATED_AT.plusHours(2),
            CREATED_AT.plusHours(2).plusMinutes(10),
            CREATED_AT.plusHours(2).plusMinutes(30),
            CREATED_AT.plusHours(2),
            CREATED_AT.plusHours(2),
        )
        jdbc.update(
            "UPDATE company_documents SET replacement_candidate_version_id=? WHERE id=?",
            candidateVersionId,
            fixture.documentId,
        )
    }

    private fun insertVerifiedCompany(versionId: UUID): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, opening_date,
                     verification_status, verified_at, verified_by_document_version_id,
                     created_at, updated_at)
                VALUES ('CONTRACTOR', '테스트회사', ?, '대표자', DATE '2020-01-01',
                        'VERIFIED', ?, ?, ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                BUSINESS_NUMBER,
                VERIFIED_AT,
                versionId,
                CREATED_AT,
                VERIFIED_AT,
            ),
        )

    private fun insertVerifiedIdentity(
        companyId: Long,
        versionId: UUID,
    ) {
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
    }

    private fun softDeleteDue(documentId: UUID) {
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

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, password_hash, name, status) VALUES (?, 'encoded', '테스터', 'ACTIVE') RETURNING id",
                Long::class.java,
                "purge-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun cleanupOwnedGraph() {
        jdbc.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
    }

    private fun timestamp(
        sql: String,
        argument: Any,
    ): OffsetDateTime = requireNotNull(jdbc.queryForObject(sql, OffsetDateTime::class.java, argument))

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val managedKey: String,
        val quarantineKey: String,
    )

    private companion object {
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-07-01T00:00:00Z")
        val VERIFIED_AT: OffsetDateTime = CREATED_AT.plusHours(1)
        val DELETED_AT: OffsetDateTime = CREATED_AT.plusDays(1)
        val PURGE_AFTER: OffsetDateTime = DELETED_AT.plusDays(30)
        val NOW: OffsetDateTime = PURGE_AFTER.plusDays(1)
        val LEASE_ONE: UUID = UUID.fromString("40000000-0000-0000-0000-000000000076")
        val LEASE_TWO: UUID = UUID.fromString("50000000-0000-0000-0000-000000000076")
        const val BUSINESS_NUMBER = "1234567891"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val VERIFICATION_DIGEST = "1111111111111111111111111111111111111111111111111111111111111111"
        const val REQUEST_DIGEST = "2222222222222222222222222222222222222222222222222222222222222222"
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeSendPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageQuery
import kr.co.mate.mate_api.application.service.companyregistrationdispute.CompanyRegistrationDisputeDetailService
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyRegistrationDisputeDetailPersistenceAdapterTest {
    @Autowired private lateinit var detailQueryPort: CompanyRegistrationDisputeDetailQueryPort

    @Autowired private lateinit var listQueryPort: CompanyRegistrationDisputeListQueryPort

    @Autowired private lateinit var sends: CompanyMergeSendPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `history는 같은 case에 귀속된 최신 contact 50건과 decision 20건만 정해진 순서로 반환한다`() {
        val caseId = insertAppealFixture(1, NOW.minusDays(1), revision = 30)
        val otherCaseId = insertAppealFixture(2, NOW.minusDays(1), revision = 2)
        repeat(51) { index -> insertInquiry(caseId, index, NOW.minusMinutes((51 - index).toLong())) }
        insertInquiry(otherCaseId, 99, NOW.plusMinutes(1))
        repeat(21) { index ->
            insertDecision(
                caseId,
                CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW,
                expectedRevision = index.toLong() + 1,
                resultRevision = index.toLong() + 2,
                decidedAt = NOW.plusMinutes(index.toLong()),
            )
        }
        insertDecision(otherCaseId, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY, 1, 2, NOW.plusDays(1))

        val detail = requireNotNull(detailQueryPort.findDetail(caseId, contactLimit = 50, decisionLimit = 20))

        assertThat(detail.contacts.hasMore).isTrue()
        assertThat(detail.contacts.items).hasSize(50)
        assertThat(detail.contacts.items.map { it.createdAt }).isSorted
        assertThat(detail.contacts.items.map { it.actorAccountId })
            .containsOnly(requireNotNull(detail.overview.reviewRequestedByAccountId))
        assertThat(detail.contacts.items.map { it.message }).doesNotContain("문의 99")
        assertThat(detail.decisions.hasMore).isTrue()
        assertThat(detail.decisions.items).hasSize(20)
        assertThat(detail.decisions.items.map { it.decidedAt }).isSortedAccordingTo(reverseOrder())
        assertThat(detail.decisions.items.map { it.id }).doesNotContain(
            jdbc.queryForObject(
                "SELECT id FROM company_registration_dispute_decisions WHERE case_id=? ORDER BY decided_at LIMIT 1",
                Long::class.java,
                caseId,
            ),
        )
        assertThat(detail.verificationEvidence.evidenceType).isEqualTo(CompanyRegistrationDisputeEvidenceType.LEGACY)
    }

    @Test
    fun `DOCUMENT 근거는 사건의 verified company가 참조한 exact version 결과만 반환한다`() {
        val fixture = baseFixture(1)
        val versionId =
            attachDocumentEvidence(
                fixture,
                issueDate = LocalDate.parse("2026-08-10"),
                openingDate = "20200102",
            )
        val caseId = insertCase(fixture, status = "REVIEW_PENDING", revision = 1, decisionDueAt = NOW)

        val otherFixture = baseFixture(2)
        val otherVersionId =
            attachDocumentEvidence(
                otherFixture,
                issueDate = LocalDate.parse("2026-07-01"),
                openingDate = "20150304",
            )
        insertCase(otherFixture, status = "REVIEW_PENDING", revision = 1, decisionDueAt = NOW)

        val detail = requireNotNull(detailQueryPort.findDetail(caseId, contactLimit = 50, decisionLimit = 20))
        val evidence = detail.verificationEvidence

        assertThat(detail.overview.verifiedCompany.id).isEqualTo(fixture.verifiedCompanyId)
        assertThat(detail.overview.verifiedDocumentVersionId).isEqualTo(versionId)
        assertThat(detail.overview.verifiedDocumentVersionId).isNotEqualTo(otherVersionId)
        assertThat(evidence.evidenceType).isEqualTo(CompanyRegistrationDisputeEvidenceType.DOCUMENT)
        assertThat(evidence.documentType).isEqualTo("BUSINESS_REGISTRATION")
        assertThat(evidence.versionStatus).isEqualTo("VERIFIED")
        assertThat(evidence.detectedDocumentKind).isEqualTo("BUSINESS_REGISTRATION_CERTIFICATE")
        assertThat(evidence.issueDate).isEqualTo(LocalDate.parse("2026-08-10"))
        assertThat(evidence.businessNumberNormalized).isEqualTo(fixture.businessNumber)
        assertThat(evidence.businessNumberNormalized).isNotEqualTo(otherFixture.businessNumber)
        assertThat(evidence.openingDate).isEqualTo(LocalDate.parse("2020-01-02"))
        assertThat(evidence.outcome).isEqualTo("ACCEPTED")
        assertThat(evidence.rejectionReason).isNull()
        assertThat(evidence.ntsAuthenticityStatus).isEqualTo("MATCHED")
        assertThat(evidence.ntsBusinessStatus).isEqualTo("ACTIVE")
        assertThat(evidence.naraLookupStatus).isEqualTo("NOT_REGISTERED")
        assertThat(evidence.verifiedAt).isEqualTo(DOCUMENT_VERIFIED_AT)
    }

    @Test
    fun `cleanup 상태는 같은 case와 source company의 job만 반환한다`() {
        val fixture = baseFixture(3)
        val caseId =
            insertCase(
                fixture,
                status = "CLEANUP_PENDING",
                revision = 2,
                decisionDueAt = NOW.minusDays(7),
                cleanupStartedAt = CLEANUP_STARTED_AT,
            )
        insertPendingCleanupJob(caseId, fixture.sourceCompanyId, CLEANUP_STARTED_AT)

        val other = baseFixture(4)
        val otherCaseId =
            insertCase(
                other,
                status = "CLEANUP_PENDING",
                revision = 2,
                decisionDueAt = NOW.minusDays(7),
                cleanupStartedAt = CLEANUP_STARTED_AT.minusHours(1),
            )
        insertPendingCleanupJob(otherCaseId, other.sourceCompanyId, CLEANUP_STARTED_AT.minusHours(1))

        val detail = requireNotNull(detailQueryPort.findDetail(caseId, contactLimit = 50, decisionLimit = 20))

        val cleanup = requireNotNull(detail.cleanup)
        assertThat(cleanup.state).isEqualTo("PENDING")
        assertThat(cleanup.attemptCount).isZero()
        assertThat(cleanup.nextAttemptAt).isEqualTo(CLEANUP_STARTED_AT)
        assertThat(cleanup.lastStartedAt).isNull()
        assertThat(cleanup.completedAt).isNull()
        assertThat(cleanup.nextAttemptAt).isNotEqualTo(CLEANUP_STARTED_AT.minusHours(1))
    }

    @Test
    fun `철회한 검토 신청은 이력을 보존하되 원래 기한이 지나도 상세와 목록에서 지연으로 보이지 않는다`() {
        val fixture = baseFixture(5)
        val requestedAt = NOW.minusDays(6)
        val dueAt = NOW.minusMinutes(30)
        val caseId = insertCase(fixture, "REVIEW_PENDING", 1, dueAt, reviewRequestedAt = requestedAt)
        val query =
            CompanyRegistrationDisputePageQuery(
                CompanyRegistrationDisputeListScope.ACTION_REQUIRED,
                CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
                page = 0,
                size = 20,
                asOf = NOW,
            )
        val service =
            CompanyRegistrationDisputeDetailService(detailQueryPort, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC))

        assertThat(service.get(caseId).case.currentReviewReason)
            .isEqualTo(CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE)
        assertThat(listQueryPort.findPage(query).items.map { it.caseId }).containsExactly(caseId)

        val roundId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_send_rounds(
                        case_id,kind,state,sent_by_account_id,sent_by_membership_id,message,sent_at
                    ) VALUES (?,'REQUEST','ACTIVE',?,?,'검토 요청',?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    caseId,
                    fixture.sourceAccountId,
                    fixture.sourceMembershipId,
                    requestedAt,
                ),
            )
        jdbc.update(
            """
            UPDATE company_merge_cases SET request_round_id=?,request_round_state='ACTIVE',
                review_opened_at=?,review_open_origin='SOURCE_REQUEST',manual_settings_decision='PENDING'
            WHERE id=?
            """.trimIndent(),
            roundId,
            requestedAt,
            caseId,
        )
        val command =
            CompanyMergeSendCommand(
                actorAccountId = fixture.sourceAccountId,
                companyId = fixture.sourceCompanyId,
                caseId = caseId,
                roundId = roundId,
                expectedRevision = 1,
                kind = CompanyMergeSendKind.REQUEST,
            )

        assertThat(sends.change(command, resend = false, now = dueAt.minusMinutes(1)))
            .isEqualTo(CompanyMergePersistenceOutcome.Success(caseId, 2))

        val detail = service.get(caseId).case
        assertThat(detail.reviewOpening).isNull()
        assertThat(detail.currentReviewReason).isNull()
        val history = requireNotNull(detail.reviewRequest)
        assertThat(history.requestedAt.toInstant()).isEqualTo(requestedAt.toInstant())
        assertThat(history.message).isEqualTo("검토 요청")
        assertThat(listQueryPort.findPage(query).items).isEmpty()
    }

    private fun attachDocumentEvidence(
        fixture: Fixture,
        issueDate: LocalDate,
        openingDate: String,
    ): UUID =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                val documentId = UUID.randomUUID()
                val versionId = UUID.randomUUID()
                val ocrJobId = UUID.randomUUID()
                val ocrResultId = UUID.randomUUID()
                val verificationJobId = UUID.randomUUID()
                val verificationResultId = UUID.randomUUID()
                val sha256 = fixture.businessNumber.padEnd(64, 'a')
                val ocrDigest = fixture.businessNumber.padEnd(64, 'b')
                val verificationDigest = fixture.businessNumber.padEnd(64, 'c')
                val quarantineKey = "quarantine/company-documents/2026/08/$documentId/$versionId"
                val managedKey = "managed/company-documents/2026/08/$documentId/$versionId"
                jdbc.update(
                    """
                    INSERT INTO company_documents(
                        id,document_type,owner_account_id,current_version_id,status,created_at,updated_at
                    ) VALUES (?,'BUSINESS_REGISTRATION',?,?,'ACTIVE',?,?)
                    """.trimIndent(),
                    documentId,
                    fixture.initiatorAccountId,
                    versionId,
                    DOCUMENT_CREATED_AT,
                    DOCUMENT_VERIFIED_AT,
                )
                jdbc.update(
                    """
                    INSERT INTO company_document_versions(
                        id,document_id,version_number,uploader_account_id,idempotency_key,status,
                        original_filename,declared_content_type,declared_size_bytes,sha256,
                        storage_bucket,storage_key,upload_url_issued_at,upload_url_expires_at,
                        upload_session_expires_at,confirmed_content_type,confirmed_size_bytes,
                        storage_version_id,storage_encryption,storage_uploaded_at,upload_confirmed_at,
                        quarantine_storage_bucket,quarantine_storage_key,quarantine_storage_version_id,
                        source_cleanup_pending,created_at,updated_at
                    ) VALUES (
                        ?,?,1,?,?,'VERIFIED','document.pdf','application/pdf',1024,?,
                        'private-bucket',?,?,?,?, 'application/pdf',1024,
                        'managed-version','AES256',?,?,'private-bucket',?,'source-version',TRUE,?,?
                    )
                    """.trimIndent(),
                    versionId,
                    documentId,
                    fixture.initiatorAccountId,
                    UUID.randomUUID(),
                    sha256,
                    managedKey,
                    DOCUMENT_CREATED_AT,
                    DOCUMENT_CREATED_AT.plusMinutes(10),
                    DOCUMENT_CREATED_AT.plusMinutes(30),
                    DOCUMENT_CREATED_AT.plusSeconds(20),
                    DOCUMENT_CREATED_AT.plusSeconds(20),
                    quarantineKey,
                    DOCUMENT_CREATED_AT,
                    DOCUMENT_VERIFIED_AT,
                )
                jdbc.update(
                    """
                    INSERT INTO company_document_ocr_jobs(
                        id,version_id,sha256,processing_generation,status,attempt_count,last_attempt_started_at,
                        engine,engine_version,model_version,result_digest,processed_at,created_at,updated_at
                    ) VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, 'paddleocr', '3.2.0', 'PP-OCRv5', ?, ?, ?, ?)
                    """.trimIndent(),
                    ocrJobId,
                    versionId,
                    sha256,
                    DOCUMENT_VERIFIED_AT.minusSeconds(10),
                    ocrDigest,
                    DOCUMENT_VERIFIED_AT.minusSeconds(9),
                    DOCUMENT_CREATED_AT.plusSeconds(21),
                    DOCUMENT_VERIFIED_AT.minusSeconds(9),
                )
                jdbc.update(
                    """
                    INSERT INTO business_registration_ocr_results(
                        id,ocr_job_id,version_id,sha256,business_number_normalized,business_number_confidence,
                        representative_name_normalized,representative_name_confidence,
                        opening_date_normalized,opening_date_confidence,detected_document_kind,
                        document_kind_confidence,issue_date,issue_date_confidence,detected_content_type,
                        page_count,engine,engine_version,model_version,duration_ms,result_digest,
                        extracted_at,created_at,updated_at
                    ) VALUES (
                        ?,?,?,?,?,0.9800,'fixture representative',0.9700,?,0.9600,
                        'BUSINESS_REGISTRATION_CERTIFICATE',0.9900,?,0.9900,'application/pdf',
                        1,'paddleocr','3.2.0','PP-OCRv5',100,?,?,?,?
                    )
                    """.trimIndent(),
                    ocrResultId,
                    ocrJobId,
                    versionId,
                    sha256,
                    fixture.businessNumber,
                    openingDate,
                    issueDate,
                    ocrDigest,
                    DOCUMENT_VERIFIED_AT.minusSeconds(9),
                    DOCUMENT_VERIFIED_AT.minusSeconds(9),
                    DOCUMENT_VERIFIED_AT.minusSeconds(9),
                )
                jdbc.update(
                    """
                    INSERT INTO business_registration_verification_jobs(
                        id,version_id,ocr_result_id,verification_generation,status,attempt_count,
                        last_attempt_started_at,result_digest,completed_at,created_at,updated_at
                    ) VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    verificationJobId,
                    versionId,
                    ocrResultId,
                    DOCUMENT_VERIFIED_AT.minusSeconds(2),
                    verificationDigest,
                    DOCUMENT_VERIFIED_AT,
                    DOCUMENT_VERIFIED_AT.minusSeconds(3),
                    DOCUMENT_VERIFIED_AT,
                )
                jdbc.update(
                    """
                    INSERT INTO business_registration_verification_results(
                        id,verification_job_id,version_id,ocr_result_id,outcome,result_digest,
                        nts_authenticity_status,nts_authenticity_code,nts_authenticity_checked_at,
                        nts_business_status,nts_business_status_code,nts_business_status_checked_at,
                        nara_lookup_status,nara_checked_at,proposal_source,proposal_revision,
                        verified_at,created_at,updated_at
                    ) VALUES (
                        ?,?,?,?,'ACCEPTED',?,'MATCHED','01',?,'ACTIVE','01',?,
                        'NOT_REGISTERED',?,'USER_REQUIRED',1,?,?,?
                    )
                    """.trimIndent(),
                    verificationResultId,
                    verificationJobId,
                    versionId,
                    ocrResultId,
                    verificationDigest,
                    DOCUMENT_VERIFIED_AT.minusSeconds(2),
                    DOCUMENT_VERIFIED_AT.minusSeconds(1),
                    DOCUMENT_VERIFIED_AT.minusSeconds(1),
                    DOCUMENT_VERIFIED_AT,
                    DOCUMENT_VERIFIED_AT,
                    DOCUMENT_VERIFIED_AT,
                )
                jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", fixture.verifiedCompanyId, documentId)
                jdbc.update(
                    """
                    UPDATE companies
                    SET verification_status='VERIFIED', opening_date=?, verified_at=created_at,
                        verified_by_document_version_id=?, verification_evidence_purged_at=NULL
                    WHERE id=?
                    """.trimIndent(),
                    LocalDate.parse(openingDate, BASIC_DATE),
                    versionId,
                    fixture.verifiedCompanyId,
                )
                jdbc.update(
                    """
                    UPDATE business_identities
                    SET verified_document_version_id=?, verified_at=?, verification_evidence_purged_at=NULL, updated_at=?
                    WHERE business_number=?
                    """.trimIndent(),
                    versionId,
                    DOCUMENT_VERIFIED_AT,
                    DOCUMENT_VERIFIED_AT,
                    fixture.businessNumber,
                )
                versionId
            },
        )

    private fun insertAppealFixture(
        seed: Int,
        appealedAt: OffsetDateTime,
        revision: Long,
    ): Long {
        val fixture = baseFixture(seed)
        return insertCase(
            fixture,
            status = "APPEAL_SUBMITTED",
            revision = revision,
            decisionDueAt = NOW.minusDays(7),
            reviewRequestedAt = NOW.minusDays(6),
            rejectedAt = NOW.minusDays(4),
            appealDueAt = NOW.plusDays(1),
            appealSubmittedAt = appealedAt,
        )
    }

    private fun insertCase(
        fixture: Fixture,
        status: String,
        revision: Long,
        decisionDueAt: OffsetDateTime,
        reviewRequestedAt: OffsetDateTime? = null,
        rejectedAt: OffsetDateTime? = null,
        appealDueAt: OffsetDateTime? = null,
        appealSubmittedAt: OffsetDateTime? = null,
        cleanupStartedAt: OffsetDateTime? = null,
        cleanupCompletedAt: OffsetDateTime? = null,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_merge_cases(
                    business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                    initiator_membership_id,revision,decision_due_at,
                    review_requested_by_account_id,review_requested_by_membership_id,review_request_message,review_requested_at,
                    manual_settings_decision,rejected_by_account_id,rejection_reason,rejected_at,appeal_due_at,
                    appeal_submitted_by_account_id,appeal_submitted_at,cleanup_started_at,cleanup_completed_at,created_at,updated_at
                ) VALUES (
                    ?,'CROSS_COMPANY',?,?,?,?,?,?,?, ?,?,?,?, 'SKIP', ?,?,?,?, ?,?,?,?, ?,?
                ) RETURNING id
                """.trimIndent(),
                Long::class.java,
                fixture.businessNumber,
                status,
                fixture.verifiedCompanyId,
                fixture.sourceCompanyId,
                fixture.initiatorAccountId,
                fixture.initiatorMembershipId,
                revision,
                decisionDueAt,
                fixture.sourceAccountId.takeIf { reviewRequestedAt != null },
                fixture.sourceMembershipId.takeIf { reviewRequestedAt != null },
                "검토 요청".takeIf { reviewRequestedAt != null },
                reviewRequestedAt,
                fixture.initiatorAccountId.takeIf { rejectedAt != null },
                "거절 사유".takeIf { rejectedAt != null },
                rejectedAt,
                appealDueAt,
                fixture.sourceAccountId.takeIf { appealSubmittedAt != null },
                appealSubmittedAt,
                cleanupStartedAt,
                cleanupCompletedAt,
                NOW.minusDays(10),
                NOW.minusHours(1),
            ),
        )

    private fun insertPendingCleanupJob(
        caseId: Long,
        sourceCompanyId: Long,
        createdAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_merge_cleanup_jobs(
                case_id,source_company_id,state,attempt_count,next_attempt_at,created_at,updated_at
            ) VALUES (?,?,'PENDING',0,?,?,?)
            """.trimIndent(),
            caseId,
            sourceCompanyId,
            createdAt,
            createdAt,
            createdAt,
        )
    }

    private fun insertDecision(
        caseId: Long,
        decision: CompanyRegistrationDisputeDecision,
        expectedRevision: Long,
        resultRevision: Long,
        decidedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_registration_dispute_decisions(
                case_id,review_reason,decision,expected_revision,result_revision,idempotency_key,request_digest,
                actor_principal,decision_reason,user_response,decided_at
            ) VALUES (?, 'APPEAL_SUBMITTED', ?, ?, ?, ?, ?, ?, '운영 판정 사유', '사용자 답변', ?)
            """.trimIndent(),
            caseId,
            decision.name,
            expectedRevision,
            resultRevision,
            UUID.randomUUID(),
            "a".repeat(64),
            "operator-$caseId-$resultRevision",
            decidedAt,
        )
    }

    private fun insertInquiry(
        caseId: Long,
        index: Int,
        createdAt: OffsetDateTime,
    ) {
        val actor =
            jdbc.queryForMap(
                "SELECT source_company_id,review_requested_by_account_id,review_requested_by_membership_id FROM company_merge_cases WHERE id=?",
                caseId,
            )
        jdbc.update(
            """
            INSERT INTO company_merge_contacts(
                case_id,source_company_id,actor_account_id,actor_membership_id,type,idempotency_key,request_hash,message,created_at
            ) VALUES (?,?,?,?,'INQUIRY',?,?,?,?)
            """.trimIndent(),
            caseId,
            actor["source_company_id"],
            actor["review_requested_by_account_id"],
            actor["review_requested_by_membership_id"],
            UUID.randomUUID(),
            index.toString(16).padStart(64, '0'),
            "문의 $index",
            createdAt,
        )
    }

    private fun baseFixture(seed: Int): Fixture {
        val businessNumber = (1_000_000_000L + seed).toString()
        val verifiedCompanyId = insertCompany(businessNumber, "LEGACY", "인증 회사 $seed")
        val sourceCompanyId = insertCompany(businessNumber, "UNVERIFIED", "원본 회사 $seed")
        val verifiedPositionId = insertPosition(verifiedCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val initiatorAccountId = insertAccount("detail-initiator-$seed@example.com", "등록자 $seed")
        val sourceAccountId = insertAccount("detail-source-$seed@example.com", "원본 $seed")
        val initiatorMembership = insertMembership(initiatorAccountId, verifiedCompanyId, verifiedPositionId)
        val sourceMembership = insertMembership(sourceAccountId, sourceCompanyId, sourcePositionId)
        jdbc.update(
            """
            INSERT INTO business_identities(
                business_number,status,verified_company_id,unverified_company_id,created_at,updated_at
            ) VALUES (?,'VERIFIED',?,?,?,?)
            """.trimIndent(),
            businessNumber,
            verifiedCompanyId,
            sourceCompanyId,
            NOW.minusDays(10),
            NOW.minusDays(10),
        )
        return Fixture(
            businessNumber,
            verifiedCompanyId,
            sourceCompanyId,
            initiatorAccountId,
            initiatorMembership.id,
            sourceAccountId,
            sourceMembership.id,
        )
    }

    private fun insertCompany(
        businessNumber: String,
        verificationStatus: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type,company_name,business_number,representative_name,verification_status)
                VALUES ('CONSTRUCTION',?,?,'대표자',?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
                verificationStatus,
            ),
        )

    private fun insertPosition(
        companyId: Long,
        type: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                companyId,
                type,
                name,
            ),
        )

    private fun insertAccount(
        email: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,name,status) VALUES (?,?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
                name,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        positionId: Long,
    ) = memberships.insert(
        CompanyMembershipInsertCommand(
            accountId,
            companyId,
            positionId,
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
            NOW.minusDays(10),
            NOW.minusDays(10),
        ),
    )

    private data class Fixture(
        val businessNumber: String,
        val verifiedCompanyId: Long,
        val sourceCompanyId: Long,
        val initiatorAccountId: Long,
        val initiatorMembershipId: Long,
        val sourceAccountId: Long,
        val sourceMembershipId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
        val DOCUMENT_CREATED_AT: OffsetDateTime = NOW.minusDays(2)
        val DOCUMENT_VERIFIED_AT: OffsetDateTime = NOW.minusDays(1)
        val CLEANUP_STARTED_AT: OffsetDateTime = NOW.minusHours(4)
        val BASIC_DATE = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
    }
}

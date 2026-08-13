package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyRegistrationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyRegistrationPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    private val digester = CompanyOnboardingRequestDigester()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts, companies, business_identities, industries CASCADE")
    }

    @Test
    fun `connection 없이 company ADMIN 문서 identity 주력업종 request를 같은 DB 시각으로 확정한다`() {
        val fixture = insertAcceptedProposal("success@example.com")

        val outcome = port.register(command(fixture))

        assertThat(outcome).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        val registered = outcome as CompanyRegistrationPersistenceOutcome.Registered
        assertThat(registered.replayed).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT c.type = 'CLIENT'
                       AND c.company_name = '(주)테스트건설'
                       AND c.business_number = '1234567891'
                       AND c.representative_name = '테스트대표'
                       AND c.opening_date = DATE '2020-01-01'
                       AND c.verification_status = 'VERIFIED'
                       AND m.role = 'ADMIN'
                       AND m.status = 'ACTIVE'
                       AND d.company_id = c.id
                       AND v.status = 'VERIFIED'
                       AND bi.status = 'VERIFIED'
                       AND ci.is_primary = TRUE
                       AND rr.primary_industry_source = 'NARA_ECHO'
                       AND c.created_at = c.updated_at
                       AND c.created_at = m.created_at
                       AND c.created_at = m.updated_at
                       AND c.created_at = m.joined_at
                       AND c.created_at = ci.created_at
                       AND c.created_at = ci.updated_at
                       AND c.created_at = d.updated_at
                       AND c.created_at = v.updated_at
                       AND c.created_at = bi.verified_at
                       AND c.created_at = rr.created_at
                       AND rr.created_at = rr.completed_at
                FROM companies c
                JOIN company_memberships m ON m.company_id = c.id
                JOIN company_documents d ON d.id = ?
                JOIN company_document_versions v ON v.id = ?
                JOIN business_identities bi ON bi.business_number = c.business_number
                JOIN company_industries ci ON ci.company_id = c.id AND ci.deleted_at IS NULL
                JOIN company_registration_requests rr ON rr.company_id = c.id
                """.trimIndent(),
                Boolean::class.java,
                fixture.documentId,
                fixture.versionId,
            ),
        ).isTrue()
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `같은 key와 canonical payload는 membership과 proposal stale 검사 전에 원 결과를 replay한다`() {
        val fixture = insertAcceptedProposal("replay@example.com")
        val key = UUID.randomUUID()
        val first = port.register(command(fixture, idempotencyKey = key)) as CompanyRegistrationPersistenceOutcome.Registered

        val replay = port.register(command(fixture, idempotencyKey = key))

        assertThat(replay).isEqualTo(first.copy(replayed = true))
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `같은 key의 다른 정규화 payload는 기존 membership보다 idempotency 충돌을 우선한다`() {
        val fixture = insertAcceptedProposal("idempotency@example.com")
        val key = UUID.randomUUID()
        port.register(command(fixture, idempotencyKey = key))

        val different = command(fixture, idempotencyKey = key, companyName = "다른 회사")

        assertThat(port.register(different)).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `유효한 Nara primary는 같은 code만 허용하고 master 무효화 뒤에는 다른 active code를 허용한다`() {
        val mismatchFixture = insertAcceptedProposal("industry-mismatch@example.com")
        val fallbackIndustryId = insertIndustry("1440", "토목공사업")

        assertThat(port.register(command(mismatchFixture, primaryIndustryCode = "1440")))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch)
        assertThat(count("companies")).isZero()

        jdbcTemplate.update("UPDATE industries SET is_active = false WHERE id = ?", mismatchFixture.primaryIndustryId)
        val fallback = port.register(command(mismatchFixture, primaryIndustryCode = "1440"))

        assertThat(fallback).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT selected_primary_industry_id FROM company_registration_requests",
                Long::class.java,
            ),
        ).isEqualTo(fallbackIndustryId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT primary_industry_source FROM company_registration_requests",
                String::class.java,
            ),
        ).isEqualTo("USER_SELECTED")
    }

    @Test
    fun `uploader 동일 번호는 CLAIMED 다른 Account 동일 번호는 CLEARED하고 context와 job을 종료한다`() {
        val fixture = insertAcceptedProposal("claim@example.com")
        val otherAccountId = insertAccount("other@example.com")
        val unrelatedAccountId = insertAccount("unrelated@example.com")
        val uploaderConnection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val otherConnection = insertConnection(otherAccountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val unrelatedConnection =
            insertConnection(unrelatedAccountId, OTHER_BUSINESS_NUMBER, fixture.primaryIndustryId)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        assertThat(connectionStatus(uploaderConnection.connectionId)).isEqualTo("CLAIMED")
        assertThat(connectionStatus(otherConnection.connectionId)).isEqualTo("CLEARED")
        assertThat(connectionStatus(unrelatedConnection.connectionId)).isEqualTo("ACTIVE")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT clear_reason FROM account_business_connections WHERE id = ?",
                String::class.java,
                otherConnection.connectionId,
            ),
        ).isEqualTo("COMPANY_VERIFIED_BY_OTHER_ACCOUNT")
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT connection_id FROM account_business_connection_filter_contexts",
                UUID::class.java,
            ),
        ).isEqualTo(unrelatedConnection.connectionId)
        assertThat(jobStatus(uploaderConnection.jobId)).isEqualTo("CANCELLED")
        assertThat(jobStatus(otherConnection.jobId)).isEqualTo("CANCELLED")
        assertThat(jobStatus(unrelatedConnection.jobId)).isEqualTo("PENDING")
        assertThat(count("account_business_connection_requests")).isEqualTo(3)
        assertThat(count("accounts")).isEqualTo(3)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM business_identities WHERE business_number = ?",
                String::class.java,
                OTHER_BUSINESS_NUMBER,
            ),
        ).isEqualTo("UNVERIFIED")
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT c.created_at = bi.verified_at
                       AND c.created_at = claimed.claimed_at
                       AND c.created_at = cleared.cleared_at
                       AND c.created_at = claimed_job.completed_at
                       AND c.created_at = cleared_job.completed_at
                       AND c.created_at = d.updated_at
                       AND c.created_at = v.updated_at
                       AND c.created_at = rr.created_at
                FROM companies c
                JOIN business_identities bi ON bi.verified_company_id = c.id
                JOIN account_business_connections claimed ON claimed.id = ?
                JOIN account_business_connections cleared ON cleared.id = ?
                JOIN account_business_connection_enrichment_jobs claimed_job ON claimed_job.id = ?
                JOIN account_business_connection_enrichment_jobs cleared_job ON cleared_job.id = ?
                JOIN company_documents d ON d.id = ?
                JOIN company_document_versions v ON v.id = ?
                JOIN company_registration_requests rr ON rr.company_id = c.id
                """.trimIndent(),
                Boolean::class.java,
                uploaderConnection.connectionId,
                otherConnection.connectionId,
                uploaderConnection.jobId,
                otherConnection.jobId,
                fixture.documentId,
                fixture.versionId,
            ),
        ).isTrue()
    }

    @Test
    fun `uploader의 다른 번호 ACTIVE connection은 어떤 등록 write보다 먼저 충돌한다`() {
        val fixture = insertAcceptedProposal("other-number@example.com")
        val connection = insertConnection(fixture.accountId, OTHER_BUSINESS_NUMBER, fixture.primaryIndustryId)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict)
        assertThat(count("companies")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM business_identities WHERE business_number = ?",
                Long::class.java,
                BUSINESS_NUMBER,
            ),
        ).isZero()
        assertThat(connectionStatus(connection.connectionId)).isEqualTo("ACTIVE")
        assertThat(jobStatus(connection.jobId)).isEqualTo("PENDING")
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `ACTIVE 상태여도 soft-deleted Account는 등록 전에 AccountNotActive로 차단한다`() {
        val fixture = insertAcceptedProposal("deleted-account@example.com")
        jdbcTemplate.update("UPDATE accounts SET deleted_at = ? WHERE id = ?", RESULT_TIME, fixture.accountId)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.AccountNotActive)
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `다른 Account 소유 proposal은 미존재와 같은 NotFound로 가리고 등록하지 않는다`() {
        val fixture = insertAcceptedProposal("owner@example.com")
        val otherAccountId = insertAccount("not-owner@example.com")

        val outcome = port.register(command(fixture).copy(accountId = otherAccountId))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.NotFound)
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `이미 VERIFIED identity면 기존 회사 식별자 없이 충돌하고 proposal을 변경하지 않는다`() {
        val fixture = insertAcceptedProposal("verified-identity@example.com")
        val existingCompanyId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name,
                         verification_status, created_at, updated_at)
                    VALUES ('CLIENT', '기존회사', ?, '기존대표', 'LEGACY', ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    BUSINESS_NUMBER,
                    BASE_TIME,
                    BASE_TIME,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO business_identities
                (business_number, status, verified_company_id, created_at, updated_at)
            VALUES (?, 'VERIFIED', ?, ?, ?)
            """.trimIndent(),
            BUSINESS_NUMBER,
            existingCompanyId,
            BASE_TIME,
            BASE_TIME,
        )

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified)
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `ACTIVE connection의 job 누락은 company와 문서 connection 변경을 모두 rollback한다`() {
        val fixture = insertAcceptedProposal("missing-job@example.com")
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId, withJob = false)

        assertThatThrownBy { port.register(command(fixture)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }

        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(connectionStatus(connection.connectionId)).isEqualTo("ACTIVE")
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)
        assertThat(count("accounts")).isEqualTo(1)
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `revision과 current version 상태가 다르면 등록 row를 만들지 않는다`() {
        val fixture = insertAcceptedProposal("stale@example.com")

        assertThat(port.register(command(fixture, revision = 2)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.ProposalRevisionConflict)
        jdbcTemplate.update(
            "UPDATE company_document_versions SET status = 'VERIFICATION_PENDING' WHERE id = ?",
            fixture.versionId,
        )
        assertThat(port.register(command(fixture)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        assertThat(count("companies")).isZero()
    }

    @Test
    fun `같은 사업자번호의 동시 등록은 회사와 ADMIN을 하나만 만들고 패자는 식별자 없는 충돌을 받는다`() {
        val firstFixture = insertAcceptedProposal("concurrent-first@example.com")
        val secondFixture = insertAcceptedProposal("concurrent-second@example.com")
        val firstCommand = command(firstFixture)
        val secondCommand = command(secondFixture)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val first =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    start.await()
                    port.register(firstCommand)
                }
            val second =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    start.await()
                    port.register(secondCommand)
                }
            start.countDown()

            val outcomes = listOf(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))

            assertThat(outcomes.count { it is CompanyRegistrationPersistenceOutcome.Registered }).isEqualTo(1)
            assertThat(outcomes.count { it == CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified }).isEqualTo(1)
            assertThat(count("companies")).isEqualTo(1)
            assertThat(count("company_memberships")).isEqualTo(1)
            assertThat(count("company_registration_requests")).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun command(
        fixture: ProposalFixture,
        idempotencyKey: UUID = UUID.randomUUID(),
        companyName: String = "(주)테스트건설",
        primaryIndustryCode: String = "4991",
        revision: Int = 1,
    ): RegisterVerifiedCompanyPersistenceCommand {
        val proposalId = CompanyRegistrationProposalId(fixture.proposalId)
        val proposalRevision = CompanyRegistrationProposalRevision(revision)
        val profile = CompanyRegistrationConfirmedProfile(companyName, "서울특별시 테스트구", null, "02-0000-0000")
        val industryCode = CompanyRegistrationPrimaryIndustryCode.of(primaryIndustryCode)
        return RegisterVerifiedCompanyPersistenceCommand(
            fixture.accountId,
            idempotencyKey,
            digester.digestRegistration(
                proposalId,
                proposalRevision,
                fixture.documentId,
                fixture.versionId,
                profile,
                industryCode,
            ),
            proposalId,
            proposalRevision,
            fixture.documentId,
            fixture.versionId,
            profile,
            industryCode,
        )
    }

    /** 문서와 current version의 deferrable 순환 FK를 생산 경로처럼 한 transaction에서 만든다. */
    private fun insertAcceptedProposal(email: String): ProposalFixture =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                insertAcceptedProposalInTransaction(email)
            },
        )

    private fun insertAcceptedProposalInTransaction(email: String): ProposalFixture {
        val accountId = insertAccount(email)
        val primaryIndustryId = findOrInsertIndustry("4991", "금속창호공사업")
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val ocrJobId = UUID.randomUUID()
        val ocrResultId = UUID.randomUUID()
        val verificationJobId = UUID.randomUUID()
        val proposalId = UUID.randomUUID()
        val quarantineKey = "quarantine/company-documents/2020/08/$documentId/$versionId"
        val managedKey = "managed/company-documents/2020/08/$documentId/$versionId"
        jdbcTemplate.update(
            """
            INSERT INTO company_documents
                (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
            VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
            """.trimIndent(),
            documentId,
            accountId,
            versionId,
            BASE_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256,
                 storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                 upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                 storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                 quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                 source_cleanup_pending, created_at, updated_at)
            VALUES (?, ?, 1, ?, ?, 'COMPANY_CONFIRMATION_REQUIRED', 'document.pdf', 'application/pdf', 1024, ?,
                    'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                    'managed-version', 'AES256', ?, ?, 'private-bucket', ?, 'source-version', TRUE, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            BASE_TIME,
            BASE_TIME.plusMinutes(10),
            BASE_TIME.plusMinutes(30),
            BASE_TIME.plusSeconds(20),
            BASE_TIME.plusSeconds(20),
            quarantineKey,
            BASE_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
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
            RESULT_TIME.minusSeconds(10),
            OCR_RESULT_DIGEST,
            RESULT_TIME.minusSeconds(9),
            BASE_TIME.plusSeconds(21),
            RESULT_TIME.minusSeconds(9),
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256,
                 business_number_normalized, business_number_confidence,
                 representative_name_normalized, representative_name_confidence,
                 opening_date_normalized, opening_date_confidence,
                 detected_content_type, page_count, engine, engine_version, model_version,
                 duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 0.9800, '테스트대표', 0.9700, '20200101', 0.9600,
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5', 7312, ?, ?, ?, ?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            BUSINESS_NUMBER,
            OCR_RESULT_DIGEST,
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_verification_jobs
                (id, version_id, ocr_result_id, verification_generation, status, attempt_count,
                 last_attempt_started_at, result_digest, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            verificationJobId,
            versionId,
            ocrResultId,
            RESULT_TIME.minusSeconds(2),
            VERIFICATION_RESULT_DIGEST,
            RESULT_TIME,
            RESULT_TIME.minusSeconds(3),
            RESULT_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_verification_results
                (id, verification_job_id, version_id, ocr_result_id, outcome, result_digest,
                 nts_authenticity_status, nts_authenticity_code, nts_authenticity_checked_at,
                 nts_business_status, nts_business_status_code, nts_business_status_checked_at,
                 nara_lookup_status, nara_checked_at, proposed_company_name, proposed_representative_name,
                 proposed_phone_number, proposed_base_address, proposed_detail_address,
                 primary_industry_id, primary_nara_industry_code, primary_source_industry_name,
                 primary_resolved_industry_name, proposal_source, proposal_revision,
                 verified_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 'ACCEPTED', ?, 'MATCHED', '01', ?, 'ACTIVE', '01', ?,
                    'REGISTERED', ?, '(주)테스트건설', '테스트대표', '02-0000-0000',
                    '서울특별시 테스트구', NULL, ?, '4991', '금속창호공사업', '금속창호공사업',
                    'NARA', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            verificationJobId,
            versionId,
            ocrResultId,
            VERIFICATION_RESULT_DIGEST,
            RESULT_TIME.minusSeconds(2),
            RESULT_TIME.minusSeconds(1),
            RESULT_TIME.minusSeconds(1),
            primaryIndustryId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        return ProposalFixture(accountId, documentId, versionId, proposalId, primaryIndustryId)
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

    private fun findOrInsertIndustry(
        code: String,
        name: String,
    ): Long =
        jdbcTemplate
            .queryForList(
                "SELECT id FROM industries WHERE code = ? AND deleted_at IS NULL ORDER BY id",
                Long::class.java,
                code,
            ).singleOrNull() ?: insertIndustry(code, name)

    private fun insertConnection(
        accountId: Long,
        businessNumber: String,
        industryId: Long,
        withJob: Boolean = true,
    ): ConnectionFixture {
        val connectionId = UUID.randomUUID()
        val jobId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO business_identities (business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            ON CONFLICT (business_number) DO NOTHING
            """.trimIndent(),
            businessNumber,
            BASE_TIME,
            BASE_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            accountId,
            businessNumber,
            BASE_TIME,
            BASE_TIME,
            BASE_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_requests
                (account_id, idempotency_key, business_number, request_digest, connection_id, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            UUID.randomUUID(),
            businessNumber,
            "a".repeat(64),
            connectionId,
            BASE_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_filter_contexts
                (connection_id, primary_industry_id, source_industry_code, source_industry_name,
                 enriched_at, created_at, updated_at)
            VALUES (?, ?, '4991', '금속창호공사업', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            industryId,
            BASE_TIME,
            BASE_TIME,
            BASE_TIME,
        )
        if (withJob) {
            jdbcTemplate.update(
                """
                INSERT INTO account_business_connection_enrichment_jobs
                    (id, connection_id, status, attempt_count, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, 'PENDING', 0, ?, ?, ?)
                """.trimIndent(),
                jobId,
                connectionId,
                BASE_TIME,
                BASE_TIME,
                BASE_TIME,
            )
        }
        return ConnectionFixture(connectionId, jobId)
    }

    private fun connectionStatus(connectionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connections WHERE id = ?",
                String::class.java,
                connectionId,
            ),
        )

    private fun jobStatus(jobId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id = ?",
                String::class.java,
                jobId,
            ),
        )

    private fun versionStatus(versionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_document_versions WHERE id = ?",
                String::class.java,
                versionId,
            ),
        )

    private fun count(tableName: String): Long =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Long::class.java))

    private data class ProposalFixture(
        val accountId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val proposalId: UUID,
        val primaryIndustryId: Long,
    )

    private data class ConnectionFixture(
        val connectionId: UUID,
        val jobId: UUID,
    )

    private companion object {
        const val BUSINESS_NUMBER = "1234567891"
        const val OTHER_BUSINESS_NUMBER = "1111111119"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val VERIFICATION_RESULT_DIGEST = "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
        val BASE_TIME: OffsetDateTime = OffsetDateTime.parse("2020-08-13T00:00:00Z")
        val RESULT_TIME: OffsetDateTime = BASE_TIME.plusMinutes(2)
    }
}

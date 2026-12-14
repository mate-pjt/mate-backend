package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
class CompanyMergeExpiryPersistenceAdapterTest {
    @Autowired private lateinit var expiry: CompanyMergeExpiryPersistencePort

    @Autowired private lateinit var deletion: CompanyDocumentDeletionPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `기한 직전 나노초는 후보 조회에서 정각으로 반올림하지 않는다`() {
        val fixture = insertFixture("REVIEW_PENDING", NOW, reviewRequested = false)
        assertThat(expiry.expireNext(NOW.minusNanos(1))).isFalse()
        assertThat(timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", fixture.caseId)).isEqualTo(NOW)
        assertThat(expiry.expireNext(NOW)).isTrue()
    }

    @Test
    fun `늦은 문서 시각은 사건 회사 문서와 job의 정리 시작에 함께 적용한다`() {
        val fixture = insertFixture("REVIEW_PENDING", NOW, reviewRequested = false, document = true)
        val documentTime = NOW.plusSeconds(1)
        jdbc.update("UPDATE company_documents SET updated_at=? WHERE company_id=?", documentTime, fixture.sourceCompanyId)
        assertThat(expiry.expireNext(NOW)).isTrue()
        assertThat(timestamp("SELECT cleanup_started_at FROM company_merge_cases WHERE id=?", fixture.caseId)).isEqualTo(documentTime)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", fixture.sourceCompanyId)).isEqualTo(documentTime)
        assertThat(
            timestamp("SELECT deleted_at FROM company_documents WHERE company_id=?", fixture.sourceCompanyId),
        ).isEqualTo(documentTime)
        assertThat(timestamp("SELECT created_at FROM company_merge_cleanup_jobs WHERE case_id=?", fixture.caseId)).isEqualTo(documentTime)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `통합 만료가 서류를 기다리면 삭제와 재삭제는 충돌을 반환하고 정리는 한 번만 진행한다`(deleted: Boolean) {
        val fixture = insertFixture("REVIEW_PENDING", NOW, false, document = true, sourcePreset = CompanyPermissionPreset.ADMIN)
        val idQuery = "SELECT id FROM company_documents WHERE company_id=?"
        val documentId = requireNotNull(jdbc.queryForObject(idQuery, UUID::class.java, fixture.sourceCompanyId))
        val command = DeleteCompanyDocumentPersistenceCommand(fixture.sourceAccountId, documentId)
        val previous = if (deleted) deletion.delete(command) as CompanyDocumentDeletionOutcome.Deleted else null
        val executor = Executors.newSingleThreadExecutor()
        try {
            lateinit var cleanup: Future<Boolean>
            val failureCode =
                try {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        // 삭제가 서류 잠금을 먼저 얻은 직후 만료가 회사까지 잠그고 같은 서류에 도달하게 한다.
                        jdbc.queryForMap("SELECT id FROM company_documents WHERE id=? FOR UPDATE", documentId)
                        cleanup = executor.submit<Boolean> { expiry.expireNext(NOW) }
                        val waiting =
                            "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))"
                        await().pollInSameThread().atMost(8, TimeUnit.SECONDS).until {
                            jdbc.queryForObject(waiting, Boolean::class.java) == true
                        }
                        deletion.delete(command)
                    }
                    null
                } catch (failure: MateException) {
                    failure.errorCode
                }
            assertThat(cleanup.get(10, TimeUnit.SECONDS)).isTrue()
            assertThat(failureCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
            assertThat(expiry.expireNext(NOW)).isFalse()
            assertThat(timestamp("SELECT deleted_at FROM company_documents WHERE id=?", documentId)).isEqualTo(previous?.deletedAt ?: NOW)
            val cleanupId = "SELECT company_merge_cleanup_case_id FROM company_documents WHERE id=?"
            assertThat(jdbc.queryForObject(cleanupId, Long::class.java, documentId)).isEqualTo(fixture.caseId)
            val jobs = "SELECT count(*) FROM company_merge_cleanup_jobs WHERE case_id=?"
            assertThat(jdbc.queryForObject(jobs, Int::class.java, fixture.caseId)).isEqualTo(1)
            assertThat(deletion.delete(command)).isEqualTo(CompanyDocumentDeletionOutcome.NotFound)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `신청하지 않은 회사는 기한에 즉시 닫고 문서 정리와 job과 알림을 한 번만 예약한다`() {
        val fixture = insertFixture("REVIEW_PENDING", NOW, reviewRequested = false, document = true, invitation = true)
        jdbc.update("UPDATE companies SET opening_date=DATE '2020-01-02' WHERE id=?", fixture.sourceCompanyId)

        assertThat(expiry.expireNext(NOW)).isTrue()
        assertThat(expiry.expireNext(NOW)).isFalse()

        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", fixture.sourceCompanyId)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", fixture.sourceCompanyId)).isEqualTo(NOW)
        listOf(
            "representative_name",
            "logo_url",
            "zip_code",
            "base_address",
            "detail_address",
            "employee_scale",
            "established_year",
            "opening_date",
            "website",
            "phone",
            "region_id",
            "preferred_bid_notice_amount_range",
        ).forEach { assertThat(company[it]).`as`(it).isNull() }
        assertThat(company["company_name"]).isEqualTo("원본 회사")
        assertThat(company["business_number"]).isEqualTo(BUSINESS_NUMBER)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_memberships WHERE id=?", String::class.java, fixture.sourceMembershipId),
        ).isEqualTo("REMOVED")
        assertThat(
            jdbc.queryForObject("SELECT version FROM company_memberships WHERE id=?", Long::class.java, fixture.sourceMembershipId),
        ).isEqualTo(2L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE id=?", Int::class.java, fixture.sourceAccountId)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT unverified_company_id FROM business_identities WHERE business_number=?",
                Long::class.java,
                BUSINESS_NUMBER,
            ),
        ).isNull()
        assertThat(
            jdbc.queryForMap(
                "SELECT status,canceled_by_account_id,version FROM company_membership_invitations WHERE company_id=?",
                fixture.sourceCompanyId,
            ),
        ).containsEntry("status", "CANCELED")
            .containsEntry("canceled_by_account_id", fixture.initiatedByAccountId)
            .containsEntry("version", 2L)
        val case = jdbc.queryForMap("SELECT status,revision,cleanup_started_at FROM company_merge_cases WHERE id=?", fixture.caseId)
        assertThat(case["status"]).isEqualTo("CLEANUP_PENDING")
        assertThat(case["revision"]).isEqualTo(2L)
        assertThat(timestamp("SELECT cleanup_started_at FROM company_merge_cases WHERE id=?", fixture.caseId)).isEqualTo(NOW)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs WHERE case_id=?", Int::class.java, fixture.caseId))
            .isEqualTo(1)
        val document = jdbc.queryForMap("SELECT * FROM company_documents WHERE company_id=?", fixture.sourceCompanyId)
        assertThat(document["status"]).isEqualTo("DELETED")
        assertThat(timestamp("SELECT purge_after FROM company_documents WHERE company_id=?", fixture.sourceCompanyId)).isEqualTo(NOW)
        assertThat(
            timestamp("SELECT purge_next_attempt_at FROM company_documents WHERE company_id=?", fixture.sourceCompanyId),
        ).isEqualTo(NOW)
        assertThat(document["company_merge_cleanup_case_id"]).isEqualTo(fixture.caseId)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE type='COMPANY_MERGE_CLEANUP_STARTED' AND resource_id=?",
                Int::class.java,
                fixture.caseId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `문의가 있어도 거절 이의제기 기한과 정확히 같은 시각에 닫는다`() {
        val fixture = insertFixture("REJECTED", NOW, reviewRequested = true)
        jdbc.update(
            """
            INSERT INTO company_merge_contacts(
                case_id,source_company_id,actor_account_id,actor_membership_id,type,idempotency_key,request_hash,message,created_at
            ) VALUES (?,?,?,?, 'INQUIRY',?,?,'문의합니다',?)
            """.trimIndent(),
            fixture.caseId,
            fixture.sourceCompanyId,
            fixture.sourceAccountId,
            fixture.sourceMembershipId,
            UUID.randomUUID(),
            "a".repeat(64),
            NOW.minusMinutes(1),
        )

        assertThat(expiry.expireNext(NOW.minusNanos(1))).isFalse()
        assertThat(expiry.expireNext(NOW)).isTrue()
    }

    @Test
    fun `접수된 이의제기는 기한이 지나도 회사를 닫지 않는다`() {
        insertFixture("APPEAL_SUBMITTED", NOW.minusMinutes(1), reviewRequested = true)

        assertThat(expiry.expireNext(NOW)).isFalse()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM companies WHERE deleted_at IS NOT NULL", Int::class.java)).isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs", Int::class.java)).isZero()
    }

    private fun insertFixture(
        status: String,
        deadline: OffsetDateTime,
        reviewRequested: Boolean,
        document: Boolean = false,
        invitation: Boolean = false,
        sourcePreset: CompanyPermissionPreset = CompanyPermissionPreset.VIEWER,
    ): Fixture {
        val targetCompanyId = insertCompany("LEGACY", "인증 회사", false)
        val sourceCompanyId = insertCompany("UNVERIFIED", "원본 회사", true)
        val targetPositionId = insertPosition(targetCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("expiry-reviewer@example.com", "검토자")
        val sourceAccountId = insertAccount("expiry-source@example.com", "원본 구성원")
        val reviewerMembership = insertMembership(reviewerAccountId, targetCompanyId, targetPositionId, CompanyPermissionPreset.ADMIN)
        val sourceMembership = insertMembership(sourceAccountId, sourceCompanyId, sourcePositionId, sourcePreset)
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,?,?,?)",
            BUSINESS_NUMBER,
            targetCompanyId,
            sourceCompanyId,
            NOW.minusDays(10),
            NOW.minusDays(10),
        )
        val caseId =
            insertCase(
                status,
                deadline,
                reviewRequested,
                targetCompanyId,
                sourceCompanyId,
                reviewerAccountId,
                reviewerMembership.id,
                sourceAccountId,
                sourceMembership.id,
            )
        if (reviewRequested || status != "REVIEW_PENDING") {
            jdbc.update(
                """
                INSERT INTO company_merge_member_decisions(
                    case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                    source_position_id,source_position_type,source_position_name,decision,target_representative,
                    target_position_name,permission_preset,created_at,updated_at
                ) VALUES (?,?,?,?,?,?,'CUSTOM','사원','PENDING',FALSE,'사원','VIEWER',?,?)
                """.trimIndent(),
                caseId,
                targetCompanyId,
                sourceCompanyId,
                sourceMembership.id,
                sourceAccountId,
                sourcePositionId,
                NOW.minusDays(7),
                NOW.minusDays(1),
            )
        }
        if (invitation) insertInvitation(sourceCompanyId, sourceAccountId)
        if (document) insertDocument(sourceCompanyId, sourceAccountId)
        return Fixture(caseId, sourceCompanyId, reviewerAccountId, sourceAccountId, sourceMembership.id)
    }

    private fun insertCase(
        status: String,
        deadline: OffsetDateTime,
        reviewRequested: Boolean,
        targetCompanyId: Long,
        sourceCompanyId: Long,
        reviewerAccountId: Long,
        reviewerMembershipId: Long,
        sourceAccountId: Long,
        sourceMembershipId: Long,
    ): Long {
        val requestColumns =
            if (reviewRequested) {
                ",review_requested_by_account_id,review_requested_by_membership_id," +
                    "review_request_message,review_requested_at"
            } else {
                ""
            }
        val requestValues = if (reviewRequested) ",?,?,?,?" else ""
        val terminalColumns =
            when (status) {
                "REJECTED" -> ",rejected_by_account_id,rejection_reason,rejected_at,appeal_due_at"
                "APPEAL_SUBMITTED" ->
                    ",rejected_by_account_id,rejection_reason,rejected_at,appeal_due_at," +
                        "appeal_submitted_by_account_id,appeal_submitted_at"
                else -> ""
            }
        val terminalValues =
            when (status) {
                "REJECTED" -> ",?,'거절 사유',?,?"
                "APPEAL_SUBMITTED" -> ",?,'거절 사유',?,?,?,?"
                else -> ""
            }
        val arguments =
            mutableListOf<Any>(
                BUSINESS_NUMBER,
                status,
                targetCompanyId,
                sourceCompanyId,
                reviewerAccountId,
                reviewerMembershipId,
                if (status == "REVIEW_PENDING") deadline else NOW.minusDays(7),
            )
        if (reviewRequested) arguments.addAll(listOf(sourceAccountId, sourceMembershipId, "검토 요청", NOW.minusDays(2)))
        if (status == "REJECTED") arguments.addAll(listOf(reviewerAccountId, NOW.minusDays(3), deadline))
        if (status == "APPEAL_SUBMITTED") {
            arguments.addAll(listOf(reviewerAccountId, NOW.minusDays(3), deadline, sourceAccountId, NOW.minusDays(2)))
        }
        arguments.addAll(listOf(NOW.minusDays(8), NOW.minusDays(1)))
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_merge_cases(
                    business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                    initiator_membership_id,revision,decision_due_at,manual_settings_decision
                    $requestColumns$terminalColumns,created_at,updated_at
                ) VALUES (?,'CROSS_COMPANY',?,?,?,?,?,1,?,'SKIP'$requestValues$terminalValues,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                *arguments.toTypedArray(),
            ),
        )
    }

    private fun insertCompany(
        status: String,
        name: String,
        profile: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(
                    type,company_name,business_number,representative_name,verification_status,logo_url,zip_code,
                    base_address,detail_address,employee_scale,established_year,website,phone,preferred_bid_notice_amount_range,created_at,updated_at
                ) VALUES ('CONSTRUCTION',?,?,?,? ,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                BUSINESS_NUMBER,
                "원본대표".takeIf { profile } ?: "인증대표",
                status,
                "logo".takeIf { profile },
                "12345".takeIf { profile },
                "서울".takeIf { profile },
                "101호".takeIf { profile },
                "SMALL".takeIf { profile },
                2020.takeIf { profile },
                "https://example.com".takeIf { profile },
                "02-0000-0000".takeIf { profile },
                "ANY".takeIf { profile },
                NOW.minusDays(10),
                NOW.minusDays(10),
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
        preset: CompanyPermissionPreset,
    ) = memberships.insert(
        CompanyMembershipInsertCommand(
            accountId,
            companyId,
            positionId,
            CompanyPermissionPresetRegistry.permissionsFor(preset),
            NOW.minusDays(8),
            NOW.minusDays(8),
        ),
    )

    private fun insertInvitation(
        companyId: Long,
        inviterAccountId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_membership_invitations(
                company_id,invited_email,invitee_display_name,invited_by_account_id,representative,
                proposed_position_name,status,version,token_digest,delivery_version,expires_at,created_at,updated_at
            ) VALUES (?,'invitee@example.com','초대 대상',?,FALSE,'사원','PENDING',1,?,1,?,?,?)
            """.trimIndent(),
            companyId,
            inviterAccountId,
            "b".repeat(64),
            NOW.plusDays(1),
            NOW.minusDays(1),
            NOW.minusDays(1),
        )
    }

    private fun insertDocument(
        companyId: Long,
        uploaderAccountId: Long,
    ) {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        TransactionTemplate(transactionManager).executeWithoutResult {
            jdbc.update(
                """
                INSERT INTO company_documents(id,document_type,owner_account_id,company_id,current_version_id,status,created_at,updated_at)
                VALUES (?,'BUSINESS_REGISTRATION',?,?,?,'ACTIVE',?,?)
                """.trimIndent(),
                documentId,
                uploaderAccountId,
                companyId,
                versionId,
                NOW.minusDays(2),
                NOW.minusDays(2),
            )
            jdbc.update(
                """
                INSERT INTO company_document_versions(
                    id,document_id,version_number,uploader_account_id,idempotency_key,status,original_filename,
                    declared_content_type,declared_size_bytes,sha256,storage_bucket,storage_key,upload_url_issued_at,
                    upload_url_expires_at,upload_session_expires_at,confirmed_content_type,confirmed_size_bytes,
                    storage_version_id,storage_encryption,storage_uploaded_at,upload_confirmed_at,
                    quarantine_storage_bucket,quarantine_storage_key,quarantine_storage_version_id,source_cleanup_pending,
                    activated_at,created_at,updated_at
                ) VALUES (?,?,1,?,?,'VERIFIED','document.pdf','application/pdf',10,?,'bucket',?, ?,?,?,
                    'application/pdf',10,'version','AES256',?,?,'bucket',?,'source-version',FALSE,?,?,?)
                """.trimIndent(),
                versionId,
                documentId,
                uploaderAccountId,
                UUID.randomUUID(),
                "c".repeat(64),
                "managed/company-documents/2026/08/$documentId/$versionId",
                NOW.minusDays(2),
                NOW.minusDays(2).plusMinutes(10),
                NOW.minusDays(2).plusMinutes(30),
                NOW.minusDays(2).plusMinutes(1),
                NOW.minusDays(2).plusMinutes(1),
                "quarantine/company-documents/2026/08/$documentId/$versionId",
                NOW.minusDays(2).plusMinutes(1),
                NOW.minusDays(2),
                NOW.minusDays(2).plusMinutes(1),
            )
        }
    }

    private fun timestamp(
        sql: String,
        vararg arguments: Any,
    ): OffsetDateTime = requireNotNull(jdbc.queryForObject(sql, OffsetDateTime::class.java, *arguments))

    private data class Fixture(
        val caseId: Long,
        val sourceCompanyId: Long,
        val initiatedByAccountId: Long,
        val sourceAccountId: Long,
        val sourceMembershipId: Long,
    )

    private companion object {
        const val BUSINESS_NUMBER = "4300000001"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}

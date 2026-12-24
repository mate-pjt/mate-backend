package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companymerge.CompanyMergeExpiryPersistenceAdapter
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupStartPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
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
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyRegistrationDisputeDecisionPersistenceAdapterTest {
    @Autowired private lateinit var decisions: CompanyRegistrationDisputeDecisionPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var cleanupStarter: CompanyMergeCleanupStartPort

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts, platform_operators RESTART IDENTITY CASCADE")
    }

    @Test
    fun independentDispute_keepWithLaterDocument_preservesDecisionReceiptAndCausalCleanup() {
        val f = insertFixture(51, "APPEAL_SUBMITTED", InvitationCompany.SOURCE)
        val evidence = attachDocumentEvidence(f, sourceDocument = true)
        val decisionTime = NOW.plusMinutes(30)
        val documentTime = NOW.plusHours(1)
        jdbc.update("UPDATE company_memberships SET updated_at=? WHERE id=?", decisionTime, f.sourceMembershipId)
        jdbc.update("UPDATE company_documents SET updated_at=? WHERE id=?", documentTime, evidence.documentId)
        val request = command(f, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY).copy(decidedAt = NOW.minusMinutes(5))
        val first = decisions.decide(request) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success
        assertThat(first.decidedAt).isEqualTo(decisionTime)
        assertThat(
            timestamp("SELECT decided_at FROM company_registration_dispute_decisions WHERE case_id=?", f.caseId),
        ).isEqualTo(decisionTime)
        assertThat(timestamp("SELECT cleanup_started_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(documentTime)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", f.sourceCompanyId)).isEqualTo(documentTime)
        assertThat(timestamp("SELECT deleted_at FROM company_documents WHERE id=?", evidence.documentId)).isEqualTo(documentTime)
        assertThat(timestamp("SELECT created_at FROM company_merge_cleanup_jobs WHERE case_id=?", f.caseId)).isEqualTo(documentTime)
        val beforeReplay = independentDisputeSnapshot()
        assertThat(decisions.decide(request.copy(decidedAt = NOW.plusDays(10)))).isEqualTo(first.copy(replayed = true))
        assertThat(independentDisputeSnapshot()).isEqualTo(beforeReplay)
    }

    @Test
    fun independentDispute_reopenAfterClockRollback_usesPersistedCaseTimeAndKeepsAppealEvidence() {
        val f = insertFixture(52, "APPEAL_SUBMITTED", null)
        val later = NOW.plusMinutes(30)
        jdbc.update("UPDATE company_merge_cases SET updated_at=? WHERE id=?", later, f.caseId)
        val appealDue = timestamp("SELECT appeal_due_at FROM company_merge_cases WHERE id=?", f.caseId)
        val appealAt = timestamp("SELECT appeal_submitted_at FROM company_merge_cases WHERE id=?", f.caseId)
        val request = command(f, CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW).copy(decidedAt = NOW.minusDays(2))
        val first = decisions.decide(request) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success
        assertThat(first.decidedAt).isEqualTo(later)
        assertThat(timestamp("SELECT review_opened_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later)
        assertThat(timestamp("SELECT updated_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later)
        assertThat(timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later.plusDays(7))
        assertThat(timestamp("SELECT appeal_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(appealDue)
        assertThat(timestamp("SELECT appeal_submitted_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(appealAt)
        val beforeReplay = independentDisputeSnapshot()
        assertThat(decisions.decide(request)).isEqualTo(first.copy(replayed = true))
        assertThat(independentDisputeSnapshot()).isEqualTo(beforeReplay)
    }

    @Test
    fun independentDispute_cancel_usesChangedVerifiedMembershipAndIgnoresUntouchedSourceRows() {
        val f = insertFixture(53, "APPEAL_SUBMITTED", InvitationCompany.SOURCE)
        val later = NOW.plusHours(1)
        val unrelated = NOW.plusDays(10)
        jdbc.update("UPDATE company_memberships SET updated_at=? WHERE id=?", later, f.initiatorMembershipId)
        jdbc.update("UPDATE company_memberships SET updated_at=? WHERE id=?", unrelated, f.sourceMembershipId)
        jdbc.update("UPDATE company_membership_invitations SET updated_at=? WHERE company_id=?", unrelated, f.sourceCompanyId)
        val sourceMember = jdbc.queryForMap("SELECT * FROM company_memberships WHERE id=?", f.sourceMembershipId)
        val sourceInvites = jdbc.queryForList("SELECT * FROM company_membership_invitations WHERE company_id=?", f.sourceCompanyId)
        val request =
            command(
                f,
                CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE,
            ).copy(decidedAt = NOW.minusHours(1))
        val first = decisions.decide(request) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success
        assertThat(first.decidedAt).isEqualTo(later)
        assertThat(timestamp("SELECT updated_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later)
        assertThat(timestamp("SELECT ended_at FROM company_memberships WHERE id=?", f.initiatorMembershipId)).isEqualTo(later)
        assertThat(timestamp("SELECT updated_at FROM business_identities WHERE business_number=?", f.businessNumber)).isEqualTo(later)
        assertThat(jdbc.queryForMap("SELECT * FROM company_memberships WHERE id=?", f.sourceMembershipId)).isEqualTo(sourceMember)
        assertThat(
            jdbc.queryForList("SELECT * FROM company_membership_invitations WHERE company_id=?", f.sourceCompanyId),
        ).isEqualTo(sourceInvites)
        val beforeReplay = independentDisputeSnapshot()
        assertThat(decisions.decide(request.copy(decidedAt = unrelated))).isEqualTo(first.copy(replayed = true))
        assertThat(independentDisputeSnapshot()).isEqualTo(beforeReplay)
    }

    private fun independentDisputeSnapshot(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "company_merge_cases",
            "company_registration_dispute_decisions",
            "company_merge_cleanup_jobs",
            "company_documents",
            "company_document_versions",
            "companies",
            "company_memberships",
            "company_membership_permissions",
            "company_membership_invitations",
            "business_identities",
            "company_merge_member_decisions",
            "account_notifications",
        ).associateWith { table -> jdbc.queryForList("SELECT * FROM $table ORDER BY 1,2") }

    @Test
    fun `REQUIRE는 새 7일 기한과 unread reviewer inbox만 갱신하고 사건 초안은 보존한다`() {
        val fixture = insertFixture(1, "REVIEW_PENDING", invitationCompany = null)
        val notificationCreatedAt = NOW.minusDays(2)
        jdbc.update(
            """
            INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at,read_at)
            VALUES (?,'COMPANY_MERGE_REQUEST_RECEIVED',?,'COMPANY_MERGE_REQUEST_RECEIVED:' || ?,?,?)
            """.trimIndent(),
            fixture.initiatorAccountId,
            fixture.caseId,
            fixture.caseId,
            notificationCreatedAt,
            NOW.minusDays(1),
        )

        val outcome =
            decisions.decide(
                command(fixture, CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW),
            ) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success

        assertThat(outcome.reviewReason).isEqualTo(CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE)
        assertThat(outcome.status).isEqualTo(CompanyMergeCaseStatus.REVIEW_PENDING)
        assertThat(outcome.revision).isEqualTo(2)
        val case = jdbc.queryForMap("SELECT status,revision,decision_due_at FROM company_merge_cases WHERE id=?", fixture.caseId)
        assertThat(case["status"]).isEqualTo("REVIEW_PENDING")
        assertThat(case["revision"]).isEqualTo(2L)
        assertThat(timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", fixture.caseId))
            .isEqualTo(NOW.plusDays(7))
        assertThat(
            timestamp(
                "SELECT created_at FROM account_notifications WHERE account_id=? AND resource_id=?",
                fixture.initiatorAccountId,
                fixture.caseId,
            ),
        ).isEqualTo(NOW)
        assertThat(
            jdbc.queryForObject(
                "SELECT read_at FROM account_notifications WHERE account_id=? AND resource_id=?",
                OffsetDateTime::class.java,
                fixture.initiatorAccountId,
                fixture.caseId,
            ),
        ).isNull()
        assertThat(
            jdbc.queryForMap(
                "SELECT count(*) AS count, min(deduplication_key) AS deduplication_key FROM account_notifications WHERE account_id=? AND resource_id=?",
                fixture.initiatorAccountId,
                fixture.caseId,
            ),
        ).containsEntry("count", 1L)
            .containsEntry("deduplication_key", "COMPANY_MERGE_REQUEST_RECEIVED:${fixture.caseId}")
        assertThat(
            jdbc.queryForObject("SELECT decision FROM company_merge_member_decisions WHERE case_id=?", String::class.java, fixture.caseId),
        ).isEqualTo("PENDING")
        assertThat(
            jdbc.queryForObject("SELECT manual_settings_decision FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId),
        ).isEqualTo("SKIP")
        assertThat(
            jdbc.queryForList(
                "SELECT type,name FROM company_positions WHERE company_id IN (?,?) ORDER BY company_id,id",
                fixture.verifiedCompanyId,
                fixture.sourceCompanyId,
            ),
        ).containsExactlyElementsOf(fixture.positionRows)
        assertThat(permissionCodes(fixture.initiatorMembershipId)).containsExactlyElementsOf(fixture.initiatorPermissions)
        assertThat(permissionCodes(fixture.sourceMembershipId)).containsExactlyElementsOf(fixture.sourcePermissions)
        assertThat(
            jdbc.queryForMap(
                "SELECT decision,target_representative,target_position_name,permission_preset FROM company_merge_member_decisions WHERE case_id=?",
                fixture.caseId,
            ),
        ).isEqualTo(fixture.memberDecisionRow)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_registration_dispute_decisions WHERE case_id=?",
                Int::class.java,
                fixture.caseId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `KEEP는 공용 cleanup 경계가 source를 한 번만 종료하고 membership version과 case revision을 한 번 올린다`() {
        val fixture = insertFixture(2, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.SOURCE)
        val beforeVersion = membershipVersion(fixture.sourceMembershipId)

        val outcome =
            decisions.decide(
                command(fixture, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY),
            ) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success

        assertThat(outcome.status).isEqualTo(CompanyMergeCaseStatus.CLEANUP_PENDING)
        assertThat(outcome.revision).isEqualTo(2)
        assertThat(jdbc.queryForMap("SELECT status,revision FROM company_merge_cases WHERE id=?", fixture.caseId))
            .containsEntry("status", "CLEANUP_PENDING")
            .containsEntry("revision", 2L)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", fixture.sourceCompanyId)).isEqualTo(NOW)
        assertThat(membershipVersion(fixture.sourceMembershipId)).isEqualTo(beforeVersion + 1)
        assertThat(jdbc.queryForObject("SELECT status FROM company_memberships WHERE id=?", String::class.java, fixture.sourceMembershipId))
            .isEqualTo("REMOVED")
        assertThat(
            jdbc.queryForMap(
                "SELECT status,canceled_by_account_id,version FROM company_membership_invitations WHERE company_id=?",
                fixture.sourceCompanyId,
            ),
        ).containsEntry("status", "CANCELED")
            .containsEntry("canceled_by_account_id", fixture.initiatorAccountId)
            .containsEntry("version", 2L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs WHERE case_id=?", Int::class.java, fixture.caseId))
            .isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_registration_dispute_decisions WHERE actor_operator_id=?",
                Int::class.java,
                fixture.operatorId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `CANCEL은 verified 활동을 initiator 명의로 종료하고 source identity를 복구한다`() {
        val fixture = insertFixture(3, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.VERIFIED)
        val evidence = attachDocumentEvidence(fixture)
        val beforeVersion = membershipVersion(fixture.initiatorMembershipId)

        val outcome =
            decisions.decide(
                command(fixture, CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE),
            ) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success

        assertThat(outcome.status).isEqualTo(CompanyMergeCaseStatus.VERIFICATION_CANCELLED)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", fixture.verifiedCompanyId)).isEqualTo(NOW)
        assertThat(
            jdbc.queryForMap("SELECT verification_status,deleted_at FROM companies WHERE id=?", fixture.sourceCompanyId),
        ).containsEntry("verification_status", "UNVERIFIED")
            .containsEntry("deleted_at", null)
        val membership =
            jdbc.queryForMap(
                "SELECT status,ended_by_account_id,version FROM company_memberships WHERE id=?",
                fixture.initiatorMembershipId,
            )
        assertThat(membership["status"]).isEqualTo("REMOVED")
        assertThat(membership["ended_by_account_id"]).isEqualTo(fixture.initiatorAccountId)
        assertThat(membership["version"]).isEqualTo(beforeVersion + 1)
        assertThat(
            jdbc.queryForMap(
                "SELECT status,canceled_by_account_id,version FROM company_membership_invitations WHERE company_id=?",
                fixture.verifiedCompanyId,
            ),
        ).containsEntry("status", "CANCELED")
            .containsEntry("canceled_by_account_id", fixture.initiatorAccountId)
            .containsEntry("version", 2L)
        val identity =
            jdbc.queryForMap(
                "SELECT status,verified_company_id,unverified_company_id,verified_document_version_id FROM business_identities WHERE business_number=?",
                fixture.businessNumber,
            )
        assertThat(identity["status"]).isEqualTo("UNVERIFIED")
        assertThat(identity["verified_company_id"]).isNull()
        assertThat(identity["unverified_company_id"]).isEqualTo(fixture.sourceCompanyId)
        assertThat(identity["verified_document_version_id"]).isNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs WHERE case_id=?", Int::class.java, fixture.caseId))
            .isZero()
        assertThat(
            jdbc.queryForMap("SELECT status,current_version_id FROM company_documents WHERE id=?", evidence.documentId),
        ).containsEntry("status", "DELETED")
            .containsEntry("current_version_id", evidence.versionId)
        assertThat(jdbc.queryForMap("SELECT status,revision FROM company_merge_cases WHERE id=?", fixture.caseId))
            .containsEntry("status", "VERIFICATION_CANCELLED")
            .containsEntry("revision", 2L)
    }

    @Test
    fun `CANCEL로 닫힌 회사는 개인정보를 바로 지우고 서류를 30일 뒤 파기하며 원본 회사는 그대로 둔다`() {
        val fixture = insertFixture(7, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.VERIFIED)
        insertInvitation(fixture.sourceCompanyId, fixture.sourceAccountId, 8)
        val evidence = attachDocumentEvidence(fixture)
        val sourceEvidence = attachDocumentEvidence(fixture, sourceDocument = true)
        jdbc.update(
            "UPDATE companies SET phone='02-1234-5678',zip_code='01234',base_address='서울시 중구',detail_address='1층'",
        )
        listOf(fixture.verifiedCompanyId, fixture.sourceCompanyId).forEach { companyId ->
            jdbc.update(
                """
                INSERT INTO company_membership_requests(account_id,company_id,requested_representative,message,status,created_at,updated_at)
                VALUES (?,?,TRUE,'홍길동입니다','PENDING',?,?)
                """.trimIndent(),
                insertAccount("decision-requester-$companyId@example.com", "신청자"),
                companyId,
                NOW.minusDays(1),
                NOW.minusDays(1),
            )
        }
        val sourceBefore = personalRecords(fixture.sourceCompanyId, sourceEvidence.documentId)

        decisions.decide(command(fixture, CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE))

        val (company, invitation, request, document) = personalRecords(fixture.verifiedCompanyId, evidence.documentId)
        assertThat(company).isEqualTo(
            mapOf(
                "representative_name" to "삭제된 정보",
                "phone" to null,
                "zip_code" to null,
                "base_address" to null,
                "detail_address" to null,
            ),
        )
        assertThat(invitation).containsEntry("invited_email", "erased@example.invalid").containsEntry("invitee_display_name", "삭제된 정보")
        assertThat(request).containsEntry("message", null)
        assertThat(document).containsEntry("status", "DELETED").containsEntry("purge_state", "PENDING")
        assertThat(timestamp("SELECT purge_after FROM company_documents WHERE id=?", evidence.documentId)).isEqualTo(NOW.plusDays(30))
        assertThat(personalRecords(fixture.sourceCompanyId, sourceEvidence.documentId)).isEqualTo(sourceBefore)
    }

    @Test
    fun `CANCEL 중 서류를 다른 작업이 쓰고 있으면 기다리지 않고 판정까지 모두 되돌린다`() {
        val fixture = insertFixture(9, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.VERIFIED)
        val evidence = attachDocumentEvidence(fixture)
        val request = command(fixture, CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE)
        val before = independentDisputeSnapshot()

        dsl.transaction { other ->
            other.dsl().fetch("SELECT id FROM company_documents WHERE id=? FOR UPDATE", evidence.documentId)
            Executors.newSingleThreadExecutor().use { executor ->
                val blocked = executor.submit(Callable { runCatching { decisions.decide(request) }.exceptionOrNull() })
                assertThat(blocked.get(20, TimeUnit.SECONDS))
                    .isInstanceOfSatisfying(MateException::class.java) {
                        assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
                    }
            }
        }
        assertThat(independentDisputeSnapshot()).isEqualTo(before)

        val retried = decisions.decide(request) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success
        assertThat(retried.status).isEqualTo(CompanyMergeCaseStatus.VERIFICATION_CANCELLED)
        assertThat(retried.replayed).isFalse()
    }

    @Test
    fun `CANCEL을 기다리는 동안 들어온 소속 신청과 서류가 있어도 지우고 닫는다`() {
        val fixture = insertFixture(11, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.VERIFIED)
        val evidence = attachDocumentEvidence(fixture)
        val later = NOW.plusSeconds(5)
        jdbc.update("UPDATE company_documents SET created_at=?,updated_at=? WHERE id=?", later, later, evidence.documentId)
        jdbc.update(
            """
            INSERT INTO company_membership_requests(account_id,company_id,requested_representative,message,status,created_at,updated_at)
            VALUES (?,?,TRUE,'늦게 온 신청','PENDING',?,?)
            """.trimIndent(),
            insertAccount("decision-late-requester@example.com", "신청자"),
            fixture.verifiedCompanyId,
            later,
            later,
        )

        decisions.decide(command(fixture, CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE))

        assertThat(jdbc.queryForMap("SELECT message FROM company_membership_requests WHERE company_id=?", fixture.verifiedCompanyId))
            .containsEntry("message", null)
        assertThat(timestamp("SELECT updated_at FROM company_membership_requests WHERE company_id=?", fixture.verifiedCompanyId))
            .isEqualTo(later)
        assertThat(timestamp("SELECT deleted_at FROM company_documents WHERE id=?", evidence.documentId)).isEqualTo(later)
        assertThat(timestamp("SELECT purge_after FROM company_documents WHERE id=?", evidence.documentId)).isEqualTo(later.plusDays(30))
    }

    private fun personalRecords(
        companyId: Long,
        documentId: UUID,
    ): List<Map<String, Any?>> =
        listOf(
            jdbc.queryForMap(
                "SELECT representative_name,phone,zip_code,base_address,detail_address FROM companies WHERE id=?",
                companyId,
            ),
            jdbc.queryForMap("SELECT invited_email,invitee_display_name FROM company_membership_invitations WHERE company_id=?", companyId),
            jdbc.queryForMap("SELECT message FROM company_membership_requests WHERE company_id=?", companyId),
            jdbc.queryForMap("SELECT status,purge_state FROM company_documents WHERE id=?", documentId),
        )

    @Test
    fun `같은 actor key의 동일 digest는 replay하고 다른 digest는 conflict한다`() {
        val fixture = insertFixture(4, "REVIEW_PENDING", invitationCompany = null)
        val command = command(fixture, CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW)

        val first = decisions.decide(command) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success
        val replay = decisions.decide(command) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success
        val conflict = decisions.decide(command.copy(requestDigest = "f".repeat(64)))

        assertThat(first.replayed).isFalse()
        assertThat(replay.replayed).isTrue()
        assertThat(replay.decidedAt).isEqualTo(first.decidedAt)
        assertThat(conflict).isEqualTo(CompanyRegistrationDisputeDecisionPersistenceOutcome.IdempotencyConflict)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_registration_dispute_decisions WHERE case_id=?",
                Int::class.java,
                fixture.caseId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `같은 사건의 동시 replay 경쟁은 company case lock 순서에서 교착 없이 한 번만 반영된다`() {
        val fixture = insertFixture(5, "REVIEW_PENDING", invitationCompany = null)
        val command = command(fixture, CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(
                    executor.submit(Callable { decisions.decide(command) }),
                    executor.submit(Callable { decisions.decide(command) }),
                )
            val results = futures.map { it.get(10, TimeUnit.SECONDS) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success }

            assertThat(results.map { it.replayed }).containsExactlyInAnyOrder(false, true)
            assertThat(jdbc.queryForObject("SELECT revision FROM company_merge_cases WHERE id=?", Long::class.java, fixture.caseId))
                .isEqualTo(2)
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM company_registration_dispute_decisions WHERE case_id=?",
                    Int::class.java,
                    fixture.caseId,
                ),
            ).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `CANCEL identity 불일치는 case company membership와 audit을 모두 rollback한다`() {
        val fixture = insertFixture(6, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.VERIFIED)
        jdbc.update("UPDATE business_identities SET unverified_company_id=NULL WHERE business_number=?", fixture.businessNumber)
        val beforeVersion = membershipVersion(fixture.initiatorMembershipId)

        assertThatThrownBy {
            decisions.decide(command(fixture, CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE))
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId))
            .isEqualTo("APPEAL_SUBMITTED")
        assertThat(
            jdbc.queryForObject("SELECT deleted_at FROM companies WHERE id=?", OffsetDateTime::class.java, fixture.verifiedCompanyId),
        ).isNull()
        assertThat(membershipVersion(fixture.initiatorMembershipId)).isEqualTo(beforeVersion)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_registration_dispute_decisions WHERE case_id=?",
                Int::class.java,
                fixture.caseId,
            ),
        ).isZero()
    }

    @Test
    fun `stale revision은 어떤 case company membership invitation audit도 변경하지 않는다`() {
        val fixture = insertFixture(7, "APPEAL_SUBMITTED", invitationCompany = InvitationCompany.SOURCE)
        val caseBefore = jdbc.queryForMap("SELECT status,revision,updated_at FROM company_merge_cases WHERE id=?", fixture.caseId)
        val companiesBefore =
            jdbc.queryForList(
                "SELECT id,deleted_at,updated_at FROM companies WHERE id IN (?,?) ORDER BY id",
                fixture.verifiedCompanyId,
                fixture.sourceCompanyId,
            )
        val membershipBefore =
            jdbc.queryForMap(
                "SELECT status,version,ended_at,ended_by_account_id FROM company_memberships WHERE id=?",
                fixture.sourceMembershipId,
            )
        val invitationBefore =
            jdbc.queryForMap(
                "SELECT status,version,canceled_by_account_id,canceled_at FROM company_membership_invitations WHERE company_id=?",
                fixture.sourceCompanyId,
            )

        val outcome =
            decisions.decide(
                command(fixture, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY).copy(expectedRevision = 99),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationDisputeDecisionPersistenceOutcome.RevisionConflict)
        assertThat(jdbc.queryForMap("SELECT status,revision,updated_at FROM company_merge_cases WHERE id=?", fixture.caseId))
            .isEqualTo(caseBefore)
        assertThat(
            jdbc.queryForList(
                "SELECT id,deleted_at,updated_at FROM companies WHERE id IN (?,?) ORDER BY id",
                fixture.verifiedCompanyId,
                fixture.sourceCompanyId,
            ),
        ).isEqualTo(companiesBefore)
        assertThat(
            jdbc.queryForMap(
                "SELECT status,version,ended_at,ended_by_account_id FROM company_memberships WHERE id=?",
                fixture.sourceMembershipId,
            ),
        ).isEqualTo(membershipBefore)
        assertThat(
            jdbc.queryForMap(
                "SELECT status,version,canceled_by_account_id,canceled_at FROM company_membership_invitations WHERE company_id=?",
                fixture.sourceCompanyId,
            ),
        ).isEqualTo(invitationBefore)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_registration_dispute_decisions WHERE case_id=?",
                Int::class.java,
                fixture.caseId,
            ),
        ).isZero()
    }

    @Test
    fun `KEEP와 expiry source lock 경쟁은 교착 없이 cleanup을 한 번만 시작한다`() {
        val fixture = insertFixture(8, "REVIEW_PENDING", invitationCompany = InvitationCompany.SOURCE, reviewRequested = false)
        val sourceCompanyLocked = CountDownLatch(1)
        val releaseExpiry = CountDownLatch(1)
        val blocked = AtomicBoolean()
        val listener =
            object : ExecuteListener {
                override fun fetchEnd(ctx: ExecuteContext) {
                    val sql = ctx.query()?.sql?.lowercase() ?: return
                    val sourceCompanyLock = sql.contains("companies") && sql.contains("deleted_at") && sql.contains("for update")
                    if (sourceCompanyLock && blocked.compareAndSet(false, true)) {
                        sourceCompanyLocked.countDown()
                        check(releaseExpiry.await(10, TimeUnit.SECONDS)) { "expiry source company lock release timeout" }
                    }
                }
            }
        val blockingExpiry =
            CompanyMergeExpiryPersistenceAdapter(
                DSL.using(dsl.configuration().derive(DefaultExecuteListenerProvider(listener))),
                cleanupStarter,
                kr.co.mate.mate_api.adapter.out.persistence.companymerge
                    .CompanyMergeProposalNotificationWriter(),
            )
        val executor = Executors.newFixedThreadPool(2)
        try {
            val expiryFuture =
                executor.submit(
                    Callable {
                        TransactionTemplate(transactionManager).execute { blockingExpiry.expireNext(NOW) }
                    },
                )
            assertThat(sourceCompanyLocked.await(10, TimeUnit.SECONDS)).isTrue()
            transitionToAppeal(fixture)
            val keepFuture =
                executor.submit(
                    Callable {
                        decisions.decide(command(fixture, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY))
                    },
                )
            assertThat(awaitDatabaseLock()).isTrue()
            releaseExpiry.countDown()
            assertThat(expiryFuture.get(10, TimeUnit.SECONDS)).isFalse()
            val keep = keepFuture.get(10, TimeUnit.SECONDS) as CompanyRegistrationDisputeDecisionPersistenceOutcome.Success

            assertThat(keep.status).isEqualTo(CompanyMergeCaseStatus.CLEANUP_PENDING)
            assertThat(jdbc.queryForMap("SELECT status,revision FROM company_merge_cases WHERE id=?", fixture.caseId))
                .containsEntry("status", "CLEANUP_PENDING")
                .containsEntry("revision", 2L)
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs WHERE case_id=?", Int::class.java, fixture.caseId),
            ).isEqualTo(1)
        } finally {
            releaseExpiry.countDown()
            executor.shutdownNow()
        }
    }

    private fun awaitDatabaseLock(): Boolean {
        repeat(100) {
            val waiting =
                jdbc.queryForObject(
                    """
                    SELECT EXISTS (
                        SELECT 1 FROM pg_stat_activity
                        WHERE datname=current_database() AND wait_event_type='Lock'
                          AND lower(query) LIKE '%companies%' AND lower(query) LIKE '%for update%'
                    )
                    """.trimIndent(),
                    Boolean::class.java,
                ) ?: false
            if (waiting) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun command(
        fixture: Fixture,
        decision: CompanyRegistrationDisputeDecision,
        key: UUID = UUID.randomUUID(),
    ) = CompanyRegistrationDisputeDecisionPersistenceCommand(
        fixture.caseId,
        1,
        key,
        "a".repeat(64),
        decision,
        "운영 판정 사유",
        "사용자 안내 내용",
        "operator:${fixture.operatorId}",
        fixture.operatorId,
        NOW,
    )

    private fun insertFixture(
        seed: Int,
        status: String,
        invitationCompany: InvitationCompany?,
        reviewRequested: Boolean = true,
    ): Fixture {
        val businessNumber = (2_000_000_000L + seed).toString()
        val verifiedCompanyId = insertCompany(businessNumber, "LEGACY", "인증 회사 $seed")
        val sourceCompanyId = insertCompany(businessNumber, "UNVERIFIED", "원본 회사 $seed")
        val verifiedPositionId = insertPosition(verifiedCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val initiatorAccountId = insertAccount("decision-initiator-$seed@example.com", "등록자 $seed")
        val sourceAccountId = insertAccount("decision-source-$seed@example.com", "원본 $seed")
        val initiatorMembership = insertMembership(initiatorAccountId, verifiedCompanyId, verifiedPositionId, CompanyPermissionPreset.ADMIN)
        val sourceMembership = insertMembership(sourceAccountId, sourceCompanyId, sourcePositionId, CompanyPermissionPreset.VIEWER)
        jdbc.update(
            """
            INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at)
            VALUES (?,'VERIFIED',?,?,?,?)
            """.trimIndent(),
            businessNumber,
            verifiedCompanyId,
            sourceCompanyId,
            NOW.minusDays(10),
            NOW.minusDays(10),
        )
        val caseId =
            insertCase(
                businessNumber,
                status,
                verifiedCompanyId,
                sourceCompanyId,
                initiatorAccountId,
                initiatorMembership.id,
                sourceAccountId,
                sourceMembership.id,
                reviewRequested,
            )
        jdbc.update(
            """
            INSERT INTO company_merge_member_decisions(
                case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                source_position_id,source_position_type,source_position_name,decision,target_representative,
                target_position_name,permission_preset,created_at,updated_at
            ) VALUES (?,?,?,?,?,?,'CUSTOM','사원','PENDING',FALSE,'사원','VIEWER',?,?)
            """.trimIndent(),
            caseId,
            verifiedCompanyId,
            sourceCompanyId,
            sourceMembership.id,
            sourceAccountId,
            sourcePositionId,
            NOW.minusDays(7),
            NOW.minusDays(1),
        )
        when (invitationCompany) {
            InvitationCompany.SOURCE -> insertInvitation(sourceCompanyId, sourceAccountId, seed)
            InvitationCompany.VERIFIED -> insertInvitation(verifiedCompanyId, initiatorAccountId, seed)
            null -> Unit
        }
        val operatorId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO platform_operators(login_id,password_hash,name) VALUES (?,?,'운영자') RETURNING id",
                    Long::class.java,
                    "decision-operator-$seed",
                    "{noop}password",
                ),
            )
        val positionRows =
            jdbc.queryForList(
                "SELECT type,name FROM company_positions WHERE company_id IN (?,?) ORDER BY company_id,id",
                verifiedCompanyId,
                sourceCompanyId,
            )
        val initiatorPermissions = permissionCodes(initiatorMembership.id)
        val sourcePermissions = permissionCodes(sourceMembership.id)
        val memberDecisionRow =
            jdbc.queryForMap(
                "SELECT decision,target_representative,target_position_name,permission_preset FROM company_merge_member_decisions WHERE case_id=?",
                caseId,
            )
        return Fixture(
            businessNumber,
            caseId,
            verifiedCompanyId,
            sourceCompanyId,
            initiatorAccountId,
            initiatorMembership.id,
            sourceAccountId,
            sourceMembership.id,
            operatorId,
            positionRows,
            initiatorPermissions,
            sourcePermissions,
            memberDecisionRow,
        )
    }

    private fun insertCase(
        businessNumber: String,
        status: String,
        verifiedCompanyId: Long,
        sourceCompanyId: Long,
        initiatorAccountId: Long,
        initiatorMembershipId: Long,
        sourceAccountId: Long,
        sourceMembershipId: Long,
        reviewRequested: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_merge_cases(
                    business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                    initiator_membership_id,revision,decision_due_at,
                    review_requested_by_account_id,review_requested_by_membership_id,review_request_message,review_requested_at,
                    manual_settings_decision,rejected_by_account_id,rejection_reason,rejected_at,appeal_due_at,
                    appeal_submitted_by_account_id,appeal_submitted_at,created_at,updated_at
                ) VALUES (?,'CROSS_COMPANY',?,?,?,?,?,1,?, ?,?,?,?, 'SKIP', ?,?,?,?, ?,?, ?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                status,
                verifiedCompanyId,
                sourceCompanyId,
                initiatorAccountId,
                initiatorMembershipId,
                NOW.minusHours(1),
                sourceAccountId.takeIf { reviewRequested },
                sourceMembershipId.takeIf { reviewRequested },
                "검토 요청".takeIf { reviewRequested },
                NOW.minusDays(2).takeIf { reviewRequested },
                initiatorAccountId.takeIf { status == "APPEAL_SUBMITTED" },
                "거절 사유".takeIf { status == "APPEAL_SUBMITTED" },
                NOW.minusDays(3).takeIf { status == "APPEAL_SUBMITTED" },
                NOW.plusDays(1).takeIf { status == "APPEAL_SUBMITTED" },
                sourceAccountId.takeIf { status == "APPEAL_SUBMITTED" },
                NOW.minusDays(1).takeIf { status == "APPEAL_SUBMITTED" },
                NOW.minusDays(10),
                NOW.minusHours(1),
            ),
        )

    private fun insertCompany(
        businessNumber: String,
        verificationStatus: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,created_at,updated_at)
                VALUES ('CONSTRUCTION',?,?,'대표자',?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
                verificationStatus,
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
            NOW.minusDays(10),
            NOW.minusDays(10),
        ),
    )

    private fun insertInvitation(
        companyId: Long,
        inviterAccountId: Long,
        seed: Int,
    ) {
        jdbc.update(
            """
            INSERT INTO company_membership_invitations(
                company_id,invited_email,invitee_display_name,invited_by_account_id,representative,
                proposed_position_name,status,version,token_digest,delivery_version,expires_at,created_at,updated_at
            ) VALUES (?,?, '초대 대상',?,FALSE,'사원','PENDING',1,?,1,?,?,?)
            """.trimIndent(),
            companyId,
            "decision-invitee-$seed@example.com",
            inviterAccountId,
            seed.toString(16).padStart(64, 'b'),
            NOW.plusDays(1),
            NOW.minusDays(1),
            NOW.minusDays(1),
        )
    }

    private fun attachDocumentEvidence(
        fixture: Fixture,
        sourceDocument: Boolean = false,
    ): EvidenceFixture =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                val documentId = UUID.randomUUID()
                val versionId = UUID.randomUUID()
                val storageKey = "managed/company-documents/2026/08/$documentId/$versionId"
                jdbc.update(
                    """
                    INSERT INTO company_documents(
                        id,document_type,owner_account_id,company_id,current_version_id,status,created_at,updated_at
                    ) VALUES (?,'BUSINESS_REGISTRATION',?,?,?,'ACTIVE',?,?)
                    """.trimIndent(),
                    documentId,
                    fixture.initiatorAccountId,
                    if (sourceDocument) fixture.sourceCompanyId else fixture.verifiedCompanyId,
                    versionId,
                    NOW.minusDays(2),
                    NOW.minusDays(1),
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
                    ) VALUES (?,?,1,?,?,'VERIFIED','evidence.pdf','application/pdf',10,?,'private-bucket',?, ?,?,?,'application/pdf',10,
                        'managed-version','AES256',?,?,'private-bucket',?,'source-version',FALSE,?,?,?)
                    """.trimIndent(),
                    versionId,
                    documentId,
                    fixture.initiatorAccountId,
                    UUID.randomUUID(),
                    fixture.businessNumber.padEnd(64, 'd'),
                    storageKey,
                    NOW.minusDays(2),
                    NOW.minusDays(2).plusMinutes(10),
                    NOW.minusDays(2).plusMinutes(30),
                    NOW.minusDays(1),
                    NOW.minusDays(1),
                    "quarantine/company-documents/2026/08/$documentId/$versionId",
                    NOW.minusDays(1),
                    NOW.minusDays(2),
                    NOW.minusDays(1),
                )
                if (!sourceDocument) {
                    jdbc.update(
                        """
                        UPDATE business_identities
                        SET verified_document_version_id=?,verified_at=?,updated_at=?
                        WHERE business_number=?
                        """.trimIndent(),
                        versionId,
                        NOW.minusDays(1),
                        NOW.minusDays(1),
                        fixture.businessNumber,
                    )
                }
                EvidenceFixture(documentId, versionId, storageKey)
            },
        )

    private fun transitionToAppeal(fixture: Fixture) {
        jdbc.update(
            """
            UPDATE company_merge_cases
            SET status='APPEAL_SUBMITTED',
                review_requested_by_account_id=?,review_requested_by_membership_id=?,
                review_request_message='검토 요청',review_requested_at=?,
                rejected_by_account_id=?,rejection_reason='거절 사유',rejected_at=?,appeal_due_at=?,
                appeal_submitted_by_account_id=?,appeal_submitted_at=?,updated_at=?
            WHERE id=? AND revision=1
            """.trimIndent(),
            fixture.sourceAccountId,
            fixture.sourceMembershipId,
            NOW.minusDays(4),
            fixture.initiatorAccountId,
            NOW.minusDays(3),
            NOW.plusDays(1),
            fixture.sourceAccountId,
            NOW.minusDays(1),
            NOW.minusMinutes(1),
            fixture.caseId,
        )
    }

    private fun permissionCodes(membershipId: Long): List<String> =
        jdbc.queryForList(
            "SELECT permission_code FROM company_membership_permissions WHERE membership_id=? ORDER BY permission_code",
            String::class.java,
            membershipId,
        )

    private fun membershipVersion(membershipId: Long): Long =
        requireNotNull(
            jdbc.queryForObject("SELECT version FROM company_memberships WHERE id=?", Long::class.java, membershipId),
        )

    private fun timestamp(
        sql: String,
        vararg args: Any,
    ): OffsetDateTime =
        requireNotNull(
            jdbc.queryForObject(sql, OffsetDateTime::class.java, *args),
        )

    private enum class InvitationCompany { VERIFIED, SOURCE }

    private data class Fixture(
        val businessNumber: String,
        val caseId: Long,
        val verifiedCompanyId: Long,
        val sourceCompanyId: Long,
        val initiatorAccountId: Long,
        val initiatorMembershipId: Long,
        val sourceAccountId: Long,
        val sourceMembershipId: Long,
        val operatorId: Long,
        val positionRows: List<Map<String, Any?>>,
        val initiatorPermissions: List<String>,
        val sourcePermissions: List<String>,
        val memberDecisionRow: Map<String, Any?>,
    )

    private data class EvidenceFixture(
        val documentId: UUID,
        val versionId: UUID,
        val storageKey: String,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
    }
}

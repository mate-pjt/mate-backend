package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.web.companymerge.response.toResponse
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.ApproveCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeSendPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.ProposeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RequestCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RespondToCompanyMergeProposalPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeProposalPersistenceAdapterTest {
    @Autowired private lateinit var sends: CompanyMergeSendPersistencePort

    @Autowired private lateinit var mergeCommands: CompanyMergeCommandPersistencePort

    @Autowired private lateinit var queries: GetCompanyMergeCaseUseCase

    @Autowired private lateinit var expiry: CompanyMergeExpiryPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var proposals: CompanyMergeProposalPersistencePort

    @Autowired private lateinit var requests: CompanyMembershipRequestCommandUseCase

    @Autowired private lateinit var requestDecisions: CompanyMembershipRequestDecisionUseCase

    @Autowired private lateinit var permissions: CurrentCompanyPermissionQueryUseCase

    @Autowired private lateinit var positions: CreateCompanyPositionUseCase

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @ParameterizedTest
    @ValueSource(longs = [-1000, 0])
    fun `lagging proposal response uses stored lower bound and retains deadline`(nanos: Long) {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        proposals.propose(proposal(f))
        val due = NOW.plusDays(7)
        jdbc.update("UPDATE company_merge_cases SET updated_at=? WHERE id=?", due.plusNanos(nanos), f.caseId)
        val before = jdbc.queryForMap("SELECT * FROM company_merge_cases WHERE id=?", f.caseId)
        val result = proposals.respond(response(f).copy(now = NOW.minusSeconds(1)))
        if (nanos == 0L) {
            assertThat(result).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
            assertThat(jdbc.queryForMap("SELECT * FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(before)
        } else {
            assertThat(result).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 3L))
            assertThat(
                timestamp("SELECT proposal_responded_at FROM company_merge_cases WHERE id=?", f.caseId),
            ).isEqualTo(due.plusNanos(nanos))
        }
        assertThat(timestamp("SELECT proposal_response_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(due)
    }

    @Test
    fun `늦은 최초 제안은 원래 cleanup 기한을 지나도 살아 있고 재전송은 연장하지 않는다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        val command = proposal(f)
        assertThat(proposals.propose(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        val publicCase = queries.get(GetCompanyMergeCaseQuery(f.initiatedByAccountId, f.targetCompanyId, f.caseId)).toResponse()
        assertThat(requireNotNull(publicCase.proposal).message).isEqualTo("합치기 제안")
        assertThat(requireNotNull(publicCase.proposal).proposedAt).isEqualTo(NOW)
        assertThat(requireNotNull(publicCase.proposal).responseDueAt).isEqualTo(NOW.plusDays(7))
        assertThat(publicCase.proposalResponse).isNull()
        assertThat(publicCase.reviewOpening).isNull()
        assertThat(publicCase.reviewRequested).isFalse()
        assertThat(publicCase.requestMessage).isNull()
        assertThat(publicCase.members).isEmpty()
        assertThat(publicCase.manualSettings).isNull()
        assertThat(proposals.propose(command.copy(now = NOW.plusHours(1)))).isEqualTo(CompanyMergePersistenceOutcome.RevisionConflict)
        assertThat(proposals.propose(command.copy(expectedRevision = 2L))).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(timestamp("SELECT proposal_response_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(NOW.plusDays(7))
        assertThat(timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(NOW.plusDays(1))
        assertThat(expiry.expireNext(NOW.plusDays(1))).isFalse()
        val notification =
            jdbc.queryForMap(
                "SELECT account_id,body_snapshot,action_path_snapshot FROM account_notifications WHERE resource_id=?",
                f.caseId,
            )
        assertThat(notification["account_id"]).isEqualTo(f.sourceAccountId)
        assertThat(notification["body_snapshot"].toString()).contains(
            "2026년 9월 2일 09:00 (한국 시간)",
            "검토만 자동으로 시작",
            "재발송으로 기한이 연장되지 않습니다",
            "가입이나 자료 이전은 자동으로 진행되지 않습니다",
        )
        assertThat(notification["action_path_snapshot"]).isEqualTo("/my/company-merge/${f.caseId}?companyId=${f.sourceCompanyId}")
    }

    @Test
    fun `무응답 정각에는 검토만 열고 회사 소속 권한 자료 초안을 그대로 보존한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false, document = true, invitation = true)
        grantRequest(f)
        assertThat(proposals.propose(proposal(f))).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        val before = preservedState()
        assertThat(expiry.expireNext(NOW.plusDays(7).minusNanos(1000))).isFalse()
        assertThat(expiry.expireNext(NOW.plusDays(7))).isTrue()
        assertThat(expiry.expireNext(NOW.plusDays(8))).isFalse()
        val publicCase = queries.get(GetCompanyMergeCaseQuery(f.sourceAccountId, f.sourceCompanyId, f.caseId)).toResponse()
        assertThat(requireNotNull(publicCase.reviewOpening).origin).isEqualTo(CompanyMergeReviewOpenOrigin.TARGET_PROPOSAL_TIMEOUT)
        assertThat(requireNotNull(publicCase.reviewOpening).openedAt).isEqualTo(NOW.plusDays(7))
        assertThat(publicCase.proposalResponse).isNull()
        assertThat(publicCase.reviewRequested).isFalse()
        assertThat(publicCase.requestMessage).isNull()
        assertThat(requireNotNull(publicCase.proposal).responseDueAt).isEqualTo(NOW.plusDays(7))
        assertThat(preservedState()).isEqualTo(before)
        assertThat(
            jdbc.queryForMap(
                "SELECT status,revision,review_open_origin,review_requested_at,review_requested_by_account_id,proposal_response_decision,proposal_responded_by_account_id,finalized_at FROM company_merge_cases WHERE id=?",
                f.caseId,
            ),
        ).containsEntry("status", "REVIEW_PENDING")
            .containsEntry("revision", 3L)
            .containsEntry("review_open_origin", "TARGET_PROPOSAL_TIMEOUT")
            .containsEntry("review_requested_at", null)
            .containsEntry("review_requested_by_account_id", null)
            .containsEntry("proposal_response_decision", null)
            .containsEntry("proposal_responded_by_account_id", null)
            .containsEntry("finalized_at", null)
        assertThat(count("account_notifications WHERE type='COMPANY_MERGE_REVIEW_OPENED'")).isEqualTo(1)
        assertThat(count("company_merge_cleanup_jobs")).isZero()
    }

    @Test
    fun `source 수락은 실제 응답자를 기록하며 가입이나 신청 사실을 만들지 않는다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        proposals.propose(proposal(f))
        val before = preservedState()
        assertThat(proposals.respond(response(f))).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 3L))
        val publicCase = queries.get(GetCompanyMergeCaseQuery(f.sourceAccountId, f.sourceCompanyId, f.caseId)).toResponse()
        assertThat(requireNotNull(publicCase.proposalResponse).decision).isEqualTo(CompanyMergeProposalResponseDecision.ACCEPT)
        assertThat(requireNotNull(publicCase.proposalResponse).respondedAt).isEqualTo(NOW.plusMinutes(1))
        assertThat(requireNotNull(publicCase.proposalResponse).reason).isNull()
        assertThat(requireNotNull(publicCase.reviewOpening).origin).isEqualTo(CompanyMergeReviewOpenOrigin.SOURCE_ACCEPTED)
        assertThat(requireNotNull(publicCase.reviewOpening).openedAt).isEqualTo(NOW.plusMinutes(1))
        assertThat(publicCase.reviewRequested).isFalse()
        assertThat(publicCase.requestMessage).isNull()
        assertThat(requireNotNull(publicCase.proposal).message).isEqualTo("합치기 제안")
        assertThat(preservedState()).isEqualTo(before)
        assertThat(
            jdbc.queryForMap(
                "SELECT review_open_origin,proposal_response_decision,proposal_responded_by_account_id,review_requested_at FROM company_merge_cases WHERE id=?",
                f.caseId,
            ),
        ).containsEntry("review_open_origin", "SOURCE_ACCEPTED")
            .containsEntry("proposal_response_decision", "ACCEPT")
            .containsEntry("proposal_responded_by_account_id", f.sourceAccountId)
            .containsEntry("review_requested_at", null)
        assertThat(expiry.expireNext(NOW.plusDays(10))).isFalse()
    }

    @Test
    fun `source 거절의 3일 마감 직전은 보호하고 정각에는 정리한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        proposals.propose(proposal(f))
        assertThat(proposals.respond(response(f).copy(decision = CompanyMergeProposalResponseDecision.DECLINE, reason = "다른 회사입니다")))
            .isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 3L))
        assertThat(
            jdbc.queryForMap(
                "SELECT status,rejection_origin,review_opened_at,proposal_decline_reason FROM company_merge_cases WHERE id=?",
                f.caseId,
            ),
        ).containsEntry("status", "REJECTED")
            .containsEntry("rejection_origin", "SOURCE_PROPOSAL_DECLINED")
            .containsEntry("review_opened_at", null)
            .containsEntry("proposal_decline_reason", "다른 회사입니다")
        val publicCase = queries.get(GetCompanyMergeCaseQuery(f.sourceAccountId, f.sourceCompanyId, f.caseId)).toResponse()
        assertThat(requireNotNull(publicCase.proposalResponse).decision).isEqualTo(CompanyMergeProposalResponseDecision.DECLINE)
        assertThat(requireNotNull(publicCase.proposalResponse).respondedAt).isEqualTo(NOW.plusMinutes(1))
        assertThat(requireNotNull(publicCase.proposalResponse).reason).isEqualTo("다른 회사입니다")
        assertThat(publicCase.reviewOpening).isNull()
        assertThat(publicCase.rejectionOrigin).isEqualTo(CompanyMergeRejectionOrigin.SOURCE_PROPOSAL_DECLINED)
        assertThat(publicCase.reviewRequested).isFalse()
        assertThat(publicCase.appealDueAt).isEqualTo(NOW.plusMinutes(1).plusDays(3))
        val due = NOW.plusMinutes(1).plusDays(3)
        assertThat(timestamp("SELECT appeal_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(due)
        assertThat(expiry.expireNext(due.minusNanos(1000))).isFalse()
        assertThat(expiry.expireNext(due)).isTrue()
        assertThat(count("company_merge_cleanup_jobs")).isEqualTo(1)
    }

    @Test
    fun `응답자는 source의 실제 활성 신청 권한이어야 하고 잘못된 revision은 저장되지 않는다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        proposals.propose(proposal(f))
        assertThat(proposals.respond(response(f))).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        grantRequest(f)
        assertThat(
            proposals.respond(response(f).copy(actorAccountId = f.initiatedByAccountId)),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(proposals.respond(response(f).copy(expectedRevision = 1L))).isEqualTo(CompanyMergePersistenceOutcome.RevisionConflict)
        assertThat(proposals.respond(response(f).copy(expectedRevision = 3L))).isEqualTo(CompanyMergePersistenceOutcome.RevisionConflict)
        jdbc.update(
            "UPDATE company_memberships SET status='LEFT',ended_at=?,ended_by_account_id=? WHERE id=?",
            NOW,
            f.sourceAccountId,
            f.sourceMembershipId,
        )
        assertThat(proposals.respond(response(f))).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(jdbc.queryForMap("SELECT revision,proposal_response_decision FROM company_merge_cases WHERE id=?", f.caseId))
            .containsEntry("revision", 2L)
            .containsEntry("proposal_response_decision", null)
    }

    @Test
    fun `마감 정각의 응답과 timeout 경합은 자동 개시 한 번과 알림 한 개로 끝난다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        proposals.propose(proposal(f))
        val before = preservedState()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val results =
                listOf(
                    executor.submit(
                        Callable<Any> {
                            check(start.await(10, TimeUnit.SECONDS))
                            proposals.respond(response(f).copy(now = NOW.plusDays(7)))
                        },
                    ),
                    executor.submit(
                        Callable<Any> {
                            check(start.await(10, TimeUnit.SECONDS))
                            expiry.expireNext(NOW.plusDays(7))
                        },
                    ),
                    executor.submit(
                        Callable<Any> {
                            check(start.await(10, TimeUnit.SECONDS))
                            expiry.expireNext(NOW.plusDays(7))
                        },
                    ),
                )
            start.countDown()
            val result = results.map { it.get(30, TimeUnit.SECONDS) }
            assertThat(result[0]).isIn(CompanyMergePersistenceOutcome.StateConflict, CompanyMergePersistenceOutcome.RevisionConflict)
            assertThat(result.drop(1)).containsExactlyInAnyOrder(true, false)
        } finally {
            executor.shutdownNow()
        }
        assertThat(preservedState()).isEqualTo(before)
        assertThat(count("account_notifications WHERE type='COMPANY_MERGE_REVIEW_OPENED'")).isEqualTo(1)
        assertThat(count("company_merge_cleanup_jobs")).isZero()
    }

    @Test
    fun `알림 INSERT 실패는 제안 저장도 rollback하고 재시도는 한 번 성공한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        withFailingNotification {
            assertThatThrownBy { proposals.propose(proposal(f)) }.isInstanceOf(RuntimeException::class.java)
        }
        assertThat(jdbc.queryForMap("SELECT revision,proposed_at FROM company_merge_cases WHERE id=?", f.caseId))
            .containsEntry("revision", 1L)
            .containsEntry("proposed_at", null)
        assertThat(count("account_notifications")).isZero()
        assertThat(proposals.propose(proposal(f))).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        assertThat(count("account_notifications")).isEqualTo(1)
    }

    @Test
    fun `알림 INSERT 실패는 응답과 timeout 개시도 rollback한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(1), false)
        grantRequest(f)
        proposals.propose(proposal(f))
        withFailingNotification {
            assertThatThrownBy { proposals.respond(response(f)) }.isInstanceOf(RuntimeException::class.java)
            assertThatThrownBy { expiry.expireNext(NOW.plusDays(7)) }.isInstanceOf(RuntimeException::class.java)
        }
        assertThat(
            jdbc.queryForMap("SELECT revision,review_opened_at,proposal_response_decision FROM company_merge_cases WHERE id=?", f.caseId),
        ).containsEntry("revision", 2L)
            .containsEntry("review_opened_at", null)
            .containsEntry("proposal_response_decision", null)
        assertThat(expiry.expireNext(NOW.plusDays(7))).isTrue()
        assertThat(count("account_notifications WHERE type='COMPANY_MERGE_REVIEW_OPENED'")).isEqualTo(1)
    }

    @Test
    fun `합치기 응답 대기 중 정상 target 가입자는 승인된 실제 권한으로 회사 직급을 생성한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(7), false)
        val account = applicant()
        val request = requests.create(CreateCompanyMembershipRequestCommand(account, f.targetCompanyId, false, null, "일반 구성원", "가입합니다"))
        requestDecisions.approve(
            ApproveCompanyMembershipRequestCommand(
                f.initiatedByAccountId,
                f.targetCompanyId,
                request.requestId,
                request.version,
                false,
                null,
                "일반 구성원",
                CompanyPermissionPreset.VIEWER,
                listOf(CompanyPermission.COMPANY_POSITION_MANAGE.name),
            ),
        )
        val current = permissions.getCurrentPermissions(CurrentCompanyPermissionQuery(account, f.targetCompanyId))
        assertThat(current.permissions).contains(CompanyPermission.COMPANY_POSITION_MANAGE)
        val created = positions.create(CreateCompanyPositionCommand(account, f.targetCompanyId, "신규 직급"))
        assertThat(
            jdbc.queryForObject("SELECT company_id FROM company_positions WHERE id=?", Long::class.java, created.id),
        ).isEqualTo(f.targetCompanyId)
        assertThat(jdbc.queryForMap("SELECT company_id,status FROM company_memberships WHERE id=?", current.membershipId))
            .containsEntry("company_id", f.targetCompanyId)
            .containsEntry("status", "ACTIVE")
        assertThat(jdbc.queryForMap("SELECT company_id,status FROM company_memberships WHERE id=?", f.sourceMembershipId))
            .containsEntry("company_id", f.sourceCompanyId)
            .containsEntry("status", "ACTIVE")
        assertThat(jdbc.queryForMap("SELECT revision,review_opened_at,finalized_at FROM company_merge_cases WHERE id=?", f.caseId))
            .containsEntry("revision", 1L)
            .containsEntry("review_opened_at", null)
            .containsEntry("finalized_at", null)
    }

    @Test
    fun `숨겨진 source ID로 직접 가입 신청해도 요청이나 소속을 만들지 않는다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(7), false)
        val account = applicant()
        assertThatThrownBy { requests.create(CreateCompanyMembershipRequestCommand(account, f.sourceCompanyId, false, null, "사원", "가입")) }
            .isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        assertThat(count("company_membership_requests")).isZero()
        assertThat(count("company_memberships WHERE account_id=$account")).isZero()
    }

    @Test
    fun `source 신청 후 인증 회사가 생기면 승인 시점에 가입 대상을 다시 검사한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(7), false)
        // LEGACY 동등 회사가 다시 활성화되는 상황에서도 case 기반 잠금 없이 가입 대상 검사가 적용되어야 한다.
        jdbc.update("DELETE FROM company_merge_member_decisions WHERE case_id=?", f.caseId)
        jdbc.update("DELETE FROM company_merge_cases WHERE id=?", f.caseId)
        jdbc.update("UPDATE companies SET deleted_at=? WHERE id=?", NOW, f.targetCompanyId)
        val account = applicant()
        val request = requests.create(CreateCompanyMembershipRequestCommand(account, f.sourceCompanyId, false, null, "사원", "가입"))
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_REVIEW',?)",
            f.sourceMembershipId,
            NOW,
        )
        jdbc.update("UPDATE companies SET deleted_at=NULL WHERE id=?", f.targetCompanyId)
        assertThatThrownBy {
            requestDecisions.approve(
                ApproveCompanyMembershipRequestCommand(
                    f.sourceAccountId,
                    f.sourceCompanyId,
                    request.requestId,
                    request.version,
                    false,
                    null,
                    "사원",
                    CompanyPermissionPreset.VIEWER,
                    emptyList(),
                ),
            )
        }.isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_requests WHERE id=?", String::class.java, request.requestId),
        ).isEqualTo("PENDING")
        assertThat(count("company_memberships WHERE account_id=$account")).isZero()
    }

    private fun applicant(): Long {
        val account = insertAccount("normal-applicant@example.com", "일반 가입자")
        jdbc.update(
            "INSERT INTO account_social_identities(account_id,provider,subject,created_at,last_authenticated_at,last_verified_email,last_verified_email_at,updated_at) VALUES (?,'GOOGLE',?,?,?,'normal-applicant@example.com',?,?)",
            account,
            UUID.randomUUID().toString(),
            NOW,
            NOW,
            NOW,
            NOW,
        )
        return account
    }

    @Test
    fun `target 제안은 실제 target 활성 검토 권한을 요구한다`() {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(7), false)
        assertThat(
            proposals.propose(proposal(f).copy(actorAccountId = f.sourceAccountId)),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        jdbc.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=(SELECT id FROM company_memberships WHERE account_id=?) AND permission_code='COMPANY_MERGE_REVIEW'",
            f.initiatedByAccountId,
        )
        assertThat(proposals.propose(proposal(f))).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(jdbc.queryForMap("SELECT revision,proposed_at FROM company_merge_cases WHERE id=?", f.caseId))
            .containsEntry("revision", 1L)
            .containsEntry("proposed_at", null)
        assertThat(count("account_notifications")).isZero()
    }

    @ParameterizedTest
    @EnumSource(CompanyMergeSendKind::class)
    fun `발송자 권한 상실 뒤 현재 담당자는 철회하고 무권한 타사 비활성 actor는 실패한다`(kind: CompanyMergeSendKind) {
        val f = roundFixture(kind)
        val original = sendCommand(f, kind)
        val coworker = insertAccount("round-coworker@example.com", "합성 담당자")
        val pos = insertPosition(original.companyId, "CUSTOM", "담당자")
        val member = insertMembership(coworker, original.companyId, pos, CompanyPermissionPreset.VIEWER)
        val permission = if (kind == CompanyMergeSendKind.REQUEST) "COMPANY_MERGE_REQUEST" else "COMPANY_MERGE_REVIEW"
        val other = if (kind == CompanyMergeSendKind.REQUEST) f.initiatedByAccountId else f.sourceAccountId
        assertThat(
            sends.change(original.copy(actorAccountId = coworker), false, NOW.plusMinutes(1)),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(
            sends.change(original.copy(actorAccountId = other), false, NOW.plusMinutes(1)),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,?,?)",
            member.id,
            permission,
            NOW,
        )
        jdbc.update("UPDATE company_memberships SET status='LEFT',ended_at=?,ended_by_account_id=? WHERE id=?", NOW, coworker, member.id)
        assertThat(
            sends.change(original.copy(actorAccountId = coworker), false, NOW.plusMinutes(1)),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        jdbc.update("UPDATE company_memberships SET status='ACTIVE',ended_at=NULL,ended_by_account_id=NULL WHERE id=?", member.id)
        jdbc.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=(SELECT id FROM company_memberships WHERE account_id=?) AND permission_code=?",
            original.actorAccountId,
            permission,
        )
        assertThat(sends.change(original, false, NOW.plusMinutes(1))).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(
            sends.change(original.copy(actorAccountId = coworker), false, NOW.plusMinutes(1)),
        ).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        assertThat(
            jdbc.queryForMap(
                "SELECT sent_by_account_id,withdrawn_by_account_id,state FROM company_merge_send_rounds WHERE id=?",
                original.roundId,
            ),
        ).containsEntry(
            "sent_by_account_id",
            original.actorAccountId,
        ).containsEntry("withdrawn_by_account_id", coworker)
            .containsEntry("state", "WITHDRAWN")
    }

    @ParameterizedTest
    @EnumSource(CompanyMergeSendKind::class)
    fun `최초 발송자가 퇴사해도 현재 발신 회사 담당자는 철회한다`(kind: CompanyMergeSendKind) {
        val f = roundFixture(kind)
        val command = sendCommand(f, kind)
        val actor = insertAccount("round-successor@example.com", "후임")
        val member =
            insertMembership(actor, command.companyId, insertPosition(command.companyId, "CUSTOM", "후임"), CompanyPermissionPreset.ADMIN)
        jdbc.update(
            "UPDATE company_memberships SET status='LEFT',ended_at=?,ended_by_account_id=? WHERE account_id=?",
            NOW,
            command.actorAccountId,
            command.actorAccountId,
        )
        assertThat(
            sends.change(command.copy(actorAccountId = actor), false, NOW.plusMinutes(1)),
        ).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT withdrawn_by_membership_id FROM company_merge_send_rounds WHERE id=?",
                Long::class.java,
                command.roundId,
            ),
        ).isEqualTo(member.id)
    }

    @ParameterizedTest
    @EnumSource(CompanyMergeSendKind::class)
    fun `명시 재발송만 새 회차와 알림을 하나 만들며 같은 요청 재시도는 추가하지 않는다`(kind: CompanyMergeSendKind) {
        val f = roundFixture(kind)
        val command = sendCommand(f, kind)
        val before = count("account_notifications")
        if (kind ==
            CompanyMergeSendKind.PROPOSAL
        ) {
            assertThat(proposals.propose(proposal(f))).isEqualTo(CompanyMergePersistenceOutcome.RevisionConflict)
        } else {
            assertThat(
                mergeCommands.request(
                    RequestCompanyMergePersistenceCommand(f.sourceAccountId, f.sourceCompanyId, f.caseId, 1L, null, NOW),
                ),
            ).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        }
        assertThat(count("account_notifications")).isEqualTo(before)
        assertThat(sends.change(command, false, NOW.plusMinutes(1))).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        val resend = command.copy(expectedRevision = 3, commandId = UUID.randomUUID(), message = "새 회차")
        val deadline = jdbc.queryForMap("SELECT decision_due_at,proposal_response_due_at FROM company_merge_cases WHERE id=?", f.caseId)
        assertThat(sends.change(resend, true, NOW.plusMinutes(2))).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        assertThat(sends.change(resend, true, NOW.plusMinutes(3))).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        assertThat(
            sends.change(resend.copy(message = "다른 내용"), true, NOW.plusMinutes(3)),
        ).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(count("account_notifications")).isEqualTo(before + 1)
        assertThat(count("company_merge_send_rounds")).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT DISTINCT resource_id FROM account_notifications", Long::class.java)).containsExactly(f.caseId)
        assertThat(
            jdbc.queryForMap("SELECT decision_due_at,proposal_response_due_at FROM company_merge_cases WHERE id=?", f.caseId),
        ).isEqualTo(deadline)
    }

    @Test
    fun `오래된 응답 회차는 최신 revision을 사용해도 새 제안을 변경하지 못한다`() {
        val f = roundFixture(CompanyMergeSendKind.PROPOSAL)
        val command = sendCommand(f, CompanyMergeSendKind.PROPOSAL)
        sends.change(command, false, NOW.plusMinutes(1))
        sends.change(command.copy(expectedRevision = 3, commandId = UUID.randomUUID()), true, NOW.plusMinutes(2))
        val stale = response(f).copy(expectedRevision = 4, roundId = command.roundId)
        assertThat(proposals.respond(stale)).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(proposals.respond(stale.copy(roundId = null))).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        val current = sendCommand(f, CompanyMergeSendKind.PROPOSAL).roundId
        assertThat(proposals.respond(stale.copy(roundId = current))).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        assertThat(
            jdbc.queryForObject("SELECT state FROM company_merge_send_rounds WHERE id=?", String::class.java, command.roundId),
        ).isEqualTo("WITHDRAWN")
    }

    @Test
    fun `제안 위 직접 신청을 철회해도 이전 제안과 자동 검토가 복원되지 않는다`() {
        val f = roundFixture(CompanyMergeSendKind.PROPOSAL)
        assertThat(
            mergeCommands.request(
                RequestCompanyMergePersistenceCommand(f.sourceAccountId, f.sourceCompanyId, f.caseId, 2L, null, NOW.plusMinutes(1)),
            ),
        ).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        val command = sendCommand(f, CompanyMergeSendKind.REQUEST).copy(expectedRevision = 3)
        assertThat(sends.change(command, false, NOW.plusMinutes(2))).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        assertThat(
            jdbc.queryForObject("SELECT proposal_round_state FROM company_merge_cases WHERE id=?", String::class.java, f.caseId),
        ).isEqualTo("SUPERSEDED")
        assertThat(expiry.expireNext(NOW.plusDays(7))).isTrue()
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId),
        ).isEqualTo("CLEANUP_PENDING")
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE type='COMPANY_MERGE_REVIEW_OPENED'", Int::class.java),
        ).isZero()
    }

    @ParameterizedTest
    @EnumSource(CompanyMergeSendKind::class)
    fun `재발송 마감 정각은 거절하고 철회 직후 사건과 보호는 유지한다`(kind: CompanyMergeSendKind) {
        val f = roundFixture(kind)
        val command = sendCommand(f, kind)
        sends.change(command, false, NOW.plusMinutes(1))
        val snapshot = queries.get(GetCompanyMergeCaseQuery(command.actorAccountId, command.companyId, f.caseId))
        assertThat(snapshot.reviewOpening).isNull()
        assertThat(snapshot.caseId).isEqualTo(f.caseId)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId),
        ).isEqualTo("REVIEW_PENDING")
        val resend = command.copy(expectedRevision = 3, commandId = UUID.randomUUID())
        assertThat(sends.change(resend, true, NOW.plusDays(7))).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(
            sends.change(resend, true, NOW.plusDays(7).minusNanos(1000)),
        ).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
    }

    @Test
    fun `철회와 응답 경합에서 활성 제안은 한 번만 종료된다`() {
        val f = roundFixture(CompanyMergeSendKind.PROPOSAL)
        val command = sendCommand(f, CompanyMergeSendKind.PROPOSAL)
        val executor = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val a =
                executor.submit(
                    Callable {
                        start.await()
                        sends.change(command, false, NOW.plusMinutes(1))
                    },
                )
            val b =
                executor.submit(
                    Callable {
                        start.await()
                        proposals.respond(response(f).copy(roundId = command.roundId))
                    },
                )
            start.countDown()
            val withdrawal = a.get(30, TimeUnit.SECONDS)
            val response = b.get(30, TimeUnit.SECONDS)
            val results = listOf(withdrawal, response)
            assertThat(results.filterIsInstance<CompanyMergePersistenceOutcome.Success>())
                .containsExactly(CompanyMergePersistenceOutcome.Success(f.caseId, 3L))
            assertThat(results.single { it !is CompanyMergePersistenceOutcome.Success })
                .isIn(CompanyMergePersistenceOutcome.RevisionConflict, CompanyMergePersistenceOutcome.StateConflict)
            val expectedState = if (withdrawal is CompanyMergePersistenceOutcome.Success) "WITHDRAWN" else "RESPONDED"
            assertThat(jdbc.queryForObject("SELECT revision FROM company_merge_cases WHERE id=?", Long::class.java, f.caseId))
                .isEqualTo(3L)
            assertThat(jdbc.queryForObject("SELECT state FROM company_merge_send_rounds WHERE id=?", String::class.java, command.roundId))
                .isEqualTo(expectedState)
            assertThat(jdbc.queryForObject("SELECT proposal_round_state FROM company_merge_cases WHERE id=?", String::class.java, f.caseId))
                .isEqualTo(expectedState)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun roundFixture(kind: CompanyMergeSendKind): Fixture {
        val f = insertFixture("REVIEW_PENDING", NOW.plusDays(7), false)
        jdbc.update("UPDATE company_merge_cases SET manual_settings_decision='PENDING' WHERE id=?", f.caseId)
        grantRequest(f)
        val result =
            if (kind ==
                CompanyMergeSendKind.PROPOSAL
            ) {
                proposals.propose(proposal(f))
            } else {
                mergeCommands.request(RequestCompanyMergePersistenceCommand(f.sourceAccountId, f.sourceCompanyId, f.caseId, 1L, null, NOW))
            }
        assertThat(result).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        return f
    }

    private fun sendCommand(
        f: Fixture,
        kind: CompanyMergeSendKind,
    ): CompanyMergeSendCommand {
        val row =
            jdbc.queryForMap(
                "SELECT id,sent_by_account_id FROM company_merge_send_rounds WHERE case_id=? AND kind=? ORDER BY id DESC LIMIT 1",
                f.caseId,
                kind.name,
            )
        return CompanyMergeSendCommand(
            (row["sent_by_account_id"] as Number).toLong(),
            if (kind ==
                CompanyMergeSendKind.REQUEST
            ) {
                f.sourceCompanyId
            } else {
                f.targetCompanyId
            },
            f.caseId,
            (row["id"] as Number).toLong(),
            2,
            kind,
        )
    }

    private fun proposal(f: Fixture) =
        ProposeCompanyMergePersistenceCommand(f.initiatedByAccountId, f.targetCompanyId, f.caseId, 1L, "합치기 제안", NOW)

    private fun response(f: Fixture) =
        RespondToCompanyMergeProposalPersistenceCommand(
            f.sourceAccountId,
            f.sourceCompanyId,
            f.caseId,
            2L,
            CompanyMergeProposalResponseDecision.ACCEPT,
            null,
            NOW.plusMinutes(1),
        )

    private fun grantRequest(f: Fixture) {
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,'COMPANY_MERGE_REQUEST',?)",
            f.sourceMembershipId,
            NOW,
        )
    }

    private fun count(table: String): Int = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private fun preservedState(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "companies",
            "company_memberships",
            "company_membership_permissions",
            "company_documents",
            "company_document_versions",
            "company_membership_invitations",
            "company_merge_member_decisions",
        ).associateWith {
            jdbc.queryForList("SELECT * FROM $it ORDER BY 1,2")
        }

    private fun withFailingNotification(block: () -> Unit) {
        // 실제 DB 쓰기 실패로 Spring transaction의 case와 알림 원자성을 검증한다.
        jdbc.execute(
            "CREATE FUNCTION test_reject_merge_notification() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''notification failure''; END'",
        )
        jdbc.execute(
            "CREATE TRIGGER test_reject_merge_notification BEFORE INSERT ON account_notifications FOR EACH ROW EXECUTE FUNCTION test_reject_merge_notification()",
        )
        try {
            block()
        } finally {
            jdbc.execute("DROP TRIGGER test_reject_merge_notification ON account_notifications")
            jdbc.execute("DROP FUNCTION test_reject_merge_notification()")
        }
    }

    private fun insertFixture(
        status: String,
        deadline: OffsetDateTime,
        reviewRequested: Boolean,
        document: Boolean = false,
        invitation: Boolean = false,
    ): Fixture {
        val targetCompanyId = insertCompany("LEGACY", "인증 회사", false)
        val sourceCompanyId = insertCompany("UNVERIFIED", "원본 회사", true)
        val targetPositionId = insertPosition(targetCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("expiry-reviewer@example.com", "검토자")
        val sourceAccountId = insertAccount("expiry-source@example.com", "원본 구성원")
        val reviewerMembership = insertMembership(reviewerAccountId, targetCompanyId, targetPositionId, CompanyPermissionPreset.ADMIN)
        val sourceMembership = insertMembership(sourceAccountId, sourceCompanyId, sourcePositionId, CompanyPermissionPreset.VIEWER)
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
        // 최초 case에 이미 존재하는 source 승인 초안도 timeout에서 보존되는지 확인한다.
        run {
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
        return Fixture(caseId, sourceCompanyId, reviewerAccountId, sourceAccountId, sourceMembership.id, targetCompanyId)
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
                    base_address,detail_address,employee_scale,established_year,website,phone,preferred_bid_notice_amount_range
                ) VALUES ('CONSTRUCTION',?,?,?,? ,?,?,?,?,?,?,?,?,?) RETURNING id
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
        val targetCompanyId: Long,
    )

    private companion object {
        const val BUSINESS_NUMBER = "4300000001"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}

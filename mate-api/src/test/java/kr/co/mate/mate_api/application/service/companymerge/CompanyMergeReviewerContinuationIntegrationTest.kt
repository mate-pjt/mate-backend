package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymerge.ApproveCompanyMergeRepresentativesCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeRepresentativeApprovalState
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FinalizeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeReviewerContinuationIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var queries: GetCompanyMergeCaseUseCase
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LEAVE", "LOSE_REVIEW"])
    @DisplayName("시작자 탈퇴·권한 상실 뒤 다른 비관리자 검토자가 초안 수정과 최종화를 계속한다")
    fun finalize_initiatorLosesEligibility_otherNonAdminContinuesStoredReview(change: String) {
        val f = fixtures.create(cross = true)
        val concurrentReviewer = fixtures.addAdmin(f)
        // 별도 관리자가 최소 관리자 조건을 지킨다. 후속 검토자는 ADMIN 전체 집합이 아니다.
        val next = member(f.target, f.targetPosition, reviewerPermissions)
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val saved = queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId))
        if (change == "LEAVE") {
            mutations.leave(CompanyMembershipLeaveCommand(f.reviewer.accountId, f.reviewer.id, 1L))
            assertThat(memberships.findById(f.reviewer.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT)
        } else {
            mutations.selfDemote(
                CompanyMembershipSelfDemotionCommand(
                    f.reviewer.accountId,
                    f.reviewer.id,
                    1L,
                    CompanyPermissionPresetRegistry.viewerPermissions.map { it.name },
                ),
            )
            assertThat(memberships.findById(f.reviewer.id)?.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
            assertThat(
                jdbc.queryForList(
                    "SELECT permission_code FROM company_membership_permissions WHERE membership_id=?",
                    String::class.java,
                    f.reviewer.id,
                ),
            ).doesNotContain(CompanyPermission.COMPANY_MERGE_REVIEW.name)
        }
        assertIneligible(f, f.reviewer.accountId)
        val resumed = queries.get(GetCompanyMergeCaseQuery(next.accountId, f.target, f.caseId))
        assertThat(resumed.revision).isEqualTo(saved.revision)
        assertThat(resumed.members).isEqualTo(saved.members)
        assertThat(resumed.actions.canReview).isTrue()
        assertThat(resumed.actions.canFinalize).isTrue()
        assertThat(requireNotNull(memberships.findById(next.id)).permissions.toSet())
            .contains(CompanyPermission.COMPANY_MERGE_REVIEW)
            .doesNotContain(CompanyPermission.COMPANY_APPEAL_SUBMIT)
        val updated = review.decideMember(decision(f, next.accountId, resumed.revision, "인계 후 직급"))
        assertThat(updated.revision).isEqualTo(resumed.revision + 1)
        assertThat(updated.members.first { it.sourceMembershipId == f.sources.first().id }.targetPositionName).isEqualTo("인계 후 직급")
        val beforeStale = fixtures.snapshot()
        assertError(CompanyMergeErrorCode.REVISION_CONFLICT) {
            review.decideMember(decision(f, concurrentReviewer.accountId, resumed.revision, "stale 직급"))
        }
        assertError(CompanyMergeErrorCode.REVISION_CONFLICT) {
            review.finalize(FinalizeCompanyMergeCommand(concurrentReviewer.accountId, f.target, f.caseId, resumed.revision))
        }
        assertThat(fixtures.snapshot()).isEqualTo(beforeStale)
        val command = FinalizeCompanyMergeCommand(next.accountId, f.target, f.caseId, updated.revision)
        val result = review.finalize(command)
        assertThat(result.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(result.finalizedMemberCount).isEqualTo(1)
        assertThat(result.members.first { it.sourceMembershipId == f.sources.first().id }.decision)
            .isEqualTo(CompanyMergeMemberDecisionStatus.APPROVED)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId),
        ).isEqualTo("FINALIZED")
        assertThat(
            jdbc.queryForObject(
                "SELECT p.name FROM company_memberships m JOIN company_positions p ON p.id=m.position_id " +
                    "WHERE m.account_id=? AND m.company_id=? AND m.status='ACTIVE'",
                String::class.java,
                f.sources.first().accountId,
                f.target,
            ),
        ).isEqualTo("인계 후 직급")
        // CROSS_COMPANY는 승인·거절 모두 원본 소속을 LEFT로 닫고 승인자만 인증 회사에 새 소속을 만든다.
        f.sources.forEach { assertThat(memberships.findById(it.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT) }
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE account_id=? AND company_id=?",
                Int::class.java,
                f.sources.last().accountId,
                f.target,
            ),
        ).isZero()
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM companies WHERE id=?", Boolean::class.java, f.source)).isTrue()
        val finalized = fixtures.snapshot()
        assertThat(review.finalize(command).revision).isEqualTo(result.revision)
        // 소속, 권한, 직급, 사건, 알림 전체 행 비교로 재시도의 추가 쓰기를 검증한다.
        assertThat(fixtures.snapshot()).isEqualTo(finalized)
    }

    @ParameterizedTest
    @ValueSource(strings = ["SOURCE_ADMIN", "OTHER_COMPANY", "INACTIVE", "NO_REVIEW"])
    @DisplayName("원본·다른 회사·탈퇴·검토 권한 없는 구성원은 인증 회사 검토를 우회하지 못한다")
    fun review_ineligibleActor_cannotReadTargetOrMutateReadyCase(kind: String) {
        val f = fixtures.create(cross = true)
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val actor =
            when (kind) {
                "SOURCE_ADMIN" -> f.sources.first()
                "OTHER_COMPANY" -> {
                    val company =
                        requireNotNull(
                            jdbc.queryForObject(
                                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                                    "VALUES ('CONSTRUCTION','다른 회사','4900000002','대표','LEGACY') RETURNING id",
                                Long::class.java,
                            ),
                        )
                    val position =
                        requireNotNull(
                            jdbc.queryForObject(
                                "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','직원') RETURNING id",
                                Long::class.java,
                                company,
                            ),
                        )
                    member(company, position, reviewerPermissions)
                }
                "NO_REVIEW" -> member(f.target, f.targetPosition, CompanyPermissionPresetRegistry.viewerPermissions)
                else ->
                    member(f.target, f.targetPosition, reviewerPermissions).also {
                        mutations.leave(CompanyMembershipLeaveCommand(it.accountId, it.id, 1L))
                    }
            }
        if (kind == "SOURCE_ADMIN") {
            val ownView = queries.get(GetCompanyMergeCaseQuery(actor.accountId, f.source, f.caseId))
            assertThat(ownView.actions.canReview).isNotEqualTo(true)
            assertThat(ownView.actions.canFinalize).isNotEqualTo(true)
        }
        assertIneligible(f, actor.accountId)
    }

    @Test
    @DisplayName("후속 검토자는 자신에게 없는 권한을 초안에 부여할 수 없다")
    fun decideMember_successorGrantsMissingPermission_rejectsWithoutChangingDraft() {
        val f = fixtures.create(cross = true)
        val next = member(f.target, f.targetPosition, reviewerPermissions)
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val before = fixtures.snapshot()
        val command = decision(f, next.accountId, fixtures.revision(f), "승인 새 직급")
        assertError(CompanyMergeErrorCode.REVIEW_FORBIDDEN) {
            review.decideMember(
                command.copy(
                    draft = requireNotNull(command.draft).copy(extraPermissionCodes = listOf(CompanyPermission.COMPANY_APPEAL_SUBMIT.name)),
                ),
            )
        }
        assertThat(fixtures.snapshot()).isEqualTo(before)
    }

    @Test
    @DisplayName("다른 검토자가 대표자 후보를 추가하면 기존 승인이 무효가 되고 재승인 뒤에만 최종화한다")
    fun finalize_successorChangesRepresentativeSelection_requiresFreshApproval() {
        val f = fixtures.create(cross = true)
        val next = fixtures.addAdmin(f)
        val representativePosition =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM company_positions WHERE company_id=? AND type='REPRESENTATIVE'",
                    Long::class.java,
                    f.target,
                ),
            )
        val approver = member(f.target, representativePosition, CompanyPermissionPresetRegistry.adminPermissions)
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val representativeDraft = CompanyMergeMemberDraftCommand(true, null, null, CompanyPermissionPreset.ADMIN, emptyList())
        val selected =
            review.decideMember(
                decision(f, f.reviewer.accountId, fixtures.revision(f), "").copy(draft = representativeDraft),
            )
        assertThat(selected.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.REQUIRED)
        assertThat(selected.actions.canFinalize).isFalse()
        val beforeApproval = fixtures.snapshot()
        assertError(CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED) {
            review.finalize(FinalizeCompanyMergeCommand(next.accountId, f.target, f.caseId, selected.revision))
        }
        assertThat(fixtures.snapshot()).isEqualTo(beforeApproval)
        val approved =
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(approver.accountId, f.target, f.caseId, selected.revision),
            )
        val firstApproval = representativeApproval(f)
        assertThat(firstApproval["approved_case_revision"]).isEqualTo(approved.revision)
        assertThat(firstApproval["approver_membership_id"]).isEqualTo(approver.id)
        assertThat(approved.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.APPROVED)
        assertThat(approved.actions.canFinalize).isTrue()
        val changed =
            review.decideMember(
                decision(f, next.accountId, approved.revision, "").copy(
                    sourceMembershipId = f.sources.last().id,
                    draft = representativeDraft,
                ),
            )
        assertThat(changed.revision).isEqualTo(approved.revision + 1)
        assertThat(changed.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.REQUIRED)
        assertThat(changed.actions.canFinalize).isFalse()
        assertThat(representativeApproval(f)).isEqualTo(firstApproval)
        val beforeDeniedFinalize = fixtures.snapshot()
        assertError(CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED) {
            review.finalize(FinalizeCompanyMergeCommand(next.accountId, f.target, f.caseId, changed.revision))
        }
        assertThat(fixtures.snapshot()).isEqualTo(beforeDeniedFinalize)
        assertThat(representativeApproval(f)).isEqualTo(firstApproval)
        val reapproved =
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(approver.accountId, f.target, f.caseId, changed.revision),
            )
        val currentApproval = representativeApproval(f)
        assertThat(currentApproval["approved_case_revision"]).isEqualTo(reapproved.revision)
        assertThat(currentApproval["selection_fingerprint"]).isNotEqualTo(firstApproval["selection_fingerprint"])
        assertThat(reapproved.actions.canFinalize).isTrue()
        val result = review.finalize(FinalizeCompanyMergeCommand(next.accountId, f.target, f.caseId, reapproved.revision))
        assertThat(result.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(result.finalizedMemberCount).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships m JOIN company_positions p ON p.id=m.position_id " +
                    "WHERE m.company_id=? AND m.status='ACTIVE' AND p.type='REPRESENTATIVE'",
                Int::class.java,
                f.target,
            ),
        ).isEqualTo(3)
    }

    private fun representativeApproval(f: AdminRetentionFixture): Map<String, Any?> =
        jdbc.queryForMap("SELECT * FROM company_merge_representative_approvals WHERE case_id=?", f.caseId)

    private fun assertIneligible(
        f: AdminRetentionFixture,
        accountId: Long,
    ) {
        val before = fixtures.snapshot()
        assertError(CompanyMergeErrorCode.CASE_NOT_FOUND) {
            queries.get(GetCompanyMergeCaseQuery(accountId, f.target, f.caseId))
        }
        assertError(CompanyMergeErrorCode.REVIEW_FORBIDDEN) {
            review.decideMember(decision(f, accountId, fixtures.revision(f), "권한 없는 변경"))
        }
        assertError(CompanyMergeErrorCode.REVIEW_FORBIDDEN) {
            review.finalize(FinalizeCompanyMergeCommand(accountId, f.target, f.caseId, fixtures.revision(f)))
        }
        assertThat(fixtures.snapshot()).isEqualTo(before)
    }

    private fun decision(
        f: AdminRetentionFixture,
        accountId: Long,
        revision: Long,
        positionName: String,
    ) = DecideCompanyMergeMemberCommand(
        accountId,
        f.target,
        f.caseId,
        f.sources.first().id,
        revision,
        CompanyMergeMemberReviewDecision.APPROVE,
        CompanyMergeMemberDraftCommand(false, null, positionName, CompanyPermissionPreset.VIEWER, emptyList()),
    )

    private fun member(
        company: Long,
        position: Long,
        permissions: Set<CompanyPermission>,
    ): CompanyMembershipRecord {
        val account =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES ('continuation@example.com','ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        val now = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        return memberships.insert(
            CompanyMembershipInsertCommand(account, company, position, CompanyPermissionSet.of(permissions), now, now),
        )
    }

    private fun assertError(
        code: CompanyMergeErrorCode,
        action: () -> Unit,
    ) {
        assertThat(assertThrows<MateException>(action).errorCode).isEqualTo(code)
    }

    private companion object {
        val reviewerPermissions = CompanyPermissionPresetRegistry.adminPermissions - CompanyPermission.COMPANY_APPEAL_SUBMIT
    }
}

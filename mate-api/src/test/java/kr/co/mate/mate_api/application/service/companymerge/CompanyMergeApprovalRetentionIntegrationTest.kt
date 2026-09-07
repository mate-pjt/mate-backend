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
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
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
class CompanyMergeApprovalRetentionIntegrationTest {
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
    @ValueSource(strings = ["LEAVE", "DEMOTE"])
    fun finalize_validApprovalSurvivesApproverExitWhileAnotherRepresentativeRemains(change: String) {
        val f = verifiedFixture()
        val approver = representative(f, "approver@example.com")
        val remainingRepresentative = representative(f, "remaining-representative@example.com")
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val selected = review.decideMember(representativeDecision(f, f.sources.first().id, fixtures.revision(f)))
        assertThat(selected.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.REQUIRED)
        assertThat(selected.actions.canFinalize).isFalse()
        val beforeMissingApproval = snapshot()
        assertError(CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED) {
            review.finalize(f.finalization(selected.revision))
        }
        assertThat(snapshot()).isEqualTo(beforeMissingApproval)
        val approved =
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(approver.accountId, f.target, f.caseId, selected.revision),
            )
        val approval = approvalRows()
        assertThat(approval).hasSize(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT approver_membership_id FROM company_merge_representative_approvals WHERE case_id=?",
                Long::class.java,
                f.caseId,
            ),
        ).isEqualTo(approver.id)
        if (change == "LEAVE") {
            mutations.leave(CompanyMembershipLeaveCommand(approver.accountId, approver.id, 1L))
            assertThat(memberships.findById(approver.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT)
        } else {
            // 대표자 직급과 검토 권한을 실제 자기 축소로 내려 현재 승인 자격도 없어지게 한다.
            mutations.selfDemote(
                CompanyMembershipSelfDemotionCommand(
                    approver.accountId,
                    approver.id,
                    1L,
                    CompanyPermissionPresetRegistry.viewerPermissions.map { it.name },
                    f.targetPosition,
                ),
            )
            val changed = requireNotNull(memberships.findById(approver.id))
            assertThat(changed.positionId).isEqualTo(f.targetPosition)
            assertThat(changed.permissions.toSet()).isEqualTo(CompanyPermissionPresetRegistry.viewerPermissions)
        }
        assertThat(memberships.findById(remainingRepresentative.id)?.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
        assertThat(memberships.countActiveRepresentatives(f.target)).isEqualTo(1)
        assertThat(approvalRows()).isEqualTo(approval)
        val current = queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId))
        assertThat(current.revision).isEqualTo(approved.revision)
        assertThat(current.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.APPROVED)
        assertThat(current.actions.canFinalize).isTrue()
        val beforeOldActor = snapshot()
        assertError(CompanyMergeErrorCode.REVIEW_FORBIDDEN) {
            review.finalize(FinalizeCompanyMergeCommand(approver.accountId, f.target, f.caseId, current.revision))
        }
        assertThat(snapshot()).isEqualTo(beforeOldActor)
        val finalized = review.finalize(f.finalization(current.revision))
        assertThat(finalized.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(finalized.finalizedMemberCount).isEqualTo(1)
        assertThat(memberships.countActiveRepresentatives(f.target)).isEqualTo(2)
        assertThat(approvalRows()).isEqualTo(approval)
        val beforeReplay = snapshot()
        review.finalize(f.finalization(current.revision))
        assertThat(snapshot()).isEqualTo(beforeReplay)
    }

    @ParameterizedTest
    @ValueSource(strings = ["CONTENTS", "FINGERPRINT"])
    fun finalize_approvalCannotAuthorizeChangedContentsOrDifferentCandidateFingerprint(change: String) {
        val f = verifiedFixture()
        val approver = representative(f, "approver@example.com")
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val selected = review.decideMember(representativeDecision(f, f.sources.first().id, fixtures.revision(f)))
        val approved =
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(approver.accountId, f.target, f.caseId, selected.revision),
            )
        if (change == "CONTENTS") {
            // 같은 대표 후보를 유지하더라도 다른 구성원 변경을 저장하면 기존 승인 revision을 재사용할 수 없다.
            review.decideMember(
                DecideCompanyMergeMemberCommand(
                    f.reviewer.accountId,
                    f.target,
                    f.caseId,
                    f.sources.last().id,
                    approved.revision,
                    CompanyMergeMemberReviewDecision.APPROVE,
                    CompanyMergeMemberDraftCommand(false, null, "추가 승인 직급", CompanyPermissionPreset.VIEWER, emptyList()),
                ),
            )
        } else {
            // revision은 맞지만 다른 후보 집합의 과거 동의가 들어온 손상 경계를 독립적으로 검증한다.
            jdbc.update(
                "UPDATE company_merge_representative_approvals SET selection_fingerprint=? WHERE case_id=?",
                "0".repeat(64),
                f.caseId,
            )
        }
        val current = queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId))
        assertThat(current.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.REQUIRED)
        assertThat(current.actions.canFinalize).isFalse()
        val before = snapshot()
        assertError(CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED) {
            review.finalize(f.finalization(current.revision))
        }
        assertThat(snapshot()).isEqualTo(before)
    }

    private fun verifiedFixture(): AdminRetentionFixture {
        val f = fixtures.create(cross = true)
        // 공개 문서 증거는 보존 기한 후 정리된 정상 인증 상태로 준비한다. 인증 진입 절차는 이 테스트 범위 밖이다.
        jdbc.update(
            "UPDATE companies SET verification_status='VERIFIED', opening_date=DATE '2020-01-01', " +
                "verified_at=CURRENT_TIMESTAMP, verification_evidence_purged_at=CURRENT_TIMESTAMP WHERE id=?",
            f.target,
        )
        jdbc.update(
            "UPDATE business_identities SET verified_at=CURRENT_TIMESTAMP, verification_evidence_purged_at=CURRENT_TIMESTAMP, " +
                "updated_at=CURRENT_TIMESTAMP WHERE verified_company_id=?",
            f.target,
        )
        return f
    }

    private fun representativeDecision(
        f: AdminRetentionFixture,
        sourceId: Long,
        revision: Long,
    ) = DecideCompanyMergeMemberCommand(
        f.reviewer.accountId,
        f.target,
        f.caseId,
        sourceId,
        revision,
        CompanyMergeMemberReviewDecision.APPROVE,
        CompanyMergeMemberDraftCommand(true, null, null, CompanyPermissionPreset.ADMIN, emptyList()),
    )

    private fun representative(
        f: AdminRetentionFixture,
        email: String,
    ): CompanyMembershipRecord {
        val position =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM company_positions WHERE company_id=? AND type='REPRESENTATIVE'",
                    Long::class.java,
                    f.target,
                ),
            )
        val account =
            requireNotNull(
                jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email),
            )
        val now = OffsetDateTime.now()
        return memberships.insert(
            CompanyMembershipInsertCommand(
                account,
                f.target,
                position,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                now,
                now,
            ),
        )
    }

    private fun approvalRows(): List<String> =
        jdbc.queryForList("SELECT row_to_json(t)::text FROM company_merge_representative_approvals t ORDER BY 1", String::class.java)

    private fun snapshot() = fixtures.snapshot() + ("company_merge_representative_approvals" to approvalRows())

    private fun assertError(
        error: CompanyMergeErrorCode,
        action: () -> Unit,
    ) {
        assertThat(assertThrows<MateException> { action() }.errorCode).isEqualTo(error)
    }
}

package kr.co.mate.mate_api.domain.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.OffsetDateTime

class CompanyMergePoliciesTest {
    @Test
    fun `보호 기한은 전달한 현재 시각에서 정확히 7일 뒤다`() {
        val now = OffsetDateTime.parse("2026-08-25T10:00:00+09:00")

        assertThat(CompanyMergeProtectionDeadlinePolicy().calculate(now)).isEqualTo(now.plusDays(7))
    }

    @Test
    fun `양수가 아닌 보호 기간은 생성할 수 없다`() {
        org.assertj.core.api.Assertions
            .assertThatIllegalArgumentException()
            .isThrownBy { CompanyMergeProtectionDeadlinePolicy(Duration.ZERO) }
    }

    @Test
    fun `기존 구성원은 조회 합치기 이의제기만 가능하고 회사 변경은 할 수 없다`() {
        val policy = CompanyMergeAccessPolicy()

        assertThat(policy.allows(CompanyMergeAccessState.READ_ONLY_MEMBER, CompanyPermission.COMPANY_INFORMATION_VIEW)).isTrue()
        assertThat(policy.allows(CompanyMergeAccessState.READ_ONLY_MEMBER, CompanyPermission.COMPANY_MERGE_REQUEST)).isTrue()
        assertThat(policy.allows(CompanyMergeAccessState.READ_ONLY_MEMBER, CompanyPermission.COMPANY_APPEAL_SUBMIT)).isTrue()
        assertThat(policy.allows(CompanyMergeAccessState.READ_ONLY_MEMBER, CompanyPermission.COMPANY_INFORMATION_EDIT)).isFalse()
        assertThat(policy.allows(CompanyMergeAccessState.INITIATOR, CompanyPermission.COMPANY_INFORMATION_EDIT)).isTrue()
    }

    @Test
    fun `일반 구성원 기본안은 source 직급명과 VIEWER라 merge review 권한만으로 바로 승인한다`() {
        val policy = CompanyMergeMemberDecisionPolicy()
        val reviewer =
            kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet.of(
                CompanyPermissionPresetRegistry.viewerPermissions + CompanyPermission.COMPANY_MERGE_REVIEW,
            )
        val draft = policy.defaultDraft(CompanyPositionType.CUSTOM, "현장팀장")

        val plan = policy.planApproval(CompanyPositionType.CUSTOM, "현장팀장", draft, reviewer, "현장팀장")

        assertThat(plan.draft.representative).isFalse()
        assertThat(plan.draft.targetPositionName).isEqualTo("현장팀장")
        assertThat(plan.permissions).isEqualTo(CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER))
        assertThat(plan.requiredReviewerPermissions).isEmpty()
    }

    @Test
    fun `source 대표자는 대표자나 일반 직급을 명시하기 전에는 승인할 수 없다`() {
        val policy = CompanyMergeMemberDecisionPolicy()

        assertThatThrownBy {
            policy.planApproval(
                CompanyPositionType.REPRESENTATIVE,
                "대표자",
                policy.defaultDraft(CompanyPositionType.REPRESENTATIVE, "대표자"),
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                null,
            )
        }.isInstanceOf(InvalidCompanyMergeMemberDraftException::class.java)
    }

    @Test
    fun `effective ADMIN이 아니면 profile edit가 있어도 대표자를 지정할 수 없다`() {
        val policy = CompanyMergeMemberDecisionPolicy()
        val reviewer =
            kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet.of(
                CompanyPermissionPresetRegistry.viewerPermissions +
                    setOf(CompanyPermission.COMPANY_MERGE_REVIEW, CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT),
            )
        val representativeDraft =
            CompanyMergeMemberDraft(true, null, null, CompanyPermissionPreset.ADMIN, emptySet())

        assertThatThrownBy {
            policy.planApproval(CompanyPositionType.CUSTOM, "사원", representativeDraft, reviewer, null)
        }.isInstanceOf(CompanyMergeReviewerPermissionException::class.java)
    }

    @Test
    fun `reviewer가 보유하지 않은 leaf를 새 membership에 부여할 수 없다`() {
        val policy = CompanyMergeMemberDecisionPolicy()
        val reviewer =
            kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet.of(
                CompanyPermissionPresetRegistry.viewerPermissions +
                    setOf(CompanyPermission.COMPANY_MERGE_REVIEW, CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE),
            )
        val draft =
            CompanyMergeMemberDraft(
                false,
                null,
                "사원",
                CompanyPermissionPreset.VIEWER,
                setOf(CompanyPermission.COMPANY_MEMBER_INVITE),
            )

        assertThatThrownBy {
            policy.planApproval(CompanyPositionType.CUSTOM, "사원", draft, reviewer, "사원")
        }.isInstanceOf(CompanyMergeReviewerPermissionException::class.java)
    }

    @Test
    fun `기존 대표자가 0명이면 새 대표자를 지정하지 않아도 최종화할 수 있다`() {
        CompanyMergeFinalizePolicy().requireFinalizable(
            reviewOpened = true,
            memberDecisions = listOf(CompanyMergeMemberDecisionStatus.APPROVED),
            manualSettingsDecision = CompanyMergeManualSettingsDecision.SKIP,
            existingRepresentativeCount = 0,
            selectedRepresentativeMembershipIds = emptySet(),
            representativeApprovalValid = false,
        )
    }

    @Test
    fun `기존 대표자가 0명이면 여러 초기 대표자를 지정해도 별도 대표자 승인이 필요 없다`() {
        CompanyMergeFinalizePolicy().requireFinalizable(
            reviewOpened = true,
            memberDecisions =
                listOf(
                    CompanyMergeMemberDecisionStatus.APPROVED,
                    CompanyMergeMemberDecisionStatus.APPROVED,
                ),
            manualSettingsDecision = CompanyMergeManualSettingsDecision.SKIP,
            existingRepresentativeCount = 0,
            selectedRepresentativeMembershipIds = setOf(10L, 11L),
            representativeApprovalValid = false,
        )
    }

    @Test
    fun `기존 대표자가 있는데 새 대표자를 선택하면 기존 대표자 승인이 필요하다`() {
        assertThatThrownBy {
            CompanyMergeFinalizePolicy().requireFinalizable(
                reviewOpened = true,
                memberDecisions = listOf(CompanyMergeMemberDecisionStatus.APPROVED),
                manualSettingsDecision = CompanyMergeManualSettingsDecision.SKIP,
                existingRepresentativeCount = 1,
                selectedRepresentativeMembershipIds = setOf(10L),
                representativeApprovalValid = false,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `CROSS 검토 신청은 기한 직전까지만 열리고 정각에는 닫힌다`() {
        val dueAt = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val policy = CompanyMergeReviewAvailabilityPolicy()

        assertThat(
            policy.canRequest(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REVIEW_PENDING, false, dueAt, dueAt.minusNanos(1)),
        ).isTrue()
        assertThat(
            policy.canRequest(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REVIEW_PENDING, false, dueAt, dueAt),
        ).isFalse()
    }

    @Test
    fun `CROSS 다른 회사의 기존 대표자도 새 target 대표자 승인 후보에 포함된다`() {
        val selection =
            CompanyMergeRepresentativeSelection.requiringApproval(
                CompanyMergeCaseType.CROSS_COMPANY,
                listOf(
                    CompanyMergeRepresentativeDecision(10L, CompanyPositionType.REPRESENTATIVE, true, true),
                    CompanyMergeRepresentativeDecision(11L, CompanyPositionType.CUSTOM, true, true),
                    CompanyMergeRepresentativeDecision(12L, CompanyPositionType.REPRESENTATIVE, false, true),
                    CompanyMergeRepresentativeDecision(13L, CompanyPositionType.REPRESENTATIVE, true, false),
                ),
            )
        assertThat(selection.membershipIds).containsExactlyInAnyOrder(10L, 11L)
    }

    @Test
    fun `저장된 IN_PLACE 같은 회사 기존 대표자 유지 호환성과 일반 구성원 승격 동의를 보존한다`() {
        val selection =
            CompanyMergeRepresentativeSelection.requiringApproval(
                CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW,
                listOf(
                    CompanyMergeRepresentativeDecision(10L, CompanyPositionType.REPRESENTATIVE, true, true),
                    CompanyMergeRepresentativeDecision(11L, CompanyPositionType.CUSTOM, true, true),
                ),
            )

        assertThat(selection.membershipIds).containsExactly(11L)
        assertThatThrownBy {
            CompanyMergeFinalizePolicy().requireFinalizable(
                reviewOpened = true,
                memberDecisions = listOf(CompanyMergeMemberDecisionStatus.APPROVED),
                manualSettingsDecision = CompanyMergeManualSettingsDecision.NOT_APPLICABLE,
                existingRepresentativeCount = 1,
                selectedRepresentativeMembershipIds = selection.membershipIds,
                representativeApprovalValid = false,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        val maintainedOnly =
            CompanyMergeRepresentativeSelection.requiringApproval(
                CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW,
                listOf(CompanyMergeRepresentativeDecision(10L, CompanyPositionType.REPRESENTATIVE, true, true)),
            )
        CompanyMergeFinalizePolicy().requireFinalizable(
            reviewOpened = true,
            memberDecisions = listOf(CompanyMergeMemberDecisionStatus.APPROVED),
            manualSettingsDecision = CompanyMergeManualSettingsDecision.NOT_APPLICABLE,
            existingRepresentativeCount = 1,
            selectedRepresentativeMembershipIds = maintainedOnly.membershipIds,
            representativeApprovalValid = false,
        )
    }

    @Test
    fun `거절된 CROSS case만 3일 기한 전 이의제기와 문의를 접수할 수 있다`() {
        val policy = CompanyMergeContactPolicy()
        val now = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val dueAt = now.plusDays(3)

        assertThat(
            policy.canSubmitAppeal(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REJECTED, dueAt, dueAt.minusNanos(1)),
        ).isTrue()
        assertThat(policy.canSubmitAppeal(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REJECTED, dueAt, dueAt)).isFalse()
        assertThat(
            policy.canSubmitAppeal(CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW, CompanyMergeCaseStatus.REJECTED, dueAt, now),
        ).isFalse()
        assertThat(
            policy.canSubmitAppeal(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.APPEAL_SUBMITTED, dueAt, now),
        ).isFalse()
    }

    @Test
    fun `문의는 CROSS 보호 상태에서만 접수하고 기한이나 상태를 바꾸지 않는다`() {
        val policy = CompanyMergeContactPolicy()
        val now = OffsetDateTime.parse("2026-08-26T00:00:00Z")

        assertThat(
            policy.canSubmitInquiry(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                false,
                now.plusDays(1),
                null,
                now,
            ),
        ).isTrue()
        assertThat(
            policy.canSubmitInquiry(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                true,
                now.minusDays(1),
                null,
                now,
            ),
        ).isTrue()
        assertThat(
            policy.canSubmitInquiry(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REJECTED,
                true,
                now.minusDays(7),
                now.plusDays(1),
                now,
            ),
        ).isTrue()
        assertThat(
            policy.canSubmitInquiry(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.APPEAL_SUBMITTED,
                true,
                now.minusDays(7),
                now.minusDays(1),
                now,
            ),
        ).isTrue()
        assertThat(
            policy.canSubmitInquiry(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.CLEANUP_PENDING, true, now, now, now),
        ).isFalse()
        assertThat(
            policy.canSubmitInquiry(
                CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                true,
                null,
                null,
                now,
            ),
        ).isFalse()
    }

    @Test
    fun `미신청 7일과 무이의 거절 3일만 cleanup 대상이 된다`() {
        val policy = CompanyMergeCleanupEligibilityPolicy()
        val now = OffsetDateTime.parse("2026-08-26T00:00:00Z")

        assertThat(policy.isDue(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REVIEW_PENDING, false, now, null, now)).isTrue()
        assertThat(policy.isDue(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REVIEW_PENDING, true, now, null, now)).isFalse()
        assertThat(
            policy.isDue(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REJECTED, true, now.minusDays(7), now, now),
        ).isTrue()
        assertThat(
            policy.isDue(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.APPEAL_SUBMITTED, true, now.minusDays(7), now, now),
        ).isFalse()
        assertThat(
            policy.isDue(CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW, CompanyMergeCaseStatus.REVIEW_PENDING, false, null, null, now),
        ).isFalse()
    }

    @Test
    fun `cleanup 재시도 간격은 네 번째 실패부터 한 시간으로 고정된다`() {
        val policy = CompanyMergeCleanupRetryPolicy()
        val now = OffsetDateTime.parse("2026-08-26T00:00:00Z")

        assertThat(policy.nextAttemptAt(1, now)).isEqualTo(now.plusMinutes(1))
        assertThat(policy.nextAttemptAt(3, now)).isEqualTo(now.plusMinutes(15))
        assertThat(policy.nextAttemptAt(9, now)).isEqualTo(now.plusHours(1))
    }
}

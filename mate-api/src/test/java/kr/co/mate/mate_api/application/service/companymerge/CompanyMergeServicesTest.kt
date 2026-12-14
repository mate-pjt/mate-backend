package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ApproveCompanyMergeRepresentativesCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberSelector
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeRepresentativeApprovalState
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeManualSettingsCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMembersCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FinalizeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.RejectCompanyMergeCommand
import kr.co.mate.mate_api.application.port.out.companymerge.ApproveCompanyMergeRepresentativesPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeManualSettingsReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionAction
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberSelection
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeReviewerFactsReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeManualSettingsPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeMembersPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RejectCompanyMergePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDraft
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyMergeServicesTest {
    private val commands = mock(CompanyMergeCommandPersistencePort::class.java)
    private val queries = mock(CompanyMergeQueryPort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    private val review = CompanyMergeReviewService(commands, queries, clock)

    @Test
    fun `잘못된 draft persistence 결과는 400 공개 오류로 변환한다`() {
        `when`(commands.decideMembers(anyMemberDecision())).thenReturn(CompanyMergePersistenceOutcome.InvalidDecision)

        assertError(CompanyMergeErrorCode.INVALID_REVIEW_DECISION) {
            review.decideMember(
                DecideCompanyMergeMemberCommand(
                    1L,
                    2L,
                    3L,
                    4L,
                    1L,
                    CompanyMergeMemberReviewDecision.APPROVE,
                    CompanyMergeMemberDraftCommand(true, 9L, null, CompanyPermissionPreset.ADMIN, emptyList()),
                ),
            )
        }
    }

    @Test
    fun `review 권한 부족과 stale revision을 각각 403과 409 공개 오류로 변환한다`() {
        `when`(commands.reject(anyRejection())).thenReturn(CompanyMergePersistenceOutcome.Forbidden)
        assertError(CompanyMergeErrorCode.REVIEW_FORBIDDEN) {
            review.reject(RejectCompanyMergeCommand(1L, 2L, 3L, 1L, "거절 사유"))
        }

        `when`(commands.reject(anyRejection())).thenReturn(CompanyMergePersistenceOutcome.RevisionConflict)
        assertError(CompanyMergeErrorCode.REVISION_CONFLICT) {
            review.reject(RejectCompanyMergeCommand(1L, 2L, 3L, 1L, "거절 사유"))
        }
    }

    @Test
    fun `source view는 본인 한 명만 reviewer view는 전체 구성원과 수동 설정을 응답한다`() {
        val memberOne = member(11L, 101L).copy(decision = CompanyMergeMemberDecisionStatus.APPROVED)
        val memberTwo = member(12L, 102L).copy(decision = CompanyMergeMemberDecisionStatus.REJECTED, googleVerifiedEmail = null)
        `when`(queries.findCase(101L, 20L, 30L)).thenReturn(CompanyMergeCaseView.Source(CASE, memberOne))
        `when`(queries.findCase(1L, 10L, 30L)).thenReturn(
            CompanyMergeCaseView.Reviewer(
                CASE,
                listOf(memberOne, memberTwo),
                CompanyMergeManualSettingsReadModel(1, 2, 3, true),
                reviewerFacts(),
            ),
        )
        val query = CompanyMergeQueryService(queries, clock)

        val source = query.get(GetCompanyMergeCaseQuery(101L, 20L, 30L))
        val reviewer = query.get(GetCompanyMergeCaseQuery(1L, 10L, 30L))

        assertThat(source.members.map { it.sourceAccountId }).containsExactly(101L)
        assertThat(source.members.single().email).isNull()
        assertThat(source.members.single().googleVerifiedEmail).isNull()
        assertThat(source.manualSettings).isNull()
        assertThat(reviewer.members.map { it.sourceAccountId }).containsExactly(101L, 102L)
        assertThat(reviewer.members.map { it.email }).containsExactly("member-101@example.com", "member-102@example.com")
        assertThat(reviewer.members.map { it.googleVerifiedEmail }).containsExactly("google-101@example.com", null)
        assertThat(reviewer.manualSettings?.manualCapabilityCount).isEqualTo(2)
    }

    @Test
    @DisplayName("개시 전이거나 통합 검토가 종료되면 검토자에게도 이메일을 제공하지 않는다")
    fun get_outsideActiveReview_hidesMemberEmails() {
        val query = CompanyMergeQueryService(queries, clock)
        val closed = CompanyMergeCaseStatus.entries - CompanyMergeCaseStatus.REVIEW_PENDING
        for (case in closed.map { CASE.copy(status = it) } + CASE.copy(reviewRequested = false)) {
            val view = CompanyMergeCaseView.Reviewer(case, listOf(member(11L, 101L)), null, reviewerFacts())
            `when`(queries.findCase(1L, 10L, 30L)).thenReturn(view)

            val result = query.get(GetCompanyMergeCaseQuery(1L, 10L, 30L)).members.single()
            assertThat(result.email).isNull()
            assertThat(result.googleVerifiedEmail).isNull()
        }
    }

    @Test
    fun `source 행동은 본인 요청과 이의제기 권한까지 확인한다`() {
        val withoutLeaves = member(11L, 101L)
        val withLeaves =
            withoutLeaves.copy(
                sourcePermissions =
                    withoutLeaves.sourcePermissions +
                        setOf(CompanyPermission.COMPANY_MERGE_REQUEST, CompanyPermission.COMPANY_APPEAL_SUBMIT),
            )
        val pending = CASE.copy(reviewRequested = false, decisionDueAt = NOW.plusDays(1))
        val rejected = CASE.copy(status = CompanyMergeCaseStatus.REJECTED, rejectedAt = NOW.minusDays(1), appealDueAt = NOW.plusDays(2))
        val query = CompanyMergeQueryService(queries, clock)

        `when`(queries.findCase(101L, 20L, 30L)).thenReturn(CompanyMergeCaseView.Source(pending, withoutLeaves))
        assertThat(query.get(GetCompanyMergeCaseQuery(101L, 20L, 30L)).actions.canRequest).isFalse()

        `when`(queries.findCase(101L, 20L, 30L)).thenReturn(CompanyMergeCaseView.Source(pending, withLeaves))
        assertThat(query.get(GetCompanyMergeCaseQuery(101L, 20L, 30L)).actions.canRequest).isTrue()

        `when`(queries.findCase(101L, 20L, 30L)).thenReturn(CompanyMergeCaseView.Source(rejected, withoutLeaves))
        assertThat(query.get(GetCompanyMergeCaseQuery(101L, 20L, 30L)).actions.canAppeal).isFalse()

        `when`(queries.findCase(101L, 20L, 30L)).thenReturn(CompanyMergeCaseView.Source(rejected, withLeaves))
        assertThat(query.get(GetCompanyMergeCaseQuery(101L, 20L, 30L)).actions.canAppeal).isTrue()
    }

    @Test
    fun `검토자 전체 거절 사유는 원본 회사 조회에만 보이고 다른 거절 종류와 사유 없는 예전 건은 null이다`() {
        val rejected =
            CASE.copy(
                status = CompanyMergeCaseStatus.REJECTED,
                rejectedAt = NOW.minusDays(1),
                rejectionOrigin = CompanyMergeRejectionOrigin.TARGET_REVIEW_REJECTED,
                rejectionReason = "제출 자료가 부족합니다",
            )
        val ownMember = member(11L, 101L)

        assertThat(CompanyMergeCaseView.Source(rejected, ownMember).toResult(NOW).rejectionReason)
            .isEqualTo("제출 자료가 부족합니다")
        assertThat(
            CompanyMergeCaseView
                .Source(
                    rejected.copy(rejectionOrigin = CompanyMergeRejectionOrigin.SOURCE_PROPOSAL_DECLINED),
                    ownMember,
                ).toResult(NOW)
                .rejectionReason,
        ).isNull()
        assertThat(CompanyMergeCaseView.Source(rejected.copy(rejectionReason = null), ownMember).toResult(NOW).rejectionReason)
            .isNull()
        assertThat(
            CompanyMergeCaseView
                .Reviewer(rejected, listOf(ownMember), null, reviewerFacts())
                .toResult(NOW)
                .rejectionReason,
        ).isNull()
    }

    @Test
    fun `reviewer 행동은 leaf와 실제 최종화 조건을 구분한다`() {
        val approved = member(11L, 101L).copy(decision = CompanyMergeMemberDecisionStatus.APPROVED)
        val reviewerView =
            CompanyMergeCaseView.Reviewer(
                CASE,
                listOf(approved),
                CompanyMergeManualSettingsReadModel(1, 2, 3, true),
                reviewerFacts(),
            )
        val inPlaceView =
            reviewerView.copy(case = CASE.copy(type = CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW))
        val query = CompanyMergeQueryService(queries, clock)

        `when`(queries.findCase(1L, 10L, 30L)).thenReturn(reviewerView)
        val crossActions = query.get(GetCompanyMergeCaseQuery(1L, 10L, 30L)).actions
        assertThat(crossActions.canReview).isTrue()
        assertThat(crossActions.canEditPosition).isTrue()
        assertThat(crossActions.canManagePermissions).isTrue()
        assertThat(crossActions.canAssignRepresentative).isTrue()
        assertThat(crossActions.canDecideManualSettings).isTrue()
        assertThat(crossActions.canFinalize).isTrue()
        assertThat(crossActions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.NOT_REQUIRED)

        `when`(queries.findCase(1L, 10L, 30L)).thenReturn(inPlaceView)
        assertThat(query.get(GetCompanyMergeCaseQuery(1L, 10L, 30L)).actions.canDecideManualSettings).isFalse()
    }

    @Test
    fun `최종화 가능 여부는 승인 예정 실제 leaf와 확정 관리자만 계산한다`() {
        val query = CompanyMergeQueryService(queries, clock)
        val base =
            member(11L, 101L).copy(
                decision = CompanyMergeMemberDecisionStatus.APPROVED,
                sourcePermissions = CompanyPermissionPresetRegistry.adminPermissions,
            )

        fun available(
            member: CompanyMergeMemberDecisionReadModel,
            count: Int = 0,
            status: CompanyMergeCaseStatus = CompanyMergeCaseStatus.REVIEW_PENDING,
        ): Boolean? {
            `when`(queries.findCase(1L, 10L, 30L)).thenReturn(
                CompanyMergeCaseView.Reviewer(
                    CASE.copy(status = status),
                    listOf(member),
                    CompanyMergeManualSettingsReadModel(0, 0, 0, false),
                    reviewerFacts().copy(confirmedActiveAdminCount = count),
                ),
            )
            return query.get(GetCompanyMergeCaseQuery(1L, 10L, 30L)).actions.canFinalize
        }
        assertThat(available(base)).isFalse()
        assertThat(available(base.copy(permissionPreset = CompanyPermissionPreset.AGENT))).isFalse()
        assertThat(available(base.copy(permissionPreset = CompanyPermissionPreset.ADMIN))).isTrue()
        assertThat(
            available(
                base.copy(
                    extraPermissions =
                        CompanyPermissionPresetRegistry.adminPermissions - CompanyPermissionPresetRegistry.viewerPermissions,
                ),
            ),
        ).isTrue()
        assertThat(
            available(base.copy(decision = CompanyMergeMemberDecisionStatus.REJECTED, permissionPreset = CompanyPermissionPreset.ADMIN)),
        ).isFalse()
        assertThat(available(base, count = 1)).isTrue()
        assertThat(
            available(base.copy(permissionPreset = CompanyPermissionPreset.ADMIN), status = CompanyMergeCaseStatus.FINALIZED),
        ).isFalse()
    }

    @Test
    fun `CROSS 신청 전에는 reviewer의 검토 거절 최종화 행동을 열지 않는다`() {
        val preRequest =
            CompanyMergeCaseView.Reviewer(
                CASE.copy(reviewRequested = false, requestMessage = null),
                listOf(member(11L, 101L)),
                CompanyMergeManualSettingsReadModel(1, 2, 3, true),
                reviewerFacts(),
            )
        `when`(queries.findCase(1L, 10L, 30L)).thenReturn(preRequest)

        val actions = CompanyMergeQueryService(queries, clock).get(GetCompanyMergeCaseQuery(1L, 10L, 30L)).actions

        assertThat(actions.canReview).isFalse()
        assertThat(actions.canEditPosition).isFalse()
        assertThat(actions.canManagePermissions).isFalse()
        assertThat(actions.canAssignRepresentative).isFalse()
        assertThat(actions.canDecideManualSettings).isFalse()
        assertThat(actions.canApproveRepresentatives).isFalse()
        assertThat(actions.canReject).isFalse()
        assertThat(actions.canFinalize).isFalse()
    }

    @Test
    fun `IN_PLACE non-initiator 기존 대표자는 대표자 승인만 할 수 있다`() {
        val representativeOnly =
            CompanyMergeCaseView.Reviewer(
                CASE.copy(type = CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW),
                listOf(member(11L, 101L).copy(decision = CompanyMergeMemberDecisionStatus.APPROVED, targetRepresentative = true)),
                CompanyMergeManualSettingsReadModel(0, 0, 0, true),
                reviewerFacts().copy(
                    actorCaseReviewer = false,
                    selectedRepresentativeMembershipIds = setOf(11L),
                ),
            )
        `when`(queries.findCase(1L, 10L, 30L)).thenReturn(representativeOnly)

        val result = CompanyMergeQueryService(queries, clock).get(GetCompanyMergeCaseQuery(1L, 10L, 30L))
        val actions = result.actions

        assertThat(result.members.single().email).isNull()
        assertThat(result.members.single().googleVerifiedEmail).isNull()
        assertThat(actions.canApproveRepresentatives).isTrue()
        assertThat(actions.canReview).isFalse()
        assertThat(actions.canAssignRepresentative).isFalse()
        assertThat(actions.canFinalize).isFalse()
    }

    @Test
    fun `현재 case 조회는 actor 회사 범위를 그대로 사용하고 빈 결과와 잘못된 식별자를 구분한다`() {
        val query = CompanyMergeQueryService(queries, clock)
        val view =
            CompanyMergeCaseView.Reviewer(
                CASE,
                listOf(member(11L, 101L)),
                CompanyMergeManualSettingsReadModel(0, 0, 0, false),
                reviewerFacts(),
            )
        `when`(queries.findCurrentCase(1L, 10L)).thenReturn(view, null)

        assertThat(query.find(FindCurrentCompanyMergeCaseQuery(1L, 10L))?.caseId).isEqualTo(CASE.caseId)
        assertThat(query.find(FindCurrentCompanyMergeCaseQuery(1L, 10L))).isNull()
        assertGlobalInvalid { query.find(FindCurrentCompanyMergeCaseQuery(0L, 10L)) }
    }

    @Test
    fun `review service는 선택 범위 초안 설정 대표자 승인 거절 최종화를 각 persistence command로 전달한다`() {
        val reviewerView =
            CompanyMergeCaseView.Reviewer(
                CASE.copy(revision = 2L),
                listOf(member(11L, 101L)),
                CompanyMergeManualSettingsReadModel(0, 0, 0, false),
                reviewerFacts(),
            )
        `when`(queries.findCase(1L, 10L, 30L)).thenReturn(reviewerView)
        val draftCommand =
            CompanyMergeMemberDraftCommand(
                false,
                null,
                " 현장팀장 ",
                CompanyPermissionPreset.AGENT,
                listOf(CompanyPermission.COMPANY_MEMBER_LIST_VIEW.name),
            )
        val draft =
            CompanyMergeMemberDraft(
                false,
                null,
                "현장팀장",
                CompanyPermissionPreset.AGENT,
                setOf(CompanyPermission.COMPANY_MEMBER_LIST_VIEW),
            )
        val memberWrite =
            DecideCompanyMergeMembersPersistenceCommand(
                1L,
                10L,
                30L,
                1L,
                CompanyMergeMemberSelection.Memberships(setOf(11L)),
                CompanyMergeMemberDecisionAction.APPROVE,
                draft,
                NOW,
            )
        val positionWrite =
            DecideCompanyMergeMembersPersistenceCommand(
                1L,
                10L,
                30L,
                1L,
                CompanyMergeMemberSelection.SourcePosition(5L),
                CompanyMergeMemberDecisionAction.REJECT,
                null,
                NOW,
            )
        val manualWrite =
            DecideCompanyMergeManualSettingsPersistenceCommand(
                1L,
                10L,
                30L,
                1L,
                CompanyMergeManualSettingsDecision.TRANSFER,
                NOW,
            )
        val approvalWrite = ApproveCompanyMergeRepresentativesPersistenceCommand(1L, 10L, 30L, 1L, NOW)
        val rejectionWrite = RejectCompanyMergePersistenceCommand(1L, 10L, 30L, 1L, "정보 불일치", NOW, NOW.plusDays(3))
        val finalizeWrite = FinalizeCompanyMergePersistenceCommand(1L, 10L, 30L, 1L, NOW)
        listOf(memberWrite, positionWrite).forEach { write ->
            `when`(commands.decideMembers(write)).thenReturn(CompanyMergePersistenceOutcome.Success(30L, 2L))
        }
        `when`(commands.decideManualSettings(manualWrite)).thenReturn(CompanyMergePersistenceOutcome.Success(30L, 2L))
        `when`(commands.approveRepresentatives(approvalWrite)).thenReturn(CompanyMergePersistenceOutcome.Success(30L, 2L))
        `when`(commands.reject(rejectionWrite)).thenReturn(CompanyMergePersistenceOutcome.Success(30L, 2L))
        `when`(commands.finalize(finalizeWrite)).thenReturn(CompanyMergePersistenceOutcome.Success(30L, 2L))

        assertThat(
            review
                .decideMembers(
                    DecideCompanyMergeMembersCommand(
                        1L,
                        10L,
                        30L,
                        1L,
                        CompanyMergeMemberSelector.Memberships(setOf(11L)),
                        CompanyMergeMemberReviewDecision.APPROVE,
                        draftCommand,
                    ),
                ).caseId,
        ).isEqualTo(30L)
        assertThat(
            review
                .decideMembers(
                    DecideCompanyMergeMembersCommand(
                        1L,
                        10L,
                        30L,
                        1L,
                        CompanyMergeMemberSelector.SourcePosition(5L),
                        CompanyMergeMemberReviewDecision.REJECT,
                        null,
                    ),
                ).caseId,
        ).isEqualTo(30L)
        assertThat(
            review
                .decideManualSettings(
                    DecideCompanyMergeManualSettingsCommand(1L, 10L, 30L, 1L, CompanyMergeManualSettingsDecision.TRANSFER),
                ).caseId,
        ).isEqualTo(30L)
        assertThat(review.approveRepresentatives(ApproveCompanyMergeRepresentativesCommand(1L, 10L, 30L, 1L)).caseId)
            .isEqualTo(30L)
        assertThat(review.reject(RejectCompanyMergeCommand(1L, 10L, 30L, 1L, " 정보 불일치 ")).caseId).isEqualTo(30L)
        assertThat(review.finalize(FinalizeCompanyMergeCommand(1L, 10L, 30L, 1L)).caseId).isEqualTo(30L)
        verify(commands).decideMembers(memberWrite)
        verify(commands).decideMembers(positionWrite)
        verify(commands).decideManualSettings(manualWrite)
        verify(commands).approveRepresentatives(approvalWrite)
        verify(commands).reject(rejectionWrite)
        verify(commands).finalize(finalizeWrite)
    }

    @Test
    fun `review 입력은 빈 선택 잘못된 설정 중복 권한과 거절 draft를 persistence 전에 차단한다`() {
        assertGlobalInvalid {
            review.decideMembers(
                DecideCompanyMergeMembersCommand(
                    1L,
                    10L,
                    30L,
                    1L,
                    CompanyMergeMemberSelector.Memberships(emptySet()),
                    CompanyMergeMemberReviewDecision.APPROVE,
                    null,
                ),
            )
        }
        assertGlobalInvalid {
            review.decideManualSettings(
                DecideCompanyMergeManualSettingsCommand(1L, 10L, 30L, 1L, CompanyMergeManualSettingsDecision.PENDING),
            )
        }
        assertGlobalInvalid {
            review.decideMember(
                DecideCompanyMergeMemberCommand(
                    1L,
                    10L,
                    30L,
                    11L,
                    1L,
                    CompanyMergeMemberReviewDecision.REJECT,
                    CompanyMergeMemberDraftCommand(false, null, "사원", CompanyPermissionPreset.VIEWER, emptyList()),
                ),
            )
        }
        assertGlobalInvalid {
            review.decideMember(
                DecideCompanyMergeMemberCommand(
                    1L,
                    10L,
                    30L,
                    11L,
                    1L,
                    CompanyMergeMemberReviewDecision.APPROVE,
                    CompanyMergeMemberDraftCommand(
                        false,
                        null,
                        "사원",
                        CompanyPermissionPreset.VIEWER,
                        listOf(CompanyPermission.COMPANY_MEMBER_LIST_VIEW.name, CompanyPermission.COMPANY_MEMBER_LIST_VIEW.name),
                    ),
                ),
            )
        }
    }

    private fun reviewerFacts() =
        CompanyMergeReviewerFactsReadModel(
            actorRepresentative = true,
            actorCaseReviewer = true,
            actorPermissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN).toSet(),
            existingRepresentativeCount = 1,
            confirmedActiveAdminCount = 1,
            selectedRepresentativeMembershipIds = emptySet(),
            representativeApprovalValid = false,
        )

    private fun member(
        membershipId: Long,
        accountId: Long,
    ) = CompanyMergeMemberDecisionReadModel(
        membershipId,
        accountId,
        "구성원 $accountId",
        5L,
        CompanyPositionType.CUSTOM,
        "사원",
        CompanyPermissionPresetRegistry.viewerPermissions,
        CompanyMergeMemberDecisionStatus.PENDING,
        false,
        null,
        "사원",
        CompanyPermissionPreset.VIEWER,
        emptySet(),
        email = "member-$accountId@example.com",
        googleVerifiedEmail = "google-$accountId@example.com",
    )

    private fun assertError(
        expected: CompanyMergeErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(expected)
            }
    }

    private fun assertGlobalInvalid(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private fun anyMemberDecision(): DecideCompanyMergeMembersPersistenceCommand =
        org.mockito.ArgumentMatchers.any(DecideCompanyMergeMembersPersistenceCommand::class.java)
            ?: DecideCompanyMergeMembersPersistenceCommand(
                1L,
                2L,
                3L,
                1L,
                CompanyMergeMemberSelection.Memberships(setOf(4L)),
                CompanyMergeMemberDecisionAction.APPROVE,
                null,
                NOW,
            )

    private fun anyRejection(): RejectCompanyMergePersistenceCommand =
        org.mockito.ArgumentMatchers.any(RejectCompanyMergePersistenceCommand::class.java)
            ?: RejectCompanyMergePersistenceCommand(1L, 2L, 3L, 1L, "거절 사유", NOW, NOW.plusDays(3))

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CASE =
            CompanyMergeCaseReadModel(
                caseId = 30L,
                type = CompanyMergeCaseType.CROSS_COMPANY,
                status = CompanyMergeCaseStatus.REVIEW_PENDING,
                verifiedCompanyId = 10L,
                verifiedCompanyName = "인증 회사",
                sourceCompanyId = 20L,
                sourceCompanyName = "검토 회사",
                revision = 1L,
                reviewRequested = true,
                requestMessage = "검토 요청",
                manualSettingsDecision = CompanyMergeManualSettingsDecision.SKIP,
                decisionDueAt = NOW.plusDays(1),
                rejectedAt = null,
                appealDueAt = null,
                appealSubmittedAt = null,
                finalizedAt = null,
                finalizedMemberCount = null,
                cleanupStartedAt = null,
                cleanupCompletedAt = null,
            )
    }
}

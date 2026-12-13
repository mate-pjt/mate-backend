package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyCapabilityManualHistoryWriter
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.ApproveCompanyMergeRepresentativesPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionAction
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberSelection
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeManualSettingsPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeMembersPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RejectCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RequestCompanyMergePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDraft
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeFinalizePersistenceTest {
    @Autowired private lateinit var commands: CompanyMergeCommandPersistencePort

    @Autowired private lateinit var access: CompanyMergeAccessQueryPort

    @Autowired private lateinit var queries: CompanyMergeQueryPort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var capabilityHistory: CompanyCapabilityManualHistoryWriter

    @MockitoBean
    private lateinit var manualSettingsTransfer: CompanyMergeManualSettingsTransferWriter

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @ParameterizedTest
    @ValueSource(strings = ["NO_SOURCE_VALUE", "TARGET_ALREADY_SET", "ACTUAL_COPY"])
    fun transferTargetTimeOnlyAppliesWhenPreferenceIsCopied(boundary: String) {
        val f = insertCase(listOf("APPROVED_VIEWER"), "TRANSFER")
        val later = NOW.plusHours(2)
        val sourcePreference = "ANY".takeUnless { boundary == "NO_SOURCE_VALUE" }
        val targetPreference = "BELOW_100_MILLION".takeIf { boundary == "TARGET_ALREADY_SET" }
        jdbc.update(
            "UPDATE companies SET created_at=?,updated_at=?,preferred_bid_notice_amount_range=? WHERE id=?",
            NOW,
            NOW,
            sourcePreference,
            f.sourceCompanyId,
        )
        jdbc.update(
            "UPDATE companies SET created_at=?,updated_at=?,preferred_bid_notice_amount_range=? WHERE id=?",
            NOW,
            later,
            targetPreference,
            f.targetCompanyId,
        )
        val targetBefore = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", f.targetCompanyId)
        // 실제 command adapter의 transaction-aware DSL로 원래 writer를 실행하며 이 세 경계에서만 mock을 위임한다.
        val actualTransfer = CompanyMergeManualSettingsTransferWriter(dsl, capabilityHistory)
        var transferAt: OffsetDateTime? = null
        doAnswer { invocation ->
            val now = invocation.getArgument<OffsetDateTime>(3)
            transferAt = now
            actualTransfer.transfer(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), now)
            null
        }.`when`(manualSettingsTransfer).transfer(
            eq(f.sourceCompanyId),
            eq(f.targetCompanyId),
            eq(f.reviewerAccountId),
            any(OffsetDateTime::class.java) ?: NOW,
        )
        assertThat(commands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1L, NOW)))
            .isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        val expectedAt = if (boundary == "ACTUAL_COPY") later else NOW
        assertThat(transferAt).isEqualTo(expectedAt)
        assertThat(timestamp("SELECT finalized_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(expectedAt)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", f.sourceCompanyId)).isEqualTo(expectedAt)
        if (boundary == "ACTUAL_COPY") {
            assertThat(
                jdbc.queryForObject(
                    "SELECT preferred_bid_notice_amount_range FROM companies WHERE id=?",
                    String::class.java,
                    f.targetCompanyId,
                ),
            ).isEqualTo(sourcePreference)
            assertThat(timestamp("SELECT updated_at FROM companies WHERE id=?", f.targetCompanyId)).isEqualTo(later)
        } else {
            assertThat(jdbc.queryForMap("SELECT * FROM companies WHERE id=?", f.targetCompanyId)).isEqualTo(targetBefore)
        }
    }

    @ParameterizedTest
    @ValueSource(longs = [-1000, 0])
    fun independentReviewRequest_storedTimeAtDeadline_preservesExclusiveBoundary(nanos: Long) {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val actor = f.sourceAccounts.first().first
        grant(activeMembershipId(actor, f.sourceCompanyId), CompanyPermission.COMPANY_MERGE_REQUEST)
        clearReviewRequest(f.caseId)
        val due = timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", f.caseId)
        val stored = due.plusNanos(nanos)
        jdbc.update("UPDATE company_merge_cases SET updated_at=? WHERE id=?", stored, f.caseId)
        val before = independentMergeSnapshot()
        val result = commands.request(RequestCompanyMergePersistenceCommand(actor, f.sourceCompanyId, f.caseId, 1L, null, NOW))
        if (nanos == 0L) {
            assertThat(result).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
            assertThat(independentMergeSnapshot()).isEqualTo(before)
        } else {
            assertThat(result).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
            assertThat(timestamp("SELECT review_requested_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(stored)
            assertThat(timestamp("SELECT updated_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(stored)
        }
        assertThat(timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(due)
    }

    @Test
    fun independentReviewDecision_laterSelectedDecision_survivesClockRollbackAndInvalidRequests() {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val member = activeMembershipId(f.sourceAccounts.first().first, f.sourceCompanyId)
        val later = NOW.plusHours(2)
        jdbc.update("UPDATE company_merge_member_decisions SET decided_at=?,updated_at=? WHERE case_id=?", later, later, f.caseId)
        val command =
            DecideCompanyMergeMembersPersistenceCommand(
                f.reviewerAccountId,
                f.targetCompanyId,
                f.caseId,
                1L,
                CompanyMergeMemberSelection.Memberships(setOf(member)),
                CompanyMergeMemberDecisionAction.REJECT,
                null,
                NOW.minusDays(1),
            )
        val before = independentMergeSnapshot()
        assertThat(commands.decideMembers(command.copy(expectedRevision = 999L))).isEqualTo(CompanyMergePersistenceOutcome.RevisionConflict)
        assertThat(independentMergeSnapshot()).isEqualTo(before)
        assertThat(commands.decideMembers(command.copy(actorAccountId = f.sourceAccounts.first().first)))
            .isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(independentMergeSnapshot()).isEqualTo(before)
        assertThat(commands.decideMembers(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        assertThat(timestamp("SELECT updated_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later)
        assertThat(timestamp("SELECT decided_at FROM company_merge_member_decisions WHERE case_id=?", f.caseId)).isEqualTo(later)
        assertThat(timestamp("SELECT updated_at FROM company_merge_member_decisions WHERE case_id=?", f.caseId)).isEqualTo(later)
        assertThat(
            commands.decideManualSettings(
                DecideCompanyMergeManualSettingsPersistenceCommand(
                    f.reviewerAccountId,
                    f.targetCompanyId,
                    f.caseId,
                    2L,
                    CompanyMergeManualSettingsDecision.TRANSFER,
                    NOW.minusDays(2),
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 3L))
        assertThat(timestamp("SELECT updated_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later)
    }

    @Test
    fun independentReviewReject_laggingClock_startsThreeDaysAtStoredRejectionAndReplayDoesNotWrite() {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val later = NOW.plusHours(4)
        jdbc.update("UPDATE company_merge_cases SET updated_at=? WHERE id=?", later, f.caseId)
        val command =
            RejectCompanyMergePersistenceCommand(
                f.reviewerAccountId,
                f.targetCompanyId,
                f.caseId,
                1L,
                "정보 불일치",
                NOW.minusDays(1),
                NOW.plusDays(2),
            )
        val before = independentMergeSnapshot()
        assertThat(commands.reject(command.copy(expectedRevision = 999L))).isEqualTo(CompanyMergePersistenceOutcome.RevisionConflict)
        assertThat(independentMergeSnapshot()).isEqualTo(before)
        assertThat(commands.reject(command.copy(actorAccountId = f.sourceAccounts.first().first)))
            .isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(independentMergeSnapshot()).isEqualTo(before)
        assertThat(commands.reject(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        assertThat(timestamp("SELECT rejected_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later)
        assertThat(timestamp("SELECT appeal_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(later.plusDays(3))
        assertThat(timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(NOW.plusDays(7))
        val rejected = independentMergeSnapshot()
        assertThat(commands.reject(command.copy(now = later.plusDays(10)))).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        assertThat(independentMergeSnapshot()).isEqualTo(rejected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["membership", "identity", "invitation"])
    fun independentFinalize_changedOwnedRowLater_sharesOneTimeAcrossTransfer(kind: String) {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val late = timestamp("SELECT max(updated_at) FROM companies").plusDays(1)
        val sourceMember = activeMembershipId(f.sourceAccounts.first().first, f.sourceCompanyId)
        insertPendingInvitation(f.targetCompanyId, f.reviewerAccountId, f.sourceAccounts.first().second, null, f.targetCustomPositionId)
        when (kind) {
            "membership" -> jdbc.update("UPDATE company_memberships SET updated_at=? WHERE id=?", late, sourceMember)
            "identity" -> jdbc.update("UPDATE business_identities SET updated_at=? WHERE business_number='4300000001'", late)
            "invitation" -> jdbc.update("UPDATE company_membership_invitations SET updated_at=?", late)
        }
        assertThat(commands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1L, NOW)))
            .isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        assertThat(timestamp("SELECT finalized_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(late)
        assertThat(timestamp("SELECT updated_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(late)
        assertThat(timestamp("SELECT ended_at FROM company_memberships WHERE id=?", sourceMember)).isEqualTo(late)
        val targetMember = activeMembershipId(f.sourceAccounts.first().first, f.targetCompanyId)
        assertThat(timestamp("SELECT joined_at FROM company_memberships WHERE id=?", targetMember)).isEqualTo(late)
        assertThat(timestamp("SELECT created_at FROM company_memberships WHERE id=?", targetMember)).isEqualTo(late)
        assertThat(timestamp("SELECT deleted_at FROM companies WHERE id=?", f.sourceCompanyId)).isEqualTo(late)
        assertThat(timestamp("SELECT updated_at FROM business_identities WHERE business_number='4300000001'")).isEqualTo(late)
        assertThat(timestamp("SELECT canceled_at FROM company_membership_invitations")).isEqualTo(late)
    }

    @Test
    fun independentFinalize_unchangedTargetAndUnusedApproval_doNotAdvanceTransferTime() {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val expected = timestamp("SELECT updated_at FROM companies WHERE id=?", f.sourceCompanyId)
        val future = expected.plusDays(20)
        val reviewerMember = activeMembershipId(f.reviewerAccountId, f.targetCompanyId)
        jdbc.update("UPDATE companies SET updated_at=? WHERE id=?", future, f.targetCompanyId)
        jdbc.update("UPDATE company_memberships SET updated_at=? WHERE id=?", future, reviewerMember)
        insertPendingInvitation(f.targetCompanyId, f.reviewerAccountId, "unrelated@example.com", null, f.targetCustomPositionId)
        jdbc.update("UPDATE company_membership_invitations SET updated_at=?", future)
        jdbc.update(
            "INSERT INTO company_merge_representative_approvals(case_id,verified_company_id,approver_account_id,approver_membership_id," +
                "approved_case_revision,selection_fingerprint,created_at) VALUES (?,?,?,?,1,?,?)",
            f.caseId,
            f.targetCompanyId,
            f.reviewerAccountId,
            reviewerMember,
            "0".repeat(64),
            future,
        )
        val target = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", f.targetCompanyId)
        val member = jdbc.queryForMap("SELECT * FROM company_memberships WHERE id=?", reviewerMember)
        val invitation = jdbc.queryForList("SELECT * FROM company_membership_invitations")
        assertThat(commands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1L, NOW)))
            .isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        assertThat(timestamp("SELECT finalized_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(expected)
        assertThat(jdbc.queryForMap("SELECT * FROM companies WHERE id=?", f.targetCompanyId)).isEqualTo(target)
        assertThat(jdbc.queryForMap("SELECT * FROM company_memberships WHERE id=?", reviewerMember)).isEqualTo(member)
        assertThat(jdbc.queryForList("SELECT * FROM company_membership_invitations")).isEqualTo(invitation)
    }

    @Test
    fun independentFinalize_requiredRepresentativeApprovalLater_precedesFinalization() {
        val f = insertCase(listOf("APPROVED_REP"), "SKIP")
        val representativeAccount = insertAccount("independent-representative@example.com")
        insertAdminMembership(representativeAccount, f.targetCompanyId, f.targetRepresentativePositionId)
        assertThat(
            commands.approveRepresentatives(
                ApproveCompanyMergeRepresentativesPersistenceCommand(representativeAccount, f.targetCompanyId, f.caseId, 1L, NOW),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2L))
        val approvalTime = timestamp("SELECT max(updated_at) FROM companies").plusDays(1)
        jdbc.update("UPDATE company_merge_representative_approvals SET created_at=? WHERE case_id=?", approvalTime, f.caseId)
        assertThat(commands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 2L, NOW)))
            .isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 3L))
        assertThat(timestamp("SELECT finalized_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(approvalTime)
        assertThat(
            timestamp(
                "SELECT joined_at FROM company_memberships WHERE id=?",
                activeMembershipId(f.sourceAccounts.first().first, f.targetCompanyId),
            ),
        ).isEqualTo(approvalTime)
    }

    private fun independentMergeSnapshot(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "company_merge_cases",
            "company_merge_member_decisions",
            "company_merge_member_decision_extra_permissions",
            "company_merge_representative_approvals",
            "account_notifications",
            "company_memberships",
            "company_membership_permissions",
        ).associateWith { table -> jdbc.queryForList("SELECT * FROM $table ORDER BY 1,2") }

    @Test
    fun `CROSS 신청은 기한 직전에 성공해 reviewer에게 한 번 알리고 replay는 중복 알림하지 않는다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val sourceAccountId = fixture.sourceAccounts.first().first
        val sourceMembershipId = activeMembershipId(sourceAccountId, fixture.sourceCompanyId)
        grant(sourceMembershipId, CompanyPermission.COMPANY_MERGE_REQUEST)
        clearReviewRequest(fixture.caseId)
        val dueAt = timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", fixture.caseId)
        val command =
            RequestCompanyMergePersistenceCommand(
                sourceAccountId,
                fixture.sourceCompanyId,
                fixture.caseId,
                1L,
                "합쳐 주세요",
                dueAt.minusNanos(1),
            )

        assertThat(commands.request(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
        assertThat(commands.request(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE account_id=? AND type='COMPANY_MERGE_REQUEST_RECEIVED' AND resource_id=?",
                Int::class.java,
                fixture.reviewerAccountId,
                fixture.caseId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `CROSS 신청은 기한 정각과 이후에 revision보다 먼저 상태 충돌로 거절한다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val sourceAccountId = fixture.sourceAccounts.first().first
        grant(activeMembershipId(sourceAccountId, fixture.sourceCompanyId), CompanyPermission.COMPANY_MERGE_REQUEST)
        clearReviewRequest(fixture.caseId)
        val dueAt = timestamp("SELECT decision_due_at FROM company_merge_cases WHERE id=?", fixture.caseId)

        fun request(now: OffsetDateTime) =
            commands.request(
                RequestCompanyMergePersistenceCommand(
                    sourceAccountId,
                    fixture.sourceCompanyId,
                    fixture.caseId,
                    999L,
                    null,
                    now,
                ),
            )

        assertThat(request(dueAt)).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(request(dueAt.plusNanos(1))).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
    }

    @Test
    fun `CROSS 신청 전에는 direct 검토와 거절이 막히고 거절 알림도 생기지 않는다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        clearReviewRequest(fixture.caseId)
        val sourceMembershipId = activeMembershipId(fixture.sourceAccounts.first().first, fixture.sourceCompanyId)

        assertThat(
            commands.decideMembers(
                DecideCompanyMergeMembersPersistenceCommand(
                    fixture.reviewerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    1L,
                    CompanyMergeMemberSelection.Memberships(setOf(sourceMembershipId)),
                    CompanyMergeMemberDecisionAction.APPROVE,
                    null,
                    NOW,
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(
            commands.reject(
                RejectCompanyMergePersistenceCommand(
                    fixture.reviewerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    1L,
                    "거절",
                    NOW,
                    NOW.plusDays(3),
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.StateConflict)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE type='COMPANY_MERGE_REJECTED'", Int::class.java))
            .isZero()
    }

    @Test
    fun `reviewer는 구성원의 직급 권한 승인과 거절 및 수동 설정 결정을 revision 순서로 저장한다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val sourceMembershipId = activeMembershipId(fixture.sourceAccounts.first().first, fixture.sourceCompanyId)
        val approve =
            DecideCompanyMergeMembersPersistenceCommand(
                fixture.reviewerAccountId,
                fixture.targetCompanyId,
                fixture.caseId,
                1L,
                CompanyMergeMemberSelection.Memberships(setOf(sourceMembershipId)),
                CompanyMergeMemberDecisionAction.APPROVE,
                CompanyMergeMemberDraft(
                    representative = false,
                    targetPositionId = fixture.targetCustomPositionId,
                    targetPositionName = null,
                    permissionPreset = CompanyPermissionPreset.AGENT,
                    extraPermissions = setOf(CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE),
                ),
                NOW,
            )

        assertThat(commands.decideMembers(approve)).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
        assertThat(
            jdbc.queryForMap(
                "SELECT decision,target_position_id,permission_preset FROM company_merge_member_decisions " +
                    "WHERE case_id=? AND source_membership_id=?",
                fixture.caseId,
                sourceMembershipId,
            ),
        ).containsEntry("decision", "APPROVED")
            .containsEntry("target_position_id", fixture.targetCustomPositionId)
            .containsEntry("permission_preset", "AGENT")
        assertThat(
            jdbc.queryForList(
                "SELECT permission_code FROM company_merge_member_decision_extra_permissions " +
                    "WHERE case_id=? AND source_membership_id=?",
                String::class.java,
                fixture.caseId,
                sourceMembershipId,
            ),
        ).containsExactly(CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE.name)

        assertThat(
            commands.decideManualSettings(
                DecideCompanyMergeManualSettingsPersistenceCommand(
                    fixture.reviewerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    2L,
                    CompanyMergeManualSettingsDecision.TRANSFER,
                    NOW,
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 3L))
        assertThat(
            jdbc.queryForObject(
                "SELECT manual_settings_decision FROM company_merge_cases WHERE id=?",
                String::class.java,
                fixture.caseId,
            ),
        ).isEqualTo("TRANSFER")

        assertThat(
            commands.decideMembers(
                approve.copy(
                    expectedRevision = 3L,
                    decision = CompanyMergeMemberDecisionAction.REJECT,
                    draft = null,
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 4L))
        assertThat(
            jdbc.queryForObject(
                "SELECT decision FROM company_merge_member_decisions WHERE case_id=? AND source_membership_id=?",
                String::class.java,
                fixture.caseId,
                sourceMembershipId,
            ),
        ).isEqualTo("REJECTED")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_merge_member_decision_extra_permissions WHERE case_id=? AND source_membership_id=?",
                Int::class.java,
                fixture.caseId,
                sourceMembershipId,
            ),
        ).isZero()
    }

    @Test
    fun `APPEAL_SUBMITTED 동안 회사 변경과 초대 수락 잠금을 유지한다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val sourceAccountId = fixture.sourceAccounts.first().first
        jdbc.update(
            """
            UPDATE company_merge_cases
            SET status='APPEAL_SUBMITTED',rejected_by_account_id=?,rejection_reason='거절',rejected_at=?,appeal_due_at=?,
                appeal_submitted_by_account_id=?,appeal_submitted_at=?,revision=3,updated_at=?
            WHERE id=?
            """.trimIndent(),
            fixture.reviewerAccountId,
            NOW,
            NOW.plusDays(3),
            sourceAccountId,
            NOW.plusDays(1),
            NOW.plusDays(1),
            fixture.caseId,
        )

        assertThat(access.findAccessState(sourceAccountId, fixture.sourceCompanyId)).isEqualTo(CompanyMergeAccessState.READ_ONLY_MEMBER)
        assertThat(access.isInvitationAcceptanceBlocked(fixture.sourceCompanyId)).isTrue()
    }

    @Test
    fun `CROSS 거절 성공은 source에게 한 번 알리고 같은 replay는 중복 알림하지 않는다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val command =
            RejectCompanyMergePersistenceCommand(
                fixture.reviewerAccountId,
                fixture.targetCompanyId,
                fixture.caseId,
                1L,
                "정보 불일치",
                NOW,
                NOW.plusDays(3),
            )

        assertThat(commands.reject(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
        assertThat(commands.reject(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE type='COMPANY_MERGE_REJECTED' AND resource_id=?",
                Int::class.java,
                fixture.caseId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `저장된 IN_PLACE 같은 회사 ACTIVE 대표자는 시작자가 아니어도 승인하고 일반 구성원은 할 수 없다`() {
        val companyId = insertCompany("4500000001", "LEGACY")
        val representativePositionId = insertPosition(companyId, "REPRESENTATIVE", "대표자")
        val customPositionId = insertPosition(companyId, "CUSTOM", "관리자")
        val initiatorAccountId = insertAccount("in-place-initiator@example.com")
        val representativeAccountId = insertAccount("in-place-representative@example.com")
        val ordinaryAccountId = insertAccount("in-place-ordinary@example.com")
        val initiator = insertAdminMembership(initiatorAccountId, companyId, customPositionId)
        val representative = insertAdminMembership(representativeAccountId, companyId, representativePositionId)
        val ordinary = insertAdminMembership(ordinaryAccountId, companyId, customPositionId)
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES ('4500000001','VERIFIED',?,?,?)",
            companyId,
            NOW,
            NOW,
        )
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,decision_due_at,review_requested_by_account_id,
                        review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at
                    ) VALUES ('4500000001','IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',?,?,?,?,1,NULL,?,?,?,'NOT_APPLICABLE',?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    companyId,
                    initiatorAccountId,
                    initiator.id,
                    initiatorAccountId,
                    initiator.id,
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        insertApprovedRepresentativeDecision(
            caseId,
            companyId,
            representative.id,
            representativeAccountId,
            representativePositionId,
            "REPRESENTATIVE",
        )
        insertApprovedRepresentativeDecision(caseId, companyId, ordinary.id, ordinaryAccountId, customPositionId, "CUSTOM")

        val view = queries.findCase(representativeAccountId, companyId, caseId)
        assertThat(view).isInstanceOf(CompanyMergeCaseView.Reviewer::class.java)
        view as CompanyMergeCaseView.Reviewer
        // 과거 저장 형식은 source와 target이 같은 회사다. 별도 회사 source 대표자 자격을 뜻하지 않는다.
        assertThat(view.case.sourceCompanyId).isEqualTo(view.case.verifiedCompanyId)
        assertThat(view.facts.existingRepresentativeCount).isEqualTo(1)
        assertThat(view.facts.actorRepresentative).isTrue()
        assertThat(view.facts.actorCaseReviewer).isFalse()
        assertThat(view.facts.selectedRepresentativeMembershipIds).containsExactly(ordinary.id)

        assertThat(
            commands.decideMembers(
                DecideCompanyMergeMembersPersistenceCommand(
                    representativeAccountId,
                    companyId,
                    caseId,
                    1L,
                    CompanyMergeMemberSelection.Memberships(setOf(ordinary.id)),
                    CompanyMergeMemberDecisionAction.REJECT,
                    null,
                    NOW,
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(jdbc.queryForObject("SELECT revision FROM company_merge_cases WHERE id=?", Long::class.java, caseId)).isEqualTo(1L)
        assertThat(
            commands.approveRepresentatives(
                ApproveCompanyMergeRepresentativesPersistenceCommand(ordinaryAccountId, companyId, caseId, 1L, NOW),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Forbidden)
        assertThat(
            commands.approveRepresentatives(
                ApproveCompanyMergeRepresentativesPersistenceCommand(representativeAccountId, companyId, caseId, 1L, NOW),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(caseId, 2L))
    }

    @Test
    fun `CROSS 최종화는 대표자 0명 회사에 복수 대표자를 옮기고 거절 구성원 source identity 초대를 함께 종료한다`() {
        val fixture = insertCase(listOf("APPROVED_REP", "APPROVED_REP", "REJECTED"), "SKIP")
        val finalizerAccountId = insertAccount("finalize-actor@example.com")
        insertAdminMembership(finalizerAccountId, fixture.targetCompanyId, fixture.targetCustomPositionId)
        insertPendingInvitation(
            fixture.sourceCompanyId,
            fixture.reviewerAccountId,
            "source-invite@example.com",
            null,
            fixture.sourcePositionId,
        )
        insertPendingInvitation(
            fixture.targetCompanyId,
            fixture.reviewerAccountId,
            fixture.sourceAccounts.first().second,
            fixture.sourceAccounts.first().first,
            fixture.targetCustomPositionId,
        )

        val outcome =
            commands.finalize(
                FinalizeCompanyMergePersistenceCommand(
                    finalizerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    1L,
                    NOW,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE company_id=? AND status='ACTIVE'",
                Int::class.java,
                fixture.sourceCompanyId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_memberships m JOIN company_positions p ON p.id=m.position_id WHERE m.company_id=? AND m.status='ACTIVE' AND p.type='REPRESENTATIVE'",
                Int::class.java,
                fixture.targetCompanyId,
            ),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject("SELECT finalized_member_count FROM company_merge_cases WHERE id=?", Int::class.java, fixture.caseId),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM companies WHERE id=?", Boolean::class.java, fixture.sourceCompanyId),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT unverified_company_id IS NULL FROM business_identities WHERE business_number='4300000001'",
                Boolean::class.java,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject("SELECT COUNT(*) FROM company_membership_invitations WHERE status='PENDING'", Int::class.java),
        ).isZero()
        assertThat(
            jdbc.queryForList(
                "SELECT DISTINCT canceled_by_account_id FROM company_membership_invitations ORDER BY canceled_by_account_id",
                Long::class.java,
            ),
        ).containsExactly(finalizerAccountId)
        assertThat(
            commands.finalize(
                FinalizeCompanyMergePersistenceCommand(
                    finalizerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    1L,
                    NOW.plusMinutes(1),
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 2L))
    }

    @Test
    fun `membership 이전 뒤 수동 설정 writer가 실패하면 case와 모든 membership 변경을 rollback한다`() {
        val fixture = insertCase(listOf("APPROVED_VIEWER"), "TRANSFER")
        val persistedAt =
            timestamp(
                "SELECT updated_at FROM companies WHERE id=?",
                fixture.sourceCompanyId,
            )
        var transferAt: OffsetDateTime? = null
        doAnswer { invocation ->
            transferAt = invocation.getArgument(3)
            throw IllegalStateException("forced transfer failure")
        }.`when`(manualSettingsTransfer)
            .transfer(
                eq(fixture.sourceCompanyId),
                eq(fixture.targetCompanyId),
                eq(fixture.reviewerAccountId),
                any(OffsetDateTime::class.java) ?: NOW,
            )

        assertThatThrownBy {
            commands.finalize(
                FinalizeCompanyMergePersistenceCommand(
                    fixture.reviewerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    1L,
                    NOW,
                ),
            )
        }.isInstanceOf(IllegalStateException::class.java)
        assertThat(transferAt).isEqualTo(persistedAt)

        assertThat(
            jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId),
        ).isEqualTo("REVIEW_PENDING")
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE company_id=? AND status='ACTIVE'",
                Int::class.java,
                fixture.sourceCompanyId,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE company_id=? AND account_id IN (SELECT source_account_id FROM company_merge_member_decisions WHERE case_id=?)",
                Int::class.java,
                fixture.targetCompanyId,
                fixture.caseId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject("SELECT deleted_at IS NULL FROM companies WHERE id=?", Boolean::class.java, fixture.sourceCompanyId),
        ).isTrue()
    }

    @Test
    fun `저장된 IN_PLACE 같은 회사 소속은 시작자와 기존 대표자를 유지하고 승인 갱신과 거절 종료를 적용한다`() {
        val companyId = insertCompany("4400000001", "LEGACY")
        val reviewerPositionId = insertPosition(companyId, "CUSTOM", "관리자")
        val representativePositionId = insertPosition(companyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(companyId, "CUSTOM", "기존 직급")
        val targetPositionId = insertPosition(companyId, "CUSTOM", "변경 직급")
        val reviewerAccountId = insertAccount("in-place-reviewer@example.com")
        val reviewer =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    reviewerAccountId,
                    companyId,
                    reviewerPositionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    NOW,
                    NOW,
                ),
            )
        val maintainedRepresentativeAccountId = insertAccount("in-place-maintained-representative@example.com")
        val maintainedRepresentative =
            insertAdminMembership(maintainedRepresentativeAccountId, companyId, representativePositionId)
        val approvedAccountId = insertAccount("in-place-approved@example.com")
        val approved =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    approvedAccountId,
                    companyId,
                    sourcePositionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    NOW,
                    NOW,
                ),
            )
        val rejectedAccountId = insertAccount("in-place-rejected@example.com")
        val rejected =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    rejectedAccountId,
                    companyId,
                    sourcePositionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES ('4400000001','VERIFIED',?,?,?)",
            companyId,
            NOW,
            NOW,
        )
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,decision_due_at,review_requested_by_account_id,
                        review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at
                    ) VALUES ('4400000001','IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',?,?,?,?,1,NULL,?,?,?,'NOT_APPLICABLE',?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    companyId,
                    reviewerAccountId,
                    reviewer.id,
                    reviewerAccountId,
                    reviewer.id,
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        insertApprovedRepresentativeDecision(
            caseId,
            companyId,
            maintainedRepresentative.id,
            maintainedRepresentativeAccountId,
            representativePositionId,
            "REPRESENTATIVE",
        )
        jdbc.update(
            """
            INSERT INTO company_merge_member_decisions(
                case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                source_position_id,source_position_type,source_position_name,decision,target_representative,
                target_position_id,target_position_name,permission_preset,decided_by_account_id,decided_at,created_at,updated_at
            ) VALUES (?,?,?,?,?,?,'CUSTOM','기존 직급','APPROVED',FALSE,?,NULL,'AGENT',?,?,?,?)
            """.trimIndent(),
            caseId,
            companyId,
            companyId,
            approved.id,
            approvedAccountId,
            sourcePositionId,
            targetPositionId,
            reviewerAccountId,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_merge_member_decisions(
                case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                source_position_id,source_position_type,source_position_name,decision,target_representative,
                target_position_id,target_position_name,permission_preset,decided_by_account_id,decided_at,created_at,updated_at
            ) VALUES (?,?,?,?,?,?,'CUSTOM','기존 직급','REJECTED',NULL,NULL,NULL,NULL,?,?,?,?)
            """.trimIndent(),
            caseId,
            companyId,
            companyId,
            rejected.id,
            rejectedAccountId,
            sourcePositionId,
            reviewerAccountId,
            NOW,
            NOW,
            NOW,
        )

        val outcome =
            commands.finalize(
                FinalizeCompanyMergePersistenceCommand(
                    reviewerAccountId,
                    companyId,
                    caseId,
                    1L,
                    NOW,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyMergePersistenceOutcome.Success(caseId, 2L))
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_merge_member_decisions WHERE case_id=? AND source_membership_id=?",
                Int::class.java,
                caseId,
                reviewer.id,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_memberships WHERE id=?", String::class.java, approved.id),
        ).isEqualTo("ACTIVE")
        assertThat(
            jdbc.queryForObject("SELECT position_id FROM company_memberships WHERE id=?", Long::class.java, approved.id),
        ).isEqualTo(targetPositionId)
        assertThat(jdbc.queryForObject("SELECT version FROM company_memberships WHERE id=?", Long::class.java, approved.id)).isEqualTo(2L)
        assertThat(
            jdbc.queryForObject(
                "SELECT applied_membership_id FROM company_merge_member_decisions WHERE case_id=? AND source_membership_id=?",
                Long::class.java,
                caseId,
                approved.id,
            ),
        ).isEqualTo(approved.id)
        assertThat(
            jdbc.queryForList(
                "SELECT permission_code FROM company_membership_permissions WHERE membership_id=? ORDER BY permission_code",
                String::class.java,
                approved.id,
            ),
        ).containsExactlyElementsOf(
            CompanyPermissionPresetRegistry.agentPermissions.map { it.name }.sorted(),
        )
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_memberships WHERE id=?", String::class.java, rejected.id),
        ).isEqualTo("REMOVED")
        assertThat(
            jdbc.queryForObject("SELECT ended_by_account_id FROM company_memberships WHERE id=?", Long::class.java, rejected.id),
        ).isEqualTo(reviewerAccountId)
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL FROM companies WHERE id=?", Boolean::class.java, companyId)).isTrue()
        assertThat(
            jdbc.queryForObject("SELECT verified_company_id FROM business_identities WHERE business_number='4400000001'", Long::class.java),
        ).isEqualTo(companyId)
        assertThat(
            jdbc.queryForObject("SELECT finalized_member_count FROM company_merge_cases WHERE id=?", Int::class.java, caseId),
        ).isEqualTo(2)
    }

    private fun insertCase(
        decisions: List<String>,
        manualDecision: String,
    ): Fixture {
        val targetCompanyId = insertCompany("4300000001", "LEGACY")
        val sourceCompanyId = insertCompany("4300000001", "UNVERIFIED")
        val targetRepresentativePositionId = insertPosition(targetCompanyId, "REPRESENTATIVE", "대표자")
        val targetCustomPositionId = insertPosition(targetCompanyId, "CUSTOM", "사원")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("finalize-reviewer@example.com")
        val reviewer =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    reviewerAccountId,
                    targetCompanyId,
                    targetCustomPositionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    NOW,
                    NOW,
                ),
            )
        val sourceAccounts =
            decisions.indices.map { index ->
                val accountId = insertAccount("finalize-source-$index@example.com")
                val membership =
                    memberships.insert(
                        CompanyMembershipInsertCommand(
                            accountId,
                            sourceCompanyId,
                            sourcePositionId,
                            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                            NOW,
                            NOW,
                        ),
                    )
                accountId to "finalize-source-$index@example.com" to membership.id
            }
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES ('4300000001','VERIFIED',?,?,?,?)",
            targetCompanyId,
            sourceCompanyId,
            NOW,
            NOW,
        )
        val firstSource = sourceAccounts.first()
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,decision_due_at,review_requested_by_account_id,
                        review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at
                    ) VALUES ('4300000001','CROSS_COMPANY','REVIEW_PENDING',?,?,?,?,1,?,?,?,?,?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetCompanyId,
                    sourceCompanyId,
                    reviewerAccountId,
                    reviewer.id,
                    NOW.plusDays(7),
                    firstSource.first.first,
                    firstSource.second,
                    NOW,
                    manualDecision,
                    NOW,
                    NOW,
                ),
            )
        decisions.forEachIndexed { index, decision ->
            val source = sourceAccounts[index]
            val representative = decision == "APPROVED_REP"
            val approved = decision.startsWith("APPROVED")
            jdbc.update(
                """
                INSERT INTO company_merge_member_decisions(
                    case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                    source_position_id,source_position_type,source_position_name,decision,target_representative,
                    target_position_name,permission_preset,decided_by_account_id,decided_at,created_at,updated_at
                ) VALUES (?,?,?,?,?,?,'CUSTOM','사원',?,?,?,?,?,?,?,?)
                """.trimIndent(),
                caseId,
                targetCompanyId,
                sourceCompanyId,
                source.second,
                source.first.first,
                sourcePositionId,
                if (approved) "APPROVED" else "REJECTED",
                representative.takeIf { approved },
                "사원".takeIf { approved && !representative },
                (if (representative) "ADMIN" else "VIEWER").takeIf { approved },
                reviewerAccountId,
                NOW,
                NOW,
                NOW,
            )
        }
        return Fixture(
            caseId,
            targetCompanyId,
            sourceCompanyId,
            reviewerAccountId,
            targetRepresentativePositionId,
            targetCustomPositionId,
            sourcePositionId,
            sourceAccounts.map { it.first },
        )
    }

    private fun insertPendingInvitation(
        companyId: Long,
        inviterAccountId: Long,
        email: String,
        accountId: Long?,
        positionId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_membership_invitations(
                company_id,invited_email,invited_account_id,invitee_display_name,invited_by_account_id,
                representative,requested_position_id,status,token_digest,expires_at,created_at,updated_at
            ) VALUES (?,?,?,'초대 대상',?,FALSE,?,'PENDING',?,?,?,?)
            """.trimIndent(),
            companyId,
            email,
            accountId,
            inviterAccountId,
            positionId,
            email
                .hashCode()
                .toUInt()
                .toString(16)
                .padStart(64, '0'),
            NOW.plusDays(1),
            NOW,
            NOW,
        )
    }

    private fun clearReviewRequest(caseId: Long) {
        jdbc.update(
            """
            UPDATE company_merge_cases
            SET review_requested_by_account_id=NULL,review_requested_by_membership_id=NULL,
                review_request_message=NULL,review_requested_at=NULL,revision=1,updated_at=?
            WHERE id=?
            """.trimIndent(),
            NOW,
            caseId,
        )
    }

    private fun activeMembershipId(
        accountId: Long,
        companyId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM company_memberships WHERE account_id=? AND company_id=? AND status='ACTIVE'",
                Long::class.java,
                accountId,
                companyId,
            ),
        )

    private fun grant(
        membershipId: Long,
        permission: CompanyPermission,
    ) {
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,?,?) ON CONFLICT DO NOTHING",
            membershipId,
            permission.name,
            NOW,
        )
    }

    private fun insertAdminMembership(
        accountId: Long,
        companyId: Long,
        positionId: Long,
    ) = memberships.insert(
        CompanyMembershipInsertCommand(
            accountId,
            companyId,
            positionId,
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
            NOW,
            NOW,
        ),
    )

    private fun insertApprovedRepresentativeDecision(
        caseId: Long,
        companyId: Long,
        membershipId: Long,
        accountId: Long,
        positionId: Long,
        sourcePositionType: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_merge_member_decisions(
                case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                source_position_id,source_position_type,source_position_name,decision,target_representative,
                permission_preset,decided_by_account_id,decided_at,created_at,updated_at
            ) VALUES (?,?,?,?,?,?,?,'대표자','APPROVED',TRUE,'ADMIN',?,?,?,?)
            """.trimIndent(),
            caseId,
            companyId,
            companyId,
            membershipId,
            accountId,
            positionId,
            sourcePositionType,
            accountId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun timestamp(
        sql: String,
        vararg arguments: Any,
    ): OffsetDateTime = requireNotNull(jdbc.queryForObject(sql, OffsetDateTime::class.java, *arguments))

    private fun insertCompany(
        businessNumber: String,
        status: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','회사',?,?,?) RETURNING id",
                Long::class.java,
                businessNumber,
                "대표".takeUnless {
                    status ==
                        "UNVERIFIED"
                },
                status,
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

    private fun insertAccount(email: String): Long =
        requireNotNull(jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email))

    private data class Fixture(
        val caseId: Long,
        val targetCompanyId: Long,
        val sourceCompanyId: Long,
        val reviewerAccountId: Long,
        val targetRepresentativePositionId: Long,
        val targetCustomPositionId: Long,
        val sourcePositionId: Long,
        val sourceAccounts: List<Pair<Long, String>>,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}

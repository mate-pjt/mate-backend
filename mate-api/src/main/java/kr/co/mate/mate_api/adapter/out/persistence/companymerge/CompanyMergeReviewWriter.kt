package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.ApproveCompanyMergeRepresentativesPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionAction
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberSelection
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeManualSettingsPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeMembersPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RejectCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RequestCompanyMergePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDraft
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRepresentativeDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRepresentativeSelection
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewAvailabilityPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewerPermissionException
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendState
import kr.co.mate.mate_api.domain.companymerge.InvalidCompanyMergeMemberDraftException
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeMemberDecisionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_REPRESENTATIVE_APPROVALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 요청·구성원 초안·설정·대표자 승인처럼 최종 이전 전의 작은 상태 변경만 담당한다. */
@Component
class CompanyMergeReviewWriter(
    private val dsl: DSLContext,
    private val notificationWriter: CompanyMergeNotificationWriter,
) {
    private val decisionPolicy = CompanyMergeMemberDecisionPolicy()
    private val availabilityPolicy = CompanyMergeReviewAvailabilityPolicy()

    /**
     * 원본 구성원의 최초 합치기 신청을 검증하고 검토 개시와 알림을 저장한다.
     * 잠금으로 읽은 선행 사건보다 이르지 않은 시각을 저장에 사용하며 이미 있는 기한은 이동하지 않는다.
     * @param command 실제 실행자·사건·기대 revision과 변경 내용, 주입 Clock에서 얻은 요청 시각
     * @return 저장된 revision 또는 쓰기 전 접근·상태 충돌. 동일 요청의 기존 처리 계약은 유지한다
     */
    fun request(command: RequestCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome {
        // 최초 신청도 두 회사와 사건을 같은 순서로 잠근 뒤 현재 원본 회사 소속을 확인한다.
        val case =
            lockCrossCompanyRoundCase(dsl, command.caseId, command.sourceCompanyId, sourceSide = true)
                ?: return CompanyMergePersistenceOutcome.NotFound
        // 잠금 뒤 읽은 선행 시각보다 이른 변경 기록을 만들지 않는다.
        val now = case.writeTime(command.now)
        if (case.sourceCompanyId != command.sourceCompanyId || case.type != CompanyMergeCaseType.CROSS_COMPANY.name) {
            return CompanyMergePersistenceOutcome.NotFound
        }
        val actor =
            activeActor(command.actorAccountId, command.sourceCompanyId)
                ?: return CompanyMergePersistenceOutcome.Forbidden
        if (CompanyPermission.COMPANY_MERGE_REQUEST !in actor.permissions) return CompanyMergePersistenceOutcome.Forbidden
        // 같은 메시지의 재전송은 기존 성공으로 돌려주고 다른 내용의 두 번째 신청은 막는다.
        if (case.reviewRequestedAt != null) {
            if (case.requestRoundState != null && case.requestRoundState != "ACTIVE") return CompanyMergePersistenceOutcome.StateConflict
            return if (case.reviewRequestMessage == command.message) case.success() else CompanyMergePersistenceOutcome.StateConflict
        }
        if (case.reviewOpening() != null) return CompanyMergePersistenceOutcome.StateConflict
        if (
            !availabilityPolicy.canRequest(
                CompanyMergeCaseType.valueOf(requireNotNull(case.type)),
                CompanyMergeCaseStatus.valueOf(requireNotNull(case.status)),
                false,
                case.proposalResponseDueAt ?: case.decisionDueAt,
                now,
            )
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        if (!case.isPending(command.expectedRevision)) return case.conflict(command.expectedRevision)
        // 신청자·메시지·신청 시각을 저장하면서 revision을 올려 오래 열린 화면을 무효화한다.
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_MEMBERSHIP_ID, actor.membershipId)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUEST_MESSAGE, command.message)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT, now)
                .set(COMPANY_MERGE_CASES.REVIEW_OPENED_AT, now)
                .set(COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN, "SOURCE_REQUEST")
                .set(COMPANY_MERGE_CASES.REVISION, case.revision!! + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .execute()
        if (updated != 1) return CompanyMergePersistenceOutcome.RevisionConflict
        // 최초 발송 이력을 남기고 이전 제안은 직접 신청으로 종료해 철회 뒤 되살아나지 않게 한다.
        val rounds = CompanyMergeRoundRecords(dsl)
        rounds.insert(
            command.caseId,
            CompanyMergeSendKind.REQUEST,
            command.actorAccountId,
            actor.membershipId,
            command.message,
            now,
        )
        rounds.close(
            case,
            CompanyMergeSendKind.PROPOSAL,
            CompanyMergeSendState.SUPERSEDED,
            now,
        )
        // 신청 저장이 성공한 뒤에만 인증 회사의 검토 권한 보유자에게 알림을 만든다.
        notificationWriter.notifyReviewers(
            command.caseId,
            requireNotNull(case.verifiedCompanyId),
            AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED,
            now,
        )
        return CompanyMergePersistenceOutcome.Success(command.caseId, command.expectedRevision + 1L)
    }

    /**
     * 선택한 구성원의 검토 초안을 현재 권한·revision으로 검증해 함께 저장한다.
     * 잠금으로 읽은 선행 사건보다 이르지 않은 시각을 저장에 사용하며 이미 있는 기한은 이동하지 않는다.
     * @param command 실제 실행자·사건·기대 revision과 변경 내용, 주입 Clock에서 얻은 요청 시각
     * @return 저장된 revision 또는 쓰기 전 접근·상태 충돌. 동일 요청의 기존 처리 계약은 유지한다
     */
    fun decideMembers(command: DecideCompanyMergeMembersPersistenceCommand): CompanyMergePersistenceOutcome {
        // 검토 권한과 case revision을 확인한 뒤 선택된 구성원 행을 잠근다.
        val locked = lockReview(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val context = locked.context ?: return requireNotNull(locked.failure)
        val members = lockSelectedMembers(command.caseId, command.selection)
        if (members.isEmpty()) return CompanyMergePersistenceOutcome.InvalidDecision
        // 잠금 뒤 읽은 선행 시각보다 이른 변경 기록을 만들지 않는다.
        val now = context.case.writeTime(command.now, *members.flatMap { listOf(it.createdAt, it.updatedAt, it.decidedAt) }.toTypedArray())
        if (command.selection is CompanyMergeMemberSelection.Memberships &&
            members.size != command.selection.sourceMembershipIds.size
        ) {
            return CompanyMergePersistenceOutcome.InvalidDecision
        }

        // 모든 구성원의 직급·역할·대표자 규칙을 먼저 계산해 한 명이라도 잘못되면 아무것도 저장하지 않는다.
        val planned = mutableListOf<PlannedMemberDecision>()
        for (member in members) {
            when (val plan = planMember(context, member, command)) {
                is MemberPlanResult.Success -> planned += plan.value
                is MemberPlanResult.Failure -> return plan.outcome
            }
        }
        // 계산이 전부 성공한 경우에만 revision을 한 번 올리고 구성원별 검토 초안을 저장한다.
        val revisionOutcome = bumpRevision(context.case, command.expectedRevision, now)
        if (revisionOutcome !is CompanyMergePersistenceOutcome.Success) return revisionOutcome
        planned.forEach { storeDecision(it.member, it.status, it.draft, command.actorAccountId, now) }
        return revisionOutcome
    }

    /**
     * 검토자의 수동 자료 이전 선택을 현재 사건에 저장한다.
     * 잠금으로 읽은 선행 사건보다 이르지 않은 시각을 저장에 사용하며 이미 있는 기한은 이동하지 않는다.
     * @param command 실제 실행자·사건·기대 revision과 변경 내용, 주입 Clock에서 얻은 요청 시각
     * @return 저장된 revision 또는 쓰기 전 접근·상태 충돌. 동일 요청의 기존 처리 계약은 유지한다
     */
    fun decideManualSettings(command: DecideCompanyMergeManualSettingsPersistenceCommand): CompanyMergePersistenceOutcome {
        val locked = lockReview(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val context = locked.context ?: return requireNotNull(locked.failure)
        // 잠금 뒤 읽은 선행 시각보다 이른 변경 기록을 만들지 않는다.
        val now = context.case.writeTime(command.now)
        if (context.case.type != CompanyMergeCaseType.CROSS_COMPANY.name ||
            CompanyPermission.COMPANY_INFORMATION_EDIT !in context.actor.permissions
        ) {
            return CompanyMergePersistenceOutcome.Forbidden
        }
        val revisionOutcome = bumpRevision(context.case, command.expectedRevision, now)
        if (revisionOutcome !is CompanyMergePersistenceOutcome.Success) return revisionOutcome
        dsl
            .update(COMPANY_MERGE_CASES)
            .set(COMPANY_MERGE_CASES.MANUAL_SETTINGS_DECISION, command.decision.name)
            .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
            .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
            .execute()
        return revisionOutcome
    }

    /**
     * 현재 대표자의 후보 동의를 같은 revision에 기록한다.
     * 잠금으로 읽은 선행 사건보다 이르지 않은 시각을 저장에 사용하며 이미 있는 기한은 이동하지 않는다.
     * @param command 실제 실행자·사건·기대 revision과 변경 내용, 주입 Clock에서 얻은 요청 시각
     * @return 저장된 revision 또는 쓰기 전 접근·상태 충돌. 동일 요청의 기존 처리 계약은 유지한다
     */
    fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesPersistenceCommand): CompanyMergePersistenceOutcome {
        // 현재 대표자만 승인할 수 있도록 actor와 case를 잠그고, 승인할 대표자 후보 목록을 다시 만든다.
        val locked = lockRepresentativeApproval(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val context = locked.context ?: return requireNotNull(locked.failure)
        val existingRepresentatives = countActiveRepresentatives(command.verifiedCompanyId)
        if (existingRepresentatives == 0) return CompanyMergePersistenceOutcome.InvalidDecision
        val selection = representativeSelection(context.case)
        if (selection.membershipIds.isEmpty()) return CompanyMergePersistenceOutcome.InvalidDecision
        // case 잠금은 후보 결정과 대표 동의의 변경도 직렬화한다. 기존 동의·선택된 결정의 미래 기록도 후퇴시키지 않는다.
        val previousApprovalAt =
            dsl
                .select(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CREATED_AT)
                .from(COMPANY_MERGE_REPRESENTATIVE_APPROVALS)
                .where(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID.eq(command.caseId))
                .fetchOne(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CREATED_AT)
        val selected =
            dsl
                .selectFrom(COMPANY_MERGE_MEMBER_DECISIONS)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(command.caseId))
                .and(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID.`in`(selection.membershipIds))
                .fetch()
        val now =
            context.case.writeTime(
                command.now,
                previousApprovalAt,
                *selected.flatMap { listOf(it.createdAt, it.updatedAt, it.decidedAt) }.toTypedArray(),
            )
        val resultingRevision = command.expectedRevision + 1L
        val revisionOutcome = bumpRevision(context.case, command.expectedRevision, now)
        if (revisionOutcome !is CompanyMergePersistenceOutcome.Success) return revisionOutcome
        // 후보 목록의 비교값과 승인 revision을 함께 저장해 이후 후보가 바뀌면 이 승인을 재사용하지 못하게 한다.
        dsl
            .insertInto(COMPANY_MERGE_REPRESENTATIVE_APPROVALS)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID, command.caseId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.VERIFIED_COMPANY_ID, command.verifiedCompanyId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_ACCOUNT_ID, command.actorAccountId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_MEMBERSHIP_ID, context.actor.membershipId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVED_CASE_REVISION, resultingRevision)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.SELECTION_FINGERPRINT, selection.comparisonHash)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CREATED_AT, now)
            .onConflict(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID)
            .doUpdate()
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_ACCOUNT_ID, command.actorAccountId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_MEMBERSHIP_ID, context.actor.membershipId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVED_CASE_REVISION, resultingRevision)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.SELECTION_FINGERPRINT, selection.comparisonHash)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CREATED_AT, now)
            .execute()
        return revisionOutcome
    }

    /**
     * 검토 거절과 기존 기간 정책의 새 이의제기 마감을 함께 저장한다.
     * 잠금으로 읽은 선행 사건보다 이르지 않은 시각을 저장에 사용하며 이미 있는 기한은 이동하지 않는다.
     * @param command 실제 실행자·사건·기대 revision과 변경 내용, 주입 Clock에서 얻은 요청 시각
     * @return 저장된 revision 또는 쓰기 전 접근·상태 충돌. 동일 요청의 기존 처리 계약은 유지한다
     */
    fun reject(command: RejectCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome {
        // 검토자와 case를 잠근 뒤 검토가 개시된 서로 다른 회사의 사건인지 확인한다.
        val reviewer = lockReviewerCase(command.actorAccountId, command.verifiedCompanyId, command.caseId)
        val context = reviewer.context ?: return requireNotNull(reviewer.failure)
        // 잠금 뒤 읽은 선행 시각보다 이른 변경 기록을 만들지 않는다.
        val now = context.case.writeTime(command.now)
        if (context.case.type != CompanyMergeCaseType.CROSS_COMPANY.name) {
            return CompanyMergePersistenceOutcome.InvalidDecision
        }
        if (context.case.status == CompanyMergeCaseStatus.REJECTED.name) {
            return if (context.case.rejectionReason ==
                command.reason
            ) {
                context.case.success()
            } else {
                CompanyMergePersistenceOutcome.StateConflict
            }
        }
        if (
            !availabilityPolicy.canReview(
                CompanyMergeCaseType.valueOf(requireNotNull(context.case.type)),
                context.case.reviewOpening() != null,
            )
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        if (!context.case.isPending(command.expectedRevision)) return context.case.conflict(command.expectedRevision)
        // 거절 사유와 3일 이의제기 마감 시각을 같은 상태 전이로 저장한다.
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.REJECTED.name)
                .set(COMPANY_MERGE_CASES.REJECTED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.REJECTION_REASON, command.reason)
                .set(COMPANY_MERGE_CASES.REJECTION_ORIGIN, "TARGET_REVIEW_REJECTED")
                .set(COMPANY_MERGE_CASES.REJECTED_AT, now)
                .set(
                    COMPANY_MERGE_CASES.APPEAL_DUE_AT,
                    kr.co.mate.mate_api.domain.companymerge
                        .CompanyMergeAppealDeadlinePolicy()
                        .calculate(now),
                )
                // 재검토 후 다시 거절하면 새 이의제기 기한을 시작한다. 이전 접수 내용은 연락·운영 판정 이력에 남는다.
                .setNull(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_BY_ACCOUNT_ID)
                .setNull(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .execute()
        if (updated != 1) return CompanyMergePersistenceOutcome.RevisionConflict
        // 거절 저장이 확정된 뒤 원본 회사의 활성 구성원들에게 결과를 알린다.
        notificationWriter.notifySourceMembers(
            command.caseId,
            AccountNotificationType.COMPANY_MERGE_REJECTED,
            now,
            eventRevision = command.expectedRevision + 1L,
        )
        return CompanyMergePersistenceOutcome.Success(command.caseId, command.expectedRevision + 1L)
    }

    private fun planMember(
        context: ReviewContext,
        member: CompanyMergeMemberDecisionsRecord,
        command: DecideCompanyMergeMembersPersistenceCommand,
    ): MemberPlanResult {
        if (command.decision == CompanyMergeMemberDecisionAction.REJECT) {
            if (command.draft != null) return MemberPlanResult.Failure(CompanyMergePersistenceOutcome.InvalidDecision)
            return MemberPlanResult.Success(
                PlannedMemberDecision(member, CompanyMergeMemberDecisionStatus.REJECTED, null),
            )
        }
        val draft = command.draft ?: member.storedDraft()
        val resolvedPosition =
            draft.targetPositionId?.let { positionId ->
                dsl
                    .select(COMPANY_POSITIONS.NAME, COMPANY_POSITIONS.TYPE)
                    .from(COMPANY_POSITIONS)
                    .where(COMPANY_POSITIONS.ID.eq(positionId))
                    .and(COMPANY_POSITIONS.COMPANY_ID.eq(context.case.verifiedCompanyId))
                    .and(COMPANY_POSITIONS.DELETED_AT.isNull)
                    .fetchOne() ?: return MemberPlanResult.Failure(CompanyMergePersistenceOutcome.InvalidDecision)
            }
        if (resolvedPosition?.get(COMPANY_POSITIONS.TYPE) == CompanyPositionType.REPRESENTATIVE.name) {
            return MemberPlanResult.Failure(CompanyMergePersistenceOutcome.InvalidDecision)
        }
        try {
            decisionPolicy.planApproval(
                sourcePositionType = enumValueOf(requireNotNull(member.sourcePositionType)),
                sourcePositionName = requireNotNull(member.sourcePositionName),
                draft = draft,
                reviewerPermissions = context.actor.permissions,
                resolvedTargetPositionName = resolvedPosition?.get(COMPANY_POSITIONS.NAME) ?: draft.targetPositionName,
            )
        } catch (_: InvalidCompanyMergeMemberDraftException) {
            return MemberPlanResult.Failure(CompanyMergePersistenceOutcome.InvalidDecision)
        } catch (_: CompanyMergeReviewerPermissionException) {
            return MemberPlanResult.Failure(CompanyMergePersistenceOutcome.Forbidden)
        }
        return MemberPlanResult.Success(
            PlannedMemberDecision(member, CompanyMergeMemberDecisionStatus.APPROVED, draft),
        )
    }

    private fun storeDecision(
        member: CompanyMergeMemberDecisionsRecord,
        status: CompanyMergeMemberDecisionStatus,
        draft: CompanyMergeMemberDraft?,
        actorAccountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .update(COMPANY_MERGE_MEMBER_DECISIONS)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.DECISION, status.name)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.TARGET_REPRESENTATIVE, draft?.representative)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.TARGET_POSITION_ID, draft?.targetPositionId)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.TARGET_POSITION_NAME, draft?.targetPositionName)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.PERMISSION_PRESET, draft?.permissionPreset?.name)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.DECIDED_BY_ACCOUNT_ID, actorAccountId)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.DECIDED_AT, now)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.VERSION, requireNotNull(member.version) + 1L)
            .set(COMPANY_MERGE_MEMBER_DECISIONS.UPDATED_AT, now)
            .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(member.caseId))
            .and(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID.eq(member.sourceMembershipId))
            .execute()
        dsl
            .deleteFrom(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS)
            .where(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.CASE_ID.eq(member.caseId))
            .and(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID.eq(member.sourceMembershipId))
            .execute()
        draft?.extraPermissions?.sortedBy { it.name }?.forEach { permission ->
            dsl
                .insertInto(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS)
                .set(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.CASE_ID, member.caseId)
                .set(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID, member.sourceMembershipId)
                .set(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE, permission.name)
                .set(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.CREATED_AT, now)
                .execute()
        }
    }

    /** 현재 검토자와 사건을 잠근 뒤 실제 개시와 revision을 확인한다. 미개시 검토는 상태 충돌이다. */
    private fun lockReview(
        actorAccountId: Long,
        verifiedCompanyId: Long,
        caseId: Long,
        expectedRevision: Long,
    ): ReviewLock {
        val reviewer = lockReviewerCase(actorAccountId, verifiedCompanyId, caseId)
        val context = reviewer.context ?: return reviewer
        if (
            !availabilityPolicy.canReview(
                CompanyMergeCaseType.valueOf(requireNotNull(context.case.type)),
                context.case.reviewOpening() != null,
            )
        ) {
            return ReviewLock(failure = CompanyMergePersistenceOutcome.StateConflict)
        }
        if (!context.case.isPending(expectedRevision)) {
            return ReviewLock(failure = context.case.conflict(expectedRevision))
        }
        return ReviewLock(context = context)
    }

    private fun lockReviewerCase(
        actorAccountId: Long,
        verifiedCompanyId: Long,
        caseId: Long,
    ): ReviewLock {
        if (!lockCompany(verifiedCompanyId)) return ReviewLock(failure = CompanyMergePersistenceOutcome.NotFound)
        val case = lockCase(caseId) ?: return ReviewLock(failure = CompanyMergePersistenceOutcome.NotFound)
        if (case.verifiedCompanyId != verifiedCompanyId) return ReviewLock(failure = CompanyMergePersistenceOutcome.NotFound)
        val actor = activeActor(actorAccountId, verifiedCompanyId)
        if (actor == null ||
            CompanyPermission.COMPANY_MERGE_REVIEW !in actor.permissions ||
            (case.type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name && actorAccountId != case.initiatedByAccountId)
        ) {
            return ReviewLock(failure = CompanyMergePersistenceOutcome.Forbidden)
        }
        return ReviewLock(context = ReviewContext(case, actor))
    }

    /** 대표자 승인만은 같은 회사의 다른 기존 대표자도 처리할 수 있다. */
    private fun lockRepresentativeApproval(
        actorAccountId: Long,
        verifiedCompanyId: Long,
        caseId: Long,
        expectedRevision: Long,
    ): ReviewLock {
        if (!lockCompany(verifiedCompanyId)) return ReviewLock(failure = CompanyMergePersistenceOutcome.NotFound)
        val case = lockCase(caseId) ?: return ReviewLock(failure = CompanyMergePersistenceOutcome.NotFound)
        if (case.verifiedCompanyId != verifiedCompanyId) return ReviewLock(failure = CompanyMergePersistenceOutcome.NotFound)
        val actor = activeActor(actorAccountId, verifiedCompanyId)
        if (actor == null ||
            actor.positionType != CompanyPositionType.REPRESENTATIVE ||
            CompanyPermission.COMPANY_MERGE_REVIEW !in actor.permissions
        ) {
            return ReviewLock(failure = CompanyMergePersistenceOutcome.Forbidden)
        }
        if (!availabilityPolicy.canReview(enumValueOf(requireNotNull(case.type)), case.reviewOpening() != null)) {
            return ReviewLock(failure = CompanyMergePersistenceOutcome.StateConflict)
        }
        if (!case.isPending(expectedRevision)) return ReviewLock(failure = case.conflict(expectedRevision))
        return ReviewLock(context = ReviewContext(case, actor))
    }

    private fun lockSelectedMembers(
        caseId: Long,
        selection: CompanyMergeMemberSelection,
    ): List<CompanyMergeMemberDecisionsRecord> {
        val condition =
            when (selection) {
                is CompanyMergeMemberSelection.SourcePosition ->
                    COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_ID.eq(selection.sourcePositionId)
                is CompanyMergeMemberSelection.Memberships ->
                    COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID.`in`(selection.sourceMembershipIds)
            }
        return dsl
            .selectFrom(COMPANY_MERGE_MEMBER_DECISIONS)
            .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(caseId))
            .and(condition)
            .orderBy(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID)
            .forUpdate()
            .fetch()
    }

    private fun CompanyMergeMemberDecisionsRecord.storedDraft(): CompanyMergeMemberDraft {
        val extras =
            dsl
                .select(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE)
                .from(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS)
                .where(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.CASE_ID.eq(caseId))
                .and(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID.eq(sourceMembershipId))
                .fetch(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE)
                .filterNotNull()
                .mapTo(linkedSetOf()) { enumValueOf<CompanyPermission>(it) }
        return CompanyMergeMemberDraft(
            targetRepresentative,
            targetPositionId,
            targetPositionName,
            permissionPreset?.let { enumValueOf<CompanyPermissionPreset>(it) },
            extras,
        )
    }

    private fun activeActor(
        accountId: Long,
        companyId: Long,
    ): Actor? {
        val row =
            dsl
                .select(COMPANY_MEMBERSHIPS.ID, COMPANY_POSITIONS.TYPE)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .fetchOne() ?: return null
        val membershipId = requireNotNull(row[COMPANY_MEMBERSHIPS.ID])
        val permissions =
            CompanyPermissionSet.fromCodes(
                dsl
                    .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(membershipId))
                    .fetch(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .filterNotNull(),
            )
        return Actor(membershipId, enumValueOf(requireNotNull(row[COMPANY_POSITIONS.TYPE])), permissions)
    }

    private fun lockCompany(companyId: Long): Boolean =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    private fun lockCase(caseId: Long): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()

    private fun countActiveRepresentatives(companyId: Long): Int =
        dsl
            .selectCount()
            .from(COMPANY_MEMBERSHIPS)
            .join(COMPANY_POSITIONS)
            .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.REPRESENTATIVE.name))
            .fetchOne(0, Int::class.java) ?: 0

    private fun representativeSelection(case: CompanyMergeCasesRecord): CompanyMergeRepresentativeSelection {
        val decisions =
            dsl
                .select(
                    COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID,
                    COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_TYPE,
                    COMPANY_MERGE_MEMBER_DECISIONS.DECISION,
                    COMPANY_MERGE_MEMBER_DECISIONS.TARGET_REPRESENTATIVE,
                ).from(COMPANY_MERGE_MEMBER_DECISIONS)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(case.id))
                .orderBy(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID)
                .fetch()
        return CompanyMergeRepresentativeSelection.requiringApproval(
            enumValueOf(requireNotNull(case.type)),
            decisions.map {
                CompanyMergeRepresentativeDecision(
                    requireNotNull(it[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID]),
                    enumValueOf(requireNotNull(it[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_TYPE])),
                    it[COMPANY_MERGE_MEMBER_DECISIONS.DECISION] == CompanyMergeMemberDecisionStatus.APPROVED.name,
                    it[COMPANY_MERGE_MEMBER_DECISIONS.TARGET_REPRESENTATIVE] == true,
                )
            },
        )
    }

    private fun bumpRevision(
        case: CompanyMergeCasesRecord,
        expectedRevision: Long,
        now: OffsetDateTime,
    ): CompanyMergePersistenceOutcome {
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.REVISION, expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(case.id))
                .and(COMPANY_MERGE_CASES.REVISION.eq(expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .execute()
        return if (updated ==
            1
        ) {
            CompanyMergePersistenceOutcome.Success(requireNotNull(case.id), expectedRevision + 1L)
        } else {
            CompanyMergePersistenceOutcome.RevisionConflict
        }
    }

    private fun CompanyMergeCasesRecord.isPending(expectedRevision: Long): Boolean =
        status == CompanyMergeCaseStatus.REVIEW_PENDING.name && revision == expectedRevision

    private fun CompanyMergeCasesRecord.conflict(expectedRevision: Long): CompanyMergePersistenceOutcome =
        if (status == CompanyMergeCaseStatus.REVIEW_PENDING.name && revision != expectedRevision) {
            CompanyMergePersistenceOutcome.RevisionConflict
        } else {
            CompanyMergePersistenceOutcome.StateConflict
        }

    private fun CompanyMergeCasesRecord.success(): CompanyMergePersistenceOutcome.Success =
        CompanyMergePersistenceOutcome.Success(requireNotNull(id), requireNotNull(revision))

    private data class Actor(
        val membershipId: Long,
        val positionType: CompanyPositionType,
        val permissions: CompanyPermissionSet,
    )

    private data class ReviewContext(
        val case: CompanyMergeCasesRecord,
        val actor: Actor,
    )

    private data class ReviewLock(
        val context: ReviewContext? = null,
        val failure: CompanyMergePersistenceOutcome? = null,
    )

    private data class PlannedMemberDecision(
        val member: CompanyMergeMemberDecisionsRecord,
        val status: CompanyMergeMemberDecisionStatus,
        val draft: CompanyMergeMemberDraft?,
    )

    private sealed interface MemberPlanResult {
        data class Success(
            val value: PlannedMemberDecision,
        ) : MemberPlanResult

        data class Failure(
            val outcome: CompanyMergePersistenceOutcome,
        ) : MemberPlanResult
    }
}

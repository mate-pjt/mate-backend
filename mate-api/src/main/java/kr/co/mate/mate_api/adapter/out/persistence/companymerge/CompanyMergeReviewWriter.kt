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

/** 요청·구성원 초안·설정·대표자 승인처럼 최종 이전 전의 작은 상태 변경만 담당한다. */
@Component
class CompanyMergeReviewWriter(
    private val dsl: DSLContext,
    private val notificationWriter: CompanyMergeNotificationWriter,
) {
    private val decisionPolicy = CompanyMergeMemberDecisionPolicy()
    private val availabilityPolicy = CompanyMergeReviewAvailabilityPolicy()

    fun request(command: RequestCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome {
        if (!lockCompany(command.sourceCompanyId)) return CompanyMergePersistenceOutcome.NotFound
        val case = lockCase(command.caseId) ?: return CompanyMergePersistenceOutcome.NotFound
        if (case.sourceCompanyId != command.sourceCompanyId || case.type != CompanyMergeCaseType.CROSS_COMPANY.name) {
            return CompanyMergePersistenceOutcome.NotFound
        }
        val actor =
            activeActor(command.actorAccountId, command.sourceCompanyId)
                ?: return CompanyMergePersistenceOutcome.Forbidden
        if (CompanyPermission.COMPANY_MERGE_REQUEST !in actor.permissions) return CompanyMergePersistenceOutcome.Forbidden
        if (case.reviewRequestedAt != null) {
            return if (case.reviewRequestMessage == command.message) case.success() else CompanyMergePersistenceOutcome.StateConflict
        }
        if (
            !availabilityPolicy.canRequest(
                CompanyMergeCaseType.valueOf(requireNotNull(case.type)),
                CompanyMergeCaseStatus.valueOf(requireNotNull(case.status)),
                false,
                case.decisionDueAt,
                command.now,
            )
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        if (!case.isPending(command.expectedRevision)) return case.conflict(command.expectedRevision)
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_MEMBERSHIP_ID, actor.membershipId)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUEST_MESSAGE, command.message)
                .set(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT, command.now)
                .set(COMPANY_MERGE_CASES.REVISION, case.revision!! + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, command.now)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .execute()
        if (updated != 1) return CompanyMergePersistenceOutcome.RevisionConflict
        notificationWriter.notifyReviewers(
            command.caseId,
            requireNotNull(case.verifiedCompanyId),
            AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED,
            command.now,
        )
        return CompanyMergePersistenceOutcome.Success(command.caseId, command.expectedRevision + 1L)
    }

    fun decideMembers(command: DecideCompanyMergeMembersPersistenceCommand): CompanyMergePersistenceOutcome {
        val locked = lockReview(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val context = locked.context ?: return requireNotNull(locked.failure)
        val members = lockSelectedMembers(command.caseId, command.selection)
        if (members.isEmpty()) return CompanyMergePersistenceOutcome.InvalidDecision
        if (command.selection is CompanyMergeMemberSelection.Memberships &&
            members.size != command.selection.sourceMembershipIds.size
        ) {
            return CompanyMergePersistenceOutcome.InvalidDecision
        }

        val planned = mutableListOf<PlannedMemberDecision>()
        for (member in members) {
            when (val plan = planMember(context, member, command)) {
                is MemberPlanResult.Success -> planned += plan.value
                is MemberPlanResult.Failure -> return plan.outcome
            }
        }
        val revisionOutcome = bumpRevision(context.case, command.expectedRevision, command.now)
        if (revisionOutcome !is CompanyMergePersistenceOutcome.Success) return revisionOutcome
        planned.forEach { storeDecision(it.member, it.status, it.draft, command.actorAccountId, command.now) }
        return revisionOutcome
    }

    fun decideManualSettings(command: DecideCompanyMergeManualSettingsPersistenceCommand): CompanyMergePersistenceOutcome {
        val locked = lockReview(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val context = locked.context ?: return requireNotNull(locked.failure)
        if (context.case.type != CompanyMergeCaseType.CROSS_COMPANY.name ||
            CompanyPermission.COMPANY_INFORMATION_EDIT !in context.actor.permissions
        ) {
            return CompanyMergePersistenceOutcome.Forbidden
        }
        val revisionOutcome = bumpRevision(context.case, command.expectedRevision, command.now)
        if (revisionOutcome !is CompanyMergePersistenceOutcome.Success) return revisionOutcome
        dsl
            .update(COMPANY_MERGE_CASES)
            .set(COMPANY_MERGE_CASES.MANUAL_SETTINGS_DECISION, command.decision.name)
            .set(COMPANY_MERGE_CASES.UPDATED_AT, command.now)
            .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
            .execute()
        return revisionOutcome
    }

    fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesPersistenceCommand): CompanyMergePersistenceOutcome {
        val locked = lockRepresentativeApproval(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val context = locked.context ?: return requireNotNull(locked.failure)
        val existingRepresentatives = countActiveRepresentatives(command.verifiedCompanyId)
        if (existingRepresentatives == 0) return CompanyMergePersistenceOutcome.InvalidDecision
        val selection = representativeSelection(context.case)
        if (selection.membershipIds.isEmpty()) return CompanyMergePersistenceOutcome.InvalidDecision
        val resultingRevision = command.expectedRevision + 1L
        val revisionOutcome = bumpRevision(context.case, command.expectedRevision, command.now)
        if (revisionOutcome !is CompanyMergePersistenceOutcome.Success) return revisionOutcome
        dsl
            .insertInto(COMPANY_MERGE_REPRESENTATIVE_APPROVALS)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID, command.caseId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.VERIFIED_COMPANY_ID, command.verifiedCompanyId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_ACCOUNT_ID, command.actorAccountId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_MEMBERSHIP_ID, context.actor.membershipId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVED_CASE_REVISION, resultingRevision)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.SELECTION_FINGERPRINT, selection.comparisonHash)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CREATED_AT, command.now)
            .onConflict(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID)
            .doUpdate()
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_ACCOUNT_ID, command.actorAccountId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVER_MEMBERSHIP_ID, context.actor.membershipId)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVED_CASE_REVISION, resultingRevision)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.SELECTION_FINGERPRINT, selection.comparisonHash)
            .set(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CREATED_AT, command.now)
            .execute()
        return revisionOutcome
    }

    fun reject(command: RejectCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome {
        val reviewer = lockReviewerCase(command.actorAccountId, command.verifiedCompanyId, command.caseId)
        val context = reviewer.context ?: return requireNotNull(reviewer.failure)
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
                context.case.reviewRequestedAt != null,
            )
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        if (!context.case.isPending(command.expectedRevision)) return context.case.conflict(command.expectedRevision)
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.REJECTED.name)
                .set(COMPANY_MERGE_CASES.REJECTED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.REJECTION_REASON, command.reason)
                .set(COMPANY_MERGE_CASES.REJECTED_AT, command.now)
                .set(COMPANY_MERGE_CASES.APPEAL_DUE_AT, command.appealDueAt)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, command.now)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .execute()
        if (updated != 1) return CompanyMergePersistenceOutcome.RevisionConflict
        notificationWriter.notifySourceMembers(
            command.caseId,
            AccountNotificationType.COMPANY_MERGE_REJECTED,
            command.now,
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
        now: java.time.OffsetDateTime,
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
                context.case.reviewRequestedAt != null,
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
        if (!availabilityPolicy.canReview(enumValueOf(requireNotNull(case.type)), case.reviewRequestedAt != null)) {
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
        now: java.time.OffsetDateTime,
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

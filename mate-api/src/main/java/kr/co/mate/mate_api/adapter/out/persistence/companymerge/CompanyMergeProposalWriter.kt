package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.ProposeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RespondToCompanyMergeProposalPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAppealDeadlinePolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendState
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 등록·후속 API의 합치기 제안과 source 응답을 동일한 저장 경계로 처리한다. */
@Component
class CompanyMergeProposalWriter(
    private val notifications: CompanyMergeProposalNotificationWriter,
) {
    private val proposalPolicy = CompanyMergeProposalPolicy()
    private val appealPolicy = CompanyMergeAppealDeadlinePolicy()

    /**
     * 회사→case를 잠근 뒤 실제 target 권한과 최초 제안 조건을 확인한다.
     *
     * @param tx 호출자가 소유하는 활성 transaction의 DSLContext. 알림도 이 transaction에 저장한다.
     * @param command 정규화된 메시지, actor와 서버가 확정한 사건 시각
     * @return 저장 revision 또는 쓰기 이전 충돌. 이미 있는 제안은 수정하지 않는다.
     */
    fun propose(
        tx: DSLContext,
        command: ProposeCompanyMergePersistenceCommand,
    ): CompanyMergePersistenceOutcome {
        val type =
            tx
                .select(COMPANY_MERGE_CASES.TYPE)
                .from(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .fetchOne(COMPANY_MERGE_CASES.TYPE)
        val case =
            if (type == CompanyMergeCaseType.CROSS_COMPANY.name) {
                lockCrossCompanyRoundCase(tx, command.caseId, command.verifiedCompanyId, sourceSide = false)
            } else {
                // 회차를 만들지 않는 기존 사건의 접근 및 정책 결과는 그대로 유지한다.
                if (!lockCompany(tx, command.verifiedCompanyId)) return CompanyMergePersistenceOutcome.NotFound
                lockCase(tx, command.caseId)
            } ?: return CompanyMergePersistenceOutcome.NotFound
        // 잠금 뒤 읽은 선행 시각으로 정책 판정과 저장에 쓸 시각을 일치시킨다.
        val now = case.writeTime(command.now)
        if (case.verifiedCompanyId != command.verifiedCompanyId) return CompanyMergePersistenceOutcome.NotFound
        val membershipId =
            activeActor(tx, command.actorAccountId, command.verifiedCompanyId, CompanyPermission.COMPANY_MERGE_REVIEW)
                ?: return CompanyMergePersistenceOutcome.Forbidden
        if (case.revision != command.expectedRevision) return CompanyMergePersistenceOutcome.RevisionConflict
        if (!proposalPolicy.canPropose(
                enumValueOf(requireNotNull(case.type)),
                enumValueOf(requireNotNull(case.status)),
                case.reviewOpening() != null,
                case.proposedAt,
                case.decisionDueAt,
                now,
            )
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        return storeProposal(tx, case, command.actorAccountId, membershipId, command.message, now)
    }

    /**
     * 등록 transaction이 이미 생성한 case에 최초 제안을 붙인다. 최초 관리자도 동일 권한·기한 조건을 통과한다.
     *
     * @param tx 새 회사·소속·case를 생성한 등록 transaction
     * @param caseId 방금 생성한 CROSS case ID
     * @param verifiedCompanyId 방금 생성한 인증 회사 ID
     * @param actorAccountId 새 인증 회사의 최초 구성원 계정 ID
     * @param now 등록과 제안 알림을 저장하는 동일한 DB 시각
     * @return 제안 저장 후 revision이며, 불변식 위반은 등록 전체를 실패시킨다.
     */
    fun proposeDuringRegistration(
        tx: DSLContext,
        caseId: Long,
        verifiedCompanyId: Long,
        actorAccountId: Long,
        now: OffsetDateTime,
    ): Long {
        val outcome = propose(tx, ProposeCompanyMergePersistenceCommand(actorAccountId, verifiedCompanyId, caseId, 1L, null, now))
        check(outcome is CompanyMergePersistenceOutcome.Success) { "신규 회사 합치기 제안을 저장할 수 없습니다." }
        return outcome.revision
    }

    /**
     * source 회사→case를 잠가 응답과 timeout·cleanup을 직렬화한 뒤 응답·개시 또는 거절·알림을 함께 저장한다.
     *
     * @param tx 호출자가 소유하는 활성 transaction의 DSLContext
     * @param command 실제 source 응답과 정규화된 거절 사유, 사건 시각
     * @return 저장 revision 또는 쓰기 이전 충돌. 수락은 검토 개시만 기록한다.
     */
    fun respond(
        tx: DSLContext,
        command: RespondToCompanyMergeProposalPersistenceCommand,
    ): CompanyMergePersistenceOutcome {
        val case =
            lockCrossCompanyRoundCase(tx, command.caseId, command.sourceCompanyId, sourceSide = true)
                ?: return CompanyMergePersistenceOutcome.NotFound
        // 잠금 뒤 읽은 선행 시각으로 정책 판정과 저장에 쓸 시각을 일치시킨다.
        val now = case.writeTime(command.now)
        if (case.sourceCompanyId != command.sourceCompanyId || case.type != CompanyMergeCaseType.CROSS_COMPANY.name) {
            return CompanyMergePersistenceOutcome.NotFound
        }
        val membershipId =
            activeActor(tx, command.actorAccountId, command.sourceCompanyId, CompanyPermission.COMPANY_MERGE_REQUEST)
                ?: return CompanyMergePersistenceOutcome.Forbidden
        if (case.revision != command.expectedRevision) return CompanyMergePersistenceOutcome.RevisionConflict
        if (!case.hasActiveProposal()) return CompanyMergePersistenceOutcome.StateConflict
        val round =
            case.proposalRoundId?.let {
                CompanyMergeRoundRecords(tx).find(command.caseId, CompanyMergeSendKind.PROPOSAL, it)
                    ?: return CompanyMergePersistenceOutcome.StateConflict
            }
        if (round != null && round.state != CompanyMergeSendState.ACTIVE.name) return CompanyMergePersistenceOutcome.StateConflict
        if (command.roundId != null &&
            command.roundId != case.proposalRoundId ||
            command.roundId == null &&
            round?.previousRoundId != null
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        if (!proposalPolicy.canRespond(
                enumValueOf(requireNotNull(case.type)),
                enumValueOf(requireNotNull(case.status)),
                case.reviewOpening() != null,
                case.proposedAt,
                case.proposalResponseDueAt,
                case.proposalResponseDecision?.let {
                    CompanyMergeProposalResponseDecision.valueOf(it)
                },
                now,
            )
        ) {
            return CompanyMergePersistenceOutcome.StateConflict
        }
        val declined = command.decision == CompanyMergeProposalResponseDecision.DECLINE
        if (declined != (command.reason != null)) return CompanyMergePersistenceOutcome.InvalidDecision
        // 응답자의 실제 소속과 사건을 보존하고, 수락 시에도 실제 신청 필드는 쓰지 않는다.
        val update =
            tx
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.PROPOSAL_RESPONSE_DECISION, command.decision.name)
                .set(COMPANY_MERGE_CASES.PROPOSAL_RESPONDED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.PROPOSAL_RESPONDED_BY_MEMBERSHIP_ID, membershipId)
                .set(COMPANY_MERGE_CASES.PROPOSAL_RESPONDED_AT, now)
                .set(COMPANY_MERGE_CASES.PROPOSAL_DECLINE_REASON, command.reason)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
        if (declined) {
            update
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.REJECTED.name)
                .set(COMPANY_MERGE_CASES.REJECTED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.REJECTION_REASON, command.reason)
                .set(COMPANY_MERGE_CASES.REJECTED_AT, now)
                .set(COMPANY_MERGE_CASES.APPEAL_DUE_AT, appealPolicy.calculate(now))
                .set(COMPANY_MERGE_CASES.REJECTION_ORIGIN, CompanyMergeRejectionOrigin.SOURCE_PROPOSAL_DECLINED.name)
        } else {
            update
                .set(COMPANY_MERGE_CASES.REVIEW_OPENED_AT, now)
                .set(COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN, CompanyMergeReviewOpenOrigin.SOURCE_ACCEPTED.name)
        }
        val updated =
            update
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .execute()
        check(updated == 1) { "합치기 제안 응답 revision이 변경되었습니다." }
        CompanyMergeRoundRecords(
            tx,
        ).close(
            case,
            CompanyMergeSendKind.PROPOSAL,
            CompanyMergeSendState.RESPONDED,
            now,
        )
        notifications.notifyTarget(
            tx,
            command.caseId,
            requireNotNull(case.verifiedCompanyId),
            if (declined) AccountNotificationType.COMPANY_MERGE_PROPOSAL_DECLINED else AccountNotificationType.COMPANY_MERGE_REVIEW_OPENED,
            now,
        )
        return CompanyMergePersistenceOutcome.Success(command.caseId, command.expectedRevision + 1L)
    }

    /** 최초 기한과 메시지, 알림을 같은 transaction에 기록해 재전송이 기한을 바꾸지 않게 한다. */
    private fun storeProposal(
        tx: DSLContext,
        case: CompanyMergeCasesRecord,
        accountId: Long,
        membershipId: Long,
        message: String?,
        now: OffsetDateTime,
    ): CompanyMergePersistenceOutcome.Success {
        val dueAt = proposalPolicy.calculateResponseDueAt(now)
        val revision = requireNotNull(case.revision)
        val updated =
            tx
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.PROPOSED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_MERGE_CASES.PROPOSED_BY_MEMBERSHIP_ID, membershipId)
                .set(COMPANY_MERGE_CASES.PROPOSAL_MESSAGE, message)
                .set(COMPANY_MERGE_CASES.PROPOSED_AT, now)
                .set(COMPANY_MERGE_CASES.PROPOSAL_RESPONSE_DUE_AT, dueAt)
                .set(COMPANY_MERGE_CASES.REVISION, revision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(case.id))
                .and(COMPANY_MERGE_CASES.REVISION.eq(revision))
                .execute()
        check(updated == 1) { "합치기 제안 revision이 변경되었습니다." }
        CompanyMergeRoundRecords(
            tx,
        ).insert(
            requireNotNull(case.id),
            CompanyMergeSendKind.PROPOSAL,
            accountId,
            membershipId,
            message,
            now,
        )
        notifications.notifySource(tx, requireNotNull(case.id), requireNotNull(case.sourceCompanyId), dueAt, now)
        return CompanyMergePersistenceOutcome.Success(requireNotNull(case.id), revision + 1L)
    }

    /** 회사 잠금 다음에 사건 행을 잠가 응답·신청·기한 전이를 같은 revision 기준으로 직렬화한다. 없는 사건은 null이다. */
    private fun lockCase(
        tx: DSLContext,
        caseId: Long,
    ): CompanyMergeCasesRecord? =
        tx
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()

    /** 회사 잠금은 소속 변경과 종료를 직렬화하며 삭제된 회사에서 새 사건을 만들지 않는다. */
    private fun lockCompany(
        tx: DSLContext,
        companyId: Long,
    ): Boolean =
        tx
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    /** 회사 잠금 안에서 현재 활성 소속과 해당 사건의 leaf 권한을 함께 확인한다. */
    private fun activeActor(
        tx: DSLContext,
        accountId: Long,
        companyId: Long,
        permission: CompanyPermission,
    ): Long? =
        tx
            .select(COMPANY_MEMBERSHIPS.ID)
            .from(COMPANY_MEMBERSHIPS)
            .join(COMPANY_MEMBERSHIP_PERMISSIONS)
            .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
            .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
            .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE"))
            .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(permission.name))
            .fetchOne(COMPANY_MEMBERSHIPS.ID)
}

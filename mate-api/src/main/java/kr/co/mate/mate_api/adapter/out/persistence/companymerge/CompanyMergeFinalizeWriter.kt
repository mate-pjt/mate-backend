package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeFinalizePolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRepresentativeDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRepresentativeSelection
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeMemberDecisionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_REPRESENTATIVE_APPROVALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** lock·검토 완료 판정·writer 호출 순서만 조율하고 실제 이전 책임은 작은 writer에 맡긴다. */
@Component
class CompanyMergeFinalizeWriter(
    private val dsl: DSLContext,
    private val memberships: CompanyMembershipTransactionPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val membershipTransfer: CompanyMergeMembershipTransferWriter,
    private val manualSettingsTransfer: CompanyMergeManualSettingsTransferWriter,
) {
    private val finalizePolicy = CompanyMergeFinalizePolicy()

    /**
     * 호출 adapter의 transaction 안에서 회사·case를 잠그고 이전 writer와 최종 저장을 조율한다.
     *
     * @param command 잠글 인증 회사와 case, 검토자, 기대 revision 및 완료 시각
     * @return 쓰기 전 충돌 또는 저장된 완료 revision. 완료 case는 기존 결과를 반환한다.
     * @throws MateException 쓰기 실패나 최종 관리자 검사 실패. 호출 transaction까지 전파해 전체를 되돌린다.
     */
    fun finalize(command: FinalizeCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome {
        // case를 먼저 읽어 잠가야 할 인증 회사와 원본 회사 ID를 확정한다.
        val initial =
            dsl
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .fetchOne() ?: return CompanyMergePersistenceOutcome.NotFound
        if (initial.verifiedCompanyId != command.verifiedCompanyId) return CompanyMergePersistenceOutcome.NotFound
        val companyIds = listOf(requireNotNull(initial.verifiedCompanyId), requireNotNull(initial.sourceCompanyId)).distinct().sorted()
        // 두 회사를 항상 ID 순서로 잠가 동시 병합끼리 서로 반대 순서로 기다리지 않게 한다.
        val lockedCompanies =
            dsl
                .selectFrom(COMPANIES)
                .where(COMPANIES.ID.`in`(companyIds))
                .orderBy(COMPANIES.ID)
                .forUpdate()
                .fetch()
                .associateBy { requireNotNull(it.id) }
        if (lockedCompanies.size != companyIds.size) return CompanyMergePersistenceOutcome.NotFound
        // 회사 잠금 뒤 case를 다시 잠그고 권한·상태·화면 revision이 아직 유효한지 재확인한다.
        val case =
            dsl
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .forUpdate()
                .fetchOne() ?: return CompanyMergePersistenceOutcome.NotFound
        if (case.verifiedCompanyId != command.verifiedCompanyId) return CompanyMergePersistenceOutcome.NotFound
        if (lockedCompanies[command.verifiedCompanyId]?.deletedAt != null) return CompanyMergePersistenceOutcome.NotFound
        if (activeReviewer(command.actorAccountId, command.verifiedCompanyId, case) == null) {
            return CompanyMergePersistenceOutcome.Forbidden
        }
        // 대기하던 재시도는 원본 회사가 종료된 뒤에도 저장된 완료 결과를 그대로 받는다.
        if (case.status == CompanyMergeCaseStatus.FINALIZED.name) return case.success()
        if (case.status != CompanyMergeCaseStatus.REVIEW_PENDING.name) return CompanyMergePersistenceOutcome.StateConflict
        if (lockedCompanies[requireNotNull(case.sourceCompanyId)]?.deletedAt != null) {
            return CompanyMergePersistenceOutcome.NotFound
        }
        if (case.revision != command.expectedRevision) return CompanyMergePersistenceOutcome.RevisionConflict

        // 구성원 결정과 실제 원본 소속을 함께 잠가 검토 이후 퇴사·권한 변경이 끼어들지 못하게 한다.
        val decisions =
            dsl
                .selectFrom(COMPANY_MERGE_MEMBER_DECISIONS)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(command.caseId))
                .orderBy(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID)
                .forUpdate()
                .fetch()
        val sourceMemberships =
            lockAndValidateSourceMemberships(case, decisions)
                ?: return CompanyMergePersistenceOutcome.StateConflict
        // 대표자 후보 목록을 다시 계산하고 현재 대표자의 승인 내용과 같은 후보 목록인지 확인한다.
        val selectedRepresentativeIds =
            CompanyMergeRepresentativeSelection
                .requiringApproval(
                    enumValueOf(requireNotNull(case.type)),
                    decisions.map {
                        CompanyMergeRepresentativeDecision(
                            requireNotNull(it.sourceMembershipId),
                            enumValueOf(requireNotNull(it.sourcePositionType)),
                            it.decision == CompanyMergeMemberDecisionStatus.APPROVED.name,
                            it.targetRepresentative == true,
                        )
                    },
                ).membershipIds
        val existingRepresentativeCount = countActiveRepresentatives(command.verifiedCompanyId)
        val approvalValid = representativeApprovalValid(case, selectedRepresentativeIds)
        try {
            finalizePolicy.requireFinalizable(
                case.reviewOpening() != null,
                decisions.map { enumValueOf<CompanyMergeMemberDecisionStatus>(requireNotNull(it.decision)) },
                enumValueOf<CompanyMergeManualSettingsDecision>(requireNotNull(case.manualSettingsDecision)),
                existingRepresentativeCount,
                selectedRepresentativeIds,
                approvalValid,
            )
        } catch (_: IllegalArgumentException) {
            return if (existingRepresentativeCount > 0 && selectedRepresentativeIds.isNotEmpty() && !approvalValid) {
                CompanyMergePersistenceOutcome.RepresentativeApprovalRequired
            } else {
                CompanyMergePersistenceOutcome.StateConflict
            }
        }
        // 승인된 직급·역할·추가 권한을 실제 이전 명령으로 만들되 아직 DB에는 반영하지 않는다.
        val prepared =
            membershipTransfer.prepare(
                requireNotNull(case.verifiedCompanyId),
                decisions,
                sourceMemberships,
                readExtras(command.caseId),
            ) ?: return CompanyMergePersistenceOutcome.InvalidDecision

        // 이 지점부터는 검증 실패를 반환하지 않는다. 저장 실패는 예외로 transaction 전체를 되돌린다.
        val applied = membershipTransfer.apply(case, prepared, command.actorAccountId, command.now)
        if (case.type == CompanyMergeCaseType.CROSS_COMPANY.name) {
            // 다른 회사끼리 합치는 경우에만 선택한 설정을 옮기고 초대와 원본 회사를 종료한다.
            if (case.manualSettingsDecision == CompanyMergeManualSettingsDecision.TRANSFER.name) {
                manualSettingsTransfer.transfer(
                    requireNotNull(case.sourceCompanyId),
                    requireNotNull(case.verifiedCompanyId),
                    command.actorAccountId,
                    command.now,
                )
            }
            cancelCrossCompanyInvitations(case, applied.approvedAccountIds, command.actorAccountId, command.now)
            deleteSourceCompany(case, command.now)
        }
        // 실제 이전 인원 수와 완료 시각을 case에 기록해 재요청도 같은 완료 결과를 받게 한다.
        finalizeCase(case, command, applied.approvedMemberCount)
        // FINALIZED를 먼저 기록해야 같은 transaction의 count에서 방금 승인 반영한 소속도 포함된다.
        // 회사 잠금을 유지한 채 검사하고 예외를 전파해 모든 이전·완료 기록을 함께 rollback한다.
        if (memberships.countActiveAdmins(command.verifiedCompanyId) < 1) {
            throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }
        return CompanyMergePersistenceOutcome.Success(command.caseId, command.expectedRevision + 1L)
    }

    private fun activeReviewer(
        accountId: Long,
        companyId: Long,
        case: CompanyMergeCasesRecord,
    ): CompanyMembershipRecord? {
        val membershipId =
            dsl
                .select(COMPANY_MEMBERSHIPS.ID)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_MEMBERSHIP_PERMISSIONS)
                .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(CompanyPermission.COMPANY_MERGE_REVIEW.name))
                .fetchOne(COMPANY_MEMBERSHIPS.ID) ?: return null
        if (case.type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name && case.initiatedByAccountId != accountId) return null
        return memberships.findByIdForUpdate(membershipId)
    }

    private fun lockAndValidateSourceMemberships(
        case: CompanyMergeCasesRecord,
        decisions: List<CompanyMergeMemberDecisionsRecord>,
    ): Map<Long, CompanyMembershipRecord>? {
        val result = linkedMapOf<Long, CompanyMembershipRecord>()
        decisions.forEach { decision ->
            val id = decision.sourceMembershipId ?: return null
            val membership = memberships.findByIdForUpdate(id) ?: return null
            if (membership.companyId != case.sourceCompanyId ||
                membership.accountId != decision.sourceAccountId ||
                membership.status != CompanyMembershipStatus.ACTIVE
            ) {
                return null
            }
            result[id] = membership
        }
        return result
    }

    private fun readExtras(caseId: Long): Map<Long, Set<CompanyPermission>> =
        dsl
            .select(
                COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID,
                COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE,
            ).from(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS)
            .where(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.CASE_ID.eq(caseId))
            .fetchGroups(
                COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID,
                COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE,
            ).mapNotNull { (membershipId, codes) ->
                membershipId?.let { id ->
                    id to codes.filterNotNull().mapTo(linkedSetOf()) { CompanyPermission.valueOf(it) }
                }
            }.toMap()

    private fun representativeApprovalValid(
        case: CompanyMergeCasesRecord,
        selectedIds: Set<Long>,
    ): Boolean {
        if (selectedIds.isEmpty()) return true
        val approval =
            dsl
                .selectFrom(COMPANY_MERGE_REPRESENTATIVE_APPROVALS)
                .where(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID.eq(case.id))
                .fetchOne() ?: return false
        return CompanyMergeRepresentativeSelection.from(selectedIds).approvalMatches(
            requireNotNull(case.revision),
            approval.approvedCaseRevision,
            approval.selectionFingerprint,
        )
    }

    private fun countActiveRepresentatives(companyId: Long): Int =
        dsl
            .selectCount()
            .from(COMPANY_MEMBERSHIPS)
            .join(COMPANY_POSITIONS)
            .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .and(COMPANY_POSITIONS.TYPE.eq("REPRESENTATIVE"))
            .fetchOne(0, Int::class.java) ?: 0

    private fun cancelCrossCompanyInvitations(
        case: CompanyMergeCasesRecord,
        approvedAccountIds: Set<Long>,
        canceledByAccountId: Long,
        now: OffsetDateTime,
    ) {
        invitations.cancelPendingByCompany(requireNotNull(case.sourceCompanyId), canceledByAccountId, now)
        val approvedEmails =
            if (approvedAccountIds.isEmpty()) {
                emptySet()
            } else {
                dsl
                    .select(ACCOUNTS.EMAIL)
                    .from(ACCOUNTS)
                    .where(ACCOUNTS.ID.`in`(approvedAccountIds))
                    .fetchSet(ACCOUNTS.EMAIL)
                    .filterNotNull()
                    .toSet()
            }
        invitations.cancelPendingByCompanyForRecipients(
            requireNotNull(case.verifiedCompanyId),
            approvedAccountIds,
            approvedEmails,
            canceledByAccountId,
            now,
        )
    }

    private fun deleteSourceCompany(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ) {
        val sourceUpdated =
            dsl
                .update(COMPANIES)
                .set(COMPANIES.DELETED_AT, now)
                .set(COMPANIES.UPDATED_AT, now)
                .where(COMPANIES.ID.eq(case.sourceCompanyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .execute()
        if (sourceUpdated != 1) abort("source 회사를 종료하지 못했습니다.")
        val identityUpdated =
            dsl
                .update(BUSINESS_IDENTITIES)
                .setNull(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, now)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(case.businessNumber))
                .and(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID.eq(case.verifiedCompanyId))
                .and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(case.sourceCompanyId))
                .execute()
        if (identityUpdated != 1) abort("사업자번호 보호 회사 연결을 정리하지 못했습니다.")
    }

    /** 모든 소속·자료 반영 성공 뒤 최종 상태를 확정한다. 현재 거절·이의제기는 닫고 별도 제안 응답 이력은 보존한다. */
    private fun finalizeCase(
        case: CompanyMergeCasesRecord,
        command: FinalizeCompanyMergePersistenceCommand,
        finalizedMemberCount: Int,
    ) {
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.FINALIZED.name)
                .set(COMPANY_MERGE_CASES.FINALIZED_BY_ACCOUNT_ID, command.actorAccountId)
                .set(COMPANY_MERGE_CASES.FINALIZED_MEMBER_COUNT, finalizedMemberCount)
                .set(COMPANY_MERGE_CASES.FINALIZED_AT, command.now)
                // 현재 거절·이의제기 상태 필드는 닫되 제안 응답 이력과 검토 개시 사실은 보존한다.
                .setNull(COMPANY_MERGE_CASES.REJECTED_BY_ACCOUNT_ID)
                .setNull(COMPANY_MERGE_CASES.REJECTION_REASON)
                .setNull(COMPANY_MERGE_CASES.REJECTED_AT)
                .setNull(COMPANY_MERGE_CASES.REJECTION_ORIGIN)
                .setNull(COMPANY_MERGE_CASES.APPEAL_DUE_AT)
                .setNull(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_BY_ACCOUNT_ID)
                .setNull(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, command.now)
                .where(COMPANY_MERGE_CASES.ID.eq(case.id))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .execute()
        if (updated != 1) abort("합치기 case 최종 상태를 저장하지 못했습니다.")
    }

    private fun CompanyMergeCasesRecord.success(): CompanyMergePersistenceOutcome.Success =
        CompanyMergePersistenceOutcome.Success(requireNotNull(id), requireNotNull(revision))

    private fun abort(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

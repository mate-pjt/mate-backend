package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeMemberDecisionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 구성원 검토값을 먼저 순수 plan으로 검증하고, 이후에만 직급 생성과 membership 변경을 적용한다. */
@Component
class CompanyMergeMembershipTransferWriter(
    private val dsl: DSLContext,
    private val memberships: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
) {
    fun prepare(
        targetCompanyId: Long,
        decisions: List<CompanyMergeMemberDecisionsRecord>,
        sourceMemberships: Map<Long, CompanyMembershipRecord>,
        extras: Map<Long, Set<CompanyPermission>>,
    ): PreparedMembershipTransfer? {
        val representativePosition = positions.findRepresentative(targetCompanyId)
        val plans = mutableListOf<MemberPlan>()
        for (decision in decisions) {
            val sourceMembershipId = decision.sourceMembershipId ?: return null
            val sourceMembership = sourceMemberships[sourceMembershipId] ?: return null
            val status =
                decision.decision?.let { runCatching { enumValueOf<CompanyMergeMemberDecisionStatus>(it) }.getOrNull() } ?: return null
            if (status != CompanyMergeMemberDecisionStatus.APPROVED) {
                plans += MemberPlan(decision, sourceMembership, status, null, null)
                continue
            }
            val representative = decision.targetRepresentative ?: return null
            val assignment =
                if (representative) {
                    representativePosition?.let { TargetPosition.Existing(it.id) } ?: return null
                } else if (decision.targetPositionId != null) {
                    positions
                        .findActiveById(targetCompanyId, requireNotNull(decision.targetPositionId))
                        ?.takeIf { it.type == CompanyPositionType.CUSTOM }
                        ?.let { TargetPosition.Existing(it.id) } ?: return null
                } else {
                    val name = decision.targetPositionName ?: return null
                    positions
                        .findActiveCustomByName(targetCompanyId, name)
                        ?.let { TargetPosition.Existing(it.id) }
                        ?: TargetPosition.NewName(name)
                }
            val preset =
                decision.permissionPreset?.let { runCatching { enumValueOf<CompanyPermissionPreset>(it) }.getOrNull() } ?: return null
            val extraPermissions = extras[sourceMembershipId].orEmpty()
            if (representative && (preset != CompanyPermissionPreset.ADMIN || extraPermissions.isNotEmpty())) return null
            val base = CompanyPermissionPresetRegistry.permissionsFor(preset)
            if (extraPermissions.any { it in base }) return null
            val permissions = runCatching { CompanyPermissionSet.of(base.toSet() + extraPermissions) }.getOrNull() ?: return null
            plans += MemberPlan(decision, sourceMembership, status, assignment, permissions)
        }
        return PreparedMembershipTransfer(targetCompanyId, plans)
    }

    /** prepare 이후에는 실패를 outcome으로 삼키지 않고 예외로 올려 전체 transaction을 rollback한다. */
    fun apply(
        case: CompanyMergeCasesRecord,
        prepared: PreparedMembershipTransfer,
        actorAccountId: Long,
        now: OffsetDateTime,
    ): AppliedMembershipTransfer {
        val createdPositions =
            prepared.plans
                .mapNotNull { (it.targetPosition as? TargetPosition.NewName)?.name }
                .distinct()
                .sorted()
                .associateWith { name -> findOrCreatePosition(prepared.targetCompanyId, name, now) }

        fun MemberPlan.positionId(): Long =
            when (val position = requireNotNull(targetPosition)) {
                is TargetPosition.Existing -> position.id
                is TargetPosition.NewName -> requireNotNull(createdPositions[position.name])
            }

        if (case.type == CompanyMergeCaseType.CROSS_COMPANY.name) {
            prepared.plans.forEach { plan ->
                if (!memberships.end(
                        CompanyMembershipEndCommand(
                            plan.sourceMembership.id,
                            plan.sourceMembership.version,
                            CompanyMembershipStatus.LEFT,
                            now,
                            actorAccountId,
                            now,
                        ),
                    )
                ) {
                    abort("source 회사 소속을 종료하지 못했습니다.")
                }
            }
            prepared.plans.filter { it.status == CompanyMergeMemberDecisionStatus.APPROVED }.forEach { plan ->
                val inserted =
                    memberships.insert(
                        CompanyMembershipInsertCommand(
                            plan.sourceMembership.accountId,
                            prepared.targetCompanyId,
                            plan.positionId(),
                            requireNotNull(plan.permissions),
                            now,
                            now,
                        ),
                    )
                markApplied(plan.decision, inserted.id)
            }
        } else {
            prepared.plans.forEach { plan ->
                if (plan.status == CompanyMergeMemberDecisionStatus.APPROVED) {
                    if (!memberships.replaceState(
                            CompanyMembershipStateReplaceCommand(
                                plan.sourceMembership.id,
                                plan.sourceMembership.version,
                                plan.positionId(),
                                requireNotNull(plan.permissions),
                                now,
                            ),
                        )
                    ) {
                        abort("기존 회사 소속 검토 결과를 적용하지 못했습니다.")
                    }
                    markApplied(plan.decision, plan.sourceMembership.id)
                } else if (!memberships.end(
                        CompanyMembershipEndCommand(
                            plan.sourceMembership.id,
                            plan.sourceMembership.version,
                            CompanyMembershipStatus.REMOVED,
                            now,
                            actorAccountId,
                            now,
                        ),
                    )
                ) {
                    abort("거절한 기존 회사 소속을 종료하지 못했습니다.")
                }
            }
        }
        val approvedAccounts =
            prepared.plans
                .filter { it.status == CompanyMergeMemberDecisionStatus.APPROVED }
                .mapTo(linkedSetOf()) { it.sourceMembership.accountId }
        return AppliedMembershipTransfer(approvedAccounts, approvedAccounts.size)
    }

    private fun findOrCreatePosition(
        companyId: Long,
        name: String,
        now: OffsetDateTime,
    ): Long =
        positions.findActiveCustomByName(companyId, name)?.id
            ?: try {
                positions.insertCustom(companyId, name, now).id
            } catch (exception: ActiveCompanyPositionNameConflictException) {
                positions.findActiveCustomByName(companyId, name)?.id ?: throw exception
            }

    private fun markApplied(
        decision: CompanyMergeMemberDecisionsRecord,
        membershipId: Long,
    ) {
        val updated =
            dsl
                .update(COMPANY_MERGE_MEMBER_DECISIONS)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.APPLIED_MEMBERSHIP_ID, membershipId)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(decision.caseId))
                .and(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID.eq(decision.sourceMembershipId))
                .and(COMPANY_MERGE_MEMBER_DECISIONS.APPLIED_MEMBERSHIP_ID.isNull)
                .execute()
        if (updated != 1) abort("적용한 회사 소속을 검토 결과에 연결하지 못했습니다.")
    }

    private fun abort(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    class PreparedMembershipTransfer internal constructor(
        val targetCompanyId: Long,
        internal val plans: List<MemberPlan>,
    )

    data class AppliedMembershipTransfer(
        val approvedAccountIds: Set<Long>,
        val approvedMemberCount: Int,
    )

    internal data class MemberPlan(
        val decision: CompanyMergeMemberDecisionsRecord,
        val sourceMembership: CompanyMembershipRecord,
        val status: CompanyMergeMemberDecisionStatus,
        val targetPosition: TargetPosition?,
        val permissions: CompanyPermissionSet?,
    )

    internal sealed interface TargetPosition {
        data class Existing(
            val id: Long,
        ) : TargetPosition

        data class NewName(
            val name: String,
        ) : TargetPosition
    }
}

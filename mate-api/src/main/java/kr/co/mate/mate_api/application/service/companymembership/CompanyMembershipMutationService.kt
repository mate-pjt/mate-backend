package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPermissionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPermissionReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDeparturePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipSelfChangePolicy
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPositionChangeCommand as PersistencePositionChangeCommand

/** Company lock 안에서 검증된 DIRECT/self/lifecycle 변경만 원자 persistence primitive로 연결한다. */
@Service
@Transactional(readOnly = true)
class CompanyMembershipMutationService(
    private val queries: CompanyMembershipQueryPort,
    private val transactions: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
    private val actorLoader: CompanyMembershipActorLoader,
    private val memberDeparture: CompanyMergeMemberDeparturePort,
    private val clock: Clock,
) : CompanyMembershipCommandUseCase {
    private val policy = CompanyMembershipChangePolicy()
    private val selfChanges = CompanyMembershipSelfChangePolicy()

    @Transactional
    override fun changePermissions(command: CompanyMembershipPermissionChangeCommand): CompanyMembershipResult {
        // 회사와 원 소속을 잠근 뒤 version·활성 상태를 확인한다.
        val target = lockTarget(command.membershipId, command.expectedVersion)
        requireActiveForMutation(target)
        if (target.accountId == command.actorAccountId) {
            throw MateException(CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN)
        }
        val actor = requireActor(command.actorAccountId, target.companyId, CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE)
        val requested = CompanyPermissionSet.fromCodes(command.permissionCodes)
        // 권한과 대상 자격을 먼저 확인해 동일 상태 요청으로 금지된 변경을 우회하지 못하게 한다.
        val decision = policy.classifyPermissionChange(actor.permissions, target.permissions, target.positionType, requested)
        if (decision == CompanyMembershipChangeDecision.FORBIDDEN) forbidden()
        if (requested == target.permissions) return target.toResult()
        requireDirect(decision)
        requireAdminRemains(target, requested)
        // 검증을 마친 최종 상태만 같은 transaction에서 저장한다.
        val now = OffsetDateTime.now(clock)
        if (!transactions.replacePermissions(CompanyMembershipPermissionReplaceCommand(target.id, target.version, requested, now))) {
            stale()
        }
        requireCompanyHasAdmin(target.companyId)
        return requireNotNull(queries.findById(target.id)).toResult()
    }

    @Transactional
    override fun changePosition(command: CompanyMembershipPositionChangeCommand): CompanyMembershipResult {
        // 회사와 원 소속을 잠근 뒤 version·활성 상태를 확인한다.
        val target = lockTarget(command.membershipId, command.expectedVersion)
        requireActiveForMutation(target)
        val actor = requireActor(command.actorAccountId, target.companyId, CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT)
        if (target.accountId == command.actorAccountId) return appointSelfRepresentative(target, command.positionId)
        val nextPosition = requirePosition(target.companyId, command.positionId)
        val decision = policy.classifyPositionChange(actor.permissions, target.permissions, target.positionType)
        if (decision == CompanyMembershipChangeDecision.FORBIDDEN) forbidden()
        if (command.positionId == target.positionId) return target.toResult()
        if (nextPosition.type == CompanyPositionType.REPRESENTATIVE) {
            if (!policy.isAdmin(actor.permissions)) forbidden()
            approvalRequired()
        }
        requireDirect(decision)
        // 검증을 마친 최종 상태만 같은 transaction에서 저장한다.
        val now = OffsetDateTime.now(clock)
        if (
            !transactions.changePosition(
                PersistencePositionChangeCommand(target.id, target.version, nextPosition.id, now),
            )
        ) {
            stale()
        }
        return requireNotNull(queries.findById(target.id)).toResult()
    }

    @Transactional
    override fun selfDemote(command: CompanyMembershipSelfDemotionCommand): CompanyMembershipResult {
        // 회사와 원 소속을 잠근 뒤 version·활성 상태를 확인한다.
        val target = lockTarget(command.membershipId, command.expectedVersion)
        requireActiveForMutation(target)
        if (target.accountId != command.actorAccountId) forbidden()
        actorLoader.loadActive(command.actorAccountId)
        val requested = CompanyPermissionSet.fromCodes(command.permissionCodes)
        requireDirect(policy.classifySelfDemotion(target.permissions, requested))
        if (target.positionType != CompanyPositionType.REPRESENTATIVE && command.positionId != null) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        // 본인의 유효한 동일 권한 요청은 저장하지 않는다. 일반 구성원의 직급 변경 금지는 위에서 유지한다.
        if (requested == target.permissions && command.positionId == null) return target.toResult()
        val nextPosition = resolveSelfDemotionPosition(target, command.positionId)
        // 대표자 해제 뒤 ADMIN을 유지하면 관리자 수는 줄지 않으므로 마지막 관리자도 해제할 수 있다.
        requireAdminRemains(target, requested)
        // 검증을 마친 최종 상태만 같은 transaction에서 저장한다.
        val now = OffsetDateTime.now(clock)
        if (
            !transactions.replaceState(
                CompanyMembershipStateReplaceCommand(
                    target.id,
                    target.version,
                    nextPosition.id,
                    requested,
                    now,
                ),
            )
        ) {
            stale()
        }
        requireCompanyHasAdmin(target.companyId)
        return requireNotNull(queries.findById(target.id)).toResult()
    }

    @Transactional
    override fun leave(command: CompanyMembershipLeaveCommand): CompanyMembershipResult {
        val target = lockTarget(command.membershipId, command.expectedVersion)
        if (target.accountId != command.actorAccountId) forbidden()
        when (target.status) {
            CompanyMembershipStatus.LEFT -> return target.toResult()
            CompanyMembershipStatus.REMOVED -> stateConflict()
            CompanyMembershipStatus.ACTIVE -> Unit
        }
        actorLoader.requireCanLeave(command.actorAccountId)
        // 검토 대상에서 먼저 빼야 이 소속을 포함해 남는 관리자 수를 셀 수 있다.
        memberDeparture.removeFromMemberReview(target.id, OffsetDateTime.now(clock))
        requireAdminCanEnd(target)
        return end(target, CompanyMembershipStatus.LEFT, command.actorAccountId)
    }

    @Transactional
    override fun remove(command: CompanyMembershipRemoveCommand): CompanyMembershipResult {
        val target = lockTarget(command.membershipId, command.expectedVersion)
        if (target.accountId == command.actorAccountId) throw MateException(CompanyMembershipErrorCode.SELF_REMOVE_FORBIDDEN)
        val actor = requireActor(command.actorAccountId, target.companyId, CompanyPermission.COMPANY_MEMBER_REMOVE)
        when (target.status) {
            CompanyMembershipStatus.REMOVED -> return target.toResult()
            CompanyMembershipStatus.LEFT -> stateConflict()
            CompanyMembershipStatus.ACTIVE -> Unit
        }
        requireDirect(policy.classifyPositionChange(actor.permissions, target.permissions, target.positionType))
        memberDeparture.removeFromMemberReview(target.id, OffsetDateTime.now(clock))
        requireAdminCanEnd(target)
        return end(target, CompanyMembershipStatus.REMOVED, command.actorAccountId)
    }

    /**
     * 본인 요청의 유효 직급과 동일 상태를 확인한 뒤 취임 정책에 넘긴다.
     * 회사 잠금 안에서 대표자 수를 읽어 동시 취임을 직렬화하고, 이미 같은 대표자인 결과는 쓰지 않는다.
     */
    private fun appointSelfRepresentative(
        target: CompanyMembershipRecord,
        positionId: Long,
    ): CompanyMembershipResult {
        val nextPosition = requirePosition(target.companyId, positionId)
        if (!policy.isAdmin(target.permissions) || nextPosition.type != CompanyPositionType.REPRESENTATIVE) {
            throw MateException(CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN)
        }
        if (target.positionId == positionId) return target.toResult()
        if (!selfChanges.canAppointRepresentative(target.permissions, queries.countActiveRepresentatives(target.companyId))) {
            throw MateException(CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN)
        }
        // 자격과 회사의 대표자 부재가 확인된 뒤 직급만 바꾸며 이미 가진 전체 ADMIN 권한은 유지한다.
        if (!transactions.changePosition(
                PersistencePositionChangeCommand(target.id, target.version, positionId, OffsetDateTime.now(clock)),
            )
        ) {
            stale()
        }
        return requireNotNull(queries.findById(target.id)).toResult()
    }

    private fun lockTarget(
        membershipId: Long,
        expectedVersion: Long,
    ): CompanyMembershipRecord {
        requirePositive(membershipId)
        requirePositive(expectedVersion)
        val hint = queries.findById(membershipId) ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        if (!transactions.lockCompany(hint.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val target = transactions.findByIdForUpdate(membershipId) ?: stateConflict()
        if (target.companyId != hint.companyId) stateConflict()
        if (target.version != expectedVersion) stale()
        return target
    }

    private fun requireActor(
        accountId: Long,
        companyId: Long,
        permission: CompanyPermission,
    ): CompanyMembershipRecord {
        val actor = actorLoader.loadActive(accountId)
        if (actor.companyId != companyId || permission !in actor.permissions) forbidden()
        return actor
    }

    private fun requireActiveForMutation(target: CompanyMembershipRecord) {
        if (target.status != CompanyMembershipStatus.ACTIVE) {
            throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE)
        }
    }

    private fun requirePosition(
        companyId: Long,
        positionId: Long,
    ): ResolvedPosition {
        requirePositive(positionId)
        val position =
            positions.findActiveById(companyId, positionId)
                ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        return ResolvedPosition(position.id, position.name, position.type)
    }

    private fun resolveSelfDemotionPosition(
        target: CompanyMembershipRecord,
        requestedPositionId: Long?,
    ): ResolvedPosition {
        if (target.positionType == CompanyPositionType.REPRESENTATIVE && requestedPositionId == null) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        val position =
            requestedPositionId?.let { requirePosition(target.companyId, it) }
                ?: return ResolvedPosition(target.positionId, target.positionName, target.positionType)
        if (position.type == CompanyPositionType.REPRESENTATIVE) {
            throw MateException(CompanyMembershipErrorCode.REPRESENTATIVE_PERMISSION_CONFLICT)
        }
        return position
    }

    private fun requireAdminRemains(
        target: CompanyMembershipRecord,
        requested: CompanyPermissionSet,
    ) {
        if (policy.isAdmin(target.permissions) && !policy.isAdmin(requested) && transactions.countActiveAdmins(target.companyId) <= 1) {
            throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }
    }

    private fun requireAdminCanEnd(target: CompanyMembershipRecord) {
        if (policy.isAdmin(target.permissions) && transactions.countActiveAdmins(target.companyId) <= 1) {
            throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }
    }

    private fun requireCompanyHasAdmin(companyId: Long) {
        if (transactions.countActiveAdmins(companyId) < 1) throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
    }

    /**
     * 회사와 소속을 잠근 채 검증한 활성 소속을 탈퇴(LEFT) 또는 내보내기(REMOVED) 상태로 저장하고 다시 읽어 반환한다.
     * target의 가입·생성·수정 시각과 Clock 중 가장 늦은 순간을 골라 시계가 뒤로 움직여도 선행 기록보다 먼저 종료하지 않는다.
     * 저장된 선행 시각은 이미 PostgreSQL 마이크로초 정밀도이므로 그대로 두고 Clock의 마이크로초 미만 부분만 버린다.
     * actorId는 검증된 종료 요청 계정이며 종료 시각과 수정 시각에는 같은 값을 기록한다.
     * 저장 중 version이 달라지거나 저장 후 회사에 관리자가 없으면 실패하여 현재 transaction을 되돌린다.
     */
    private fun end(
        target: CompanyMembershipRecord,
        status: CompanyMembershipStatus,
        actorId: Long,
    ): CompanyMembershipResult {
        // 잠근 소속의 선행 기록을 보존하는 종료 시각으로 검증된 최종 상태를 저장한다.
        val now =
            listOf(OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS), target.joinedAt, target.createdAt, target.updatedAt)
                .maxBy { it.toInstant() }
        if (!transactions.end(CompanyMembershipEndCommand(target.id, target.version, status, now, actorId, now))) stale()
        requireCompanyHasAdmin(target.companyId)
        return requireNotNull(queries.findById(target.id)).toResult()
    }

    private fun requireDirect(decision: CompanyMembershipChangeDecision) {
        when (decision) {
            CompanyMembershipChangeDecision.DIRECT -> Unit
            CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED -> approvalRequired()
            CompanyMembershipChangeDecision.FORBIDDEN -> forbidden()
        }
    }

    private fun requirePositive(value: Long) {
        if (value <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    private fun approvalRequired(): Nothing = throw MateException(CompanyMembershipErrorCode.TARGET_APPROVAL_REQUIRED)

    private fun forbidden(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)

    private fun stale(): Nothing = throw MateException(CompanyMembershipErrorCode.STALE_MEMBERSHIP_VERSION)

    private fun stateConflict(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)

    private data class ResolvedPosition(
        val id: Long,
        val name: String,
        val type: CompanyPositionType,
    )
}

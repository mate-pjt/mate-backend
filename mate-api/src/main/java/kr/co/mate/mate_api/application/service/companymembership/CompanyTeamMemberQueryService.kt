package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberResult
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberReadModel
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 팀 화면에 현재 구성원 정보와 로그인한 사용자가 각 행에서 실행할 수 있는 작업을 함께 제공한다. */
@Service
@Transactional(readOnly = true)
class CompanyTeamMemberQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val actors: CompanyMembershipActorLoader,
    private val queries: CompanyTeamMemberQueryPort,
    private val memberships: CompanyMembershipTransactionPort,
) : CompanyTeamMemberQueryUseCase {
    private val policy = CompanyMembershipChangePolicy()
    private val roleResolver = CompanyRoleResolver()

    override fun findPage(query: CompanyTeamMemberPageQuery): CompanyTeamMemberPageResult {
        if (query.page < 0 || query.size !in 1..100) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        authorization.requirePermission(query.actorAccountId, query.companyId, CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
        val actor = actors.loadActive(query.actorAccountId)
        val page = queries.findPage(CompanyTeamMemberPageReadQuery(query.companyId, query.page, query.size))
        val activeAdminCount = memberships.countActiveAdmins(query.companyId)
        return CompanyTeamMemberPageResult(
            content = page.content.map { it.toResult(actor.accountId, actor.permissions, activeAdminCount) },
            page = query.page,
            size = query.size,
            totalElements = page.totalElements,
            capabilities = actor.permissions.toTeamCapabilities(),
        )
    }

    override fun get(query: CompanyTeamMemberDetailQuery): CompanyTeamMemberResult {
        if (query.membershipId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        authorization.requirePermission(query.actorAccountId, query.companyId, CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
        val actor = actors.loadActive(query.actorAccountId)
        val member =
            queries.findById(query.companyId, query.membershipId)
                ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        return member.toResult(actor.accountId, actor.permissions, memberships.countActiveAdmins(query.companyId))
    }

    private fun kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet.toTeamCapabilities() =
        CompanyTeamCapabilities(
            canInvite = CompanyPermission.COMPANY_MEMBER_INVITE in this,
            canReviewRequests = CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW in this,
            canManagePositions = CompanyPermission.COMPANY_POSITION_MANAGE in this,
        )

    private fun CompanyTeamMemberReadModel.toResult(
        actorAccountId: Long,
        actorPermissions: kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet,
        activeAdminCount: Int,
    ): CompanyTeamMemberResult {
        val isSelf = accountId == actorAccountId
        val targetIsAdmin = policy.isAdmin(permissions)
        val directPositionChange =
            policy.classifyPositionChange(actorPermissions, permissions, positionType) == CompanyMembershipChangeDecision.DIRECT
        val directPermissionChange =
            policy.classifyPermissionChange(actorPermissions, permissions, positionType, permissions) ==
                CompanyMembershipChangeDecision.DIRECT
        val canEnd = !targetIsAdmin || activeAdminCount > 1
        return CompanyTeamMemberResult(
            membershipId,
            accountId,
            displayName,
            contactEmail,
            profileImageUrl,
            positionId,
            positionName,
            positionType,
            roleResolver.resolve(permissions),
            permissions.toSet(),
            joinedAt,
            lastLoginAt,
            version,
            CompanyTeamMemberCapabilities(
                canChangePermissions =
                    !isSelf &&
                        CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE in actorPermissions &&
                        directPermissionChange,
                canChangePosition =
                    !isSelf && CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT in actorPermissions && directPositionChange,
                canRemove =
                    !isSelf && CompanyPermission.COMPANY_MEMBER_REMOVE in actorPermissions && directPositionChange && canEnd,
                canSelfDemote = isSelf && targetIsAdmin && activeAdminCount > 1,
                canLeave = isSelf && canEnd,
            ),
        )
    }
}

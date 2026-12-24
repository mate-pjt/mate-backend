package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberResult
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberReadModel
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipSelfChangePolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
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
    private val photoUrls: AccountProfilePhotoUrlPort,
    private val membershipQueries: CompanyMembershipQueryPort,
) : CompanyTeamMemberQueryUseCase {
    private val policy = CompanyMembershipChangePolicy()
    private val selfChanges = CompanyMembershipSelfChangePolicy()
    private val roleResolver = CompanyRoleResolver()

    override fun findPage(query: CompanyTeamMemberPageQuery): CompanyTeamMemberPageResult {
        if (query.page < 0 || query.size !in 1..100) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        // 회사 팀원 조회 권한과 현재 실행자의 소속을 확인한다.
        authorization.requirePermission(query.actorAccountId, query.companyId, CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
        val actor = actors.loadActiveForRead(query.actorAccountId, query.companyId)
        // 페이지와 현재 관리자·대표자 수를 읽어 각 팀원 행에 편집 시작 가능 여부를 붙인다.
        val page = queries.findPage(CompanyTeamMemberPageReadQuery(query.companyId, query.page, query.size))
        val activeAdminCount = memberships.countActiveAdmins(query.companyId)
        val representativeCount = membershipQueries.countActiveRepresentatives(query.companyId)
        return CompanyTeamMemberPageResult(
            content = page.content.map { it.toResult(actor, activeAdminCount, representativeCount) },
            page = query.page,
            size = query.size,
            totalElements = page.totalElements,
            capabilities = actor.toTeamCapabilities(),
        )
    }

    override fun get(query: CompanyTeamMemberDetailQuery): CompanyTeamMemberResult {
        if (query.membershipId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        // 회사 팀원 조회 권한과 현재 실행자의 소속을 확인한다.
        authorization.requirePermission(query.actorAccountId, query.companyId, CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
        val actor = actors.loadActiveForRead(query.actorAccountId, query.companyId)
        // 같은 회사의 대상 행을 찾고 현재 관리자·대표자 수를 함께 사용해 행동 가능 여부를 계산한다.
        val member =
            queries.findById(query.companyId, query.membershipId)
                ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        return member.toResult(
            actor,
            memberships.countActiveAdmins(query.companyId),
            membershipQueries.countActiveRepresentatives(query.companyId),
        )
    }

    /** 조회의 합치기 상태로 변경 제한을 적용한 뒤 저장된 팀 관리 권한을 표시한다. */
    private fun CompanyMembershipReadActor.toTeamCapabilities() =
        CompanyTeamCapabilities(
            canInvite = canMutate && CompanyPermission.COMPANY_MEMBER_INVITE in membership.permissions,
            canReviewRequests = canMutate && CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW in membership.permissions,
            canManagePositions = canMutate && CompanyPermission.COMPANY_POSITION_MANAGE in membership.permissions,
        )

    /**
     * 현재 행과 실행자의 권한·회사 관리자/대표자 수로 편집 시작 가능 여부를 계산한다.
     * 합치기 조회 전용 상태에서는 본인 변경과 승인 요청도 회사 변경이므로 나가기를 뺀 모두를 false로 표시한다.
     * 반환된 값은 조회 시점의 표시이며 실제 제출은 변경 흐름에서 현재 상태를 다시 검사한다.
     */
    private fun CompanyTeamMemberReadModel.toResult(
        actor: CompanyMembershipReadActor,
        activeAdminCount: Int,
        representativeCount: Int,
    ): CompanyTeamMemberResult {
        val actorPermissions = actor.membership.permissions
        val isSelf = accountId == actor.membership.accountId
        val targetIsAdmin = policy.isAdmin(permissions)
        val directPositionChange =
            policy.classifyPositionChange(actorPermissions, permissions, positionType) == CompanyMembershipChangeDecision.DIRECT
        // 최소 VIEWER를 최종 후보로 기존 정책에 넘겨 직접 편집 가능한 선택지가 있는지 확인한다.
        // 기존 대상 권한을 그대로 부여할 수 있는지는 진입 조건이 아니며 선택한 최종 집합은 저장 시 다시 검사한다.
        val directPermissionChange =
            policy.classifyPermissionChange(
                actorPermissions,
                permissions,
                positionType,
                CompanyPermissionSet.of(CompanyPermissionPresetRegistry.viewerPermissions),
            ) == CompanyMembershipChangeDecision.DIRECT
        val targetChangeDecision = policy.classifyPositionChange(actorPermissions, permissions, positionType)
        val actorIsAdmin = policy.isAdmin(actorPermissions)
        val canRequestTargetChange = targetChangeDecision == CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED
        val canEnd = !targetIsAdmin || activeAdminCount > 1
        return CompanyTeamMemberResult(
            membershipId,
            accountId,
            displayName,
            contactEmail,
            profileImageUrl?.let { photoUrls.resolve(accountId, it) },
            birthDate,
            mobilePhone,
            positionId,
            positionName,
            positionType,
            roleResolver.resolve(permissions),
            permissions.toSet(),
            joinedAt,
            lastLoginAt,
            version,
            if (!actor.canMutate) {
                CompanyTeamMemberCapabilities(
                    canChangePermissions = false,
                    canChangePosition = false,
                    canRemove = false,
                    canSelfDemote = false,
                    // 검토 대상은 관리자 수에 없고 검토 중 새로 가입한 관리자는 있으므로, 본인을 뺀 관리자가 남는지 센다.
                    canLeave =
                        isSelf &&
                            actor.mayLeave &&
                            memberships.countActiveAdminsExcept(actor.membership.companyId, membershipId) > 0,
                    canRequestPermissionChange = false,
                    canRequestPositionChange = false,
                    canRequestRemoval = false,
                    canAppointSelfRepresentative = false,
                )
            } else {
                CompanyTeamMemberCapabilities(
                    canChangePermissions =
                        !isSelf &&
                            CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE in actorPermissions &&
                            directPermissionChange,
                    canChangePosition =
                        !isSelf && CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT in actorPermissions && directPositionChange,
                    canRemove =
                        !isSelf && CompanyPermission.COMPANY_MEMBER_REMOVE in actorPermissions && directPositionChange && canEnd,
                    canSelfDemote = isSelf && selfChanges.canStartSelfDemotion(permissions, positionType, activeAdminCount),
                    canLeave = isSelf && actor.mayLeave && canEnd,
                    canRequestPermissionChange =
                        !isSelf &&
                            CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE in actorPermissions &&
                            (canRequestTargetChange || actorIsAdmin),
                    canRequestPositionChange =
                        !isSelf &&
                            CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT in actorPermissions &&
                            (canRequestTargetChange || actorIsAdmin),
                    canRequestRemoval =
                        !isSelf && CompanyPermission.COMPANY_MEMBER_REMOVE in actorPermissions && canRequestTargetChange && canEnd,
                    canAppointSelfRepresentative = isSelf && selfChanges.canAppointRepresentative(permissions, representativeCount),
                )
            },
        )
    }
}

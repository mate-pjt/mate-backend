package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyFullPermissionCompatibilityUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 현재 Account와 membership permission snapshot을 한 경계에서 검증한다. */
@Service
@Transactional(readOnly = true)
class CompanyAuthorizationService(
    private val accounts: AccountPort,
    private val memberships: CompanyMembershipQueryPort,
    private val mergeAccess: CompanyMergeAccessQueryPort,
) : CompanyAuthorizationUseCase,
    CompanyFullPermissionCompatibilityUseCase,
    CurrentCompanyPermissionQueryUseCase {
    private val mergeAccessPolicy = CompanyMergeAccessPolicy()

    override fun requirePermission(
        accountId: Long,
        companyId: Long,
        permission: CompanyPermission,
    ): CompanyAuthorizationContext {
        val membership = requireActiveMembership(accountId, companyId)
        if (permission !in membership.permissions) forbidden()
        requireMergeAccess(accountId, companyId, permission)
        return membership.toContext()
    }

    /** 저장 권한에 현재 회사 합치기 제한까지 적용한 실제 사용 가능 권한만 돌려준다. */
    override fun getCurrentPermissions(query: CurrentCompanyPermissionQuery): CurrentCompanyPermissionResult {
        val membership = requireActiveMembership(query.accountId, query.companyId)
        val mergeState = mergeAccess.findAccessState(query.accountId, query.companyId)
        val effectivePermissions =
            CompanyPermission.entries.filter { permission ->
                permission in membership.permissions && mergeAccessPolicy.allows(mergeState, permission)
            }
        return CurrentCompanyPermissionResult(membership.id, membership.companyId, effectivePermissions)
    }

    /** 이 호환 검사는 희망 공고 설정 외 capability authorization에 재사용하지 않는다. */
    override fun requireFullPermissionSet(
        accountId: Long,
        companyId: Long,
    ): CompanyAuthorizationContext {
        val membership = requireActiveMembership(accountId, companyId)
        if (!membership.permissions.containsAll(CompanyPermission.entries)) forbidden()
        if (mergeAccess.findAccessState(accountId, companyId) == CompanyMergeAccessState.READ_ONLY_MEMBER) {
            companyChangeLocked()
        }
        return membership.toContext()
    }

    private fun requireActiveMembership(
        accountId: Long,
        companyId: Long,
    ): CompanyMembershipRecord {
        requirePositive(accountId)
        requirePositive(companyId)
        val account = accounts.findById(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        val membership = memberships.findActiveByAccountId(accountId) ?: forbidden()
        if (membership.companyId != companyId) forbidden()
        return membership
    }

    private fun CompanyMembershipRecord.toContext(): CompanyAuthorizationContext = CompanyAuthorizationContext(id, accountId, companyId)

    /** 저장된 권한이 있어도 충돌 검토 대상 회사의 기존 구성원은 조회·신청 기능만 사용하게 한다. */
    private fun requireMergeAccess(
        accountId: Long,
        companyId: Long,
        permission: CompanyPermission,
    ) {
        val state = mergeAccess.findAccessState(accountId, companyId)
        if (!mergeAccessPolicy.allows(state, permission)) companyChangeLocked()
    }

    private fun requirePositive(id: Long) {
        if (id <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    private fun forbidden(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)

    private fun companyChangeLocked(): Nothing = throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
}

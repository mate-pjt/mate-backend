package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission

/** 회사 경로와 현재 DB 권한을 함께 검증하는 application authorization 경계다. */
interface CompanyAuthorizationUseCase {
    fun requirePermission(
        accountId: Long,
        companyId: Long,
        permission: CompanyPermission,
    ): CompanyAuthorizationContext
}

/** 희망 공고 설정의 기존 ADMIN-only 동작만 보존하는 격리된 호환 경계다. */
interface CompanyFullPermissionCompatibilityUseCase {
    fun requireFullPermissionSet(
        accountId: Long,
        companyId: Long,
    ): CompanyAuthorizationContext
}

/** authorization 이후 업무 service에 필요한 최소 회사 소속 식별자다. */
data class CompanyAuthorizationContext(
    val membershipId: Long,
    val accountId: Long,
    val companyId: Long,
)

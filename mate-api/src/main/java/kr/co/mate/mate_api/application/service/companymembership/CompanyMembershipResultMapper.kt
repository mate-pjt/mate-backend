package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver

internal fun CompanyMembershipRecord.toResult(roleResolver: CompanyRoleResolver = CompanyRoleResolver()): CompanyMembershipResult =
    CompanyMembershipResult(
        id = id,
        accountId = accountId,
        companyId = companyId,
        role = roleResolver.resolve(permissions),
        positionId = positionId,
        positionName = positionName,
        positionType = positionType,
        permissions = permissions.toSet(),
        version = version,
        status = status,
        joinedAt = joinedAt,
        endedAt = endedAt,
        endedByAccountId = endedByAccountId,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

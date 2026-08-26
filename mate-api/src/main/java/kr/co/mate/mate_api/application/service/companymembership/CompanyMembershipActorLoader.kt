package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** Mutation service에서 account 활성과 actor 소속 조회 책임을 분리한다. */
@Component
class CompanyMembershipActorLoader(
    private val accounts: AccountPort,
    private val memberships: CompanyMembershipQueryPort,
    private val mergeAccess: CompanyMergeAccessQueryPort,
) {
    /** 회사 변경 흐름의 actor를 읽고 충돌 검토 대상의 기존 구성원은 변경 전에 차단한다. */
    fun loadActive(accountId: Long): CompanyMembershipRecord {
        val account = accounts.findById(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        val membership =
            memberships.findActiveByAccountId(accountId)
                ?: throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        if (mergeAccess.findAccessState(accountId, membership.companyId) == CompanyMergeAccessState.READ_ONLY_MEMBER) {
            throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
        return membership
    }
}

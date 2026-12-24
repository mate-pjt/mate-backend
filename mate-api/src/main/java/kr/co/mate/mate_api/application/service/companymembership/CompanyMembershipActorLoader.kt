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

/** 회사 조회·변경에 필요한 활성 계정과 현재 소속을 확인한다. */
@Component
class CompanyMembershipActorLoader(
    private val accounts: AccountPort,
    private val memberships: CompanyMembershipQueryPort,
    private val mergeAccess: CompanyMergeAccessQueryPort,
) {
    /**
     * 회사 변경을 실행할 활성 소속을 읽고 합치기 검토 중인 기존 구성원은 차단한다.
     * @param accountId 변경을 요청한 로그인 계정
     * @return 변경 제한을 통과한 현재 활성 소속
     * @throws MateException 계정이 없거나 비활성, 활성 소속이 없거나 회사 변경이 잠긴 경우
     */
    fun loadActive(accountId: Long): CompanyMembershipRecord {
        val membership = loadActiveMembership(accountId)
        // 저장 권한과 무관한 회사 합치기 제한을 실제 변경 전에 확인한다.
        if (mergeAccess.findAccessState(accountId, membership.companyId) == CompanyMergeAccessState.READ_ONLY_MEMBER) {
            throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
        return membership
    }

    /**
     * 본인이 회사를 나갈 수 있는 활성 계정·소속인지 확인한다. 구성원 검토 중이면 최초 인증자가 아닌 구성원만 나갈 수 있다.
     * @param accountId 나가기를 요청한 로그인 계정
     * @throws MateException 계정이 없거나 비활성, 활성 소속이 없거나 진행 중인 검토로 나가기가 잠긴 경우
     */
    fun requireCanLeave(accountId: Long) {
        val membership = loadActiveMembership(accountId)
        if (!canLeave(accountId, membership.companyId, mergeAccess.findAccessState(accountId, membership.companyId))) {
            throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
    }

    /**
     * 조회 권한 검사를 마친 계정의 활성 소속과 같은 조회에 적용할 회사 합치기 상태를 읽는다.
     * @param accountId 조회를 요청한 로그인 계정
     * @param companyId 조회 대상으로 승인된 회사. 현재 활성 소속과 일치해야 한다
     * @return 조회 실행자와 변경 가능 여부 계산에 사용할 상태. 조회 허용이 변경 승인을 뜻하지는 않는다
     * @throws MateException 계정이 없거나 비활성, 활성 소속이 없거나 요청 회사와 다른 경우
     */
    fun loadActiveForRead(
        accountId: Long,
        companyId: Long,
    ): CompanyMembershipReadActor {
        val membership = loadActiveMembership(accountId)
        // 권한 검사 이후 읽은 소속도 요청 회사에 속하는지 확인해 조회 범위를 유지한다.
        if (membership.companyId != companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        val state = mergeAccess.findAccessState(accountId, companyId)
        return CompanyMembershipReadActor(membership, state, canLeave(accountId, companyId, state))
    }

    /** 구성원 검토는 최초 인증자만 끝낼 수 있어 끝내기 전에는 나갈 수 없고, 회사 변경이 막힌 구성원은 같은 회사의 구성원 검토일 때만 나갈 수 있다. */
    private fun canLeave(
        accountId: Long,
        companyId: Long,
        state: CompanyMergeAccessState,
    ): Boolean =
        when (state) {
            CompanyMergeAccessState.NORMAL -> true
            CompanyMergeAccessState.INITIATOR -> false
            CompanyMergeAccessState.READ_ONLY_MEMBER -> mergeAccess.canLeaveDuringMemberReview(accountId, companyId)
        }

    /** 계정 활성 여부를 먼저 검사한 뒤 종료되지 않은 현재 소속을 읽는다. 없으면 소속 권한 오류로 거절한다. */
    private fun loadActiveMembership(accountId: Long): CompanyMembershipRecord {
        val account = accounts.findById(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        return memberships.findActiveByAccountId(accountId)
            ?: throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
    }
}

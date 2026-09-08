package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeViewer
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.application.service.companymembership.CompanyMembershipActorLoader
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 활성 계정 읽기와 회사 mutation 자격을 분리해 본인의 과거 요청 조회를 회사 변경 잠금에 묶지 않는다. */
@Component
class CompanyMembershipChangeAccess(
    private val accounts: AccountPort,
    private val memberships: CompanyMembershipQueryPort,
    private val mutationActors: CompanyMembershipActorLoader,
    private val mergeAccess: CompanyMergeAccessQueryPort,
) {
    /**
     * @param accountId 현재 인증 계정 ID
     * @return 현재 소속이 없어도 사용 가능한 본인 이력 조회자. 회사 범위는 현재 소속 snapshot에 한정한다
     * @throws MateException 활성 계정이 아니거나 ID가 유효하지 않은 경우
     */
    fun viewer(accountId: Long): CompanyMembershipChangeViewer {
        if (accountId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        // 활성 계정을 먼저 확인하고 현재 소속은 조회 범위를 위한 선택 정보로 읽는다.
        val account = accounts.findById(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        val membership = memberships.findActiveByAccountId(accountId)
        return CompanyMembershipChangeViewer(accountId, membership?.id, membership?.companyId, membership?.version, membership?.permissions)
    }

    /**
     * @param accountId 명령을 실행하는 현재 계정
     * @param companyId 회사 lock으로 직렬화한 요청 소유 회사
     * @return 기존 회사 변경 잠금 검사를 통과한 같은 회사 ACTIVE 담당자
     * @throws MateException 현재 소속·회사 범위가 다르거나 회사 변경이 잠긴 경우
     */
    fun mutationActor(
        accountId: Long,
        companyId: Long,
    ): CompanyMembershipRecord {
        // 계정 유효성과 기존 회사 변경 잠금을 확인한 뒤 요청 소유 회사와 일치시킨다.
        viewer(accountId)
        val actor = mutationActors.loadActive(accountId)
        if (actor.companyId != companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        return actor
    }

    /**
     * @param target 실제 변경 대상 원 소속. 같은 회사 합치기 검토의 미반영 구성원도 포함한다
     * @throws MateException 대상이 합치기 검토 중 읽기 전용이면 기존 회사 변경 잠금 오류
     */
    fun requireTargetMutable(target: CompanyMembershipRecord) {
        if (mergeAccess.findAccessState(target.accountId, target.companyId) == CompanyMergeAccessState.READ_ONLY_MEMBER) {
            throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
    }
}

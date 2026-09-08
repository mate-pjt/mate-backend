package kr.co.mate.mate_api.application.port.input.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import java.util.UUID

/** 기록된 대상 본인만 요청을 결정하며 발행자의 사후 권한 상실은 회사 결정을 무효화하지 않는다. */
fun interface DecideCompanyMembershipChangeRequestUseCase {
    /**
     * @param command 현재 대상 계정, 확인한 요청 version과 수락·거절 의사, 재시도 key
     * @return 원자 반영 또는 거절 결과. 같은 key 재시도는 REMOVE 뒤에도 원 계정에 원래 결과를 돌려준다
     * @throws kr.co.mate.mate_api.global.exception.MateException 대상이 아니거나 요청·key·version이 충돌한 경우.
     * 무효 확정은 receipt와 commit 후 CMC006으로 반환하며 같은 key도 같은 충돌이다.
     * 마지막 ADMIN·회사 변경 잠금은 PENDING과 미소비 key를 유지한다. DB 실패는 전체 rollback한다.
     */
    fun decide(command: DecideCompanyMembershipChangeRequestCommand): CompanyMembershipChangeRequestResult
}

/** 대상 본인이 확인한 원 요청 version과 명시적인 수락 또는 거절이다. */
data class DecideCompanyMembershipChangeRequestCommand(
    val actorAccountId: Long,
    val changeRequestId: Long,
    val expectedRequestVersion: Long,
    val requestKey: UUID,
    val decision: CompanyMembershipChangeRequestDecision,
)

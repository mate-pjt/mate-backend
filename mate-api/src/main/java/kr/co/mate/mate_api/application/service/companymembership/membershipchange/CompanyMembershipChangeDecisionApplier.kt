package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestPolicy
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 대상 본인이 동의한 고정 최종 상태만 membership primitive에 넘긴다. 회사·요청·대상 잠금과 transaction은 호출자가 소유한다. */
@Component
class CompanyMembershipChangeDecisionApplier(
    private val memberships: CompanyMembershipTransactionPort,
) {
    private val policy = CompanyMembershipChangeRequestPolicy()

    /**
     * @param request 현재 전제가 유효하고 본인 수락을 확인한 PENDING 요청
     * @param target 회사→요청 다음 순서로 잠근 원 대상 소속
     * @param acceptedByAccountId 실제 승낙한 대상 계정. 내보내기 종료 실행자로도 기록하며 발행자로 바꾸지 않는다
     * @param now 이 결정 transaction 전체에서 공통으로 사용하는 Clock 기준 시각
     * @return 한 번 증가한 실제 결과 membership version
     * @throws MateException 마지막 ADMIN을 없애거나 membership version 조건부 변경에 실패한 경우 전체 결정을 rollback한다
     */
    fun apply(
        request: CompanyMembershipChangeRequestRecord,
        target: CompanyMembershipRecord,
        acceptedByAccountId: Long,
        now: OffsetDateTime,
    ): Long {
        if (policy.removesLastAdmin(request.proposal, memberships.countActiveAdmins(target.companyId))) {
            throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }
        // 대표자·직급·권한은 서버가 보관한 최종 상태를 한 번에 반영하고 내보내기는 REMOVED로 종료한다.
        val changed =
            if (request.proposal.kind == CompanyMembershipChangeKind.REMOVE) {
                memberships.end(
                    CompanyMembershipEndCommand(target.id, target.version, CompanyMembershipStatus.REMOVED, now, acceptedByAccountId, now),
                )
            } else {
                memberships.replaceState(
                    CompanyMembershipStateReplaceCommand(
                        target.id,
                        target.version,
                        requireNotNull(request.proposal.proposedPosition).id,
                        requireNotNull(request.proposal.proposedPermissions).toCurrentPermissions(),
                        now,
                    ),
                )
            }
        if (!changed) throw MateException(CompanyMembershipErrorCode.STALE_MEMBERSHIP_VERSION)
        if (memberships.countActiveAdmins(target.companyId) < 1) throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        return target.version + 1
    }
}

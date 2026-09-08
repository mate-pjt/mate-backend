package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePermissionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePositionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeProposal
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestPolicy
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 회사 lock 안에서 현재 직급 정의와 입력을 합쳐 대상이 동의할 전체 snapshot을 고정한다. */
@Component
class CompanyMembershipChangeProposalFactory(
    private val positions: CompanyPositionPort,
) {
    /**
     * @param command 변경 종류에 해당하는 payload만 있는 생성 명령
     * @param target 현재 원 소속 상태
     * @param actor 현재 적격 담당자의 소속
     * @return 대표자 지정의 전체 ADMIN 보완까지 반영한 고정 제안
     * @throws MateException 회사 직급이 유효하지 않거나 대표자 권한 입력이 모순인 경우
     */
    fun create(
        command: CreateCompanyMembershipChangeRequestCommand,
        target: CompanyMembershipRecord,
        actor: CompanyMembershipRecord,
    ): CompanyMembershipChangeProposal {
        // 같은 회사의 현재 직급 정의를 읽고 변경 종류에 필요한 최종 직급을 선택한다.
        val before = position(target.companyId, target.positionId)
        val next =
            when (command.kind) {
                CompanyMembershipChangeKind.REMOVE -> null
                CompanyMembershipChangeKind.PERMISSIONS -> before
                else -> position(target.companyId, requireNotNull(command.positionId))
            }
        // 도메인 정책이 결정한 최종 권한을 대상의 변경 전 상태와 함께 고정한다.
        val permissions =
            CompanyMembershipChangeRequestPolicy().proposedPermissions(
                command.kind,
                target.permissions,
                next?.type,
                command.permissionCodes?.let(CompanyPermissionSet::fromCodes),
            )
        return CompanyMembershipChangeProposal(
            command.kind,
            snapshot(before),
            CompanyMembershipChangePermissionSnapshot.capture(target.permissions),
            next?.let(::snapshot),
            permissions?.let(CompanyMembershipChangePermissionSnapshot::capture),
            CompanyMembershipChangePermissionSnapshot.capture(actor.permissions),
        )
    }

    private fun position(
        companyId: Long,
        positionId: Long,
    ): CompanyPositionRecord =
        positions.findActiveById(companyId, positionId)
            ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)

    private fun snapshot(position: CompanyPositionRecord) =
        CompanyMembershipChangePositionSnapshot(position.id, position.version, position.type, position.name)
}
